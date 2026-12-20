package ca.atlasengine.pathfinding.internal.movement;

import ca.atlasengine.pathfinding.MovementExecutionMode;
import ca.atlasengine.pathfinding.internal.LoadedBlocks;
import ca.atlasengine.pathfinding.result.PathNode;
import ca.atlasengine.pathfinding.terrain.BlockTraversalData;
import net.minestom.server.collision.BoundingBox;
import net.minestom.server.collision.CollisionUtils;
import net.minestom.server.collision.PhysicsResult;
import net.minestom.server.coordinate.Point;
import net.minestom.server.coordinate.Pos;
import net.minestom.server.coordinate.Vec;
import net.minestom.server.entity.Entity;
import net.minestom.server.instance.Chunk;
import net.minestom.server.instance.Instance;
import net.minestom.server.instance.block.Block;

/**
 * Collision-aware ground walking, including stair/slab stepping and the
 * wall-climber impulse.
 */
public final class WalkMovementExecutor implements MovementExecutor {
    /** Rise above which a waypoint counts as an ascent rather than a step. */
    private static final double ASCENT_RISE = 0.25;
    /** Built-in climbable movement raises velocity by 0.2 blocks/tick. */
    private static final double CLIMB_IMPULSE = 4;
    /** Obstacle-ascent impulse, 0.4 blocks/tick. */
    private static final double ASCENT_IMPULSE = 8;
    /**
     * Built-in step height. A grounded entity absorbs a rise up to 0.6 without
     * leaving the ground; anything taller is an obstacle it must jump.
     */
    private static final double STEP_HEIGHT = 0.6;

    @Override
    public void move(MovementContext context, Point destination) {
        move(context, destination, context.wallClimberFallback());
    }

    public void move(MovementContext context, Point destination, boolean climbOnCollision) {
        Entity entity = context.entity();
        Point position = entity.getPosition();
        double dx = destination.x() - position.x();
        double dz = destination.z() - position.z();
        double horizontal = Math.hypot(dx, dz);
        boolean velocityDriven = context.executionMode() == MovementExecutionMode.PHYSICS_VELOCITY;
        if (horizontal < ARRIVED_EPSILON) {
            if (velocityDriven) {
                entity.setVelocity(new Vec(0, entity.getVelocity().y(), 0));
            }
            return;
        }
        double amount = Math.min(context.movementPerTick(), horizontal);
        Vec movement = new Vec(dx / horizontal * amount, 0, dz / horizontal * amount);
        context.face(dx, destination.y() - position.y(), dz, false);

        PathNode current = context.currentNode();
        boolean ascends = destination.y() > position.y() + ASCENT_RISE;
        boolean plannedObstacleAscent = current != null
                && (ascends || current.movement() == PathNode.Movement.STEP_UP);
        PhysicsResult physics = CollisionUtils.handlePhysics(entity, movement);
        boolean blocked = physics.collisionX() || physics.collisionZ();
        double floatSpeed = floatSpeed(context);
        boolean afloat = !Double.isNaN(floatSpeed);
        boolean supported = afloat || entity.isOnGround() || context.hasSupportBelow();

        if (!velocityDriven) {
            Pos stepped = blocked && supported
                    ? steppedOverObstruction(entity, movement, physics, stepSweepHeight(context)) : null;
            if (stepped != null) {
                entity.refreshPosition(stepped);
                return;
            }
            entity.refreshPosition(physics.newPosition());
            if (afloat) entity.setVelocity(entity.getVelocity().withY(floatSpeed));
            if (blocked && entity.isOnGround()
                    && (plannedObstacleAscent && ascends || standsInTheWay(context, destination, movement))) {
                entity.setVelocity(entity.getVelocity().withY(ASCENT_IMPULSE));
            } else if (climbOnCollision && blocked) {
                entity.setVelocity(entity.getVelocity().withY(CLIMB_IMPULSE));
            }
            return;
        }

        double velocityScale = MovementContext.VELOCITY_PER_BLOCK_PER_TICK;
        double fallSpeed = entity.getVelocity().y();
        Vec velocity = new Vec(movement.x() * velocityScale,
                afloat ? floatSpeed : supported && fallSpeed < 0 ? 0 : fallSpeed, movement.z() * velocityScale);
        if (climbOnCollision && blocked) {
            velocity = velocity.withY(CLIMB_IMPULSE);
        } else if (supported && blocked) {
            Pos stepped = steppedOverObstruction(entity, movement, physics, stepSweepHeight(context));
            if (stepped != null) {
                entity.refreshPosition(stepped);
                velocity = Vec.ZERO;
            } else if (plannedObstacleAscent) {
                double partialHeight = destinationPartialCollisionHeight(context, destination);
                if ((ascends || partialHeight > 0) && context.claimGroundImpulse()) {
                    velocity = velocity.withY(partialHeight > 0 && partialHeight <= 0.125
                            ? (partialHeight + 0.01) * velocityScale : ASCENT_IMPULSE);
                }
            } else if (standsInTheWay(context, destination, movement) && context.claimGroundImpulse()) {
                velocity = velocity.withY(ASCENT_IMPULSE);
            }
        } else if (supported && !afloat && plannedObstacleAscent
                && destination.y() > position.y() + STEP_HEIGHT
                && leavesSupport(entity, physics) && context.claimGroundImpulse()) {
            // A jump is made against the face of what is jumped onto. Where
            // the footing ends before that face is met, a post or a ledge
            // short of it, the jump is made from the last of the footing.
            velocity = velocity.withY(ASCENT_IMPULSE);
        }
        entity.setVelocity(velocity);
    }

    /**
     * The vertical speed holding a floating mob where the planner routes it,
     * half a block into the topmost water cell, or NaN when it is not in
     * water or does not float. Nothing else keeps it up: the server applies
     * gravity in water as it does in air, and a mob left to sink to the bottom
     * of a pool two deep cannot step back out.
     */
    private static double floatSpeed(MovementContext context) {
        Entity entity = context.entity();
        Instance instance = entity.getInstance();
        if (instance == null || !context.profile().mobProfile().canFloat()) return Double.NaN;
        Block.Getter blocks = LoadedBlocks.view(instance);
        Point position = entity.getPosition();
        int x = position.blockX(), y = position.blockY(), z = position.blockZ();
        if (!openWater(blocks, x, y, z)) return Double.NaN;
        while (openWater(blocks, x, y + 1, z)) y++;
        double rise = y + 0.5 - position.y();
        return rise <= 0 ? 0 : Math.min(CLIMB_IMPULSE, rise * MovementContext.VELOCITY_PER_BLOCK_PER_TICK);
    }

    /** Whether the position this tick's movement leads to has nothing under it. */
    private static boolean leavesSupport(Entity entity, PhysicsResult physics) {
        Instance instance = entity.getInstance();
        if (instance == null) return false;
        Pos next = physics.newPosition();
        return sweep(instance, entity.getBoundingBox(), next, new Vec(0, -0.05, 0)).y() < next.y() - 0.049;
    }

    /** Water a body can be in, as a waterlogged slab or sea pickle is not. */
    private static boolean openWater(Block.Getter blocks, int x, int y, int z) {
        Block block = blocks.getBlock(x, y, z, Block.Getter.Condition.TYPE);
        return BlockTraversalData.hasWaterFluid(block) && block.collisionShape().relativeEnd().y() <= 0;
    }

    /** Height of a partial block, such as a slab or carpet, in the destination's column at foot level. */
    private static double destinationPartialCollisionHeight(MovementContext context, Point destination) {
        Entity entity = context.entity();
        double height = collisionHeight(entity.getInstance(), destination.blockX(),
                entity.getPosition().blockY(), destination.blockZ());
        return height < 1 ? height : 0;
    }

    /**
     * Whether a shape too tall to step over stands where the route says the
     * body goes. Terrain types follow the block rather than its shape, so a
     * level move can still lead into the rim of a cauldron the entity dropped
     * into or a block placed since the route was planned, and the only way on
     * is over the top. A block beside the route, outside both the cells it
     * leaves and those it enters, is never hopped onto.
     */
    private static boolean standsInTheWay(MovementContext context, Point destination, Vec movement) {
        return riseAhead(context.entity(), movement, destination) > STEP_HEIGHT;
    }

    /**
     * How far above the feet the shapes the body's leading face presses into
     * end, or zero when it presses into none. Every cell that face reaches is
     * asked, since a wide body meets shapes off its own centre line.
     *
     * @param destination limits the answer to the cells the body leaves and those it enters, or null for all
     */
    private static double riseAhead(Entity entity, Vec movement, Point destination) {
        Instance instance = entity.getInstance();
        if (instance == null) return 0;
        Point position = entity.getPosition();
        BoundingBox box = entity.getBoundingBox();
        double nudge = 0.1 / Math.hypot(movement.x(), movement.z());
        Point ahead = position.add(movement.x() * nudge, 0, movement.z() * nudge);
        double halfWidth = box.width() / 2, halfDepth = box.depth() / 2;
        // A stale route can lead into a chunk that has since unloaded, which reads as a full block.
        Block.Getter blocks = LoadedBlocks.view(instance);
        int y = (int) Math.floor(position.y() + 1.0e-4);
        int lastX = (int) Math.floor(ahead.x() + halfWidth), lastZ = (int) Math.floor(ahead.z() + halfDepth);
        double rise = 0;
        for (int x = (int) Math.floor(ahead.x() - halfWidth); x <= lastX; x++) {
            for (int z = (int) Math.floor(ahead.z() - halfDepth); z <= lastZ; z++) {
                if (destination != null && !covers(position, x, z, halfWidth, halfDepth)
                        && !covers(destination, x, z, halfWidth, halfDepth)) continue;
                Block block = blocks.getBlock(x, y, z, Block.Getter.Condition.TYPE);
                if (block.air()) continue;
                var shape = block.collisionShape();
                if (shape.intersectBox(ahead.sub(x, y, z), box)) {
                    rise = Math.max(rise, y + shape.relativeEnd().y() - position.y());
                }
            }
        }
        return rise;
    }

    /** Whether a body centred here reaches into the column at {@code x, z}. */
    private static boolean covers(Point center, int x, int z, double halfWidth, double halfDepth) {
        return x + 1 > center.x() - halfWidth && x < center.x() + halfWidth
                && z + 1 > center.z() - halfDepth && z < center.z() + halfDepth;
    }

    /** Top of the collision shape in one cell, or zero when it has none. */
    private static double collisionHeight(Instance instance, int x, int y, int z) {
        if (instance == null) return 0;
        // A stale route can lead into a chunk that has since unloaded, which reads as a full block.
        Block block = LoadedBlocks.view(instance).getBlock(x, y, z, Block.Getter.Condition.TYPE);
        return Math.max(0, block.collisionShape().relativeEnd().y());
    }

    private static double stepSweepHeight(MovementContext context) {
        double configured = context.profile().groundCapabilities().maxStepHeight();
        return configured > 1 ? configured : STEP_HEIGHT;
    }

    /**
     * Where a grounded entity ends up by absorbing whatever blocks it, or null
     * when no rise within the step height gains ground over {@code blocked}.
     *
     * <p>A step is a lift, a horizontal sweep and a settle, so running
     * that sweep is the whole rule: how high the surface ahead sits decides
     * the path, and two blocks with one collision shape answer alike however
     * they are named. A rise the sweep cannot clear leaves the caller to
     * treat the obstruction as an ascent.</p>
     */
    private static Pos steppedOverObstruction(Entity entity, Vec movement, PhysicsResult blocked,
                                              double stepHeight) {
        Pos stepped = stepped(entity, movement, blocked, stepHeight);
        if (stepped != null) return stepped;
        // Under a low roof the whole step does not fit, though the rise the shape ahead asks for may.
        double needed = riseAhead(entity, movement, null) + 1.0e-3;
        return needed > 1.0e-3 && needed < stepHeight ? stepped(entity, movement, blocked, needed) : null;
    }

    private static Pos stepped(Entity entity, Vec movement, PhysicsResult blocked, double rise) {
        Instance instance = entity.getInstance();
        if (instance == null) return null;
        BoundingBox box = entity.getBoundingBox();
        Pos base = entity.getPosition();
        Pos lifted = sweep(instance, box, base, new Vec(0, rise, 0));
        double lift = lifted.y() - base.y();
        if (lift <= 1.0e-6) return null;
        Pos across = sweep(instance, box, lifted, movement);
        // Ground gained has to be more than the rounding two sweeps differ by,
        // or a rise that clears nothing passes for a step and cancels the jump.
        if (squaredGround(across, lifted) <= squaredGround(blocked.newPosition(), base) + 1.0e-6) return null;
        return sweep(instance, box, across, new Vec(0, -lift, 0));
    }

    private static Pos sweep(Instance instance, BoundingBox box, Pos from, Vec movement) {
        // The cast picks the chunk overload, which is otherwise ambiguous with a null argument.
        return CollisionUtils.handlePhysics(instance, (Chunk) null, box, from, movement, null, false)
                .newPosition();
    }

    private static double squaredGround(Point end, Point start) {
        double dx = end.x() - start.x();
        double dz = end.z() - start.z();
        return dx * dx + dz * dz;
    }
}

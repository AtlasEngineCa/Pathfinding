package ca.atlasengine.pathfinding.internal.movement;

import ca.atlasengine.pathfinding.internal.LoadedBlocks;
import ca.atlasengine.pathfinding.profile.NavigationMode;
import ca.atlasengine.pathfinding.result.PathNode;
import ca.atlasengine.pathfinding.terrain.BlockTraversalData;
import ca.atlasengine.pathfinding.terrain.TerrainClassifier;
import ca.atlasengine.pathfinding.terrain.TerrainType;
import net.minestom.server.collision.BoundingBox;
import net.minestom.server.collision.CollisionUtils;
import net.minestom.server.coordinate.Point;
import net.minestom.server.coordinate.Vec;
import net.minestom.server.entity.Entity;
import net.minestom.server.instance.Instance;
import net.minestom.server.instance.block.Block;

/**
 * Route-advancement geometry: whether a waypoint counts as reached, whether
 * the follower may cut ahead of it, and which medium it is travelling in.
 */
public final class RouteGeometry {
    private static final BoundingBox RAY_BOX = new BoundingBox(0, 0, 0);
    /** The rise a grounded body absorbs without jumping. */
    private static final double STEP_HEIGHT = 0.6;
    private final MovementContext context;

    public RouteGeometry(MovementContext context) {
        this.context = context;
    }

    public boolean isClimbableWaypoint(PathNode node) {
        Instance instance = context.entity().getInstance();
        return context.profile().groundCapabilities().climbables().enabled() && instance != null
                && BlockTraversalData.isClimbableAt(
                        LoadedBlocks.view(instance), node.graphX(), node.graphY(), node.graphZ());
    }

    public boolean reachedWaypoint(PathNode node, PathNode next, Point waypoint,
                                   Point position, boolean climbableWaypoint) {
        Entity entity = context.entity();
        BoundingBox box = entity.getBoundingBox();
        double xTolerance = horizontalWaypointTolerance(box.width());
        double zTolerance = horizontalWaypointTolerance(box.depth());
        // Path waypoints are shifted for wide entities so their bounding box
        // occupies the evaluator's complete block footprint. Ground movement
        // performs its "node reached" check against
        // the graph block's bottom-center, not that shifted move target.
        // Comparing against the move target can pin a wide entity exactly at
        // its collision boundary beside a wall until the timeout expires.
        Point reachedCenter = climbableWaypoint || isSpatialNode(node) ? waypoint : graphCenter(node);
        double verticalTolerance = node.movement() == PathNode.Movement.CLIMB
                ? 0.02 : verticalWaypointTolerance(navigationMode());
        // An exact-width body can stand on the edge of the graph-center tolerance
        // at its own waypoint. Once centered, any remaining step is on the next edge.
        boolean centered = Math.abs(position.x() - waypoint.x()) <= 1.0e-5
                && Math.abs(position.z() - waypoint.z()) <= 1.0e-5;
        boolean inReachedRadius = Math.abs(position.x() - reachedCenter.x()) < xTolerance
                && Math.abs(position.z() - reachedCenter.z()) < zTolerance;
        boolean reached = (centered || inReachedRadius)
                && Math.abs(position.y() - reachedCenter.y()) < verticalTolerance;
        // The vertical tolerance spans a whole block, which from underneath is
        // the rise still to be made: pressed against the block it has to get
        // onto, a body is level with the waypoint only once it has jumped. It
        // has to land there too, or the next rise starts from mid-air.
        if (node.movement() == PathNode.Movement.JUMP
                || reached && node.movement() == PathNode.Movement.STEP_UP) {
            reached &= (node.movement() == PathNode.Movement.JUMP || position.y() > waypoint.y() - STEP_HEIGHT)
                    && (entity.isOnGround() || context.hasSupportBelow());
        }
        // Wide bodies can enter the graph cell's generous reached radius a
        // fraction before clearing an inside corner. Do not turn toward the
        // next ordinary walking node until the complete body can sweep there;
        // otherwise steering drops the final clearance component and pins the
        // mob parallel to the obstacle indefinitely.
        boolean wide = box.width() > 0.75 || box.depth() > 0.75;
        if (reached && wide && !centered && next != null
                && node.movement() == PathNode.Movement.WALK
                && next.movement() == PathNode.Movement.WALK
                && !canSweepTo(position, next.asVec())) {
            return false;
        }
        return reached;
    }

    public boolean canSkipAheadOf(PathNode node, PathNode next, Point position) {
        if (next == null || node.movement() == PathNode.Movement.JUMP
                || node.movement() == PathNode.Movement.CLIMB) return false;
        Point center = graphCenter(node);
        // Cheapest test first: this runs every tick, and the corner-cut
        // policy classifies terrain while the bearing test is usually arithmetic.
        // A walker is only somewhere it can turn from while it stands on
        // something: at the top of a jump the way to the node after next can
        // look clear and stop being so as soon as it comes back down.
        return position.distanceSquared(center) < 4
                && (movesThroughVolume() || context.entity().isOnGround() || context.hasSupportBelow())
                && shouldAdvanceTowardNextNode(position, center, node, next)
                && canCutCorner(node)
                && canSweepTo(position, next.asVec());
    }

    private NavigationMode navigationMode() {
        return context.profile().mode();
    }

    private static Point graphCenter(PathNode node) {
        return new Vec(node.graphX() + 0.5, node.graphY(), node.graphZ() + 0.5);
    }

    private static double horizontalWaypointTolerance(double extent) {
        return extent > 0.75 ? extent / 2 : 0.75 - extent / 2;
    }

    public static double verticalWaypointTolerance(NavigationMode mode) {
        return mode == NavigationMode.WATER ? 0.5 : 1.0;
    }

    private boolean canCutCorner(PathNode node) {
        Entity entity = context.entity();
        TerrainType type;
        if (node.movement() == PathNode.Movement.SWIM && navigationMode() == NavigationMode.WATER) {
            type = TerrainType.WATER;
        } else if (node.movement() == PathNode.Movement.BREACH) {
            type = TerrainType.BREACH;
        } else {
            Instance instance = entity.getInstance();
            if (instance == null) return false;
            // The classifier reads neighbouring cells, which at the edge of
            // the loaded area lie in chunks that are not loaded.
            type = TerrainClassifier.classifyAnchored(
                    LoadedBlocks.view(instance), node.graphX(), node.graphY(), node.graphZ(),
                    entity.getBoundingBox(), context.profile().mobProfile());
        }
        return permitsCornerCut(type);
    }

    public static boolean permitsCornerCut(TerrainType type) {
        return type != TerrainType.FIRE_IN_NEIGHBOR
                && type != TerrainType.DAMAGING_IN_NEIGHBOR
                && type != TerrainType.WALKABLE_DOOR
                && type != TerrainType.WATER_BORDER;
    }

    private boolean shouldAdvanceTowardNextNode(
            Point position, Point currentCenter, PathNode current, PathNode next) {
        if (movesThroughVolume() && canMoveDirectly(position, current.asVec())
                && canMoveDirectly(position, next.asVec())) {
            return true;
        }
        Vec toCurrent = currentCenter.sub(position).asVec();
        Vec toNext = graphCenter(next).sub(position).asVec();
        double currentSquared = toCurrent.lengthSquared();
        double nextSquared = toNext.lengthSquared();
        if (nextSquared >= currentSquared && currentSquared >= 0.5) return false;
        if (currentSquared < 1.0e-12 || nextSquared < 1.0e-12) return false;
        return toCurrent.dot(toNext) < 0;
    }

    /**
     * True while the entity travels through a fluid or air volume rather than
     * across ground.
     */
    public boolean movesThroughVolume() {
        return alwaysMovesThroughVolume()
                || navigationMode() == NavigationMode.AMPHIBIOUS && isEntityInWater();
    }

    /**
     * Narrower than {@link #movesThroughVolume()}: profiles that navigate a
     * volume regardless of the entity's live water state.
     */
    public boolean alwaysMovesThroughVolume() {
        return navigationMode() == NavigationMode.WATER || navigationMode() == NavigationMode.FLYING;
    }

    private boolean canMoveDirectly(Point start, Point destination) {
        Entity entity = context.entity();
        Instance instance = entity.getInstance();
        if (instance == null) return false;
        // Water navigation tests visibility from the swimmer's middle. The
        // waypoints and full-body collision sweeps use feet coordinates.
        double halfHeight = entity.getBoundingBox().height() * 0.5;
        if (navigationMode() == NavigationMode.WATER) start = start.add(0, halfHeight, 0);
        Point rayEnd = destination.add(0, halfHeight, 0);
        Vec displacement = rayEnd.sub(start).asVec();
        var result = CollisionUtils.handlePhysics(
                instance, entity.getChunk(), RAY_BOX, start.asPos(), displacement, null, false);
        if (result.newPosition().distance(rayEnd) > 1.0e-5) return false;
        if (context.profile().directPathIgnoresFluids()) return true;

        // Flying navigation treats fluids as ray blockers.
        Block.Getter blocks = LoadedBlocks.view(instance);
        int samples = Math.max(1, (int) Math.ceil(displacement.length() * 20));
        for (int i = 0; i <= samples; i++) {
            Point point = start.add(displacement.mul((double) i / samples));
            if (blocks.getBlock(point, Block.Getter.Condition.TYPE).liquid()) {
                return false;
            }
        }
        return true;
    }

    /** Whether the complete box can move directly between two feet positions. */
    public boolean canSweepTo(Point start, Point destination) {
        Entity entity = context.entity();
        Instance instance = entity.getInstance();
        if (instance == null) return false;
        var result = CollisionUtils.handlePhysics(instance, entity.getChunk(), entity.getBoundingBox(),
                start.asPos(), destination.sub(start).asVec(), null, false);
        return result.newPosition().distance(destination) <= 1.0e-5;
    }

    public boolean isSpatialNode(PathNode node) {
        return movesThroughVolume()
                || node.movement() == PathNode.Movement.SWIM
                || node.movement() == PathNode.Movement.BREACH
                || node.movement() == PathNode.Movement.FLY;
    }

    public boolean isEntityInWater() {
        Entity entity = context.entity();
        Instance instance = entity.getInstance();
        return instance != null && volumeTouchesWater(
                LoadedBlocks.view(instance), entity.getPosition(), entity.getBoundingBox());
    }

    public static boolean volumeTouchesWater(Block.Getter blocks, Point position, BoundingBox box) {
        int minX = (int) Math.floor(position.x() + box.relativeStart().x());
        int maxX = (int) Math.floor(position.x() + box.relativeEnd().x() - 1.0e-7);
        int minY = (int) Math.floor(position.y() + box.relativeStart().y());
        int maxY = (int) Math.floor(position.y() + box.relativeEnd().y() - 1.0e-7);
        int minZ = (int) Math.floor(position.z() + box.relativeStart().z());
        int maxZ = (int) Math.floor(position.z() + box.relativeEnd().z() - 1.0e-7);
        for (int x = minX; x <= maxX; x++) {
            for (int y = minY; y <= maxY; y++) {
                for (int z = minZ; z <= maxZ; z++) {
                    Block block = blocks.getBlock(x, y, z, Block.Getter.Condition.TYPE);
                    if (BlockTraversalData.hasWaterFluid(block)) {
                        return true;
                    }
                }
            }
        }
        return false;
    }
}

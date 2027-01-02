package ca.atlasengine.pathfinding.internal.search;

import ca.atlasengine.pathfinding.internal.Footprint;
import ca.atlasengine.pathfinding.internal.terrain.BlockTraversalData;
import ca.atlasengine.pathfinding.internal.terrain.TerrainClassifier;
import ca.atlasengine.pathfinding.profile.NavigationProfile;
import ca.atlasengine.pathfinding.search.SearchControl;
import ca.atlasengine.pathfinding.terrain.TerrainClassification;
import ca.atlasengine.pathfinding.terrain.TerrainType;
import net.minestom.server.collision.BoundingBox;
import net.minestom.server.collision.Shape;
import net.minestom.server.coordinate.Point;
import net.minestom.server.coordinate.Vec;
import net.minestom.server.instance.block.Block;

import java.lang.invoke.MethodHandles;
import java.lang.invoke.VarHandle;
import java.util.Arrays;

/** Classifies a ground footprint, optionally reusing neighboring hazard checks from the same search. */
public final class GroundTerrain {
    private static final int[][] AXIAL_DIRECTIONS = {
            {1, 0, 0}, {-1, 0, 0}, {0, 1, 0},
            {0, -1, 0}, {0, 0, 1}, {0, 0, -1}
    };

    /** The rise a grounded body absorbs without jumping. */
    static final double STEP_HEIGHT = 0.6;

    private GroundTerrain() {}

    /** The slice of a cell's middle a body has to find something solid in to be held up there. */
    private static final BoundingBox MIDDLE = new BoundingBox(0.3, 1.0 / 32, 0.3);
    /** {@link #supportTop} by block state id, NaN where not yet measured. */
    private static final double[] SUPPORT_TOPS = new double[Block.statesCount()];
    private static final VarHandle DOUBLE_ARRAY = MethodHandles.arrayElementVarHandle(double[].class);

    static {
        Arrays.fill(SUPPORT_TOPS, Double.NaN);
    }

    private static double columnFloor(Block.Getter blocks, int x, int y, int z, boolean floats) {
        if (floats && BlockTraversalData.hasWaterFluid(blocks.getBlock(x, y, z, Block.Getter.Condition.TYPE))) {
            return y + 0.5;
        }
        return y - 1 + supportTop(blocks.getBlock(x, y - 1, z, Block.Getter.Condition.TYPE));
    }

    /**
     * How high within its own cell a block holds up a body standing over the
     * middle of it, or zero where it holds nothing up there. The top of the
     * shape is the usual answer and the wrong one for a bamboo stalk in the
     * corner of its cell, a cocoa pod on one wall or a trapdoor left standing
     * open along an edge, which a body centred on the cell drops straight
     * past.
     */
    static double supportTop(Block block) {
        int id = block.stateId();
        boolean cacheable = id >= 0 && id < SUPPORT_TOPS.length;
        if (cacheable) {
            double cached = (double) DOUBLE_ARRAY.getOpaque(SUPPORT_TOPS, id);
            if (!Double.isNaN(cached)) return cached;
        }
        Shape shape = block.collisionShape();
        Point start = shape.relativeStart(), end = shape.relativeEnd();
        double top = 0;
        if (start.x() <= 0 && start.z() <= 0 && end.x() >= 1 && end.z() >= 1) {
            // Spanning its cell, it is climbed by its outline even where the
            // middle is hollow: a body does get onto a cauldron by its rim.
            top = Math.max(0, end.y());
        } else {
            // Block shapes are drawn on a grid of sixteenths.
            for (double level = end.y(); level > 0 && top == 0; level -= 1.0 / 16) {
                if (shape.intersectBox(new Vec(0.5, level - MIDDLE.height(), 0.5), MIDDLE)) top = level;
            }
        }
        // Racing writers measure the same value, so an opaque write is all the coordination needed.
        if (cacheable) DOUBLE_ARRAY.setOpaque(SUPPORT_TOPS, id, top);
        return top;
    }

    /** Classifies one footprint outside any search, with nothing cached. */
    public static TerrainType classify(Block.Getter blocks, int x, int y, int z, BoundingBox box,
                                       NavigationProfile profile, boolean amphibious, SearchControl control) {
        // Nothing here says whether the body climbs, so a ladder is read the lenient way.
        return classify(blocks, x, y, z, box, profile, amphibious, true, control, null, null, null, null);
    }

    /**
     * @param climbs       whether the body climbs ladders and vines rather than walking past them
     * @param hazards      the search's neighbor-hazard cache, or null
     * @param bodyBlock    the block at the anchor cell if the caller already read it, or null
     * @param supportBelow the block under the anchor cell if the caller already read it, or null
     * @param owner        the search node for this anchor, whose floor and openable flag are filled in, or null
     */
    static TerrainType classify(
            Block.Getter blocks, int minX, int minY, int minZ, BoundingBox box, NavigationProfile profile,
            boolean waterBorderAtCellLevel, boolean climbs, SearchControl control, GroundHazards hazards,
            Block bodyBlock, Block supportBelow, SearchNode owner) {
        TerrainClassification classification = profile.classification();
        int typesMask = 0;
        int sizeX = Footprint.width(box);
        int sizeY = Footprint.height(box);
        int sizeZ = Footprint.depth(box);
        // Where the entity stands once it occupies this node, which is what
        // an openable's swung panel has to leave room for. Only a profile
        // that swings one ever needs to know.
        boolean opensDoors = profile.canPassDoors() && profile.blockManipulation().enabled();
        Point rest = null;
        Point stand = null;
        TerrainType current = TerrainType.BLOCKED;
        int scanned = 0;
        for (int x = minX; x < minX + sizeX; x++) {
            for (int z = minZ; z < minZ + sizeZ; z++) {
                Block below = x == minX && z == minZ ? supportBelow : null;
                TerrainType belowRaw = below != null ? TerrainClassifier.raw(below, classification) : null;
                for (int dy = 0; dy < sizeY; dy++) {
                    int y = minY + dy;
                    if (control.interruptible() && (scanned++ & 63) == 0 && control.interrupted()) {
                        return TerrainType.BLOCKED;
                    }
                    boolean anchor = x == minX && dy == 0 && z == minZ;
                    Block block = anchor && bodyBlock != null
                            ? bodyBlock : blocks.getBlock(x, y, z, Block.Getter.Condition.TYPE);
                    if (!block.air() && ClearanceProbe.panel(block, climbs)) {
                        if (owner != null) owner.hasOpenable = true;
                        if (opensDoors && rest == null && BlockTraversalData.openableFamily(block) != null) {
                            rest = new Vec(minX + sizeX * 0.5, minY, minZ + sizeZ * 0.5);
                        }
                    }
                    TerrainType raw = TerrainClassifier.raw(block, classification);
                    TerrainType cell = TerrainClassifier.transform(cellType(blocks, block, raw,
                            below, belowRaw, x, y, z, profile, classification,
                            waterBorderAtCellLevel, rest, box, hazards), profile);
                    below = block;
                    belowRaw = raw;
                    if (anchor) current = cell;
                    if (!block.air() && profile.terrainCost(cell) >= 0) {
                        var shape = block.collisionShape();
                        if (!shape.relativeStart().equals(shape.relativeEnd())) {
                            if (owner != null) {
                                owner.shaped = true;
                                // Anything taller than a step is not stood on from inside its own cell.
                                if (dy == 0 && supportTop(block) <= STEP_HEIGHT) {
                                    owner.rise = Math.max(owner.rise, supportTop(block));
                                }
                            }
                            if (stand == null) {
                                double floor = (owner != null && !Double.isNaN(owner.floor))
                                        ? owner.floor
                                        : floorLevel(blocks, minX, minY, minZ, sizeX, sizeZ,
                                                profile.canFloat() || waterBorderAtCellLevel);
                                if (owner != null) owner.floor = floor;
                                stand = new Vec(minX + sizeX * 0.5, floor, minZ + sizeZ * 0.5);
                            }
                            if (obstructs(blocks, block, x, y, z, minY, stand, box, profile, climbs))
                                cell = TerrainType.BLOCKED;
                        }
                    }
                    typesMask |= 1 << cell.ordinal();
                }
            }
        }
        // A fence, a wall or a closed gate underneath stands the body half a
        // block into the cell above the ones just read. Floating does not:
        // water only lifts as far as there is room.
        double floor = stand != null ? stand.y()
                : owner != null && !Double.isNaN(owner.floor) ? owner.floor
                : floorLevel(blocks, minX, minY, minZ, sizeX, sizeZ, false);
        if (floor > minY
                && !BlockTraversalData.hasWaterFluid(blocks.getBlock(minX, minY, minZ, Block.Getter.Condition.TYPE))
                && collides(blocks, new Vec(minX + sizeX * 0.5, floor, minZ + sizeZ * 0.5), box,
                (int) Math.floor(minY + box.maxY()))) {
            return TerrainType.BLOCKED;
        }
        return TerrainSelection.select(typesMask, current, profile, sizeX > 1 || sizeZ > 1);
    }

    /**
     * The height the entity's box rests at once it occupies this node,
     * matching the ground search's own floor level.
     */
    static double floorLevel(Block.Getter blocks, int x, int y, int z, int width, int depth, boolean floats) {
        if (width == 1 && depth == 1) return columnFloor(blocks, x, y, z, floats);
        double highest = Double.NEGATIVE_INFINITY;
        for (int dx = 0; dx < width; dx++) {
            for (int dz = 0; dz < depth; dz++) {
                highest = Math.max(highest, columnFloor(blocks, x + dx, y, z + dz, floats));
            }
        }
        return highest;
    }

    /**
     * Whether a cell's shape stands inside the entity instead of under it.
     * {@link BlockTraversalData#isLandPathfindable} answers whether feet may
     * occupy a cell. It is evaluated for every cell the box spans, including
     * head room; a shape rising more than one step above the floor the entity
     * stands on is met by shins, chest, or head instead, so it is measured
     * against the box itself.
     *
     * <p>A node type carries no direction, so a shape that walls off one
     * horizontal axis refuses the cell only where the entity could have
     * crossed on that axis at all. A cell walled on both sides of an axis was
     * never crossable that way, which is what keeps an open door's panel out
     * of its own doorway.</p>
     */
    private static boolean obstructs(
            Block.Getter blocks, Block block, int x, int y, int z, int footY,
            Point stand, BoundingBox box, NavigationProfile profile, boolean climbs) {
        // A climbable column is held, not walked past, and the climb waypoint
        // stands the box outside the climb face rather than in the cell. To a
        // body that does not climb, a ladder is a plate on the wall it either
        // fits beside or does not. Scaffolding is tagged climbable and yet
        // fills its cell with a frame nothing passes through, so it is judged
        // by its shape like any block.
        if (climbs && BlockTraversalData.isClimbable(block) && !block.compare(Block.SCAFFOLDING)
                && BlockTraversalData.isClimbableAt(blocks, x, footY, z)) {
            return false;
        }
        // An openable this profile swings is already judged on its panel, by
        // the resting-box test here and the swept one on every edge, so it
        // keeps that answer rather than being judged twice.
        if (profile.canPassDoors() && profile.blockManipulation().manipulates(
                BlockTraversalData.openableFamily(block))) return false;
        var shape = block.collisionShape();
        double top = y + shape.relativeEnd().y();
        if (top <= stand.y() + 1) {
            if (y != footY || top <= stand.y()) return false;
            boolean underfoot = shape.intersectBox(stand.sub(x, y, z), box);
            // Walked onto without a jump, it only has to leave the head room.
            if (top <= stand.y() + STEP_HEIGHT) return underfoot && liftsIntoCeiling(blocks, top, stand, box);
            // Anything taller under the body is not walked into at floor
            // level. Where it holds a body up, a top trapdoor or a cauldron,
            // it is jumped onto, which is the cell above this one and that
            // cell's edges to judge. Where it does not, a pod on the wall or
            // a ladder's plate under a wide body, there is no standing here.
            if (underfoot) return true;
            // Clear of the body and across the way, an upright panel is
            // hopped over, which takes head room above it and on both sides.
            return crossed(blocks, shape, x, y, z, stand, box, 1, 0)
                    && cramped(blocks, top, stand, box, 1, 0)
                    || crossed(blocks, shape, x, y, z, stand, box, 0, 1)
                    && cramped(blocks, top, stand, box, 0, 1);
        }
        return shape.intersectBox(stand.sub(x, y, z), box)
                || crossed(blocks, shape, x, y, z, stand, box, 1, 0)
                || crossed(blocks, shape, x, y, z, stand, box, 0, 1);
    }

    /** Whether a shape stands in the way of the body crossing its cell along an axis open on both sides. */
    private static boolean crossed(Block.Getter blocks, Shape shape, int x, int y, int z,
                                   Point stand, BoundingBox box, int stepX, int stepZ) {
        if (!crossable(blocks, x, y, z, stepX, stepZ)) return false;
        return stepX != 0
                ? shape.intersectBox(new Vec(0.5, stand.y() - y, stand.z() - z),
                        new BoundingBox(1, box.height(), box.depth()))
                : shape.intersectBox(new Vec(stand.x() - x, stand.y() - y, 0.5),
                        new BoundingBox(box.width(), box.height(), 1));
    }

    /**
     * Whether a body raised to {@code top} meets anything on its way from one
     * cell before this one to one cell past it along an axis.
     */
    private static boolean cramped(Block.Getter blocks, double top, Point stand, BoundingBox box,
                                   int stepX, int stepZ) {
        return collides(blocks, stand.withY(top), new BoundingBox(
                box.width() + 2 * stepX, box.height(), box.depth() + 2 * stepZ), (int) Math.floor(top));
    }

    /**
     * Whether stepping onto a low shape in the feet cell raises the body into
     * whatever is overhead. A carpet-thin trapdoor, a repeater or a snow
     * layer is stood on, so the head ends up that much higher than the floor
     * alone puts it, which a passage that only just fits no longer allows.
     */
    private static boolean liftsIntoCeiling(Block.Getter blocks, double top, Point stand, BoundingBox box) {
        // Only the cells the raised head newly reaches can hold what stops it.
        return collides(blocks, stand.withY(top), box, (int) Math.floor(stand.y() + box.maxY()));
    }

    /** Whether a box meets any shape in the cells it spans from {@code fromY} up. */
    private static boolean collides(Block.Getter blocks, Point position, BoundingBox box, int fromY) {
        int lastX = (int) Math.floor(position.x() + box.maxX());
        int lastY = (int) Math.floor(position.y() + box.maxY());
        int lastZ = (int) Math.floor(position.z() + box.maxZ());
        for (int x = (int) Math.floor(position.x() + box.minX()); x <= lastX; x++) {
            for (int y = fromY; y <= lastY; y++) {
                for (int z = (int) Math.floor(position.z() + box.minZ()); z <= lastZ; z++) {
                    Block block = blocks.getBlock(x, y, z, Block.Getter.Condition.TYPE);
                    if (!block.air() && block.collisionShape().intersectBox(position.sub(x, y, z), box)) {
                        return true;
                    }
                }
            }
        }
        return false;
    }

    /** Whether both cells beside this one along an axis are enterable. */
    private static boolean crossable(Block.Getter blocks, int x, int y, int z, int stepX, int stepZ) {
        return BlockTraversalData.isLandPathfindable(
                blocks.getBlock(x + stepX, y, z + stepZ, Block.Getter.Condition.TYPE))
                && BlockTraversalData.isLandPathfindable(
                blocks.getBlock(x - stepX, y, z - stepZ, Block.Getter.Condition.TYPE));
    }

    private static TerrainType cellType(
            Block.Getter blocks, Block block, TerrainType raw, Block below, TerrainType belowRaw,
            int x, int y, int z, NavigationProfile profile, TerrainClassification classification,
            boolean waterBorderAtCellLevel, Point rest, BoundingBox box, GroundHazards hazards) {
        TerrainType type = pathTypeAt(
                blocks, block, raw, below, belowRaw, x, y, z, profile, classification, rest, box, hazards);
        if (!waterBorderAtCellLevel || type != TerrainType.WATER) return type;
        for (int[] direction : AXIAL_DIRECTIONS) {
            if (TerrainClassifier.raw(blocks.getBlock(x + direction[0], y + direction[1], z + direction[2],
                    Block.Getter.Condition.TYPE), classification) == TerrainType.BLOCKED) {
                return TerrainType.WATER_BORDER;
            }
        }
        return type;
    }

    private static TerrainType pathTypeAt(
            Block.Getter blocks, Block block, TerrainType type, Block below, TerrainType belowRaw,
            int x, int y, int z, NavigationProfile profile, TerrainClassification classification,
            Point rest, BoundingBox box, GroundHazards hazards) {
        // An openable this profile toggles is read in the state the follower
        // leaves it in. The swung panel is a shape, not air, so a cell whose
        // panel stands inside the entity box is no cell to route through,
        // whichever path type the closed block carries.
        if (rest != null && BlockTraversalData.obstructsWhenOpen(
                block, profile.blockManipulation(), rest.sub(x, y, z), box)) {
            return TerrainType.BLOCKED;
        }
        // Closed doors reach WALKABLE_DOOR through transform(); the opt-in
        // families have no dedicated terrain type, so they join it
        // here, where the block state is still available. The support block
        // below is deliberately left at its ordinary terrain type.
        if ((type == TerrainType.TRAPDOOR || type == TerrainType.FENCE) && profile.canPassDoors()
                && profile.blockManipulation().manipulates(BlockTraversalData.openableFamily(block))) {
            return TerrainType.WALKABLE_DOOR;
        }
        if (type != TerrainType.OPEN) return type;
        if (below == null) below = blocks.getBlock(x, y - 1, z, Block.Getter.Condition.TYPE);
        TerrainType support = belowRaw != null ? belowRaw : TerrainClassifier.raw(below, classification);
        return switch (support) {
            case OPEN, WATER, LAVA, WALKABLE -> TerrainType.OPEN;
            case FIRE -> TerrainType.FIRE;
            case DAMAGING -> TerrainType.DAMAGING;
            case STICKY_HONEY -> TerrainType.STICKY_HONEY;
            case POWDER_SNOW -> TerrainType.ON_TOP_OF_POWDER_SNOW;
            case DAMAGE_CAUTIOUS -> TerrainType.DAMAGE_CAUTIOUS;
            // A rail, a pressure plate or a trapdoor standing open along one
            // edge has a type of its own and holds nothing up.
            default -> below.air() || supportTop(below) <= 0 ? TerrainType.OPEN
                    : support == TerrainType.TRAPDOOR ? TerrainType.ON_TOP_OF_TRAPDOOR
                    : hazards == null
                    ? TerrainClassifier.neighborType(blocks, x, y, z, TerrainType.WALKABLE, classification)
                    : hazards.at(blocks, x, y, z, TerrainType.WALKABLE, classification);
        };
    }
}

package ca.atlasengine.pathfinding.internal.search;

import ca.atlasengine.pathfinding.internal.Footprint;
import ca.atlasengine.pathfinding.search.SearchControl;
import ca.atlasengine.pathfinding.terrain.BlockTraversalData;
import ca.atlasengine.pathfinding.terrain.MobTraversalProfile;
import ca.atlasengine.pathfinding.terrain.TerrainClassification;
import ca.atlasengine.pathfinding.terrain.TerrainClassifier;
import ca.atlasengine.pathfinding.terrain.TerrainType;
import net.minestom.server.collision.BoundingBox;
import net.minestom.server.coordinate.Point;
import net.minestom.server.coordinate.Vec;
import net.minestom.server.instance.block.Block;

/** Classifies a ground footprint, optionally reusing neighboring hazard checks from the same search. */
public final class GroundTerrain {
    private static final int[][] AXIAL_DIRECTIONS = {
            {1, 0, 0}, {-1, 0, 0}, {0, 1, 0},
            {0, -1, 0}, {0, 0, 1}, {0, 0, -1}
    };

    private GroundTerrain() {}

    private static double columnFloor(Block.Getter blocks, int x, int y, int z, boolean floats) {
        if (floats && BlockTraversalData.hasWaterFluid(blocks.getBlock(x, y, z, Block.Getter.Condition.TYPE))) {
            return y + 0.5;
        }
        Block below = blocks.getBlock(x, y - 1, z, Block.Getter.Condition.TYPE);
        return y - 1 + Math.max(0, below.collisionShape().relativeEnd().y());
    }

    public static TerrainType classify(Block.Getter blocks, int x, int y, int z, BoundingBox box,
                                       MobTraversalProfile profile, boolean amphibious, SearchControl control) {
        return classify(blocks, x, y, z, box, profile, amphibious, control, null);
    }

    static TerrainType classify(
            Block.Getter blocks, int minX, int minY, int minZ,
            BoundingBox box, MobTraversalProfile profile,
            boolean waterBorderAtCellLevel, SearchControl control, GroundHazards hazards) {
        return classify(blocks, minX, minY, minZ, box, profile,
                waterBorderAtCellLevel, control, hazards, null, null, null);
    }

    static TerrainType classifyNode(
            Block.Getter blocks, SearchNode node,
            BoundingBox box, MobTraversalProfile profile,
            boolean waterBorderAtCellLevel, SearchControl control, GroundHazards hazards,
            Block bodyBlock, Block supportBelow) {
        return classify(blocks, node.x, node.y, node.z, box, profile,
                waterBorderAtCellLevel, control, hazards, bodyBlock, supportBelow, node);
    }

    private static TerrainType classify(
            Block.Getter blocks, int minX, int minY, int minZ,
            BoundingBox box, MobTraversalProfile profile,
            boolean waterBorderAtCellLevel, SearchControl control, GroundHazards hazards,
            Block bodyBlock, Block supportBelow, SearchNode owner) {
        TerrainClassification classification = profile.classification();
        int typesMask = 0;
        int sizeX = Footprint.width(box);
        int sizeY = Footprint.height(box);
        int sizeZ = Footprint.depth(box);
        // Where the entity stands once it occupies this node, which is what
        // an openable's swung panel has to leave room for. Only a profile
        // that swings one ever needs to know.
        boolean opensDoors = profile.canPassDoors()
                && profile.blockManipulation().enabled();
        Point rest = null;
        Point stand = null;
        TerrainType current = TerrainType.BLOCKED;
        int scanned = 0;
        for (int x = minX; x < minX + sizeX; x++) {
            for (int z = minZ; z < minZ + sizeZ; z++) {
                TerrainType belowRaw = (supportBelow != null && x == minX && z == minZ)
                        ? TerrainClassifier.raw(supportBelow, classification) : null;
                for (int dy = 0; dy < sizeY; dy++) {
                    int y = minY + dy;
                    if (control.interruptible() && (scanned++ & 63) == 0
                            && control.interrupted()) {
                        return TerrainType.BLOCKED;
                    }
                    Block block = (bodyBlock != null && x == minX && dy == 0 && z == minZ)
                            ? bodyBlock
                            : blocks.getBlock(x, y, z, Block.Getter.Condition.TYPE);
                    if (opensDoors && !block.air()
                            && BlockTraversalData.openableFamily(block) != null) {
                        if (owner != null) owner.hasOpenable = true;
                        if (rest == null) {
                            rest = new Vec(minX + sizeX * 0.5, minY, minZ + sizeZ * 0.5);
                        }
                    }
                    TerrainType raw = TerrainClassifier.raw(block, classification);
                    TerrainType cell = TerrainClassifier.transform(cellType(blocks, block, raw,
                            belowRaw, x, y, z, profile, classification,
                            waterBorderAtCellLevel, rest, box, hazards), profile);
                    belowRaw = raw;
                    if (x == minX && dy == 0 && z == minZ) current = cell;
                    if (!block.air() && profile.malus(cell) >= 0) {
                        var shape = block.collisionShape();
                        if (!shape.relativeStart().equals(shape.relativeEnd())) {
                            if (stand == null) {
                                double floor = (owner != null && !Double.isNaN(owner.floor))
                                        ? owner.floor
                                        : floorLevel(blocks, minX, minY, minZ, sizeX, sizeZ,
                                                profile.canFloat() || waterBorderAtCellLevel);
                                if (owner != null) owner.floor = floor;
                                stand = new Vec(minX + sizeX * 0.5, floor, minZ + sizeZ * 0.5);
                            }
                            if (obstructs(blocks, block, x, y, z, minY, stand, box, profile))
                                cell = TerrainType.BLOCKED;
                        }
                    }
                    typesMask |= 1 << cell.ordinal();
                }
            }
        }
        return TerrainSelection.select(typesMask, current, profile, sizeX > 1 || sizeZ > 1);
    }

    /**
     * The height the entity's box rests at once it occupies this node,
     * matching the ground search's own floor level.
     */
    static double floorLevel(
            Block.Getter blocks, int x, int y, int z,
            int width, int depth, boolean floats) {
        if (width == 1 && depth == 1) {
            return columnFloor(blocks, x, y, z, floats);
        }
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
            Point stand, BoundingBox box, MobTraversalProfile profile) {
        // A climbable column is held, not walked past, and the climb waypoint
        // stands the box outside the climb face rather than in the cell.
        if (BlockTraversalData.isClimbable(block)
                && BlockTraversalData.isClimbableAt(blocks, x, footY, z)) {
            return false;
        }
        // An openable this profile swings is already judged on its panel, by
        // the resting-box test here and the swept one on every edge, so it
        // keeps that answer rather than being judged twice.
        if (profile.canPassDoors() && profile.blockManipulation().manipulates(
                BlockTraversalData.openableFamily(block))) return false;
        var shape = block.collisionShape();
        if (y + shape.relativeEnd().y() <= stand.y() + 1) return false;
        Point relative = stand.sub(x, y, z);
        if (shape.intersectBox(relative, box)) return true;
        if (crossable(blocks, x, y, z, 1, 0) && shape.intersectBox(
                new Vec(0.5, stand.y() - y, stand.z() - z),
                new BoundingBox(1, box.height(), box.depth()))) {
            return true;
        }
        return crossable(blocks, x, y, z, 0, 1) && shape.intersectBox(
                new Vec(stand.x() - x, stand.y() - y, 0.5),
                new BoundingBox(box.width(), box.height(), 1));
    }

    /** Whether both cells beside this one along an axis are enterable. */
    private static boolean crossable(Block.Getter blocks, int x, int y, int z,
                                     int stepX, int stepZ) {
        return BlockTraversalData.isLandPathfindable(blocks.getBlock(
                x + stepX, y, z + stepZ, Block.Getter.Condition.TYPE))
                && BlockTraversalData.isLandPathfindable(blocks.getBlock(
                x - stepX, y, z - stepZ, Block.Getter.Condition.TYPE));
    }

    private static TerrainType cellType(
            Block.Getter blocks, Block block, TerrainType raw, TerrainType belowRaw,
            int x, int y, int z,
            MobTraversalProfile profile, TerrainClassification classification,
            boolean waterBorderAtCellLevel, Point rest, BoundingBox box, GroundHazards hazards) {
        TerrainType type = pathTypeAt(
                blocks, block, raw, belowRaw, x, y, z, profile, classification, rest, box, hazards);
        if (!waterBorderAtCellLevel || type != TerrainType.WATER) return type;
        for (int[] direction : AXIAL_DIRECTIONS) {
            if (TerrainClassifier.raw(blocks.getBlock(
                    x + direction[0], y + direction[1], z + direction[2],
                    Block.Getter.Condition.TYPE),
                    classification) == TerrainType.BLOCKED) {
                return TerrainType.WATER_BORDER;
            }
        }
        return type;
    }

    private static TerrainType pathTypeAt(Block.Getter blocks, Block block,
                                          TerrainType type, TerrainType belowRaw,
                                          int x, int y, int z,
                                          MobTraversalProfile profile,
                                          TerrainClassification classification,
                                          Point rest, BoundingBox box, GroundHazards hazards) {
        // An openable this profile toggles is read in the state the follower
        // leaves it in. The swung panel is a shape, not air, so a cell whose
        // panel stands inside the entity box is no cell to route through,
        // whichever path type the closed block carries.
        if (rest != null && BlockTraversalData.obstructsWhenOpen(
                block, profile.blockManipulation(),
                rest.sub(x, y, z), box)) {
            return TerrainType.BLOCKED;
        }
        // Closed doors reach WALKABLE_DOOR through transform(); the opt-in
        // families have no dedicated terrain type, so they join it
        // here, where the block state is still available. The support block
        // below is deliberately left at its ordinary terrain type.
        if ((type == TerrainType.TRAPDOOR || type == TerrainType.FENCE)
                && profile.canPassDoors()
                && profile.blockManipulation().manipulates(
                        BlockTraversalData.openableFamily(block))) {
            return TerrainType.WALKABLE_DOOR;
        }
        if (type != TerrainType.OPEN) return type;
        TerrainType support = belowRaw != null ? belowRaw
                : TerrainClassifier.raw(blocks.getBlock(
                        x, y - 1, z, Block.Getter.Condition.TYPE), classification);
        return standingOn(support, blocks, x, y, z, classification, hazards);
    }

    private static TerrainType standingOn(TerrainType support,
                                          Block.Getter blocks, int x, int y, int z,
                                          TerrainClassification classification, GroundHazards hazards) {
        return switch (support) {
            case OPEN, WATER, LAVA, WALKABLE -> TerrainType.OPEN;
            case FIRE -> TerrainType.FIRE;
            case DAMAGING -> TerrainType.DAMAGING;
            case STICKY_HONEY -> TerrainType.STICKY_HONEY;
            case POWDER_SNOW -> TerrainType.ON_TOP_OF_POWDER_SNOW;
            case DAMAGE_CAUTIOUS -> TerrainType.DAMAGE_CAUTIOUS;
            case TRAPDOOR -> TerrainType.ON_TOP_OF_TRAPDOOR;
            default -> hazards == null
                    ? TerrainClassifier.neighborType(blocks, x, y, z, TerrainType.WALKABLE, classification)
                    : hazards.at(blocks, x, y, z, TerrainType.WALKABLE, classification);
        };
    }
}

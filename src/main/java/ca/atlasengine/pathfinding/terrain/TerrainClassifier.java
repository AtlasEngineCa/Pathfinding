package ca.atlasengine.pathfinding.terrain;

import ca.atlasengine.pathfinding.internal.Footprint;
import ca.atlasengine.pathfinding.internal.search.GroundTerrain;
import ca.atlasengine.pathfinding.search.SearchControl;
import net.minestom.server.collision.BoundingBox;
import net.minestom.server.coordinate.Point;
import net.minestom.server.instance.block.Block;

import java.util.Set;
import java.util.concurrent.atomic.AtomicReferenceArray;

/**
 * Stateless Minestom block-to-navigation-terrain classifier.
 */
public final class TerrainClassifier {
    // Baseline terrain depends only on registry state. Custom classifiers still run first.
    private static final AtomicReferenceArray<TerrainType> BASELINE =
            new AtomicReferenceArray<>(Block.statesCount());

    private TerrainClassifier() {
    }

    /** Classifies the cell under an entity centred at {@code point}. */
    public static TerrainType classify(Block.Getter blocks, Point point,
                                    BoundingBox box, MobTraversalProfile profile) {
        int minX = (int) Math.floor(point.x() - box.width() / 2);
        int minY = point.blockY();
        int minZ = (int) Math.floor(point.z() - box.depth() / 2);
        return classifyAnchored(blocks, minX, minY, minZ, box, profile);
    }

    /**
     * Classifies an integer minimum-corner graph node. The graph coordinate is
     * not the entity's physical center.
     */
    public static TerrainType classifyAnchored(Block.Getter blocks,
                                               int minX, int minY, int minZ,
                                               BoundingBox box,
                                               MobTraversalProfile profile) {
        return classifyAnchored(blocks, minX, minY, minZ, box, profile, SearchControl.NONE);
    }

    /** As above, abandoning a cell scan the search has been told to stop. */
    public static TerrainType classifyAnchored(
            Block.Getter blocks, int minX, int minY, int minZ,
            BoundingBox box, MobTraversalProfile profile,
            SearchControl control) {
        return GroundTerrain.classify(
                blocks, minX, minY, minZ, box, profile, false, control);
    }

    /**
     * The amphibious variant, which marks water against a barrier as
     * {@link TerrainType#WATER_BORDER} at the cell's own level.
     */
    public static TerrainType classifyAnchoredAmphibious(
            Block.Getter blocks, int minX, int minY, int minZ,
            BoundingBox box, MobTraversalProfile profile,
            SearchControl control) {
        return GroundTerrain.classify(
                blocks, minX, minY, minZ, box, profile, true, control);
    }

    /**
     * The baseline classification of one block without consulting a
     * {@link TerrainClassification}. Search requests use the overload below.
     */
    public static TerrainType raw(Block block) {
        if (block.air()) return TerrainType.OPEN;
        int state = block.stateId();
        TerrainType cached = BASELINE.getOpaque(state);
        if (cached != null) return cached;
        TerrainType type = classifyBlock(block);
        BASELINE.setOpaque(state, type);
        return type;
    }

    private static TerrainType classifyBlock(Block block) {
        if (BlockTraversalData.isTrapdoor(block)
                || block.compare(Block.LILY_PAD)
                || block.compare(Block.BIG_DRIPLEAF)) {
            return TerrainType.TRAPDOOR;
        }
        if (block.compare(Block.POWDER_SNOW)) return TerrainType.POWDER_SNOW;
        if (block.compare(Block.CACTUS)
                || block.compare(Block.SWEET_BERRY_BUSH)) {
            return TerrainType.DAMAGING;
        }
        if (block.compare(Block.HONEY_BLOCK)) return TerrainType.STICKY_HONEY;
        if (block.compare(Block.COCOA)) return TerrainType.COCOA;
        // BlockTags.SPELEOTHEMS in the bundled 26.2 data contains both entries.
        if (block.compare(Block.WITHER_ROSE)
                || BlockTraversalData.isSpeleothem(block)) {
            return TerrainType.DAMAGE_CAUTIOUS;
        }
        if (block.compare(Block.LAVA)) return TerrainType.LAVA;
        if (BlockTraversalData.isBurning(block)) return TerrainType.FIRE;
        if (BlockTraversalData.isDoor(block)) {
            if (BlockTraversalData.isOpen(block)) {
                return TerrainType.DOOR_OPEN;
            }
            return BlockTraversalData.isHandOpenableDoor(block)
                    ? TerrainType.DOOR_WOOD_CLOSED
                    : TerrainType.DOOR_IRON_CLOSED;
        }
        if (BlockTraversalData.isRail(block)) return TerrainType.RAIL;
        if (BlockTraversalData.isLeaves(block)) return TerrainType.LEAVES;
        if (BlockTraversalData.isFence(block)
                || (BlockTraversalData.isFenceGate(block)
                    && !BlockTraversalData.isOpen(block))) {
            return TerrainType.FENCE;
        }
        if (!BlockTraversalData.isLandPathfindable(block)) return TerrainType.BLOCKED;
        return BlockTraversalData.hasWaterFluid(block) ? TerrainType.WATER : TerrainType.OPEN;
    }

    /**
     * The classification a search reads: the hook first, the baseline mapping
     * wherever it declines. A profile without a hook never reaches the call.
     */
    public static TerrainType raw(
            Block block, TerrainClassification classification) {
        if (classification != TerrainClassification.NONE) {
            TerrainType named = classification.classify(block);
            if (named != null) return named;
        }
        return raw(block);
    }

    public static TerrainType transform(TerrainType type, MobTraversalProfile profile) {
        if (type == TerrainType.DOOR_WOOD_CLOSED
                && profile.canOpenDoors() && profile.canPassDoors()) {
            return TerrainType.WALKABLE_DOOR;
        }
        if (type == TerrainType.DOOR_OPEN && !profile.canPassDoors()) {
            return TerrainType.BLOCKED;
        }
        if (type == TerrainType.RAIL && !profile.currentlyOnRail()) {
            return TerrainType.UNPASSABLE_RAIL;
        }
        return type;
    }

    public static TerrainType neighborType(Block.Getter blocks, int x, int y, int z,
                                           TerrainType fallback,
                                           TerrainClassification classification) {
        for (int dx = -1; dx <= 1; dx++) {
            for (int dy = -1; dy <= 1; dy++) {
                for (int dz = -1; dz <= 1; dz++) {
                    if (dx == 0 && dz == 0) continue;
                    TerrainType type = raw(blocks.getBlock(
                            x + dx, y + dy, z + dz,
                            Block.Getter.Condition.TYPE), classification);
                    if (type == TerrainType.DAMAGING) {
                        return TerrainType.DAMAGING_IN_NEIGHBOR;
                    }
                    if (type == TerrainType.FIRE || type == TerrainType.LAVA) {
                        return TerrainType.FIRE_IN_NEIGHBOR;
                    }
                    if (type == TerrainType.WATER) {
                        return TerrainType.WATER_BORDER;
                    }
                    if (type == TerrainType.DAMAGE_CAUTIOUS) {
                        return TerrainType.DAMAGE_CAUTIOUS;
                    }
                }
            }
        }
        return fallback;
    }

    public static TerrainType select(Set<TerrainType> types,
                                          TerrainType current,
                                          MobTraversalProfile profile, BoundingBox box) {
        if (types.contains(TerrainType.FENCE)) return TerrainType.FENCE;
        if (types.contains(TerrainType.UNPASSABLE_RAIL)) {
            return TerrainType.UNPASSABLE_RAIL;
        }
        TerrainType selected = TerrainType.BLOCKED;
        double highest = profile.malus(selected);
        for (TerrainType type : types) {
            double malus = profile.malus(type);
            if (malus < 0) return type;
            if (malus >= highest) {
                selected = type;
                highest = malus;
            }
        }
        if (Footprint.width(box) > 1 || Footprint.depth(box) > 1) {
            boolean currentIsCheaper = profile.malus(current) < highest;
            if (currentIsCheaper
                    && profile.malus(TerrainType.BIG_MOBS_CLOSE_TO_DANGER) < highest) {
                return TerrainType.BIG_MOBS_CLOSE_TO_DANGER;
            }
        } else if (current == TerrainType.OPEN
                && selected != TerrainType.OPEN && highest == 0) {
            return TerrainType.OPEN;
        }
        return selected;
    }
}

package ca.atlasengine.pathfinding.internal.search;

import ca.atlasengine.pathfinding.internal.Footprint;
import ca.atlasengine.pathfinding.search.NavigationRequest;
import ca.atlasengine.pathfinding.search.SearchControl;
import ca.atlasengine.pathfinding.terrain.BlockTagIndex;
import ca.atlasengine.pathfinding.terrain.MobTraversalProfile;
import ca.atlasengine.pathfinding.terrain.TerrainClassification;
import ca.atlasengine.pathfinding.terrain.TerrainClassifier;
import ca.atlasengine.pathfinding.terrain.TerrainType;
import net.minestom.server.instance.block.Block;

import java.util.List;

/**
 * Ground evaluator variant that also opens the vertical water neighbours a
 * swimming land mob needs.
 */
final class AmphibiousNodeEvaluator extends GroundNodeEvaluator {
    private static final Direction ZERO = new Direction(0, 0);
    private final boolean prefersJumpToPreferredBlocks;
    private final boolean prefersShallowWater;
    private final int seaLevel;
    private final int height;

    AmphibiousNodeEvaluator(NavigationRequest request, MobTraversalProfile profile, SearchControl control) {
        super(request, MobTraversalProfile.builder(profile.name() + "_amphibious_search")
                .from(profile)
                .malus(TerrainType.WATER, 0)
                .malus(TerrainType.WALKABLE, 6)
                .malus(TerrainType.WATER_BORDER, 4)
                .build(), control);
        this.prefersJumpToPreferredBlocks = profile.prefersJumpToPreferredBlocks();
        this.prefersShallowWater = request.profile().prefersShallowWater();
        this.seaLevel = request.seaLevel();
        this.height = Footprint.height(box);
    }

    @Override
    boolean isAmphibious() {
        return true;
    }

    @Override
    SearchNode getStart() {
        if (!entityState.inWater()) return super.getStart();
        int x = (int) Math.floor(startPosition.x() + box.minX());
        int y = (int) Math.floor(startPosition.y() + box.minY()
                + (prefersJumpToPreferredBlocks ? 0 : 0.5));
        int z = (int) Math.floor(startPosition.z() + box.minZ());
        return accepted(node(x, y, z));
    }

    @Override
    void addVerticalNeighbors(SearchNode current, List<SearchNode> result,
                              double floor) {
        boolean singleColumn = width == 1 && depth == 1;
        TerrainClassification classification = profile.classification();
        boolean checkUp = true;
        if (singleColumn && current.type != TerrainType.OPEN) {
            Block above = blocks.getBlock(current.x, current.y + 1, current.z, Block.Getter.Condition.TYPE);
            if (classification == TerrainClassification.NONE && above.air()) {
                checkUp = false;
            } else {
                TerrainType rawAbove = TerrainClassifier.raw(above, classification);
                if (height == 1 ? rawAbove != TerrainType.WATER : rawAbove == TerrainType.BLOCKED) {
                    checkUp = false;
                }
            }
        }
        if (checkUp) {
            SearchNode up = findAccepted(current.x, current.y + 1, current.z,
                    0, floor, ZERO, current.type);
            if (validVertical(up, current)) result.add(up);
        }
        if (current.type != TerrainType.TRAPDOOR) {
            boolean checkDown = true;
            if (singleColumn) {
                Block below = blocks.getBlock(current.x, current.y - 1, current.z, Block.Getter.Condition.TYPE);
                if (TerrainClassifier.raw(below, classification) == TerrainType.BLOCKED) {
                    checkDown = false;
                }
            }
            if (checkDown) {
                SearchNode down = findAccepted(current.x, current.y - 1, current.z,
                        0, floor, ZERO, current.type);
                if (validVertical(down, current)) result.add(down);
            }
        }
        if (prefersShallowWater) {
            for (SearchNode neighbor : result) {
                if (neighbor.type == TerrainType.WATER
                        && neighbor.y < (long) seaLevel - 10) {
                    neighbor.malus++;
                }
            }
        }
    }

    private boolean validVertical(SearchNode vertical, SearchNode current) {
        return validCardinal(vertical, current)
                && vertical.type == TerrainType.WATER;
    }

    @Override
    TerrainType classifyAmphibiousNode(SearchNode node, Block bodyBlock, Block supportBelow) {
        if (prefersJumpToPreferredBlocks) {
            Block below = supportBelow != null
                    ? supportBelow
                    : blocks.getBlock(node.x, node.y - 1, node.z, Block.Getter.Condition.TYPE);
            if (!below.air() && BlockTagIndex.contains("frog_prefer_jump_to", below)) {
                return TerrainType.OPEN;
            }
            supportBelow = below;
        }
        return GroundTerrain.classifyNode(
                blocks, node, box, profile, true, control, hazards, bodyBlock, supportBelow);
    }

    @Override
    TerrainType classify(int x, int y, int z) {
        if (prefersJumpToPreferredBlocks) {
            Block below = blocks.getBlock(x, y - 1, z, Block.Getter.Condition.TYPE);
            if (!below.air() && BlockTagIndex.contains("frog_prefer_jump_to", below)) {
                return TerrainType.OPEN;
            }
        }
        return classifyAmphibious(x, y, z);
    }
}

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
    void addVerticalNeighbors(SearchNode current, List<SearchNode> result, double floor) {
        // For a single column the raw block above or below already says when
        // no water edge can exist, which spares resolving the cell at all.
        boolean singleColumn = width == 1 && depth == 1;
        if (!singleColumn || current.type == TerrainType.OPEN || canRiseFrom(current)) {
            addVertical(current, 1, floor, result);
        }
        if (current.type != TerrainType.TRAPDOOR
                && (!singleColumn || rawBelow(current) != TerrainType.BLOCKED)) {
            addVertical(current, -1, floor, result);
        }
        if (prefersShallowWater) {
            for (SearchNode neighbor : result) {
                if (neighbor.type == TerrainType.WATER && neighbor.y < (long) seaLevel - 10) neighbor.malus++;
            }
        }
    }

    private boolean canRiseFrom(SearchNode current) {
        TerrainClassification classification = profile.classification();
        Block above = blocks.getBlock(current.x, current.y + 1, current.z, Block.Getter.Condition.TYPE);
        if (classification == TerrainClassification.NONE && above.air()) return false;
        TerrainType raw = TerrainClassifier.raw(above, classification);
        return height == 1 ? raw == TerrainType.WATER : raw != TerrainType.BLOCKED;
    }

    private TerrainType rawBelow(SearchNode current) {
        return TerrainClassifier.raw(blocks.getBlock(
                current.x, current.y - 1, current.z, Block.Getter.Condition.TYPE), profile.classification());
    }

    private void addVertical(SearchNode current, int dy, double floor, List<SearchNode> result) {
        SearchNode vertical = edges.resolve(current.x, current.y + dy, current.z, 0, floor, ZERO, current.type);
        if (validCardinal(vertical, current) && vertical.type == TerrainType.WATER) result.add(vertical);
    }

    @Override
    TerrainType classify(SearchNode node, Block bodyBlock, Block supportBelow) {
        if (prefersJumpToPreferredBlocks) {
            if (supportBelow == null) {
                supportBelow = blocks.getBlock(node.x, node.y - 1, node.z, Block.Getter.Condition.TYPE);
            }
            if (!supportBelow.air() && BlockTagIndex.contains("frog_prefer_jump_to", supportBelow)) {
                return TerrainType.OPEN;
            }
        }
        return GroundTerrain.classify(blocks, node.x, node.y, node.z, box, profile, true,
                capabilities.climbables().enabled(), control, hazards, bodyBlock, supportBelow, node);
    }
}

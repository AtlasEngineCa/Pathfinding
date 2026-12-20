package ca.atlasengine.pathfinding;

import ca.atlasengine.pathfinding.profile.GroundCapabilities;
import ca.atlasengine.pathfinding.result.PathNodeCost;
import ca.atlasengine.pathfinding.result.PathResult;
import ca.atlasengine.pathfinding.result.PathStatus;
import ca.atlasengine.pathfinding.search.SearchControl;
import ca.atlasengine.pathfinding.terrain.MobTraversalProfile;
import ca.atlasengine.pathfinding.terrain.TerrainType;
import net.minestom.server.collision.BoundingBox;
import net.minestom.server.coordinate.Pos;
import net.minestom.server.instance.block.Block;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * A drop past the fall limit is refused as an edge. Refusing it must not turn
 * the cell at the bottom into blocked terrain for the rest of the search.
 */
class RefusedFallTest {
    private static final BoundingBox BOX = new BoundingBox(0.6, 1.8, 0.6);

    /**
     * A corridor along z = 0 ends at a lava cell, with the target up a
     * staircase beyond it. A second route climbs to a walkway four blocks
     * above the corridor, whose edge looks straight down on the last dry
     * corridor cell. That cell is queued early and, costing what a cell beside
     * lava costs, is still queued when the walkway above it is expanded and
     * the drop onto it refused.
     */
    @Test
    void cellBelowARefusedFallIsStillOrdinaryGroundWhenItIsExpanded() {
        TestWorld world = new TestWorld();
        for (int x = -3; x <= 12; x++) {
            world.column(x, -1, 0, 9, Block.STONE);
            world.column(x, 2, 0, 9, Block.STONE);
            world.set(x, 0, 0, Block.STONE);
            // Beside the corridor: a wall, then a walkway at y = 5, then stairs down to the east.
            int top = x <= 3 ? 9 : x <= 7 ? 4 : Math.max(0, 11 - x);
            world.column(x, 1, 0, top, Block.STONE);
        }
        for (int z = 0; z <= 1; z++) {
            world.column(-3, z, 0, 9, Block.STONE);
            world.column(12, z, 0, 9, Block.STONE);
        }
        world.set(3, 1, 0, Block.LAVA);
        for (int x = 1; x >= -2; x--) world.column(x, 0, 0, 2 - x, Block.STONE);

        // The walkway is four above the corridor: one more than this mob may drop.
        GroundCapabilities capabilities = GroundCapabilities.builder().maxFallDistance(3).build();

        PathResult result = GroundSearches.find(world, new Pos(10.5, 1, 0.5), new Pos(-1.5, 5, 0.5), BOX,
                MobTraversalProfile.DEFAULT, 64, 8, capabilities, SearchControl.NONE);

        assertEquals(PathStatus.PARTIAL, result.status(), result::toString);
        assertTrue(result.nodeCosts().stream().map(PathNodeCost::terrain)
                        .noneMatch(type -> type == TerrainType.LAVA || type == TerrainType.BLOCKED),
                result::toString);
    }
}

package ca.atlasengine.pathfinding.internal.search;

import net.minestom.server.instance.block.Block;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class GroundTerrainSupportTopTest {
    @Test
    void concurrentSupportTopReadsAgreeAcrossAllBlockStates() throws Exception {
        List<Block> blocks = List.of(
                Block.AIR,
                Block.STONE,
                Block.OAK_SLAB,
                Block.OAK_SLAB.withProperty("type", "top"),
                Block.WHITE_CARPET,
                Block.CAULDRON,
                Block.OAK_FENCE,
                Block.OAK_TRAPDOOR.withProperty("open", "false"),
                Block.OAK_TRAPDOOR.withProperty("open", "true"),
                Block.LADDER,
                Block.BAMBOO,
                Block.SNOW.withProperty("layers", "3"),
                Block.SNOW.withProperty("layers", "8"),
                Block.STONE_STAIRS,
                Block.ENCHANTING_TABLE,
                Block.CHEST,
                Block.CAMPFIRE,
                Block.DIRT_PATH
        );

        int threads = 8;
        int rounds = 200;
        CyclicBarrier barrier = new CyclicBarrier(threads);
        List<double[]> results = new ArrayList<>(threads);
        try (var pool = Executors.newFixedThreadPool(threads)) {
            List<Future<double[]>> futures = new ArrayList<>(threads);
            for (int t = 0; t < threads; t++) {
                int offset = t;
                futures.add(pool.submit((Callable<double[]>) () -> {
                    double[] seen = new double[blocks.size()];
                    barrier.await();
                    for (int round = 0; round < rounds; round++) {
                        for (int i = 0; i < blocks.size(); i++) {
                            int idx = (i + offset) % blocks.size();
                            double value = GroundTerrain.supportTop(blocks.get(idx));
                            assertFalse(Double.isNaN(value));
                            if (round == 0) {
                                seen[idx] = value;
                            } else {
                                assertEquals(seen[idx], value,
                                        () -> "inconsistent supportTop for " + blocks.get(idx));
                            }
                        }
                    }
                    return seen;
                }));
            }
            for (Future<double[]> future : futures) {
                results.add(future.get());
            }
        }

        double[] baseline = results.getFirst();
        for (int t = 1; t < results.size(); t++) {
            for (int i = 0; i < blocks.size(); i++) {
                assertEquals(Double.doubleToRawLongBits(baseline[i]),
                        Double.doubleToRawLongBits(results.get(t)[i]),
                        "thread " + t + " disagreed on " + blocks.get(i));
            }
        }
        assertEquals(0.0, GroundTerrain.supportTop(Block.AIR));
        assertEquals(1.0, GroundTerrain.supportTop(Block.STONE));
        assertEquals(0.5, GroundTerrain.supportTop(Block.OAK_SLAB));
        assertEquals(1.5, GroundTerrain.supportTop(Block.OAK_FENCE));
        assertEquals(0.0, GroundTerrain.supportTop(Block.OAK_TRAPDOOR.withProperty("open", "true")));
        assertTrue(GroundTerrain.supportTop(Block.CAULDRON) > 0.5);
    }
}

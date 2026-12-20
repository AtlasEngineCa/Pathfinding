package ca.atlasengine.pathfinding.internal;

import ca.atlasengine.pathfinding.result.PathResult;
import ca.atlasengine.pathfinding.result.PathStatus;
import ca.atlasengine.pathfinding.result.PathStop;
import net.minestom.server.instance.DynamicChunk;
import net.minestom.server.instance.Instance;
import net.minestom.server.instance.InstanceContainer;
import net.minestom.server.instance.block.Block;
import net.minestom.server.world.DimensionType;
import net.minestom.testing.Env;
import net.minestom.testing.EnvTest;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Random;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** A search's view of an instance must read exactly what the instance itself would. */
@EnvTest
class LoadedBlocksTest {
    private static final Block[] PALETTE = {
            Block.AIR, Block.STONE, Block.WATER, Block.OAK_FENCE, Block.LADDER.withProperty("facing", "east"),
            Block.OAK_DOOR.withProperty("open", "true"), Block.STONE_SLAB.withProperty("type", "top")
    };

    @Test
    void searchViewReadsWhatTheInstanceReads(Env env) {
        Instance instance = env.createFlatInstance();
        loadSquare(instance, 1);
        Random random = new Random(26_4);
        for (int i = 0; i < 4000; i++) {
            instance.setBlock(random.nextInt(-16, 32), random.nextInt(-64, 320), random.nextInt(-16, 32),
                    PALETTE[random.nextInt(PALETTE.length)]);
        }
        Block.Getter view = LoadedBlocks.searchView(instance);
        // Heights span the dimension and both sides of it, and the columns
        // wander over more sections than the view keeps copies of.
        for (int i = 0; i < 200_000; i++) {
            int x = random.nextInt(-16, 32), y = random.nextInt(-80, 340), z = random.nextInt(-16, 32);
            assertSame(instance.getBlock(x, y, z, Block.Getter.Condition.TYPE),
                    view.getBlock(x, y, z, Block.Getter.Condition.TYPE), () -> x + "," + y + "," + z);
        }
    }

    @Test
    void searchViewKeepsTheSectionItFirstReadWhileOtherReadsStayLive(Env env) {
        Instance instance = env.createFlatInstance();
        loadSquare(instance, 0);
        Block.Getter search = LoadedBlocks.searchView(instance);
        Block.Getter live = LoadedBlocks.view(instance);
        assertTrue(search.getBlock(1, 100, 1, Block.Getter.Condition.TYPE).air());

        instance.setBlock(1, 100, 1, Block.STONE);

        assertTrue(search.getBlock(1, 100, 1, Block.Getter.Condition.TYPE).air(),
                "one search must not see half of an edit made while it runs");
        assertSame(Block.STONE, live.getBlock(1, 100, 1, Block.Getter.Condition.TYPE));
        assertSame(Block.STONE, LoadedBlocks.searchView(instance).getBlock(1, 100, 1, Block.Getter.Condition.TYPE),
                "the next search reads the edit");
        // Only type reads are answered from the copy.
        assertSame(Block.STONE, search.getBlock(1, 100, 1, Block.Getter.Condition.NONE));
    }

    @Test
    void unloadedChunksReadAsSolidAndQualifyAnExhaustedSearch(Env env) {
        Instance instance = env.createFlatInstance();
        loadSquare(instance, 0);
        PathResult exhausted = new PathResult(
                PathStatus.PARTIAL, List.of(), 1, 0, List.of(), PathStop.FRONTIER_EXHAUSTED);
        for (Block.Getter view : List.of(LoadedBlocks.searchView(instance), LoadedBlocks.view(instance))) {
            assertTrue(view.getBlock(0, 100, 0, Block.Getter.Condition.TYPE).air());
            assertEquals(PathStop.FRONTIER_EXHAUSTED, LoadedBlocks.qualify(view, exhausted).stop());
            assertTrue(view.getBlock(1000, 100, 1000, Block.Getter.Condition.TYPE).solid());
            assertEquals(PathStop.TERRAIN_UNLOADED, LoadedBlocks.qualify(view, exhausted).stop());
        }

        Block.Getter search = LoadedBlocks.searchView(instance);
        assertTrue(search.getBlock(40, 100, 0, Block.Getter.Condition.TYPE).solid());
        instance.loadChunk(2, 0).join();
        assertTrue(search.getBlock(40, 100, 0, Block.Getter.Condition.TYPE).air(),
                "a chunk that loads while a search runs is read once it is there");
    }

    @Test
    void instancesAndChunksWithTheirOwnReadsAreAskedForEveryBlock(Env env) {
        AtomicInteger asked = new AtomicInteger();
        Instance overriding = new InstanceContainer(UUID.randomUUID(), DimensionType.OVERWORLD) {
            @Override
            public Block getBlock(int x, int y, int z, Condition condition) {
                asked.incrementAndGet();
                return y == 70 ? Block.GOLD_BLOCK : super.getBlock(x, y, z, condition);
            }
        };
        env.process().instance().registerInstance(overriding);
        loadSquare(overriding, 0);
        assertSame(Block.GOLD_BLOCK,
                LoadedBlocks.searchView(overriding).getBlock(3, 70, 3, Block.Getter.Condition.TYPE));
        assertNotEquals(0, asked.get());

        InstanceContainer custom = new InstanceContainer(UUID.randomUUID(), DimensionType.OVERWORLD);
        custom.setChunkSupplier((instance, chunkX, chunkZ) -> new DynamicChunk(instance, chunkX, chunkZ) {
            @Override
            public Block getBlock(int x, int y, int z, Condition condition) {
                return y == 70 ? Block.DIAMOND_BLOCK : super.getBlock(x, y, z, condition);
            }
        });
        env.process().instance().registerInstance(custom);
        loadSquare(custom, 0);
        Block.Getter view = LoadedBlocks.searchView(custom);
        assertSame(Block.DIAMOND_BLOCK, view.getBlock(3, 70, 3, Block.Getter.Condition.TYPE));
        assertTrue(view.getBlock(3, 71, 3, Block.Getter.Condition.TYPE).air());
    }

    private static void loadSquare(Instance instance, int radius) {
        for (int chunkX = -radius; chunkX <= radius; chunkX++) {
            for (int chunkZ = -radius; chunkZ <= radius; chunkZ++) {
                instance.loadChunk(chunkX, chunkZ).join();
            }
        }
    }
}

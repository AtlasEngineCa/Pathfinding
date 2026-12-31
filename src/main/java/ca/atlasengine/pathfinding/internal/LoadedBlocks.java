package ca.atlasengine.pathfinding.internal;

import ca.atlasengine.pathfinding.result.PathResult;
import ca.atlasengine.pathfinding.result.PathStop;
import ca.atlasengine.pathfinding.search.EntityTraversalState;
import net.minestom.server.coordinate.CoordConversion;
import net.minestom.server.instance.Chunk;
import net.minestom.server.instance.DynamicChunk;
import net.minestom.server.instance.Instance;
import net.minestom.server.instance.block.Block;
import net.minestom.server.instance.palette.Palette;

/**
 * Block reads that treat unloaded terrain as solid.
 *
 * <p>{@link Instance#getBlock} throws for a chunk that is not loaded, and a
 * search near the edge of the loaded area reaches such chunks routinely. Read
 * through this view instead, unloaded terrain is a wall: no route enters it,
 * and a search that would have thrown ends as an ordinary partial route.</p>
 *
 * <p>A view remembers what it last read, so it belongs to one thread: create
 * one per search or per tick-thread probe.</p>
 */
public final class LoadedBlocks implements Block.Getter {
    /** What every cell of an unloaded chunk reads as. */
    private static final Block UNLOADED = Block.STONE;
    /** Stands in for the sections above and below a chunk, which read as air. */
    private static final Palette OUTSIDE = Palette.blocks();
    /** Sections a search keeps copies of: a 4x4x4 window that wraps around. */
    private static final int SECTION_SLOTS = 64;

    /** Whether a class reads blocks the stock way, so its sections can be read in its place. */
    private static final ClassValue<Boolean> STOCK_READS = new ClassValue<>() {
        @Override
        protected Boolean computeValue(Class<?> type) {
            try {
                Class<?> stock = Instance.class.isAssignableFrom(type) ? Instance.class : DynamicChunk.class;
                return type.getMethod("getBlock", int.class, int.class, int.class, Condition.class)
                        .getDeclaringClass() == stock;
            } catch (NoSuchMethodException | SecurityException unknown) {
                return false;
            }
        }
    };

    private final Instance instance;
    /** The chunk last seen loaded, so a run of reads in it checks once. */
    private int loadedChunkX = Integer.MIN_VALUE;
    private int loadedChunkZ = Integer.MIN_VALUE;
    private boolean readUnloaded;

    /** Section copies by slot, or null when every read goes to the instance. */
    private Palette[] sections;
    private int[] sectionKeys;

    private LoadedBlocks(Instance instance, boolean copySections) {
        this.instance = instance;
        if (copySections && STOCK_READS.get(instance.getClass())) {
            sections = new Palette[SECTION_SLOTS];
            sectionKeys = new int[SECTION_SLOTS * 3];
        }
    }

    /**
     * A view of {@code blocks} that never throws for unloaded terrain. Reads
     * still go through {@link Instance#getBlock}, so an instance overriding it
     * is honoured. Any other getter is returned unchanged.
     */
    public static Block.Getter view(Block.Getter blocks) {
        return blocks instanceof Instance instance ? new LoadedBlocks(instance, false) : blocks;
    }

    /**
     * {@link #view} for a search, which reads thousands of blocks from a few
     * chunk sections, usually while other workers and the tick thread read
     * the same chunks. Every {@link Instance#getBlock} takes its chunk's lock,
     * so the view instead copies each section it touches once, under that
     * lock, and answers from the copy. A search therefore sees each section
     * as it was when first read. Instances and chunks with their own block
     * reads keep being asked for every block.
     */
    public static Block.Getter searchView(Block.Getter blocks) {
        return blocks instanceof Instance instance ? new LoadedBlocks(instance, true) : blocks;
    }

    /** Terrain outside the dimension is empty, including for clearance and hazard probes. */
    public static Block.Getter withinBuildHeight(Block.Getter blocks, EntityTraversalState state) {
        int minY = state.minBuildHeight(), maxY = state.maxBuildHeight();
        return (x, y, z, condition) -> y < minY || y > maxY
                ? Block.AIR : blocks.getBlock(x, y, z, condition);
    }

    /**
     * {@code result} as seen through {@code view}: an exhausted frontier only
     * proves the target unreachable when no unloaded terrain walled it in.
     */
    public static PathResult qualify(Block.Getter view, PathResult result) {
        return view instanceof LoadedBlocks loaded && loaded.readUnloaded
                && result.stop() == PathStop.FRONTIER_EXHAUSTED
                ? new PathResult(result.status(), result.nodes(), result.visitedNodes(),
                        result.examinedNeighbors(), result.nodeCosts(), PathStop.TERRAIN_UNLOADED)
                : result;
    }

    @Override
    public Block getBlock(int x, int y, int z, Condition condition) {
        if (sections != null && condition == Condition.TYPE) return copiedBlock(x, y, z);
        int chunkX = CoordConversion.globalToChunk(x);
        int chunkZ = CoordConversion.globalToChunk(z);
        if (chunkX != loadedChunkX || chunkZ != loadedChunkZ) {
            if (instance.getChunk(chunkX, chunkZ) == null) return unloaded();
            loadedChunkX = chunkX;
            loadedChunkZ = chunkZ;
        }
        try {
            return instance.getBlock(x, y, z, condition);
        } catch (NullPointerException unloadedSinceChecked) {
            // The chunk unloaded between the check and the read.
            loadedChunkX = Integer.MIN_VALUE;
            return unloaded();
        }
    }

    private Block copiedBlock(int x, int y, int z) {
        int sectionX = x >> 4, sectionY = y >> 4, sectionZ = z >> 4;
        int slot = (sectionX & 3) << 4 | (sectionY & 3) << 2 | (sectionZ & 3);
        int key = slot * 3;
        Palette palette = sections[slot];
        if (palette == null || sectionKeys[key] != sectionX || sectionKeys[key + 1] != sectionY
                || sectionKeys[key + 2] != sectionZ) {
            palette = copySection(sectionX, sectionY, sectionZ);
            if (palette == null) return sections == null ? getBlock(x, y, z, Condition.TYPE) : unloaded();
            sections[slot] = palette;
            sectionKeys[key] = sectionX;
            sectionKeys[key + 1] = sectionY;
            sectionKeys[key + 2] = sectionZ;
        }
        Block block = Block.fromStateId(palette.get(x & 15, y & 15, z & 15));
        return block != null ? block : Block.AIR;
    }

    /** A private copy of one section's blocks, or null if its chunk cannot be read this way. */
    private Palette copySection(int sectionX, int sectionY, int sectionZ) {
        Chunk chunk = instance.getChunk(sectionX, sectionZ);
        if (chunk == null || !chunk.isLoaded()) return null;
        if (!STOCK_READS.get(chunk.getClass())) {
            // A chunk with its own block reads: ask the instance for everything from here on.
            sections = null;
            return null;
        }
        if (sectionY < chunk.getMinSection() || sectionY >= chunk.getMaxSection()) return OUTSIDE;
        chunk.lockReadLock();
        try {
            return chunk.getSection(sectionY).blockPalette().clone();
        } finally {
            chunk.unlockReadLock();
        }
    }

    private Block unloaded() {
        readUnloaded = true;
        return UNLOADED;
    }
}

package ca.atlasengine.pathfinding.internal.search;

/**
 * Search-local 4x4x4 chunklet cache storing one packed byte per voxel.
 *
 * <p>Uses a compact 64-slot (16x16x16 blocks) toroidal window that fits in L1
 * cache so overlapping volume scans avoid allocating a full {@link SearchNode}
 * per scanned voxel.</p>
 */
final class SpatialCellCache {
    static final int MISS = -1;
    private static final int SLOTS = 64;

    private final int[] cxs = new int[SLOTS];
    private final int[] cys = new int[SLOTS];
    private final int[] czs = new int[SLOTS];
    private final long[] valid = new long[SLOTS];
    private final byte[][] data = new byte[SLOTS][];

    int get(int x, int y, int z) {
        int cx = x >> 2;
        int cy = y >> 2;
        int cz = z >> 2;
        int slot = ((cx & 3) << 4) | ((cy & 3) << 2) | (cz & 3);
        int idx = ((x & 3) << 4) | ((y & 3) << 2) | (z & 3);
        long bit = 1L << idx;
        if ((valid[slot] & bit) != 0L && cxs[slot] == cx && cys[slot] == cy && czs[slot] == cz) {
            return data[slot][idx] & 0xFF;
        }
        return MISS;
    }

    void put(int x, int y, int z, int value) {
        int cx = x >> 2;
        int cy = y >> 2;
        int cz = z >> 2;
        int slot = ((cx & 3) << 4) | ((cy & 3) << 2) | (cz & 3);
        int idx = ((x & 3) << 4) | ((y & 3) << 2) | (z & 3);
        long bit = 1L << idx;
        long v = valid[slot];
        if (v == 0L || cxs[slot] != cx || cys[slot] != cy || czs[slot] != cz) {
            cxs[slot] = cx;
            cys[slot] = cy;
            czs[slot] = cz;
            valid[slot] = bit;
        } else {
            valid[slot] = v | bit;
        }
        byte[] table = data[slot];
        if (table == null) {
            table = new byte[64];
            data[slot] = table;
        }
        table[idx] = (byte) value;
    }
}

package ca.atlasengine.pathfinding.internal.search;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

class SpatialCellCacheTest {
    @Test
    void storesAndRetrievesPackedBytesAcrossNegativeAndExtremeCoordinates() {
        var cache = new SpatialCellCache();
        int[][] coords = {
                {0, 0, 0, 1},
                {-1, -1, -1, 0x85},
                {3, 2, 1, 26},
                {-15, 7, 14, 0xFF},
                {Integer.MIN_VALUE, 0, Integer.MAX_VALUE, 0x80}
        };
        for (int[] c : coords) {
            assertEquals(SpatialCellCache.MISS, cache.get(c[0], c[1], c[2]));
            cache.put(c[0], c[1], c[2], c[3]);
            assertEquals(c[3], cache.get(c[0], c[1], c[2]));
        }
        // Eviction in the same toroidal slot resets stale bits.
        cache.put(0, 0, 0, 12);
        cache.put(16, 0, 0, 99);
        assertEquals(99, cache.get(16, 0, 0));
        assertEquals(SpatialCellCache.MISS, cache.get(0, 0, 0));
        assertEquals(SpatialCellCache.MISS, cache.get(16, 1, 0));
    }
}

package ca.atlasengine.pathfinding.internal.search;

/** Search-local, allocation-free coordinate table with full integer keys. */
final class CoordinateNodeMap {
    private static final float LOAD = 0.65F;
    private SearchNode[] values;
    private int mask;
    private int resizeAt;
    private int size;

    CoordinateNodeMap() {
        this(256);
    }

    CoordinateNodeMap(int initialCapacity) {
        int capacity = Math.max(64, Integer.highestOneBit(initialCapacity - 1) << 1);
        this.values = new SearchNode[capacity];
        this.mask = capacity - 1;
        this.resizeAt = (int) (capacity * LOAD);
    }

    SearchNode get(int x, int y, int z) {
        return values[locate(x, y, z)];
    }

    SearchNode getOrCreate(int x, int y, int z) {
        int slot = locate(x, y, z);
        SearchNode existing = values[slot];
        if (existing != null) return existing;
        SearchNode created = new SearchNode(x, y, z);
        values[slot] = created;
        if (++size >= resizeAt) grow();
        return created;
    }

    private int locate(int x, int y, int z) {
        int slot = mix(x, y, z) & mask;
        while (true) {
            SearchNode value = values[slot];
            if (value == null || value.x == x && value.y == y
                    && value.z == z) return slot;
            slot = slot + 1 & mask;
        }
    }

    private void grow() {
        SearchNode[] oldValues = values;
        int capacity = oldValues.length << 1;
        values = new SearchNode[capacity];
        mask = capacity - 1;
        resizeAt = (int) (capacity * LOAD);
        for (SearchNode value : oldValues) {
            if (value == null) continue;
            values[locate(value.x, value.y, value.z)] = value;
        }
    }

    private static int mix(int x, int y, int z) {
        int hash = x * 0x8da6b343 ^ y * 0xd8163841 ^ z * 0xcb1ab31f;
        hash ^= hash >>> 16;
        hash *= 0x7feb352d;
        hash ^= hash >>> 15;
        return hash;
    }
}

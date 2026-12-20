package ca.atlasengine.pathfinding.influence;

import ca.atlasengine.pathfinding.search.SearchControl;
import net.minestom.server.collision.BoundingBox;
import net.minestom.server.coordinate.Point;
import net.minestom.server.instance.block.Block;

import java.util.Arrays;
import java.util.BitSet;
import java.util.Objects;
import java.util.Set;

/**
 * Avoids the given block types within a configurable block radius.
 *
 * <p>Blocks are compared by identity rather than by name, so block state is
 * ignored and a modded block never collides with the baseline block of the
 * same short name.</p>
 */
public final class BlockAvoidanceInfluence implements NavigationInfluence {
    public static final int MAX_RADIUS = 8;
    private static final int CANCELLATION_CHECK_INTERVAL = 64;
    private static final InfluenceResult INTERRUPTED =
            InfluenceResult.forbidden("avoidance_scan_interrupted");

    private final BitSet avoided = new BitSet();
    private final boolean avoidsAir;
    /** Indexed by block id; null wherever the block is not avoided. */
    private final InfluenceResult[] hitResults;
    /** The only result a hit can have, or null when several blocks are avoided. */
    private final InfluenceResult singleHitResult;
    private final int radius;
    private final boolean forbidden;
    private final double penalty;

    public BlockAvoidanceInfluence(Set<Block> avoided, int radius, boolean forbidden, double penalty) {
        if (avoided == null || avoided.isEmpty()
                || avoided.stream().anyMatch(Objects::isNull)
                || radius < 0 || radius > MAX_RADIUS
                || !Double.isFinite(penalty) || penalty < 0) {
            throw new IllegalArgumentException("invalid block avoidance");
        }
        for (Block block : avoided) {
            this.avoided.set(block.id());
        }
        this.avoidsAir = this.avoided.get(Block.AIR.id());
        this.hitResults = new InfluenceResult[this.avoided.length()];
        for (Block block : avoided) {
            String reason = "avoided_block:" + block.key().asString();
            hitResults[block.id()] = forbidden
                    ? InfluenceResult.forbidden(reason)
                    : InfluenceResult.penalty(penalty, reason);
        }
        this.singleHitResult = this.avoided.cardinality() == 1 ? hitResults[hitResults.length - 1] : null;
        this.radius = radius;
        this.forbidden = forbidden;
        this.penalty = penalty;
    }

    @Override
    public InfluenceResult evaluate(Block.Getter blocks, Point point, BoundingBox boundingBox) {
        return evaluate(blocks, point, boundingBox, SearchControl.NONE);
    }

    @Override
    public InfluenceResult evaluate(
            Block.Getter blocks, Point point, BoundingBox boundingBox, SearchControl control) {
        int cx = point.blockX();
        int cy = point.blockY();
        int cz = point.blockZ();
        boolean interruptible = control.interruptible();
        if (radius == 0) {
            // forSearch() adds no cache at radius zero, so a search evaluates this single read directly.
            if (interruptible && control.interrupted()) return INTERRUPTED;
            InfluenceResult hit = match(blocks.getBlock(cx, cy, cz, Block.Getter.Condition.TYPE));
            return hit != null ? hit : InfluenceResult.NONE;
        }
        int r = radius;
        int reads = 0;
        if (cubeFits(cx) && cubeFits(cy) && cubeFits(cz)) {
            int maxX = cx + r, maxY = cy + r, maxZ = cz + r;
            for (int x = cx - r; x <= maxX; x++) {
                for (int y = cy - r; y <= maxY; y++) {
                    for (int z = cz - r; z <= maxZ; z++) {
                        if (interruptible && (reads++ & (CANCELLATION_CHECK_INTERVAL - 1)) == 0
                                && control.interrupted()) {
                            return INTERRUPTED;
                        }
                        Block found = blocks.getBlock(x, y, z, Block.Getter.Condition.TYPE);
                        if (!avoidsAir && found.air()) continue;
                        InfluenceResult hit = match(found);
                        if (hit != null) return hit;
                    }
                }
            }
            return InfluenceResult.NONE;
        }
        // At the edge of the int range the cube is cut short, and long counters cannot overflow.
        long maxX = Math.min(Integer.MAX_VALUE, (long) cx + r);
        long maxY = Math.min(Integer.MAX_VALUE, (long) cy + r);
        long maxZ = Math.min(Integer.MAX_VALUE, (long) cz + r);
        for (long x = Math.max(Integer.MIN_VALUE, (long) cx - r); x <= maxX; x++) {
            for (long y = Math.max(Integer.MIN_VALUE, (long) cy - r); y <= maxY; y++) {
                for (long z = Math.max(Integer.MIN_VALUE, (long) cz - r); z <= maxZ; z++) {
                    if (interruptible && (reads++ & (CANCELLATION_CHECK_INTERVAL - 1)) == 0
                            && control.interrupted()) {
                        return INTERRUPTED;
                    }
                    InfluenceResult hit =
                            match(blocks.getBlock((int) x, (int) y, (int) z, Block.Getter.Condition.TYPE));
                    if (hit != null) return hit;
                }
            }
        }
        return InfluenceResult.NONE;
    }

    /** Whether the whole scanned cube around {@code center} has int coordinates on this axis. */
    private boolean cubeFits(int center) {
        return center >= Integer.MIN_VALUE + radius && center <= Integer.MAX_VALUE - radius;
    }

    private InfluenceResult match(Block found) {
        int id = found.id();
        return id < hitResults.length ? hitResults[id] : null;
    }

    @Override
    public NavigationInfluence forSearch() {
        return radius == 0 ? this : new SearchScopedScan();
    }

    @Override
    public boolean equals(Object object) {
        return object instanceof BlockAvoidanceInfluence other
                && radius == other.radius
                && forbidden == other.forbidden
                && Double.compare(penalty, other.penalty) == 0
                && avoided.equals(other.avoided);
    }

    @Override
    public int hashCode() {
        return Objects.hash(avoided, radius, forbidden, penalty);
    }

    /**
     * Search-local cache of block reads, so adjacent nodes of one search do
     * not each repeat the {@code (2r+1)^3} scan.
     *
     * <p>Reads are remembered per vertical column in a small direct-mapped
     * table. Each column keeps one bit per cell for a 64-cell window starting
     * at {@link #yOrigin}; a search that leaves the window starts over.</p>
     */
    private final class SearchScopedScan implements NavigationInfluence {
        private static final int WINDOW_HEIGHT = Long.SIZE;

        /**
         * The table holds {@code dimension * dimension} columns, addressed by
         * the low bits of x and z. The dimension is a power of two wider than
         * the scan, so the columns of one scan never evict each other.
         */
        private final int coordMask;
        private final int xShift;
        /** Packed (x, z) of the column each slot currently holds. */
        private final long[] colKeys;
        /** Cells of the column already read. */
        private final long[] known;
        /** Known cells holding an avoided block. */
        private final long[] matched;
        /** Cells whose whole surrounding cube is known to hold no avoided block. */
        private final long[] cleanCell;
        private int yOrigin;
        private boolean initialized;

        SearchScopedScan() {
            int dimension = radius <= 3 ? 8 : (radius <= 7 ? 16 : 32);
            int slots = dimension * dimension;
            this.coordMask = dimension - 1;
            this.xShift = Integer.numberOfTrailingZeros(dimension);
            this.colKeys = new long[slots];
            this.known = new long[slots];
            this.matched = new long[slots];
            this.cleanCell = new long[slots];
        }

        @Override
        public InfluenceResult evaluate(Block.Getter blocks, Point point, BoundingBox boundingBox) {
            return evaluate(blocks, point, boundingBox, SearchControl.NONE);
        }

        @Override
        public InfluenceResult evaluate(
                Block.Getter blocks, Point point, BoundingBox boundingBox, SearchControl control) {
            boolean interruptible = control.interruptible();
            if (interruptible && control.interrupted()) return INTERRUPTED;
            int cx = point.blockX();
            int cy = point.blockY();
            int cz = point.blockZ();
            int r = radius;
            if (!cubeFits(cx) || !cubeFits(cy) || !cubeFits(cz)) {
                return BlockAvoidanceInfluence.this.evaluate(blocks, point, boundingBox, control);
            }
            if (!initialized || cy - r < yOrigin || cy + r > yOrigin + WINDOW_HEIGHT - 1) {
                recenter(cy);
            }
            int centerSlot = slotFor(cx, cz);
            long centerBit = 1L << (cy - yOrigin);
            if ((cleanCell[centerSlot] & centerBit) != 0L) return InfluenceResult.NONE;

            // The cells one column contributes to the cube.
            long slice = ((1L << (2 * r + 1)) - 1L) << (cy - r - yOrigin);
            int reads = 0;
            for (int bx = cx - r, maxX = cx + r; bx <= maxX; bx++) {
                for (int bz = cz - r, maxZ = cz + r; bz <= maxZ; bz++) {
                    int slot = slotFor(bx, bz);
                    if ((matched[slot] & slice) != 0L) return hit(blocks, cx, cy, cz, control);
                    for (long unread = slice & ~known[slot]; unread != 0L; unread &= unread - 1) {
                        if (interruptible && (reads++ & (CANCELLATION_CHECK_INTERVAL - 1)) == 0
                                && control.interrupted()) {
                            return INTERRUPTED;
                        }
                        int cell = Long.numberOfTrailingZeros(unread);
                        Block found = blocks.getBlock(bx, yOrigin + cell, bz, Block.Getter.Condition.TYPE);
                        known[slot] |= 1L << cell;
                        if (!avoidsAir && found.air()) continue;
                        if (match(found) != null) {
                            matched[slot] |= 1L << cell;
                            return hit(blocks, cx, cy, cz, control);
                        }
                    }
                }
            }
            cleanCell[centerSlot] |= centerBit;
            return InfluenceResult.NONE;
        }

        /** The slot of column (x, z), emptied first if it still holds another column. */
        private int slotFor(int x, int z) {
            int slot = ((x & coordMask) << xShift) | (z & coordMask);
            long key = ((long) x << 32) | (z & 0xFFFF_FFFFL);
            if (colKeys[slot] != key) {
                colKeys[slot] = key;
                known[slot] = 0L;
                matched[slot] = 0L;
                cleanCell[slot] = 0L;
            }
            return slot;
        }

        private InfluenceResult hit(Block.Getter blocks, int cx, int cy, int cz, SearchControl control) {
            return singleHitResult != null ? singleHitResult : firstHit(blocks, cx, cy, cz, control);
        }

        /**
         * With several avoided blocks the reason depends on which one is met
         * first, so this walks the cube in the uncached scan's order. Cells
         * known to be clear are still skipped.
         */
        private InfluenceResult firstHit(Block.Getter blocks, int cx, int cy, int cz, SearchControl control) {
            int r = radius;
            boolean interruptible = control.interruptible();
            int reads = 0;
            for (int bx = cx - r, maxX = cx + r; bx <= maxX; bx++) {
                for (int by = cy - r, maxY = cy + r; by <= maxY; by++) {
                    long bit = 1L << (by - yOrigin);
                    for (int bz = cz - r, maxZ = cz + r; bz <= maxZ; bz++) {
                        int slot = slotFor(bx, bz);
                        boolean knownClear = (known[slot] & ~matched[slot] & bit) != 0L;
                        if (knownClear) continue;
                        if (interruptible && (reads++ & (CANCELLATION_CHECK_INTERVAL - 1)) == 0
                                && control.interrupted()) {
                            return INTERRUPTED;
                        }
                        InfluenceResult hit = match(blocks.getBlock(bx, by, bz, Block.Getter.Condition.TYPE));
                        known[slot] |= bit;
                        if (hit != null) {
                            matched[slot] |= bit;
                            return hit;
                        }
                    }
                }
            }
            return InfluenceResult.NONE;
        }

        private void recenter(int cy) {
            if (initialized) {
                Arrays.fill(known, 0L);
                Arrays.fill(matched, 0L);
                Arrays.fill(cleanCell, 0L);
            }
            initialized = true;
            int highestOrigin = Integer.MAX_VALUE - WINDOW_HEIGHT + 1;
            yOrigin = Math.clamp(cy - WINDOW_HEIGHT / 2L, Integer.MIN_VALUE, highestOrigin);
        }
    }
}

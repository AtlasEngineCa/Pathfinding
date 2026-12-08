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
    private final InfluenceResult[] hitResults;
    private final InfluenceResult singleHitResult;
    private final int radius;
    private final boolean forbidden;
    private final double penalty;

    public BlockAvoidanceInfluence(Set<Block> avoided, int radius,
                                   boolean forbidden, double penalty) {
        if (avoided == null || avoided.isEmpty()
                || avoided.stream().anyMatch(Objects::isNull)
                || radius < 0 || radius > MAX_RADIUS
                || !Double.isFinite(penalty) || penalty < 0) {
            throw new IllegalArgumentException("invalid block avoidance");
        }
        int maxId = 0;
        for (Block block : avoided) {
            int id = block.id();
            this.avoided.set(id);
            if (id > maxId) maxId = id;
        }
        this.avoidsAir = this.avoided.get(Block.AIR.id());
        this.hitResults = new InfluenceResult[maxId + 1];
        InfluenceResult sole = null;
        int distinct = 0;
        for (Block block : avoided) {
            int id = block.id();
            if (this.hitResults[id] != null) continue;
            String reason = "avoided_block:" + block.key().asString();
            InfluenceResult res = forbidden
                    ? InfluenceResult.forbidden(reason)
                    : InfluenceResult.penalty(penalty, reason);
            this.hitResults[id] = res;
            sole = res;
            distinct++;
        }
        this.singleHitResult = distinct == 1 ? sole : null;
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
            Block.Getter blocks, Point point, BoundingBox boundingBox,
            SearchControl control) {
        int cx = point.blockX(), cy = point.blockY(), cz = point.blockZ();
        int r = this.radius;
        boolean interruptible = control.interruptible();
        if (r == 0) {
            if (interruptible && control.interrupted()) return INTERRUPTED;
            Block found = blocks.getBlock(cx, cy, cz, Block.Getter.Condition.TYPE);
            InfluenceResult hit = match(found);
            return hit != null ? hit : InfluenceResult.NONE;
        }
        int reads = 0;
        if (cx >= Integer.MIN_VALUE + r && cx <= Integer.MAX_VALUE - r
                && cy >= Integer.MIN_VALUE + r && cy <= Integer.MAX_VALUE - r
                && cz >= Integer.MIN_VALUE + r && cz <= Integer.MAX_VALUE - r) {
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
        long centerX = cx, centerY = cy, centerZ = cz;
        long maxX = Math.min(Integer.MAX_VALUE, centerX + r);
        long maxY = Math.min(Integer.MAX_VALUE, centerY + r);
        long maxZ = Math.min(Integer.MAX_VALUE, centerZ + r);
        for (long x = Math.max(Integer.MIN_VALUE, centerX - r); x <= maxX; x++) {
            for (long y = Math.max(Integer.MIN_VALUE, centerY - r); y <= maxY; y++) {
                for (long z = Math.max(Integer.MIN_VALUE, centerZ - r); z <= maxZ; z++) {
                    if (interruptible && (reads++ & (CANCELLATION_CHECK_INTERVAL - 1)) == 0
                            && control.interrupted()) {
                        return INTERRUPTED;
                    }
                    Block found = blocks.getBlock(
                            (int) x, (int) y, (int) z, Block.Getter.Condition.TYPE);
                    if (!avoidsAir && found.air()) continue;
                    InfluenceResult hit = match(found);
                    if (hit != null) return hit;
                }
            }
        }
        return InfluenceResult.NONE;
    }

    private InfluenceResult match(Block found) {
        int id = found.id();
        if (id < hitResults.length) {
            InfluenceResult cached = hitResults[id];
            if (cached != null) return cached;
        }
        return null;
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
     * Search-local vertical-bitset column cache that eliminates repeated
     * {@code (2r+1)^3} block reads across adjacent nodes within one search.
     */
    private final class SearchScopedScan implements NavigationInfluence {
        private final int coordMask;
        private final int xShift;
        private final long[] colKeys;
        private final long[] known;
        private final long[] matched;
        private final long[] cleanCell;
        private int yOrigin;
        private boolean initialized;

        SearchScopedScan() {
            int dim = radius <= 3 ? 8 : (radius <= 7 ? 16 : 32);
            int slots = dim * dim;
            this.coordMask = dim - 1;
            this.xShift = dim == 8 ? 3 : (dim == 16 ? 4 : 5);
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
                Block.Getter blocks, Point point, BoundingBox boundingBox,
                SearchControl control) {
            boolean interruptible = control.interruptible();
            if (interruptible && control.interrupted()) return INTERRUPTED;
            int cx = point.blockX(), cy = point.blockY(), cz = point.blockZ();
            int r = radius;
            if (cx < Integer.MIN_VALUE + r || cx > Integer.MAX_VALUE - r
                    || cy < Integer.MIN_VALUE + r || cy > Integer.MAX_VALUE - r
                    || cz < Integer.MIN_VALUE + r || cz > Integer.MAX_VALUE - r) {
                return BlockAvoidanceInfluence.this.evaluate(blocks, point, boundingBox, control);
            }
            if (!initialized) {
                recenter(cy);
                initialized = true;
            } else if (cy - r < yOrigin || cy + r > yOrigin + 63) {
                recenter(cy);
                Arrays.fill(known, 0L);
                Arrays.fill(matched, 0L);
                Arrays.fill(cleanCell, 0L);
            }
            int ly = cy - yOrigin;
            int centerSlot = ((cx & coordMask) << xShift) | (cz & coordMask);
            long centerKey = ((long) cx << 32) | (cz & 0xFFFF_FFFFL);
            long centerBit = 1L << ly;
            if (colKeys[centerSlot] == centerKey && (cleanCell[centerSlot] & centerBit) != 0L) {
                return InfluenceResult.NONE;
            }
            long colMask = ((1L << (2 * r + 1)) - 1L) << (ly - r);
            int yLow = cy - r;
            int span = 2 * r + 1;
            int reads = 0;
            for (int bx = cx - r, maxX = cx + r; bx <= maxX; bx++) {
                int slotX = (bx & coordMask) << xShift;
                long keyX = (long) bx << 32;
                for (int bz = cz - r, maxZ = cz + r; bz <= maxZ; bz++) {
                    int slot = slotX | (bz & coordMask);
                    long key = keyX | (bz & 0xFFFF_FFFFL);
                    long k;
                    if (colKeys[slot] != key) {
                        colKeys[slot] = key;
                        known[slot] = 0L;
                        matched[slot] = 0L;
                        cleanCell[slot] = 0L;
                        k = 0L;
                    } else {
                        k = known[slot];
                    }
                    if ((k & colMask) == colMask) {
                        if ((matched[slot] & colMask) != 0L) {
                            return singleHitResult != null
                                    ? singleHitResult
                                    : exactScan(blocks, cx, cy, cz, control);
                        }
                        continue;
                    }
                    for (int dy = 0; dy < span; dy++) {
                        int bitIdx = ly - r + dy;
                        long bit = 1L << bitIdx;
                        if ((k & bit) == 0L) {
                            if (interruptible && (reads++ & (CANCELLATION_CHECK_INTERVAL - 1)) == 0
                                    && control.interrupted()) {
                                return INTERRUPTED;
                            }
                            Block found = blocks.getBlock(bx, yLow + dy, bz, Block.Getter.Condition.TYPE);
                            k |= bit;
                            known[slot] = k;
                            if (!avoidsAir && found.air()) continue;
                            InfluenceResult hit = match(found);
                            if (hit != null) {
                                matched[slot] |= bit;
                                return singleHitResult != null
                                        ? singleHitResult
                                        : exactScan(blocks, cx, cy, cz, control);
                            }
                        } else if ((matched[slot] & bit) != 0L) {
                            return singleHitResult != null
                                    ? singleHitResult
                                    : exactScan(blocks, cx, cy, cz, control);
                        }
                    }
                }
            }
            if (colKeys[centerSlot] != centerKey) {
                colKeys[centerSlot] = centerKey;
                known[centerSlot] = 0L;
                matched[centerSlot] = 0L;
                cleanCell[centerSlot] = centerBit;
            } else {
                cleanCell[centerSlot] |= centerBit;
            }
            return InfluenceResult.NONE;
        }

        private InfluenceResult exactScan(
                Block.Getter blocks, int cx, int cy, int cz, SearchControl control) {
            int r = radius;
            boolean interruptible = control.interruptible();
            int reads = 0;
            for (int bx = cx - r, maxX = cx + r; bx <= maxX; bx++) {
                int slotX = (bx & coordMask) << xShift;
                long keyX = (long) bx << 32;
                for (int by = cy - r, maxY = cy + r; by <= maxY; by++) {
                    int bitIdx = by - yOrigin;
                    long bit = 1L << bitIdx;
                    for (int bz = cz - r, maxZ = cz + r; bz <= maxZ; bz++) {
                        int slot = slotX | (bz & coordMask);
                        long key = keyX | (bz & 0xFFFF_FFFFL);
                        long k;
                        if (colKeys[slot] != key) {
                            colKeys[slot] = key;
                            known[slot] = 0L;
                            matched[slot] = 0L;
                            cleanCell[slot] = 0L;
                            k = 0L;
                        } else {
                            k = known[slot];
                        }
                        if ((k & bit) == 0L) {
                            if (interruptible && (reads++ & (CANCELLATION_CHECK_INTERVAL - 1)) == 0
                                    && control.interrupted()) {
                                return INTERRUPTED;
                            }
                            Block found = blocks.getBlock(bx, by, bz, Block.Getter.Condition.TYPE);
                            known[slot] = k | bit;
                            if (!avoidsAir && found.air()) continue;
                            InfluenceResult hit = match(found);
                            if (hit != null) {
                                matched[slot] |= bit;
                                return hit;
                            }
                        } else if ((matched[slot] & bit) != 0L) {
                            InfluenceResult hit = match(blocks.getBlock(bx, by, bz, Block.Getter.Condition.TYPE));
                            if (hit != null) return hit;
                        }
                    }
                }
            }
            return InfluenceResult.NONE;
        }

        private void recenter(int cy) {
            long base = Math.clamp((long) cy - 32L,
                    Integer.MIN_VALUE, (long) Integer.MAX_VALUE - 63L);
            this.yOrigin = (int) base;
        }
    }
}

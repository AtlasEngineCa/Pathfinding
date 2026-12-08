package ca.atlasengine.pathfinding.internal.search;

import net.minestom.server.coordinate.Point;

import java.util.Arrays;
import java.util.List;

/**
 * Structure-of-arrays tracker for one or more search destinations.
 *
 * <p>Keeps the single-target common case in scalar fields. For multi-target
 * searches, targets are grouped into spatial AABB blocks of 8 sorted along
 * their widest spread axis so distant target clusters are pruned in O(1)
 * during heuristic evaluation, while preserving exact Euclidean distances and
 * deterministic tie-breaking on partial or reach-range termination.</p>
 */
final class TargetSelection {
    private static final int BLOCK_SIZE = 8;

    private final int count;
    private final int x0, y0, z0;
    private double bestSquared0 = Double.POSITIVE_INFINITY;
    private SearchNode best0;

    private final int[] xs, ys, zs;
    private final int[] origIndex;
    private final int blockCount;
    private final int[] bMinX, bMaxX, bMinY, bMaxY, bMinZ, bMaxZ;
    private int lastHitBlock;

    private SearchNode[] observed;
    private int observedCount;

    TargetSelection(List<? extends Point> destinations) {
        this.count = destinations.size();
        if (count == 1) {
            Point p = destinations.getFirst();
            this.x0 = p.blockX();
            this.y0 = p.blockY();
            this.z0 = p.blockZ();
            this.xs = null;
            this.ys = null;
            this.zs = null;
            this.origIndex = null;
            this.blockCount = 0;
            this.bMinX = this.bMaxX = this.bMinY = this.bMaxY = this.bMinZ = this.bMaxZ = null;
            this.observed = null;
            return;
        }
        this.x0 = 0;
        this.y0 = 0;
        this.z0 = 0;
        int[] rawX = new int[count];
        int[] rawY = new int[count];
        int[] rawZ = new int[count];
        int minX = Integer.MAX_VALUE, maxX = Integer.MIN_VALUE;
        int minY = Integer.MAX_VALUE, maxY = Integer.MIN_VALUE;
        int minZ = Integer.MAX_VALUE, maxZ = Integer.MIN_VALUE;
        for (int i = 0; i < count; i++) {
            Point p = destinations.get(i);
            int x = p.blockX(), y = p.blockY(), z = p.blockZ();
            rawX[i] = x;
            rawY[i] = y;
            rawZ[i] = z;
            if (x < minX) minX = x;
            if (x > maxX) maxX = x;
            if (y < minY) minY = y;
            if (y > maxY) maxY = y;
            if (z < minZ) minZ = z;
            if (z > maxZ) maxZ = z;
        }
        this.observed = new SearchNode[64];
        if (count <= BLOCK_SIZE) {
            this.xs = rawX;
            this.ys = rawY;
            this.zs = rawZ;
            this.origIndex = null;
            this.blockCount = 0;
            this.bMinX = this.bMaxX = this.bMinY = this.bMaxY = this.bMinZ = this.bMaxZ = null;
            return;
        }
        // Sort target indices along the axis of widest spread to maximize AABB pruning.
        long spanX = (long) maxX - minX;
        long spanY = (long) maxY - minY;
        long spanZ = (long) maxZ - minZ;
        int[] primary = spanX >= spanZ && spanX >= spanY ? rawX : (spanZ >= spanY ? rawZ : rawY);
        int[] order = new int[count];
        for (int i = 0; i < count; i++) order[i] = i;
        // Stable insertion sort on primitive indices (count is typically <= 128; avoids boxing).
        for (int i = 1; i < count; i++) {
            int keyIdx = order[i];
            int keyVal = primary[keyIdx];
            int j = i - 1;
            while (j >= 0 && primary[order[j]] > keyVal) {
                order[j + 1] = order[j];
                j--;
            }
            order[j + 1] = keyIdx;
        }
        this.xs = new int[count];
        this.ys = new int[count];
        this.zs = new int[count];
        this.origIndex = new int[count];
        for (int i = 0; i < count; i++) {
            int idx = order[i];
            xs[i] = rawX[idx];
            ys[i] = rawY[idx];
            zs[i] = rawZ[idx];
            origIndex[i] = idx;
        }
        this.blockCount = (count + BLOCK_SIZE - 1) / BLOCK_SIZE;
        this.bMinX = new int[blockCount];
        this.bMaxX = new int[blockCount];
        this.bMinY = new int[blockCount];
        this.bMaxY = new int[blockCount];
        this.bMinZ = new int[blockCount];
        this.bMaxZ = new int[blockCount];
        for (int b = 0; b < blockCount; b++) {
            int start = b * BLOCK_SIZE;
            int end = Math.min(start + BLOCK_SIZE, count);
            int bxMin = Integer.MAX_VALUE, bxMax = Integer.MIN_VALUE;
            int byMin = Integer.MAX_VALUE, byMax = Integer.MIN_VALUE;
            int bzMin = Integer.MAX_VALUE, bzMax = Integer.MIN_VALUE;
            for (int i = start; i < end; i++) {
                int x = xs[i], y = ys[i], z = zs[i];
                if (x < bxMin) bxMin = x;
                if (x > bxMax) bxMax = x;
                if (y < byMin) byMin = y;
                if (y > byMax) byMax = y;
                if (z < bzMin) bzMin = z;
                if (z > bzMax) bzMax = z;
            }
            bMinX[b] = bxMin;
            bMaxX[b] = bxMax;
            bMinY[b] = byMin;
            bMaxY[b] = byMax;
            bMinZ[b] = bzMin;
            bMaxZ[b] = bzMax;
        }
    }

    float observe(SearchNode node) {
        int nx = node.x;
        int ny = node.y;
        int nz = node.z;
        if (count == 1) {
            double dx = (double) x0 - nx;
            double dy = (double) y0 - ny;
            double dz = (double) z0 - nz;
            double squared = dx * dx + dy * dy + dz * dz;
            if (squared < bestSquared0) {
                bestSquared0 = squared;
                best0 = node;
            }
            return (float) Math.sqrt(squared);
        }
        if (observedCount == observed.length) {
            observed = Arrays.copyOf(observed, observed.length << 1);
        }
        observed[observedCount++] = node;
        if (blockCount == 0) {
            double nearest = Double.POSITIVE_INFINITY;
            int[] xs = this.xs, ys = this.ys, zs = this.zs;
            for (int i = 0, n = count; i < n; i++) {
                double dx = (double) xs[i] - nx;
                double dy = (double) ys[i] - ny;
                double dz = (double) zs[i] - nz;
                double sq = dx * dx + dy * dy + dz * dz;
                if (sq < nearest) nearest = sq;
            }
            return (float) Math.sqrt(nearest);
        }
        int bestBlock = lastHitBlock;
        double nearest = scanBlock(bestBlock, nx, ny, nz, Double.POSITIVE_INFINITY);
        for (int b = 0, nb = blockCount; b < nb; b++) {
            if (b == lastHitBlock) continue;
            double dx = nx < bMinX[b] ? (double) bMinX[b] - nx : (nx > bMaxX[b] ? (double) nx - bMaxX[b] : 0.0);
            double dy = ny < bMinY[b] ? (double) bMinY[b] - ny : (ny > bMaxY[b] ? (double) ny - bMaxY[b] : 0.0);
            double dz = nz < bMinZ[b] ? (double) bMinZ[b] - nz : (nz > bMaxZ[b] ? (double) nz - bMaxZ[b] : 0.0);
            if (dx * dx + dy * dy + dz * dz >= nearest) continue;
            double candidate = scanBlock(b, nx, ny, nz, nearest);
            if (candidate < nearest) {
                nearest = candidate;
                bestBlock = b;
            }
        }
        lastHitBlock = bestBlock;
        return (float) Math.sqrt(nearest);
    }

    private double scanBlock(int block, int nx, int ny, int nz, double best) {
        int start = block * BLOCK_SIZE;
        int end = Math.min(start + BLOCK_SIZE, count);
        int[] xs = this.xs, ys = this.ys, zs = this.zs;
        double nearest = best;
        for (int i = start; i < end; i++) {
            double dx = (double) xs[i] - nx;
            double dy = (double) ys[i] - ny;
            double dz = (double) zs[i] - nz;
            double sq = dx * dx + dy * dy + dz * dz;
            if (sq < nearest) nearest = sq;
        }
        return nearest;
    }

    SearchNode selectReached(SearchNode current, int radius) {
        if (count == 1) {
            if (manhattan(current, x0, y0, z0) > radius) return null;
            return manhattan(best0, x0, y0, z0) <= radius ? best0 : current;
        }
        if (radius == 0) {
            int cx = current.x, cy = current.y, cz = current.z;
            int[] xs = this.xs, ys = this.ys, zs = this.zs;
            for (int i = 0, n = count; i < n; i++) {
                if (xs[i] == cx && ys[i] == cy && zs[i] == cz) return current;
            }
            return null;
        }
        SearchNode selected = null;
        int selectedOrder = Integer.MAX_VALUE;
        int[] xs = this.xs, ys = this.ys, zs = this.zs;
        for (int i = 0, n = count; i < n; i++) {
            int tx = xs[i], ty = ys[i], tz = zs[i];
            if (manhattan(current, tx, ty, tz) > radius) continue;
            SearchNode bestNode = closestObserved(tx, ty, tz);
            // The closest Euclidean approach can fall outside the Manhattan radius.
            SearchNode candidate = manhattan(bestNode, tx, ty, tz) <= radius ? bestNode : current;
            int order = origIndex == null ? i : origIndex[i];
            if (selected == null || candidate.depth < selected.depth
                    || (candidate.depth == selected.depth && order < selectedOrder)) {
                selected = candidate;
                selectedOrder = order;
            }
        }
        return selected;
    }

    SearchNode selectUnreached() {
        if (count == 1) return best0;
        SearchNode selected = null;
        long selectedDistance = Long.MAX_VALUE;
        int selectedOrder = Integer.MAX_VALUE;
        int[] xs = this.xs, ys = this.ys, zs = this.zs;
        for (int i = 0, n = count; i < n; i++) {
            int tx = xs[i], ty = ys[i], tz = zs[i];
            SearchNode bestNode = closestObserved(tx, ty, tz);
            long distance = manhattan(bestNode, tx, ty, tz);
            int order = origIndex == null ? i : origIndex[i];
            if (selected == null || distance < selectedDistance
                    || (distance == selectedDistance && (bestNode.depth < selected.depth
                    || (bestNode.depth == selected.depth && order < selectedOrder)))) {
                selected = bestNode;
                selectedDistance = distance;
                selectedOrder = order;
            }
        }
        return selected;
    }

    private SearchNode closestObserved(int tx, int ty, int tz) {
        SearchNode bestNode = null;
        double bestSq = Double.POSITIVE_INFINITY;
        SearchNode[] nodes = this.observed;
        for (int i = 0, n = observedCount; i < n; i++) {
            SearchNode candidate = nodes[i];
            double dx = (double) tx - candidate.x;
            double dy = (double) ty - candidate.y;
            double dz = (double) tz - candidate.z;
            double sq = dx * dx + dy * dy + dz * dz;
            if (sq < bestSq) {
                bestSq = sq;
                bestNode = candidate;
            }
        }
        return bestNode;
    }

    private static long manhattan(SearchNode node, int x, int y, int z) {
        return Math.abs((long) node.x - x) + Math.abs((long) node.y - y)
                + Math.abs((long) node.z - z);
    }
}

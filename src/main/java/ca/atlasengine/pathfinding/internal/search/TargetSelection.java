package ca.atlasengine.pathfinding.internal.search;

import net.minestom.server.coordinate.Point;

import java.util.Arrays;
import java.util.List;

/**
 * Structure-of-arrays tracker for one or more search destinations.
 *
 * <p>A single target, the common case, only tracks its closest observed node.
 * For larger multi-target searches the targets are sorted along their widest
 * spread axis and grouped into runs of 8 with a bounding box each, so distant
 * clusters are pruned in O(1) during heuristic evaluation while distances stay
 * exact and tie-breaking on partial or reach-range termination stays
 * deterministic.</p>
 */
final class TargetSelection {
    private static final int BLOCK_SIZE = 8;
    /** Ints per block in {@link #bounds}: min and max for each of x, y, z. */
    private static final int BOUNDS = 6;

    private final int count;
    private final int[] xs, ys, zs;
    /** Each stored target's index in the caller's list, which breaks ties. Null while in caller order. */
    private final int[] order;
    /** Bounding box of each run of {@link #BLOCK_SIZE} targets, or empty when there are too few to group. */
    private final int[] bounds;
    private int lastHitBlock;

    /** Single target: the closest node seen so far. */
    private SearchNode best;
    private double bestSquared = Double.POSITIVE_INFINITY;

    /** Several targets: every node seen, so the closest to each can be found once the search ends. */
    private SearchNode[] observed;
    private int observedCount;

    TargetSelection(List<? extends Point> destinations) {
        count = destinations.size();
        int[] rawX = new int[count], rawY = new int[count], rawZ = new int[count];
        for (int i = 0; i < count; i++) {
            Point point = destinations.get(i);
            rawX[i] = point.blockX();
            rawY[i] = point.blockY();
            rawZ[i] = point.blockZ();
        }
        observed = count == 1 ? null : new SearchNode[64];
        if (count <= BLOCK_SIZE) {
            xs = rawX;
            ys = rawY;
            zs = rawZ;
            order = null;
            bounds = new int[0];
            return;
        }
        // Sorting along the widest axis keeps each run compact. The original
        // index in the low bits makes the sort stable.
        long spanX = span(rawX), spanY = span(rawY), spanZ = span(rawZ);
        int[] primary = spanX >= spanZ && spanX >= spanY ? rawX : spanZ >= spanY ? rawZ : rawY;
        long[] sorted = new long[count];
        for (int i = 0; i < count; i++) sorted[i] = (long) primary[i] << 32 | i;
        Arrays.sort(sorted);
        xs = new int[count];
        ys = new int[count];
        zs = new int[count];
        order = new int[count];
        bounds = new int[(count + BLOCK_SIZE - 1) / BLOCK_SIZE * BOUNDS];
        for (int i = 0; i < count; i++) {
            int source = (int) sorted[i];
            order[i] = source;
            xs[i] = rawX[source];
            ys[i] = rawY[source];
            zs[i] = rawZ[source];
            int block = i / BLOCK_SIZE * BOUNDS;
            boolean first = i % BLOCK_SIZE == 0;
            widen(block, xs[i], first);
            widen(block + 2, ys[i], first);
            widen(block + 4, zs[i], first);
        }
    }

    private static long span(int[] values) {
        int min = values[0], max = values[0];
        for (int value : values) {
            min = Math.min(min, value);
            max = Math.max(max, value);
        }
        return (long) max - min;
    }

    private void widen(int slot, int value, boolean first) {
        bounds[slot] = first ? value : Math.min(bounds[slot], value);
        bounds[slot + 1] = first ? value : Math.max(bounds[slot + 1], value);
    }

    /** Records a newly discovered node and returns its distance to the nearest target. */
    float observe(SearchNode node) {
        int nx = node.x, ny = node.y, nz = node.z;
        if (count == 1) {
            double dx = (double) xs[0] - nx;
            double dy = (double) ys[0] - ny;
            double dz = (double) zs[0] - nz;
            double squared = dx * dx + dy * dy + dz * dz;
            if (squared < bestSquared) {
                bestSquared = squared;
                best = node;
            }
            return (float) Math.sqrt(squared);
        }
        if (observedCount == observed.length) observed = Arrays.copyOf(observed, observed.length << 1);
        observed[observedCount++] = node;
        if (bounds.length == 0) {
            return (float) Math.sqrt(nearestSquared(0, count, nx, ny, nz, Double.POSITIVE_INFINITY));
        }
        // Neighbouring nodes are usually nearest the same cluster, so starting
        // with the last hit gives the tightest bound to prune the rest with.
        int bestBlock = lastHitBlock;
        double nearest = nearestInBlock(bestBlock, nx, ny, nz, Double.POSITIVE_INFINITY);
        for (int block = 0; block * BOUNDS < bounds.length; block++) {
            if (block == lastHitBlock) continue;
            int slot = block * BOUNDS;
            double dx = outside(nx, bounds[slot], bounds[slot + 1]);
            double dy = outside(ny, bounds[slot + 2], bounds[slot + 3]);
            double dz = outside(nz, bounds[slot + 4], bounds[slot + 5]);
            if (dx * dx + dy * dy + dz * dz >= nearest) continue;
            double candidate = nearestInBlock(block, nx, ny, nz, nearest);
            if (candidate < nearest) {
                nearest = candidate;
                bestBlock = block;
            }
        }
        lastHitBlock = bestBlock;
        return (float) Math.sqrt(nearest);
    }

    private static double outside(int value, int min, int max) {
        return value < min ? (double) min - value : value > max ? (double) value - max : 0.0;
    }

    private double nearestInBlock(int block, int nx, int ny, int nz, double best) {
        int start = block * BLOCK_SIZE;
        return nearestSquared(start, Math.min(start + BLOCK_SIZE, count), nx, ny, nz, best);
    }

    private double nearestSquared(int from, int to, int nx, int ny, int nz, double nearest) {
        int[] xs = this.xs, ys = this.ys, zs = this.zs;
        for (int i = from; i < to; i++) {
            double dx = (double) xs[i] - nx;
            double dy = (double) ys[i] - ny;
            double dz = (double) zs[i] - nz;
            double squared = dx * dx + dy * dy + dz * dz;
            if (squared < nearest) nearest = squared;
        }
        return nearest;
    }

    /** The node to end on once {@code current} is within {@code radius} of a target, or null if it is not. */
    SearchNode selectReached(SearchNode current, int radius) {
        SearchNode selected = null;
        int selectedOrder = Integer.MAX_VALUE;
        for (int i = 0; i < count; i++) {
            if (manhattan(current, i) > radius) continue;
            if (radius == 0) return current;
            // The closest Euclidean approach can fall outside the Manhattan radius.
            SearchNode closest = closestObserved(i);
            SearchNode candidate = manhattan(closest, i) <= radius ? closest : current;
            int order = orderOf(i);
            if (selected == null || candidate.depth < selected.depth
                    || (candidate.depth == selected.depth && order < selectedOrder)) {
                selected = candidate;
                selectedOrder = order;
            }
        }
        return selected;
    }

    /** The observed node that came closest to any target, for a search that reached none. */
    SearchNode selectUnreached() {
        SearchNode selected = null;
        long selectedDistance = Long.MAX_VALUE;
        int selectedOrder = Integer.MAX_VALUE;
        for (int i = 0; i < count; i++) {
            SearchNode closest = closestObserved(i);
            long distance = manhattan(closest, i);
            int order = orderOf(i);
            if (selected == null || distance < selectedDistance
                    || (distance == selectedDistance && (closest.depth < selected.depth
                    || (closest.depth == selected.depth && order < selectedOrder)))) {
                selected = closest;
                selectedDistance = distance;
                selectedOrder = order;
            }
        }
        return selected;
    }

    private int orderOf(int target) {
        return order == null ? target : order[target];
    }

    private SearchNode closestObserved(int target) {
        if (count == 1) return best;
        int tx = xs[target], ty = ys[target], tz = zs[target];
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

    private long manhattan(SearchNode node, int target) {
        return Math.abs((long) node.x - xs[target]) + Math.abs((long) node.y - ys[target])
                + Math.abs((long) node.z - zs[target]);
    }
}

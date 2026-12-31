package ca.atlasengine.pathfinding.metrics;

import ca.atlasengine.pathfinding.internal.metrics.LatencyBuckets;

import java.util.List;

/**
 * How long something took, over many samples, in microseconds.
 *
 * <p>Samples are counted in 32 buckets, each twice as wide as the one before.
 * Percentiles are therefore rounded up, to at most twice the true value.</p>
 *
 * @param count         number of samples
 * @param totalMicros   their sum
 * @param maximumMicros the longest
 * @param bucketCounts  samples per bucket; see {@link #bucketUpperBoundMicros(int)}
 */
public record LatencyDistribution(long count, long totalMicros, long maximumMicros, List<Long> bucketCounts) {

    public static final int BUCKETS = 32;

    public LatencyDistribution {
        if (bucketCounts.size() != BUCKETS) {
            throw new IllegalArgumentException("bucketCounts");
        }
        bucketCounts = List.copyOf(bucketCounts);
    }

    /** A distribution without samples. */
    public static LatencyDistribution empty() {
        return LatencyBuckets.distribution(new long[BUCKETS], 0, 0);
    }

    /** The longest time a bucket counts. The last one has no limit. */
    public static long bucketUpperBoundMicros(int index) {
        if (index <= 0) return 0;
        if (index >= BUCKETS - 1) return Long.MAX_VALUE;
        return (1L << index) - 1;
    }

    public double meanMicros() {
        return count == 0 ? 0 : (double) totalMicros / count;
    }

    /** The time that this share of the samples stayed within, for a quantile from 0 to 1. */
    public long percentileMicros(double quantile) {
        return LatencyBuckets.percentileMicros(quantile, count, maximumMicros, bucketCounts::get);
    }

    public long p50Micros() {
        return percentileMicros(0.50);
    }

    public long p90Micros() {
        return percentileMicros(0.90);
    }

    public long p99Micros() {
        return percentileMicros(0.99);
    }

    /** Only the samples added after an earlier reading. Their maximum is rounded up like a percentile. */
    public LatencyDistribution since(LatencyDistribution earlier) {
        if (earlier == null) throw new IllegalArgumentException("earlier");
        long[] delta = new long[BUCKETS];
        long highest = 0;
        for (int index = 0; index < BUCKETS; index++) {
            delta[index] = Math.max(0, bucketCounts.get(index) - earlier.bucketCounts.get(index));
            if (delta[index] > 0) {
                highest = Math.min(maximumMicros, bucketUpperBoundMicros(index));
            }
        }
        return LatencyBuckets.distribution(delta, Math.max(0, totalMicros - earlier.totalMicros), highest);
    }
}

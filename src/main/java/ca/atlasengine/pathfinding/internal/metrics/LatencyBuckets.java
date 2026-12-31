package ca.atlasengine.pathfinding.internal.metrics;

import ca.atlasengine.pathfinding.metrics.LatencyDistribution;

import java.util.Arrays;
import java.util.function.IntToLongFunction;

import static ca.atlasengine.pathfinding.metrics.LatencyDistribution.BUCKETS;

/** The arithmetic behind {@link LatencyDistribution}, shared with the live histograms. */
public final class LatencyBuckets {
    private LatencyBuckets() {
    }

    public static LatencyDistribution distribution(long[] counts, long totalMicros, long maximumMicros) {
        return new LatencyDistribution(Arrays.stream(counts).sum(), totalMicros, maximumMicros,
                Arrays.stream(counts).boxed().toList());
    }

    public static int bucketOf(long micros) {
        if (micros <= 0) return 0;
        return Math.min(BUCKETS - 1, 64 - Long.numberOfLeadingZeros(micros));
    }

    public static long percentileMicros(double quantile, long count, long maximumMicros,
                                        IntToLongFunction bucketCount) {
        if (!(quantile >= 0) || quantile > 1) {
            throw new IllegalArgumentException("quantile");
        }
        if (count == 0) return 0;
        long rank = Math.max(1, (long) Math.ceil(quantile * count));
        long seen = 0;
        for (int index = 0; index < BUCKETS; index++) {
            seen += bucketCount.applyAsLong(index);
            if (seen >= rank) {
                return Math.min(LatencyDistribution.bucketUpperBoundMicros(index), maximumMicros);
            }
        }
        return maximumMicros;
    }
}

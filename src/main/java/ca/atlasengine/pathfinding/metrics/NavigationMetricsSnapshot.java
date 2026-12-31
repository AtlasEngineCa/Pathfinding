package ca.atlasengine.pathfinding.metrics;


/**
 * Counts and timings of a navigation system. The counts only ever grow, so
 * compare two readings to get a rate:
 *
 * <pre>{@code
 * double seconds = after.elapsedSecondsSince(before);
 * double perSecond = (after.searches().completed() - before.searches().completed()) / seconds;
 * long slowest = after.latency().since(before.latency()).p99Micros();
 * }</pre>
 *
 * @param capturedAtNanos    the {@link System#nanoTime()} of this reading
 * @param searches           what became of the searches
 * @param latency            time from request to result, for completed searches
 * @param queueWait          time spent waiting for a worker
 * @param sharedMesh         where shared mesh requests got their paths
 * @param controllerOutcomes how movements ended
 * @param stalePlans         paths refused because the mob had moved too far from their start
 * @param queue              the workers at the time of the reading
 */
public record NavigationMetricsSnapshot(
        long capturedAtNanos,
        SearchCounts searches,
        LatencyDistribution latency,
        LatencyDistribution queueWait,
        SharedMeshCounts sharedMesh,
        ControllerOutcomeCounts controllerOutcomes,
        long stalePlans,
        QueueState queue) {

    /** Seconds between an earlier reading and this one. */
    public double elapsedSecondsSince(NavigationMetricsSnapshot earlier) {
        if (earlier == null) throw new IllegalArgumentException("earlier");
        return (capturedAtNanos - earlier.capturedAtNanos) / 1_000_000_000.0;
    }

    /**
     * What became of the searches. Each one ends in exactly one of the last five.
     *
     * @param submitted  asked for
     * @param completed  ran to their end, with or without a path
     * @param failed     threw an exception
     * @param cancelled  cancelled by their caller
     * @param shed       turned away because the queue was full
     * @param superseded replaced by a newer one with the same key
     */
    public record SearchCounts(
            long submitted, long completed, long failed, long cancelled, long shed, long superseded) {

        /** Searches that have ended, in whichever way. */
        public long terminated() {
            return completed + failed + cancelled + shed + superseded;
        }

        /** Searches waiting or running. */
        public long inFlight() {
            return Math.max(0, submitted - terminated());
        }
    }

    /**
     * Where shared mesh requests got their paths. The fields are named after
     * {@link ca.atlasengine.pathfinding.SharedMeshSource}, which explains them.
     */
    public record SharedMeshCounts(
            long individualSearch, long sharedTargetField, long parityCertificationSearch,
            long untrackedFallback, long unsharedSearch) {

        /** All requests. */
        public long total() {
            return individualSearch + sharedTargetField + parityCertificationSearch
                    + untrackedFallback + unsharedSearch;
        }

        /** The share of requests answered without a search, from 0 to 1. */
        public double sharedHitRate() {
            long total = total();
            return total == 0 ? 0 : (double) sharedTargetField / total;
        }
    }

    /**
     * How movements ended.
     *
     * @param completed          arrived
     * @param stuck              had a path but could not walk it
     * @param failed             the search went wrong
     * @param cancelled          stopped
     * @param travelling         those of the four above that had some way to go
     * @param unreachableTargets targets given up on; the controller stays usable, so these are not in {@link #total()}
     */
    public record ControllerOutcomeCounts(
            long completed, long stuck, long failed, long cancelled,
            long travelling, long unreachableTargets) {

        /** All movements that ended. */
        public long total() {
            return completed + stuck + failed + cancelled;
        }

        /**
         * The share of all movements that got stuck. Movements that began at their
         * target count too and hide the problem, so watch {@link #travelStallRate()}.
         */
        public double stallRate() {
            long total = total();
            return total == 0 ? 0 : (double) stuck / total;
        }

        /** The share of movements with some way to go that got stuck. The one to set an alarm on. */
        public double travelStallRate() {
            return travelling == 0 ? 0 : (double) stuck / travelling;
        }
    }

    /**
     * The workers.
     *
     * @param activeSearches running
     * @param queuedSearches waiting
     * @param queueCapacity  how many may wait
     * @param parallelism    how many may run
     */
    public record QueueState(int activeSearches, int queuedSearches, int queueCapacity, int parallelism) {
    }
}

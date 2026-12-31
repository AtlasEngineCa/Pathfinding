package ca.atlasengine.pathfinding;

/**
 * What a {@link SharedMeshNavigation} holds and how much it has helped.
 *
 * @param enabled          whether routes are being shared
 * @param policy           the limits in force
 * @param regions          what is held in memory
 * @param meshRequests     paths asked for while sharing was on
 * @param sharedPlans      those answered with a shared path
 * @param bypassedRequests paths asked for while sharing was off
 */
public record SharedMeshStatus(
        boolean enabled,
        SharedMeshPolicy policy,
        SharedMeshRetention regions,
        long meshRequests,
        long sharedPlans,
        long bypassedRequests) {

    public SharedMeshStatus {
        if (policy == null || regions == null) {
            throw new IllegalArgumentException("policy and regions");
        }
    }

    /** The share of {@link #meshRequests()} answered with a shared path, from 0 to 1. */
    public double sharedHitRate() {
        return meshRequests == 0 ? 0 : (double) sharedPlans / meshRequests;
    }

    /**
     * Whether {@link SharedMeshPolicy#maximumRegions()} is reached. New kinds of
     * mob then search for themselves. If this stays true, the mobs are too varied
     * and the mesh costs more than it saves.
     */
    public boolean regionsExhausted() {
        return regions.regions() >= policy.maximumRegions();
    }
}

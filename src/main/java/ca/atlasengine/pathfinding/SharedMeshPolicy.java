package ca.atlasengine.pathfinding;

/**
 * When and how much the {@link SharedMeshNavigation shared mesh} shares.
 *
 * <p>Read this before switching it on. It pays for sharing with memory and
 * bookkeeping, so it helps some crowds and slows others down:</p>
 * <ul>
 *   <li>It helps when many mobs of the same kind go for the same target from
 *       the same spots again and again: sieges, spawn corridors, choke
 *       points.</li>
 *   <li>It does not help mobs in open terrain that start every search from
 *       somewhere new. A path is reused only from the exact position it was
 *       found at.</li>
 *   <li>Mobs with different bodies, profiles or influences never share. A
 *       varied population fills {@link #maximumRegions()} and then only pays
 *       the cost. {@link SharedMeshStatus#regionsExhausted()} tells you.</li>
 * </ul>
 *
 * <p>The mesh keeps paths per region, a box of the world, and per kind of
 * mob. {@link #DEFAULT} suits most servers.</p>
 *
 * @param promotionRequests       searches from a region before its paths are shared
 * @param retentionRequests       mobs that keep an idle region sharing; must be below {@code promotionRequests}
 * @param regionSize              width and depth of a region in blocks
 * @param verticalRegionSize      height of a region in blocks
 * @param targetIdleTicks         ticks after which an unused destination is forgotten
 * @param regionIdleTicks         ticks after which an unused region is forgotten; at least {@code targetIdleTicks}
 * @param maximumRegions          regions kept at once; further mobs search for themselves
 * @param maximumNodesPerRegion   waypoints kept per region
 * @param maximumTargetsPerRegion destinations tracked per region
 */
public record SharedMeshPolicy(
        int promotionRequests,
        int retentionRequests,
        int regionSize,
        int verticalRegionSize,
        long targetIdleTicks,
        long regionIdleTicks,
        int maximumRegions,
        int maximumNodesPerRegion,
        int maximumTargetsPerRegion
) {
    public static final SharedMeshPolicy DEFAULT = builder().build();

    public SharedMeshPolicy {
        if (promotionRequests < 2 || retentionRequests < 1
                || retentionRequests >= promotionRequests
                || regionSize < 8 || verticalRegionSize < 8
                || targetIdleTicks < 1 || regionIdleTicks < targetIdleTicks
                || maximumRegions < 1 || maximumNodesPerRegion < 2
                || maximumTargetsPerRegion < 1) {
            throw new IllegalArgumentException("invalid shared mesh policy");
        }
    }

    /** A builder that starts from {@link #DEFAULT}. */
    public static Builder builder() {
        return new Builder();
    }

    public static final class Builder {
        private int promotionRequests = 16;
        private int retentionRequests = 4;
        private int regionSize = 64;
        private int verticalRegionSize = 64;
        private long targetIdleTicks = 200;
        private long regionIdleTicks = 600;
        private int maximumRegions = 128;
        private int maximumNodesPerRegion = 2_048;
        private int maximumTargetsPerRegion = 32;

        private Builder() {
        }

        /** Defaults to 16. */
        public Builder promotionRequests(int value) {
            promotionRequests = value;
            return this;
        }

        /** Defaults to 4. */
        public Builder retentionRequests(int value) {
            retentionRequests = value;
            return this;
        }

        /** Defaults to 64, and is at least 8. */
        public Builder regionSize(int value) {
            regionSize = value;
            return this;
        }

        /** Defaults to 64, and is at least 8. */
        public Builder verticalRegionSize(int value) {
            verticalRegionSize = value;
            return this;
        }

        /** Defaults to 200, ten seconds. */
        public Builder targetIdleTicks(long value) {
            targetIdleTicks = value;
            return this;
        }

        /** Defaults to 600, half a minute. */
        public Builder regionIdleTicks(long value) {
            regionIdleTicks = value;
            return this;
        }

        /** Defaults to 128. */
        public Builder maximumRegions(int value) {
            maximumRegions = value;
            return this;
        }

        /** Defaults to 2048. */
        public Builder maximumNodesPerRegion(int value) {
            maximumNodesPerRegion = value;
            return this;
        }

        /** Defaults to 32. */
        public Builder maximumTargetsPerRegion(int value) {
            maximumTargetsPerRegion = value;
            return this;
        }

        public SharedMeshPolicy build() {
            return new SharedMeshPolicy(
                    promotionRequests, retentionRequests, regionSize, verticalRegionSize, targetIdleTicks,
                    regionIdleTicks, maximumRegions, maximumNodesPerRegion, maximumTargetsPerRegion);
        }
    }
}

package ca.atlasengine.pathfinding;

/**
 * Settings of a {@link NavigationSystem}. Every setting has a default, so
 * state only what you want to change:
 *
 * <pre>{@code
 * NavigationSystem navigation = NavigationSystem.create(
 *         NavigationConfig.builder()
 *                 .parallelism(4)
 *                 .controllerDefaults(ControllerConfig.builder().movementPerTick(0.25).build())
 *                 .build());
 * }</pre>
 */
public final class NavigationConfig {
    /** What {@link NavigationSystem#create()} uses. */
    public static final NavigationConfig DEFAULT = builder().build();

    private final int parallelism;
    private final int queueCapacity;
    private final ControllerConfig controllerDefaults;
    private final SharedMeshPolicy sharedMesh;
    private final ControllerSchedulingOptions scheduling;

    private NavigationConfig(Builder builder) {
        parallelism = builder.parallelism;
        queueCapacity = builder.queueCapacity;
        controllerDefaults = builder.controllerDefaults;
        sharedMesh = builder.sharedMesh;
        scheduling = new ControllerSchedulingOptions(
                builder.maximumDeferredControllerRequests,
                Math.min(builder.maximumConcurrentControllerSearches, parallelism),
                builder.minimumSearchStallTicks,
                builder.shedBackoffTicks);
    }

    public static Builder builder() {
        return new Builder();
    }

    /** Worker threads that run searches. */
    public int parallelism() {
        return parallelism;
    }

    /** Searches that may wait for a worker before new ones are shed. */
    public int queueCapacity() {
        return queueCapacity;
    }

    /** What {@link NavigationSystem#controller(net.minestom.server.entity.Entity)} gives a controller. */
    public ControllerConfig controllerDefaults() {
        return controllerDefaults;
    }

    /** The shared mesh's policy, or {@code null} when the system starts with the mesh switched off. */
    public SharedMeshPolicy sharedMesh() {
        return sharedMesh;
    }

    ControllerSchedulingOptions scheduling() {
        return scheduling;
    }

    public static final class Builder {
        private int parallelism = Math.clamp(Runtime.getRuntime().availableProcessors() / 2, 1, 8);
        private int queueCapacity = 256;
        private ControllerConfig controllerDefaults = ControllerConfig.DEFAULT;
        private SharedMeshPolicy sharedMesh;
        private int maximumDeferredControllerRequests = 16_384;
        private int maximumConcurrentControllerSearches = Integer.MAX_VALUE;
        private int minimumSearchStallTicks = ControllerSchedulingOptions.DEFAULT_MINIMUM_SEARCH_STALL_TICKS;
        private int shedBackoffTicks = ControllerSchedulingOptions.DEFAULT_SHED_BACKOFF_TICKS;

        private Builder() {
        }

        /** Worker threads that run searches. Defaults to half the processors, from one to eight. */
        public Builder parallelism(int threads) {
            parallelism = positive(threads, "parallelism");
            return this;
        }

        /**
         * Searches that may wait for a worker. One more is shed: it completes
         * at once without a path, and a controller asks again a second later.
         * Defaults to 256.
         */
        public Builder queueCapacity(int searches) {
            queueCapacity = positive(searches, "queueCapacity");
            return this;
        }

        /** Settings for controllers created without their own. Defaults to {@link ControllerConfig#DEFAULT}. */
        public Builder controllerDefaults(ControllerConfig config) {
            if (config == null) throw new IllegalArgumentException("controllerDefaults");
            controllerDefaults = config;
            return this;
        }

        /**
         * Switches the shared mesh on, which is off by default. Usually
         * {@link SharedMeshPolicy#DEFAULT}; read {@link SharedMeshPolicy}
         * first, because the mesh only helps some workloads.
         */
        public Builder sharedMesh(SharedMeshPolicy policy) {
            if (policy == null) throw new IllegalArgumentException("sharedMesh");
            sharedMesh = policy;
            return this;
        }

        /** Controller searches that may wait outside the queue before the least urgent is shed. */
        Builder maximumDeferredControllerRequests(int value) {
            maximumDeferredControllerRequests = positive(value, "maximumDeferredControllerRequests");
            return this;
        }

        /** Controller searches running at once, never more than {@link #parallelism(int)}. */
        Builder maximumConcurrentControllerSearches(int value) {
            maximumConcurrentControllerSearches = positive(value, "maximumConcurrentControllerSearches");
            return this;
        }

        /** Shortest wait before a search is presumed lost and replaced. */
        Builder minimumSearchStallTicks(int value) {
            minimumSearchStallTicks = positive(value, "minimumSearchStallTicks");
            return this;
        }

        /** Wait before a controller repeats a shed search. */
        Builder shedBackoffTicks(int value) {
            shedBackoffTicks = positive(value, "shedBackoffTicks");
            return this;
        }

        public NavigationConfig build() {
            return new NavigationConfig(this);
        }

        private static int positive(int value, String name) {
            if (value <= 0) throw new IllegalArgumentException(name);
            return value;
        }
    }
}

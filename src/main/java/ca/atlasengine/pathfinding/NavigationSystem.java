package ca.atlasengine.pathfinding;

import ca.atlasengine.pathfinding.event.NavigationEvent;
import ca.atlasengine.pathfinding.internal.metrics.NavigationMetrics;
import ca.atlasengine.pathfinding.metrics.NavigationMetricsSnapshot;
import ca.atlasengine.pathfinding.result.PathResult;
import ca.atlasengine.pathfinding.search.NavigationRequest;
import net.minestom.server.coordinate.Point;
import net.minestom.server.entity.Entity;
import net.minestom.server.event.EventFilter;
import net.minestom.server.event.EventListener;
import net.minestom.server.event.EventNode;
import net.minestom.server.event.instance.InstanceBlockUpdateEvent;
import net.minestom.server.instance.Instance;

import java.util.Collection;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Entity navigation for a server. It owns the worker threads that search for
 * paths, and creates a controller for each mob.
 *
 * <pre>{@code
 * NavigationSystem navigation = NavigationSystem.create();       // once per server
 *
 * EntityNavigationController controller = navigation.controller(mob);
 * controller.moveTo(destination);                                // walks there by itself
 *
 * navigation.close();                                            // at shutdown
 * }</pre>
 *
 * <p>Controllers run with their mob's ticks and end when it is removed, so
 * there is nothing to call every tick and nothing to clean up per mob.</p>
 *
 * <p>Methods may be called from any thread. A controller belongs to its mob's
 * tick thread.</p>
 */
public final class NavigationSystem implements AutoCloseable {
    private final AsyncEntityPathfindingService service;
    private final ControllerPathScheduler controllerScheduler;
    private final SharedMeshNavigation sharedMesh;
    private volatile EventNode<NavigationEvent> events;
    /** Given to every controller up front; silent until {@link #eventNode()} is first asked for. */
    private final NavigationEventSink sink = new NavigationEventSink() {
        @Override
        public boolean listening(Class<? extends NavigationEvent> type) {
            EventNode<NavigationEvent> node = events;
            return node != null && node.hasListener(type);
        }

        @Override
        public void emit(NavigationEvent event) {
            EventNode<NavigationEvent> node = events;
            if (node != null) node.call(event);
        }
    };
    /**
     * Controllers currently able to react to block changes. Controllers add
     * themselves while navigating or awaiting a search and remove themselves on
     * terminal transitions and {@link EntityNavigationController#close()}.
     */
    private final Set<EntityNavigationController> activeControllers = ConcurrentHashMap.newKeySet();
    private final NavigationMetrics metrics = new NavigationMetrics();
    private final NavigationConfig config;
    private volatile boolean closed;

    private NavigationSystem(NavigationConfig config) {
        if (config == null) throw new IllegalArgumentException("config");
        this.config = config;
        service = new AsyncEntityPathfindingService(config.parallelism(), config.queueCapacity(), metrics);
        controllerScheduler = new ControllerPathScheduler(service, config.scheduling());
        sharedMesh = new SharedMeshNavigation(this, config.sharedMesh());
    }

    /** A system with {@link NavigationConfig#DEFAULT}. */
    public static NavigationSystem create() {
        return create(NavigationConfig.DEFAULT);
    }

    /** A system with your own settings. */
    public static NavigationSystem create(NavigationConfig config) {
        return new NavigationSystem(config);
    }

    /** Creates a controller with this system's {@link NavigationConfig#controllerDefaults()}. */
    public EntityNavigationController controller(Entity entity) {
        return controller(entity, config.controllerDefaults());
    }

    /** Creates a controller with its own settings. */
    public EntityNavigationController controller(Entity entity, ControllerConfig settings) {
        EntityNavigationController controller = manualController(entity, settings);
        if (settings.autoTick()) controller.tickWithEntity(this::closed);
        return controller;
    }

    /** A controller that moves only when its owner ticks it, whatever its settings say. */
    EntityNavigationController manualController(Entity entity, ControllerConfig settings) {
        if (entity == null || settings == null) throw new IllegalArgumentException("entity and settings");
        EntityNavigationController controller = new EntityNavigationController(
                entity, settings, metrics, controllerScheduler::submitLatest, config.scheduling());
        controller.eventSink(sink);
        controller.blockChangeWatchers(activeControllers);
        return controller;
    }

    /**
     * Searches for a path without moving anything. Use it to feed a movement
     * system of your own, to compare destinations, or to prepare a route for
     * {@link EntityNavigationController#follow}.
     *
     * <p>When the queue is full the plan completes normally with
     * {@link NavigationPlan#shed()} true. Cancelling the future stops the
     * search.</p>
     */
    public CompletableFuture<NavigationPlan> plan(NavigationRequest request) {
        return planned(request, service.submit(request));
    }

    /**
     * Searches for a path to whichever destination is best to reach, in one
     * search with one search's limits. The request's own target is not used.
     */
    public CompletableFuture<NavigationPlan> plan(
            NavigationRequest request, List<? extends Point> destinations) {
        return planned(request, service.submitToAny(request, destinations));
    }

    /**
     * Like {@link #plan(NavigationRequest)}, but cancels the unfinished search
     * last submitted with an equal key, so an outdated path never arrives
     * after a newer one. Controllers use their entity's UUID as key; choose
     * another for a mob that has one.
     */
    public CompletableFuture<NavigationPlan> planLatest(Object key, NavigationRequest request) {
        return planned(request, service.submitLatest(key, request));
    }

    /** Like {@link #plan(NavigationRequest, List)}, replacing the unfinished search with an equal key. */
    public CompletableFuture<NavigationPlan> planLatest(
            Object key, NavigationRequest request, List<? extends Point> destinations) {
        return planned(request, service.submitLatestToAny(key, request, destinations));
    }

    /** Plans one entity's next route in turn with the controllers, rather than ahead of them. */
    CompletableFuture<NavigationPlan> planForActor(Object actorKey, NavigationRequest request) {
        return planned(request, controllerScheduler.submitLatest(actorKey, request, 10));
    }

    private static CompletableFuture<NavigationPlan> planned(
            NavigationRequest request, CompletableFuture<PathResult> search) {
        CompletableFuture<NavigationPlan> plan = new CompletableFuture<>() {
            @Override
            public boolean cancel(boolean mayInterruptIfRunning) {
                search.cancel(mayInterruptIfRunning);
                return super.cancel(mayInterruptIfRunning);
            }
        };
        search.whenComplete((result, failure) -> {
            if (failure == null) plan.complete(NavigationPlan.from(request, result));
            else plan.completeExceptionally(failure);
        });
        return plan;
    }

    /**
     * Lets crowds that chase the same target reuse each other's routes. Off
     * unless {@link NavigationConfig.Builder#sharedMesh(SharedMeshPolicy)}
     * switched it on.
     */
    public SharedMeshNavigation sharedMesh() {
        return sharedMesh;
    }

    /** Searches running now, over all controllers. */
    int activeControllerSearches() {
        return controllerScheduler.runningCount();
    }

    /** Controllers' searches waiting to be admitted to the queue. */
    int deferredControllerSearches() {
        return controllerScheduler.deferredCount();
    }

    /** Controllers currently watched for block changes. */
    int activeBlockChangeControllers() {
        return activeControllers.size();
    }

    /**
     * Announces what the controllers do. Listeners run on the tick thread of
     * the mob concerned, so they may touch it.
     *
     * <pre>{@code
     * navigation.eventNode().addListener(NavigationCompletedEvent.class,
     *         event -> arrived(event.getEntity()));
     * }</pre>
     */
    public synchronized EventNode<NavigationEvent> eventNode() {
        if (events == null) {
            events = EventNode.type("navigation-" + hashCode(),
                    EventFilter.from(NavigationEvent.class, null, null));
        }
        return events;
    }

    /**
     * Tells the controllers that a block changed. Those whose route it may
     * affect plan a new one on their next tick. Call it after writing the
     * block, from any thread. {@link #watchBlockChanges} does it for you.
     */
    public void notifyBlockChanged(Instance instance, Point changedBlock) {
        if (instance == null || changedBlock == null || activeControllers.isEmpty()) return;
        for (EntityNavigationController controller : activeControllers) {
            if (controller.entity().isRemoved()) {
                activeControllers.remove(controller);
                continue;
            }
            controller.blockChanged(instance, changedBlock);
        }
    }

    /**
     * Tells the controllers that a batch of blocks changed in one instance.
     * Each active controller stops checking as soon as any block in the batch
     * may affect its route, and plans a new route on its next tick. Call it
     * after writing the blocks, from any thread.
     */
    public void notifyBlocksChanged(Instance instance, Collection<? extends Point> changedBlocks) {
        if (instance == null || changedBlocks == null || changedBlocks.isEmpty()
                || activeControllers.isEmpty()) return;
        for (EntityNavigationController controller : activeControllers) {
            if (controller.entity().isRemoved()) {
                activeControllers.remove(controller);
                continue;
            }
            controller.blocksChanged(instance, changedBlocks);
        }
    }

    /**
     * Replans routes whenever a block in this instance changes. Call it once
     * per instance.
     *
     * @return the listener, already registered, in case you want to remove it before the system closes
     */
    public EventListener<InstanceBlockUpdateEvent> watchBlockChanges(Instance instance) {
        if (instance == null) throw new IllegalArgumentException("instance");
        EventListener<InstanceBlockUpdateEvent> listener =
                EventListener.builder(InstanceBlockUpdateEvent.class)
                        .expireWhen(event -> closed)
                        .handler(event -> notifyBlockChanged(instance, event.getBlockPosition()))
                        .build();
        instance.eventNode().addListener(listener);
        return listener;
    }

    /** The settings this system was created with. */
    public NavigationConfig config() {
        return config;
    }

    /**
     * Counts and timings since the system was created. Compare two readings
     * to get rates.
     */
    public NavigationMetricsSnapshot metrics() {
        return metrics.snapshot();
    }

    boolean closed() {
        return closed;
    }

    NavigationMetrics recorder() {
        return metrics;
    }

    /** Cancels every search and stops the workers. */
    @Override
    public void close() {
        closed = true;
        activeControllers.clear();
        // Resources close last to first whatever fails before them, so a
        // failed coordinator or scheduler teardown cannot leak the worker pool.
        try (service; controllerScheduler) {
            sharedMesh.close();
        }
    }
}

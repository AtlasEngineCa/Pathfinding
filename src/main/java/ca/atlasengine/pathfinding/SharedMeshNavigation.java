package ca.atlasengine.pathfinding;

import ca.atlasengine.pathfinding.internal.adaptive.SharedMeshCoordinator;
import ca.atlasengine.pathfinding.internal.adaptive.SharedMeshHandle;
import ca.atlasengine.pathfinding.internal.adaptive.SharedMeshRequest;
import net.minestom.server.entity.Entity;
import net.minestom.server.instance.Instance;
import net.minestom.server.instance.block.Block;

import java.util.Collections;
import java.util.Map;
import java.util.WeakHashMap;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Route sharing for crowds. Mobs that chase the same target from the same
 * places reuse one search's path instead of each running their own.
 *
 * <p>Get it from {@link NavigationSystem#sharedMesh()}. It is off unless
 * {@link NavigationConfig.Builder#sharedMesh(SharedMeshPolicy)} switched it
 * on; while it is off, everything here works but nothing is shared.</p>
 *
 * <pre>{@code
 * SharedMeshPursuit pursuit = navigation.sharedMesh().pursue(mob, player);
 * }</pre>
 */
public final class SharedMeshNavigation implements AutoCloseable {
    private final NavigationSystem system;
    private final SharedMeshPolicy policy;
    private final AtomicLong clock = new AtomicLong();
    /** World revisions by instance, held weakly. Missing means zero. */
    private final Map<Instance, Long> revisions = Collections.synchronizedMap(new WeakHashMap<>());
    private final AtomicInteger openPursuits = new AtomicInteger();
    private final AtomicLong meshRequests = new AtomicLong();
    private final AtomicLong sharedPlans = new AtomicLong();
    private final AtomicLong bypassedRequests = new AtomicLong();
    private volatile SharedMeshCoordinator coordinator;
    private volatile boolean enabled;
    private volatile boolean closed;

    /** Switched off when {@code policy} is null. */
    SharedMeshNavigation(NavigationSystem system, SharedMeshPolicy policy) {
        this.system = system;
        this.policy = policy == null ? SharedMeshPolicy.DEFAULT : policy;
        enabled = policy != null;
        coordinator = newCoordinator();
    }

    /** Sends a mob after another entity, sharing routes where it can. Both must be in the same instance. */
    public SharedMeshPursuit pursue(Entity actor, Entity target) {
        return pursue(actor, target, MoveOptions.DEFAULT);
    }

    /** The same under extra rules. Only pursuits with equal rules share routes. */
    public SharedMeshPursuit pursue(Entity actor, Entity target, MoveOptions options) {
        SharedMeshPursuit pursuit = new SharedMeshPursuit(system, actor, target, options);
        if (system.config().controllerDefaults().autoTick()) pursuit.tickWithEntity();
        return pursuit;
    }

    /**
     * Forgets every route kept for an instance. Call it after changing blocks
     * that mobs walk on or run into: unlike controllers, the mesh does not
     * learn of block changes by itself. Safe from any thread. Every pursuit
     * in the instance searches again on its next tick, so after a large edit
     * call it once, at the end.
     */
    public void worldChanged(Instance instance) {
        if (instance == null) throw new IllegalArgumentException("instance");
        revisions.merge(instance, 1L, Long::sum);
    }

    /** Whether routes are being shared. */
    public boolean enabled() {
        return enabled;
    }

    /**
     * Stops sharing and forgets every kept route. Pursuits carry on with
     * searches of their own.
     */
    public synchronized void disable() {
        if (closed || !enabled) return;
        enabled = false;
        SharedMeshCoordinator previous = coordinator;
        coordinator = newCoordinator();
        previous.close();
    }

    /** Starts sharing, with nothing kept yet. */
    public synchronized void enable() {
        if (closed) throw new IllegalStateException("shared mesh is closed");
        enabled = true;
    }

    /** What the mesh holds and how much it has helped. */
    public SharedMeshStatus status() {
        return new SharedMeshStatus(enabled, policy, coordinator.stats(),
                meshRequests.get(), sharedPlans.get(), bypassedRequests.get());
    }

    /** Closed by its {@link NavigationSystem}. */
    @Override
    public synchronized void close() {
        if (closed) return;
        closed = true;
        coordinator.close();
    }

    /**
     * Plans one request, replacing any previous membership of the same actor.
     * The caller closes the handle when the actor no longer needs the route.
     */
    SharedMeshHandle plan(SharedMeshRequest request) {
        if (request == null) throw new IllegalArgumentException("request");
        if (closed) throw new IllegalStateException("shared mesh is closed");
        SharedMeshCoordinator current = coordinator;
        if (!enabled) return unshared(request);
        SharedMeshHandle handle;
        try {
            handle = current.request(
                    request.actorKey(), request.targetKey(), request.worldRevision(), request.currentTick(),
                    request.search());
        } catch (IllegalStateException switchedOff) {
            // disable() closed this coordinator between the read above and
            // the call. A request that races it is planned individually.
            return unshared(request);
        }
        meshRequests.incrementAndGet();
        if (handle.source() == SharedMeshSource.SHARED_TARGET_FIELD) sharedPlans.incrementAndGet();
        return handle;
    }

    /** Applies expiry and promotion hysteresis at a tick id of the caller's own. */
    void tick(long currentTick) {
        coordinator.tick(currentTick);
    }

    /**
     * The tick to use after {@code previous}: at least one later, and never
     * behind this mesh. The first pursuit to reach a tick also expires routes
     * nobody has used for a while.
     */
    long advance(long previous) {
        long next = previous + 1;
        long reached = clock.getAndAccumulate(next, Math::max);
        if (next > reached) tick(next);
        return Math.max(reached, next);
    }

    void pursuitOpened() {
        openPursuits.incrementAndGet();
    }

    /** Without pursuits nothing advances the clock, so the last one takes the idle routes with it. */
    void pursuitClosed() {
        if (openPursuits.decrementAndGet() == 0) tick(Long.MAX_VALUE);
    }

    long now() {
        return clock.get();
    }

    long worldRevision(Instance instance) {
        return instance == null ? 0 : revisions.getOrDefault(instance, 0L);
    }

    /** Releases one actor's membership immediately. */
    void forgetActor(Object actorKey) {
        coordinator.removeActor(actorKey);
    }

    /** Releases every membership and target field of a despawned target. */
    void forgetTarget(Object targetKey) {
        coordinator.removeTarget(targetKey);
    }

    /** Drops retained topology of one world after relevant block changes. */
    void invalidateWorld(Block.Getter blocks, long newWorldRevision, long currentTick) {
        coordinator.invalidateWorld(blocks, newWorldRevision, currentTick);
    }

    /** Drops one unloaded regional cell, leaving other cells untouched. */
    void unloadRegion(Block.Getter blocks, int regionX, int regionY, int regionZ) {
        coordinator.unloadRegion(blocks, regionX, regionY, regionZ);
    }

    private SharedMeshHandle unshared(SharedMeshRequest request) {
        bypassedRequests.incrementAndGet();
        system.recorder().adaptiveDispatch(SharedMeshSource.UNSHARED_SEARCH);
        CompletableFuture<NavigationPlan> plan = system.planForActor(request.actorKey(), request.search());
        return new SharedMeshHandle(request.actorKey(), request.targetKey(),
                SharedMeshSource.UNSHARED_SEARCH, plan, () -> plan.cancel(true));
    }

    private SharedMeshCoordinator newCoordinator() {
        return new SharedMeshCoordinator(system::planForActor, policy, system.recorder());
    }
}

package ca.atlasengine.pathfinding;

import ca.atlasengine.pathfinding.internal.Footprint;
import ca.atlasengine.pathfinding.internal.LoadedBlocks;
import ca.atlasengine.pathfinding.internal.SearchLatency;
import ca.atlasengine.pathfinding.internal.adaptive.NavigationPlanParity;
import ca.atlasengine.pathfinding.internal.adaptive.SharedMeshHandle;
import ca.atlasengine.pathfinding.internal.adaptive.SharedMeshRequest;
import ca.atlasengine.pathfinding.internal.adaptive.TargetCell;
import ca.atlasengine.pathfinding.internal.metrics.SpliceCounts;
import ca.atlasengine.pathfinding.internal.movement.NavigationRequestFactory;
import ca.atlasengine.pathfinding.internal.terrain.BlockTraversalData;
import ca.atlasengine.pathfinding.profile.NavigationProfile;
import ca.atlasengine.pathfinding.result.PathNode;
import ca.atlasengine.pathfinding.result.PathStatus;
import ca.atlasengine.pathfinding.search.EntityTraversalState;
import ca.atlasengine.pathfinding.search.NavigationRequest;
import net.minestom.server.collision.BoundingBox;
import net.minestom.server.coordinate.Point;
import net.minestom.server.entity.Entity;
import net.minestom.server.entity.LivingEntity;
import net.minestom.server.instance.Instance;

import java.util.List;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletionException;

/**
 * One mob chasing another entity through the {@link SharedMeshNavigation}.
 * Create it with {@link SharedMeshNavigation#pursue(Entity, Entity)}.
 *
 * <p>It runs by itself with the mob's ticks, and has a controller of its own,
 * so give the mob no other. It ends when either entity dies, is removed or
 * changes instance; {@link #closed()} then reads true.</p>
 */
public final class SharedMeshPursuit implements AutoCloseable {
    private final NavigationSystem system;
    private final Entity actor;
    private final Entity target;
    private final EntityNavigationController controller;
    private final MoveOptions options;
    private SharedMeshHandle planning;
    private TargetCell requestedTargetCell;
    private Point requestedDestination;
    private BoundingBox requestedBox;
    private long worldRevision;
    private long currentTick;
    private long advancedTick = Long.MIN_VALUE;
    private long submittedTick;
    private boolean consumed;
    private boolean following;
    private boolean replanRequested;
    private long earliestReplanTick;
    private boolean closed;
    private EntityTicker ticker;

    SharedMeshPursuit(NavigationSystem system, Entity actor, Entity target, MoveOptions options) {
        this(system, actor, target, system.sharedMesh().worldRevision(actor == null ? null : actor.getInstance()),
                system.sharedMesh().now(), options);
    }

    SharedMeshPursuit(NavigationSystem system, Entity actor, Entity target,
                      long worldRevision, long currentTick, MoveOptions options) {
        if (actor == null || target == null || options == null || currentTick < 0) {
            throw new IllegalArgumentException("invalid pursuit");
        }
        this.system = system;
        this.actor = actor;
        this.target = target;
        this.worldRevision = worldRevision;
        this.currentTick = currentTick;
        this.options = options;
        controller = system.manualController(actor, system.config().controllerDefaults());
        system.sharedMesh().pursuitOpened();
        submit();
    }

    /**
     * Moves the mob one step. Only for pursuits of a system whose
     * {@link NavigationConfig#controllerDefaults()} switch
     * {@link ControllerConfig.Builder#autoTick(boolean) autoTick} off, which
     * need it once per tick from the mob's tick thread.
     *
     * @throws IllegalStateException if the pursuit ticks by itself
     */
    public void tick() {
        if (ticker != null) throw new IllegalStateException("this pursuit ticks by itself; remove the call");
        step();
    }

    void tickWithEntity() {
        if (!closed) ticker = EntityTicker.start(actor, system::closed, this::step, this::close);
    }

    private void step() {
        if (closed) return;
        SharedMeshNavigation mesh = system.sharedMesh();
        tick(mesh.worldRevision(actor.getInstance()), mesh.advance(currentTick));
    }

    /**
     * {@link #tick()} under a revision and tick id of the caller's own. A
     * repeated id returns without touching planning or the follower, and
     * without recording its revision, so a world edit announced by the
     * swallowed call is still seen by the next genuine tick.
     */
    void tick(long worldRevision, long currentTick) {
        if (closed) return;
        if (currentTick < this.currentTick) {
            throw new IllegalArgumentException("ticks must be monotonic");
        }
        if (currentTick == advancedTick) return;
        advancedTick = currentTick;
        boolean revisionChanged = worldRevision != this.worldRevision;
        this.currentTick = currentTick;
        this.worldRevision = worldRevision;
        if (!entitiesRemainCompatible()) {
            if (target.isRemoved() || isDead(target)) system.sharedMesh().forgetTarget(target.getUuid());
            close();
            return;
        }
        boolean resized = !actor.getBoundingBox().equals(requestedBox);
        if (resized) {
            following = false;
        } else if (!revisionChanged && !consumed && planning.plan().isDone()) {
            applyCompletedPlan();
        }
        if (revisionChanged) {
            system.sharedMesh().invalidateWorld(actor.getInstance(), worldRevision, currentTick);
        }
        if (revisionChanged || resized) {
            // The old prefix was checked against different collision geometry.
            controller.suppressNextSplice();
            submit();
        } else {
            Point graphTarget = Footprint.graphPosition(
                    EntityTargets.supportedPosition(target), actor.getBoundingBox());
            if (!TargetCell.of(graphTarget).equals(requestedTargetCell)) replanRequested = true;
            if (replanRequested && currentTick >= earliestReplanTick && searchSettledOrAbandoned()) submit();
        }
        if (closed) return;
        // The route already being followed outlives the search that replaces
        // it. A slightly stale route toward where the target was beats no
        // route at all, and the follower still refuses one it cannot start.
        if (following) controller.tick();
    }

    public Entity actor() {
        return actor;
    }

    public Entity target() {
        return target;
    }

    /** How the chase is going. */
    public NavigationState state() {
        return controller.state();
    }

    /** The path the mob is following, or an empty list. */
    public List<PathNode> nodes() {
        return controller.nodes();
    }

    /** See {@link EntityNavigationController#targetUnreachable()}. */
    public boolean targetUnreachable() {
        return controller.targetUnreachable();
    }

    int generation() {
        return controller.generation();
    }

    SpliceCounts spliceCounts() {
        return controller.spliceCounts();
    }

    /** Whether the latest path was shared, or why it was not. */
    public SharedMeshSource source() {
        return planning == null ? SharedMeshSource.UNSHARED_SEARCH : planning.source();
    }

    /** Whether the chase has ended. */
    public boolean closed() {
        return closed;
    }

    @Override
    public void close() {
        if (closed) return;
        closed = true;
        if (ticker != null) ticker.stop();
        if (planning != null) planning.close();
        controller.close();
        system.sharedMesh().pursuitClosed();
    }

    private void submit() {
        if (!entitiesRemainCompatible()) {
            close();
            return;
        }
        if (planning != null) planning.close();
        Instance instance = actor.getInstance();
        ControllerConfig settings = system.config().controllerDefaults();
        boolean builtin = settings.profile() == null;
        NavigationProfile profile = options.modifiers().applyTo(settings.modifiers().applyTo(
                builtin ? NavigationProfile.of(actor) : settings.profile()));
        double range = NavigationRequestFactory.searchRange(actor, builtin);
        // Plan from where the actor will stand when this search lands, not
        // from where it stands now. The follower arms the matching splice and
        // hands back the actor's own position whenever it cannot carry one.
        Point destination = EntityTargets.supportedPosition(target);
        Point start = controller.planningStart(destination);
        Point graphTarget = Footprint.graphPosition(destination, actor.getBoundingBox());
        // The start can be a route node in a chunk that has since unloaded.
        boolean inWater = BlockTraversalData.hasWaterFluid(LoadedBlocks.view(instance).getBlock(start));
        EntityTraversalState state = new EntityTraversalState(
                actor.isOnGround(), inWater, NavigationRequestFactory.standableFluids(profile),
                instance.getCachedDimensionType().minY(),
                instance.getCachedDimensionType().maxY() - 1, List.of());
        NavigationRequest request = NavigationRequest
                .builder(instance, start, graphTarget, actor.getBoundingBox(), profile)
                .maxPathLength(range).reachRange(settings.reachRange()).nodeSearchRange(range)
                .influences(options.influences()).entityState(state).build();
        requestedBox = request.boundingBox();
        requestedDestination = destination;
        requestedTargetCell = TargetCell.of(graphTarget);
        planning = system.sharedMesh().plan(SharedMeshRequest.builder(request)
                .actor(actor.getUuid())
                .target(target.getUuid())
                .worldRevision(worldRevision)
                .currentTick(currentTick)
                .build());
        submittedTick = currentTick;
        consumed = false;
        replanRequested = false;
    }

    /**
     * Whether the search behind the current request may be replaced, so
     * replanning is paced by search completion rather than target movement.
     */
    private boolean searchSettledOrAbandoned() {
        return consumed || SearchLatency.abandoned(
                currentTick - submittedTick, system.config().scheduling().minimumSearchStallTicks(), system.recorder());
    }

    private void applyCompletedPlan() {
        consumed = true;
        try {
            NavigationPlan plan = planning.plan().join();
            if (!plan.usable()) {
                if (plan.status() == PathStatus.SHED) replanAfterBackoff();
                return;
            }
            controller.follow(NavigationPlanParity.withTarget(plan, requestedDestination));
            following = true;
        } catch (IllegalArgumentException exception) {
            // The actor moved too far while an asynchronous plan was pending.
            replanRequested = true;
        } catch (CancellationException | CompletionException exception) {
            // The search failed, or was cancelled from outside this pursuit:
            // the mesh was switched off or the membership forgotten. Nothing
            // else replans for a target that stands still, so ask again.
            replanAfterBackoff();
        }
    }

    private void replanAfterBackoff() {
        replanRequested = true;
        earliestReplanTick = currentTick + system.config().scheduling().shedBackoffTicks();
    }

    private boolean entitiesRemainCompatible() {
        if (closed || actor.isRemoved() || target.isRemoved() || isDead(actor) || isDead(target)) {
            return false;
        }
        Instance actorInstance = actor.getInstance();
        return actorInstance != null && actorInstance == target.getInstance();
    }

    private static boolean isDead(Entity entity) {
        return entity instanceof LivingEntity living && living.isDead();
    }
}

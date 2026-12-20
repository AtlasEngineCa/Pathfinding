package ca.atlasengine.pathfinding.adaptive;

import ca.atlasengine.pathfinding.EntityNavigationController;
import ca.atlasengine.pathfinding.EntityTargets;
import ca.atlasengine.pathfinding.NavigationPlan;
import ca.atlasengine.pathfinding.NavigationState;
import ca.atlasengine.pathfinding.NavigationSystem;
import ca.atlasengine.pathfinding.influence.NavigationInfluence;
import ca.atlasengine.pathfinding.internal.Footprint;
import ca.atlasengine.pathfinding.internal.LoadedBlocks;
import ca.atlasengine.pathfinding.internal.SearchLatency;
import ca.atlasengine.pathfinding.internal.adaptive.TargetCell;
import ca.atlasengine.pathfinding.internal.movement.NavigationRequestFactory;
import ca.atlasengine.pathfinding.metrics.SpliceCounts;
import ca.atlasengine.pathfinding.profile.BuiltinNavigationProfiles;
import ca.atlasengine.pathfinding.profile.NavigationModifiers;
import ca.atlasengine.pathfinding.profile.NavigationProfile;
import ca.atlasengine.pathfinding.result.PathNode;
import ca.atlasengine.pathfinding.result.PathStatus;
import ca.atlasengine.pathfinding.search.EntityTraversalState;
import ca.atlasengine.pathfinding.search.NavigationRequest;
import ca.atlasengine.pathfinding.terrain.BlockTraversalData;
import net.minestom.server.collision.BoundingBox;
import net.minestom.server.coordinate.Point;
import net.minestom.server.entity.Entity;
import net.minestom.server.entity.LivingEntity;
import net.minestom.server.instance.Instance;

import java.util.List;
import java.util.Objects;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletionException;

/**
 * Tick-thread owner that connects an entity pair to adaptive planning and a
 * normal path follower. Target movement replaces only this actor's membership;
 * the regional mesh and other target fields remain reusable.
 *
 * <p>This type owns its follower and drives it: call {@link #tick(long, long)}
 * once per game tick and nothing else. That is the opposite contract to a plain
 * {@link EntityNavigationController}, which the caller creates and ticks
 * itself, so the follower underneath a pursuit is never handed
 * out; {@link #state()}, {@link #nodes()}, {@link #generation()}, and {@link
 * #spliceCounts()} report everything it can be asked. A pursuit driven from
 * more than one place is safe as well: a repeated tick id advances nothing a
 * second time, so a mob can never be walked twice in one tick.</p>
 *
 * <p>A pursued target leaves its block cell far more often than a search
 * completes, so a moved target never supersedes a search already in flight:
 * the route is applied first, and the replacement is submitted afterwards.
 * Replanning is therefore paced by search completion rather than by target
 * movement, which is what keeps a chased mob supplied with routes at any
 * search latency. Changes to the world revision or the actor's collision box
 * supersede work in flight.</p>
 */
public final class SharedMeshPursuit implements AutoCloseable {
    private final NavigationSystem system;
    private final Entity actor;
    private final Entity target;
    private final EntityNavigationController controller;
    private final List<NavigationInfluence> influences;
    private final NavigationModifiers modifiers;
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

    public SharedMeshPursuit(
            NavigationSystem system, Entity actor, Entity target,
            long worldRevision, long currentTick,
            List<NavigationInfluence> influences,
            NavigationModifiers modifiers) {
        if (system == null || actor == null || target == null || influences == null || modifiers == null
                || influences.stream().anyMatch(Objects::isNull) || currentTick < 0) {
            throw new IllegalArgumentException("invalid adaptive entity navigation");
        }
        this.system = system;
        this.actor = actor;
        this.target = target;
        this.worldRevision = worldRevision;
        this.currentTick = currentTick;
        this.influences = List.copyOf(influences);
        this.modifiers = modifiers;
        controller = system.controller(actor);
        submit();
    }

    /**
     * Advances planning and following from the instance tick thread. The world
     * revision must change whenever retained collision topology becomes stale.
     *
     * <p>One tick id advances this pursuit once. A repeated id returns without
     * touching planning or the follower, and without recording its revision, so
     * a world edit announced by the swallowed call is still seen by the next
     * genuine tick.</p>
     */
    public void tick(long worldRevision, long currentTick) {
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

    /** State of the follower this pursuit owns and ticks. */
    public NavigationState state() {
        return controller.state();
    }

    /** The route the follower is walking, or an empty list while it has none. */
    public List<PathNode> nodes() {
        return controller.nodes();
    }

    /** Whether no search reaches this target, as opposed to a wedged mob. */
    public boolean targetUnreachable() {
        return controller.targetUnreachable();
    }

    /** Counts the routes the follower has accepted, for liveness assertions. */
    public int generation() {
        return controller.generation();
    }

    /** Splice bookkeeping of the follower, for tests and operators. */
    public SpliceCounts spliceCounts() {
        return controller.spliceCounts();
    }

    /**
     * What answered the current request. A pursuit that closed before it could
     * plan, because its entities never shared an instance, consulted no mesh.
     */
    public SharedMeshSource source() {
        return planning == null ? SharedMeshSource.UNSHARED_SEARCH : planning.source();
    }

    public boolean closed() {
        return closed;
    }

    @Override
    public void close() {
        if (closed) return;
        closed = true;
        if (planning != null) planning.close();
        controller.close();
    }

    private void submit() {
        if (!entitiesRemainCompatible()) {
            close();
            return;
        }
        if (planning != null) planning.close();
        Instance instance = actor.getInstance();
        NavigationProfile profile = modifiers.applyTo(BuiltinNavigationProfiles.forEntity(actor));
        double range = NavigationRequestFactory.searchRange(actor, true);
        // Plan from where the actor will stand when this search lands, not
        // from where it stands now. The follower arms the matching splice and
        // hands back the actor's own position whenever it cannot carry one.
        Point destination = EntityTargets.supportedPosition(target);
        Point start = controller.planningStart(destination);
        Point graphTarget = Footprint.graphPosition(destination, actor.getBoundingBox());
        // The start can be a route node in a chunk that has since unloaded.
        boolean inWater = BlockTraversalData.hasWaterFluid(LoadedBlocks.view(instance).getBlock(start));
        EntityTraversalState state = new EntityTraversalState(
                actor.isOnGround(), inWater, profile.mobProfile().standableFluids(),
                instance.getCachedDimensionType().minY(),
                instance.getCachedDimensionType().maxY() - 1, List.of());
        NavigationRequest request = NavigationRequest
                .builder(instance, start, graphTarget, actor.getBoundingBox(), profile)
                .maxPathLength(range).nodeSearchRange(range)
                .influences(influences).entityState(state).build();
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
                currentTick - submittedTick, system.options().minimumSearchStallTicks(), system.metrics());
    }

    private void applyCompletedPlan() {
        consumed = true;
        try {
            NavigationPlan plan = planning.plan().join();
            if (!plan.usable()) {
                if (plan.status() == PathStatus.SHED) replanAfterBackoff();
                return;
            }
            controller.follow(plan.withTarget(requestedDestination));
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
        earliestReplanTick = currentTick + system.options().shedBackoffTicks();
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

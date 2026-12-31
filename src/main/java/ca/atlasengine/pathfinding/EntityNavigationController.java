package ca.atlasengine.pathfinding;

import ca.atlasengine.pathfinding.event.NavigationCancelledEvent;
import ca.atlasengine.pathfinding.event.NavigationCompletedEvent;
import ca.atlasengine.pathfinding.event.NavigationEvent;
import ca.atlasengine.pathfinding.event.NavigationFailedEvent;
import ca.atlasengine.pathfinding.event.NavigationStuckEvent;
import ca.atlasengine.pathfinding.event.PathComputedEvent;
import ca.atlasengine.pathfinding.event.PathShedEvent;
import ca.atlasengine.pathfinding.event.RouteReplanEvent;
import ca.atlasengine.pathfinding.event.TargetUnreachableEvent;
import ca.atlasengine.pathfinding.influence.NavigationInfluence;
import ca.atlasengine.pathfinding.internal.Footprint;
import ca.atlasengine.pathfinding.internal.Points;
import ca.atlasengine.pathfinding.internal.RouteLength;
import ca.atlasengine.pathfinding.internal.SearchLatency;
import ca.atlasengine.pathfinding.internal.movement.BlockManipulator;
import ca.atlasengine.pathfinding.internal.movement.ClimbMovementExecutor;
import ca.atlasengine.pathfinding.internal.movement.MovementContext;
import ca.atlasengine.pathfinding.internal.movement.MovementExecutor;
import ca.atlasengine.pathfinding.internal.movement.NavigationRequestFactory;
import ca.atlasengine.pathfinding.internal.movement.PartialRouteReplanner;
import ca.atlasengine.pathfinding.internal.movement.PathPostProcessor;
import ca.atlasengine.pathfinding.internal.movement.PlatformJumpMovementExecutor;
import ca.atlasengine.pathfinding.internal.movement.ProgressMonitor;
import ca.atlasengine.pathfinding.internal.movement.RouteGeometry;
import ca.atlasengine.pathfinding.internal.movement.RouteSplicer;
import ca.atlasengine.pathfinding.internal.movement.VolumeMovementExecutor;
import ca.atlasengine.pathfinding.internal.movement.WalkMovementExecutor;
import ca.atlasengine.pathfinding.metrics.NavigationMetrics;
import ca.atlasengine.pathfinding.metrics.SpliceCounts;
import ca.atlasengine.pathfinding.profile.BuiltinNavigationProfiles;
import ca.atlasengine.pathfinding.profile.NavigationMode;
import ca.atlasengine.pathfinding.profile.NavigationModifiers;
import ca.atlasengine.pathfinding.profile.NavigationProfile;
import ca.atlasengine.pathfinding.result.PathNode;
import ca.atlasengine.pathfinding.result.PathResult;
import ca.atlasengine.pathfinding.result.PathStatus;
import ca.atlasengine.pathfinding.result.PathStop;
import ca.atlasengine.pathfinding.search.NavigationRequest;
import net.minestom.server.collision.BoundingBox;
import net.minestom.server.coordinate.Point;
import net.minestom.server.coordinate.Vec;
import net.minestom.server.entity.Entity;
import net.minestom.server.instance.Instance;

import java.util.List;
import java.util.Objects;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Supplier;
import java.util.random.RandomGenerator;

/**
 * Tick-thread adapter that applies asynchronous paths to a Minestom entity.
 *
 * <p>Call {@link #tick()} from the entity/instance tick thread. Worker threads
 * only read the immutable request and never mutate the entity.</p>
 *
 * <p>This controller is externally driven: its caller ticks it. A pursuit
 * drives the follower it owns instead and never hands one out, so every
 * controller a caller holds is one it must tick.</p>
 */
public class EntityNavigationController implements AutoCloseable {
    /** Submission priority of a replan that leaves the entity with no route. */
    private static final int ROUTELESS_PRIORITY = 100;
    private static final int REPLAN_PRIORITY = 10;
    /** Ticks a jump takes to come back down, before which the same waypoint earns no second one. */
    private static final int GROUND_IMPULSE_INTERVAL_TICKS = 15;
    /** Searches a follower may ask for from one spot before it is called stuck there. */
    private static final int MAX_WAYPOINT_RECOVERIES = 3;
    /** Distance travelled since the last such search that shows it worked. */
    private static final double RECOVERY_PROGRESS = 2;
    /** Ticks between searches for a target that is asked for again without having moved. */
    private static final int REFRESH_INTERVAL_TICKS = 20;
    /** The same once the planner has given up on that target, which costs its largest searches to find out. */
    private static final int UNREACHABLE_REFRESH_INTERVAL_TICKS = 40;
    private static final WalkMovementExecutor WALK = new WalkMovementExecutor();
    private static final ClimbMovementExecutor CLIMB = new ClimbMovementExecutor();
    private static final MovementExecutor VOLUME = new VolumeMovementExecutor();
    private static final MovementExecutor PLATFORM_JUMP = new PlatformJumpMovementExecutor();

    private final Entity entity;
    private final NavigationRequestFactory requests;
    private final ControllerRequestSubmitter submitter;
    private final NavigationProfile navigationProfile;
    private volatile NavigationProfile activeNavigationProfile;
    private final double movementPerTick;
    private final boolean wallClimberFallback;
    private final boolean refreshBuiltinProfile;
    private final MovementExecutionMode movementExecutionMode;
    private final NavigationMetrics metrics;
    private final ControllerSchedulingOptions schedulingOptions;
    private final MovementContext movementContext = new ControllerMovementContext();
    private final RouteGeometry geometry = new RouteGeometry(movementContext);
    private final PartialRouteReplanner replanner = new PartialRouteReplanner();
    private final RouteSplicer splicer = new RouteSplicer();
    private final BlockManipulator manipulator = new BlockManipulator();
    private final ProgressMonitor progress;

    private volatile NavigationRequest searchArea;
    private CompletableFuture<PathResult> pending;
    private BoundingBox plannedBox;
    private volatile List<PathNode> nodes = List.of();
    private volatile RouteBounds routeBounds;
    private volatile int nodeIndex;
    private volatile Point target;
    private volatile NavigationState state = NavigationState.IDLE;
    private NavigationEventSink events = NavigationEventSink.NONE;
    private int tick;
    private int generation;
    private List<NavigationInfluence> activeInfluences = List.of();
    private NavigationModifiers activeModifiers = NavigationModifiers.NONE;
    private boolean gravityOverridden;
    private boolean previousNoGravity;
    private boolean pathTruncatedForSun;
    private int lastSubmitTick = -1;
    private int planningStartTick = -1;
    /** Tick before which shed work is not resubmitted, or zero when no shed search awaits its retry. */
    private int shedBackoffUntilTick;
    private boolean replanRequested;
    /** Whether the current navigation came from a destination rather than a replayed plan. */
    private boolean planningOwnRoute;
    /** Whether the current target was asked for again since its last search began. */
    private boolean refreshRequested;
    /** The entity being chased, or null. */
    private Entity quarry;
    private boolean spliceSuppressed;
    private boolean travelRequired = true;
    private PathStop routeStop = PathStop.NOT_SEARCHED;
    private boolean targetUnreachable;
    private boolean unreachableRecorded;
    private boolean partialContinuationPrefetched;
    private int waypointRecoveries;
    private Point recoveryPosition;
    private int activePlatformJumpNode = -1;
    private double activePlatformJumpSpeed;
    private int platformJumpAlignmentNode = -1;
    private int platformJumpAlignmentTicks;
    /** The route a widened search set aside, put back if that search finds nothing better. */
    private List<PathNode> routeBeforeWidening;
    private int lastGroundImpulseNode = -1;
    private int lastGroundImpulseTick;
    /** Set from any thread by {@link #blockChanged}, consumed by tick(). */
    private final AtomicBoolean blockChangePending = new AtomicBoolean();

    /**
     * Controllers are created by {@link NavigationSystem#controller(Entity)}
     * and {@link NavigationSystem#controllerBuilder(Entity)}, which wire them
     * to the system's admission layer and event node.
     *
     * @param refreshBuiltinProfile re-derive the built-in profile from the
     *                              entity's live metadata for every search
     *                              rather than keep {@code profile}
     */
    EntityNavigationController(Entity entity, NavigationMetrics metrics, NavigationProfile profile,
                               double movementPerTick, boolean refreshBuiltinProfile,
                               MovementExecutionMode movementExecutionMode, int reachRange,
                               RandomGenerator startNodeRandom, ControllerRequestSubmitter submitter,
                               ControllerSchedulingOptions schedulingOptions) {
        if (entity == null || metrics == null || profile == null || movementExecutionMode == null
                || startNodeRandom == null || submitter == null || schedulingOptions == null
                || !Double.isFinite(movementPerTick) || movementPerTick <= 0) {
            throw new IllegalArgumentException("invalid controller arguments");
        }
        this.entity = entity;
        this.refreshBuiltinProfile = refreshBuiltinProfile;
        this.movementExecutionMode = movementExecutionMode;
        this.metrics = metrics;
        this.schedulingOptions = schedulingOptions;
        this.progress = new ProgressMonitor(movementPerTick);
        this.requests = new NavigationRequestFactory(
                entity, refreshBuiltinProfile, startNodeRandom, reachRange);
        this.submitter = submitter;
        this.navigationProfile = profile;
        this.activeNavigationProfile = profile;
        this.movementPerTick = movementPerTick;
        this.wallClimberFallback = profile.mode() == NavigationMode.WALL_CLIMBER;
    }

    /**
     * Sends the entity to a position. Cheap enough to call on every tick:
     * while the target stays in one block, the route or search already under
     * way is kept and only refreshed about once a second, so world changes
     * nobody reported are still noticed. Call {@link #recomputePath()} to
     * replan at once.
     */
    public void moveTo(Point newTarget) {
        moveTo(newTarget, List.of(), NavigationModifiers.NONE);
    }

    /**
     * Plans with request-scoped dynamic influences, such as entity fear,
     * temporary exclusion zones, or block preferences.
     */
    public void moveTo(Point newTarget, List<NavigationInfluence> influences) {
        moveTo(newTarget, influences, NavigationModifiers.NONE);
    }

    public void moveTo(Point newTarget, NavigationModifiers modifiers) {
        moveTo(newTarget, List.of(), modifiers);
    }

    /**
     * Plans using both dynamic world influences and immutable, request-scoped
     * changes to the entity's normal terrain costs or capabilities. Influences
     * and modifiers that do not equal the previous ones start a new search.
     */
    public void moveTo(Point newTarget, List<NavigationInfluence> influences, NavigationModifiers modifiers) {
        quarry = null;
        navigateTo(newTarget, influences, modifiers);
    }

    /**
     * Keeps after another entity until told otherwise. Each {@link #tick()}
     * aims at the ground the quarry stands on and replans as it moves, so
     * nothing else needs calling. On arrival the controller reads
     * {@link NavigationState#COMPLETED} and sets off again once the quarry
     * moves away.
     *
     * <p>Ends with {@link #moveTo}, {@link #follow}, {@link #stop()}, or when
     * the quarry is removed or changes instance.</p>
     */
    public void chase(Entity newQuarry) {
        if (newQuarry == null || newQuarry == entity) throw new IllegalArgumentException("quarry");
        quarry = newQuarry;
        chaseQuarry();
    }

    private void chaseQuarry() {
        if (quarry.isRemoved() || quarry.getInstance() != entity.getInstance()) {
            stop();
            return;
        }
        Point position = EntityTargets.supportedPosition(quarry);
        if (state == NavigationState.COMPLETED) {
            target = position;
            if (goalReached()) return;
        } else if (state.terminal() && lastSubmitTick >= 0 && tick - lastSubmitTick < REFRESH_INTERVAL_TICKS) {
            return;
        }
        navigateTo(position, List.of(), NavigationModifiers.NONE);
    }

    private void navigateTo(Point newTarget, List<NavigationInfluence> influences, NavigationModifiers modifiers) {
        if (newTarget != null && !Points.finite(newTarget)) {
            throw new IllegalArgumentException("target coordinates must be finite");
        }
        if (entity.getInstance() == null || newTarget == null || influences == null
                || influences.stream().anyMatch(Objects::isNull) || modifiers == null) {
            transition(NavigationState.FAILED);
            return;
        }
        if (alreadyNavigating(newTarget, influences, modifiers) && !refreshDue()) {
            target = newTarget;
            refreshRequested = true;
            return;
        }
        beginNavigation(newTarget, List.copyOf(influences), modifiers,
                snapshotDynamicTerrain(modifiers.applyTo(currentBaseProfile())));
        planningOwnRoute = true;
        if (goalReached()) {
            // The next tick completes it. The replan is only for an entity
            // moved off its goal before then.
            cancelPending();
            splicer.disarm();
            abandonRoute();
            replanRequested = true;
            return;
        }
        // Only moveTo() abandons the route the entity is on and stops the
        // motion that route was driving; follow() keeps both. A route that
        // can still be followed is kept until its replacement lands, so
        // retargeting every tick never leaves the entity standing still.
        if (routeExhausted()) {
            abandonRoute();
        } else {
            replanner.reset(entity.getPosition().distance(target));
        }
        recomputePath(RouteReplanEvent.Reason.NEW_TARGET);
    }

    /** Whether a destination is the one being navigated to, by the same rules and with the same body. */
    private boolean alreadyNavigating(Point newTarget, List<NavigationInfluence> influences,
                                      NavigationModifiers modifiers) {
        if (!planningOwnRoute || target == null || state.terminal() || bodyChanged()) return false;
        BoundingBox box = entity.getBoundingBox();
        return Footprint.graphPosition(newTarget, box).sameBlock(Footprint.graphPosition(target, box))
                && activeModifiers.equals(modifiers)
                && NavigationInfluence.byDeclaredEquality(activeInfluences)
                .equals(NavigationInfluence.byDeclaredEquality(influences));
    }

    /** Whether the last search for the current target is old enough, or lost, to be worth repeating. */
    private boolean refreshDue() {
        if (pending != null) return searchSettledOrAbandoned();
        // Unloaded chunks may arrive at any time, so they do not count as giving up.
        int interval = targetUnreachable && routeStop != PathStop.TERRAIN_UNLOADED
                ? UNREACHABLE_REFRESH_INTERVAL_TICKS : REFRESH_INTERVAL_TICKS;
        return tick - lastSubmitTick >= interval;
    }

    /**
     * Starts following a previously computed plan without submitting another
     * search. The plan must match this entity's complete collision box and begin close to
     * its current position. Callers should obtain cached plans through a world
     * revision check before replaying them.
     */
    public void follow(NavigationPlan plan) {
        if (plan == null || !plan.usable()) {
            throw new IllegalArgumentException("usable plan required");
        }
        if (!entity.getBoundingBox().equals(plan.boundingBox())) {
            throw new IllegalArgumentException("plan bounding box does not match entity");
        }
        quarry = null;
        observeSearchLanding();
        PathPostProcessor.Result processed = PathPostProcessor.process(
                entity.getInstance(), plan.profile(), entity.getPosition(), plan.nodes());
        // A plan that starts on the route already being followed needs no
        // start tolerance at all: its first node is one the entity walks
        // through, so the seam is exact rather than approximate.
        // The sun flag is not carried over, so a replayed plan is
        // never treated as sun-truncated however it is applied.
        boolean spliced = plan.boundingBox().equals(plannedBox) && splicer.isArmed()
                && spliceInto(processed.nodes(), false);
        if (!spliced) {
            splicer.disarm();
            if (entity.getPosition().distance(plan.start()) > startTolerance()) {
                metrics.planTooStaleToFollow();
                throw new IllegalArgumentException("entity is too far from plan start");
            }
        }
        cancelPending();
        plannedBox = plan.boundingBox();
        beginNavigation(plan.target(), List.of(), NavigationModifiers.NONE, plan.profile());
        routeStop = plan.stop();
        generation++;
        if (!spliced) {
            installNodes(processed.nodes());
            nodeIndex = Math.min(1, nodes.size());
            // The reset follows the trim so a replayed plan is never treated
            // as sun-truncated.
            resetRoute();
        }
        transition(followState(plan.status()));
    }

    /**
     * Initializes a new intent before its computed or replayed route is installed.
     */
    private void beginNavigation(Point newTarget, List<NavigationInfluence> influences,
                                 NavigationModifiers modifiers, NavigationProfile profile) {
        target = newTarget;
        planningOwnRoute = false;
        refreshRequested = false;
        // Judged before the profile changes, against the one being left.
        travelRequired = !goalReached();
        targetUnreachable = false;
        unreachableRecorded = false;
        waypointRecoveries = 0;
        recoveryPosition = null;
        routeStop = PathStop.NOT_SEARCHED;
        activeInfluences = influences;
        activeModifiers = modifiers;
        activeNavigationProfile = profile;
        if (geometry.movesThroughVolume()) suppressGravity();
    }

    private boolean bodyChanged() {
        return plannedBox != null && !plannedBox.equals(entity.getBoundingBox());
    }

    private void discardRouteForPreviousBody() {
        plannedBox = null;
        cancelPending();
        splicer.disarm();
        targetUnreachable = false;
        unreachableRecorded = false;
        waypointRecoveries = 0;
        recoveryPosition = null;
        partialContinuationPrefetched = false;
        abandonRoute();
    }

    private void cancelPending() {
        if (pending != null) pending.cancel(true);
        pending = null;
        searchArea = null;
    }

    private void installNodes(List<PathNode> route) {
        // Short routes are cheaper to check directly.
        routeBounds = route.size() >= 32 ? RouteBounds.of(route) : null;
        nodes = route;
    }

    private record RouteBounds(List<PathNode> route, double minX, double maxX,
                               double minY, double maxY, double minZ, double maxZ) {
        static RouteBounds of(List<PathNode> route) {
            PathNode first = route.getFirst();
            double minX = first.x(), maxX = minX;
            double minY = first.y(), maxY = minY;
            double minZ = first.z(), maxZ = minZ;
            for (int i = 1; i < route.size(); i++) {
                PathNode node = route.get(i);
                minX = Math.min(minX, node.x());
                maxX = Math.max(maxX, node.x());
                minY = Math.min(minY, node.y());
                maxY = Math.max(maxY, node.y());
                minZ = Math.min(minZ, node.z());
                maxZ = Math.max(maxZ, node.z());
            }
            return new RouteBounds(route, minX, maxX, minY, maxY, minZ, maxZ);
        }

        /** Whether a block is clear of the box swept from {@code position} along the whole route. */
        boolean misses(int x, int y, int z, Point position, BoundingBox box, double apex) {
            return outside(x, minX, maxX, position.x(), box.minX(), box.maxX())
                    || outside(z, minZ, maxZ, position.z(), box.minZ(), box.maxZ())
                    || outside(y, minY, maxY, position.y(), box.minY(), box.maxY() + apex);
        }

        private static boolean outside(int block, double min, double max, double position,
                                       double boxLow, double boxHigh) {
            return block + 2.0 <= Math.min(min, position) + boxLow
                    || block - 1.0 >= Math.max(max, position) + boxHigh;
        }
    }

    private void dropRoute() {
        installNodes(List.of());
        nodeIndex = 0;
    }

    /** Empties the route and stops the motion it was driving, leaving a search as the only way on. */
    private void abandonRoute() {
        dropRoute();
        resetRoute();
        stopDrivenMotion();
        transition(NavigationState.COMPUTING);
    }

    private void resetWaypoint() {
        progress.resetWaypoint();
        activePlatformJumpNode = -1;
        activePlatformJumpSpeed = 0;
        platformJumpAlignmentNode = -1;
    }

    private void resetRoute() {
        resetWaypoint();
        lastGroundImpulseNode = -1;
        pathTruncatedForSun = false;
        replanner.reset(entity.getPosition().distance(target));
        progress.resetProgress(entity.getPosition(), tick);
    }

    public void tick() {
        tick++;
        // Chunk unloading removes non-player entities before owners necessarily
        // discard their controllers. Never let a late search result or movement
        // command touch Minestom's detached collision state.
        if (entity.isRemoved() || entity.getInstance() == null) {
            cancelPending();
            cancelNavigation();
            return;
        }
        if (quarry != null) chaseQuarry();
        // Geometry changes take precedence over an unconsumed search result.
        if (blockChangePending.get() && blockChangePending.getAndSet(false)) {
            replanForBlockChange();
        } else if (target != null && !state.terminal() && bodyChanged()) {
            recomputePath(RouteReplanEvent.Reason.BOUNDING_BOX_CHANGED);
        }
        acceptPending();
        if (refreshRequested && !state.terminal() && refreshDue()) {
            navigateTo(target, activeInfluences, activeModifiers);
        }
        if (replanRequested && !goalReached()) retryDeferredReplan();
        // Closing runs before the route is followed and outside it, so a
        // manipulated block is still restored once the route ends.
        manipulator.closeBehind(entity.getInstance(),
                activeNavigationProfile.mobProfile(), entity.getPosition());
        if (target == null) return;
        if (state.terminal()) {
            restoreGravity();
            stopDrivenMotion();
            return;
        }
        if (goalReached()) {
            replanRequested = false;
            restoreGravity();
            transition(NavigationState.COMPLETED);
            return;
        }
        if (state == NavigationState.FOLLOWING || state == NavigationState.PARTIAL) {
            prefetchPartialContinuation();
            followPath();
        } else if (wallClimberFallback && state != NavigationState.COMPUTING) {
            WALK.move(movementContext, target, true);
        }
        // A follower standing on a route the planner will not extend is not
        // stalled, so the watchdog must not relabel it as one.
        if (progress.stalled(entity.getPosition(), tick)
                && state != NavigationState.COMPUTING && !targetUnreachable) {
            // A wall climber pushing past the end of the best route there is
            // has not lost its way: the target is somewhere it cannot go.
            if (wallClimberFallback && state == NavigationState.PARTIAL && routeExhausted()) {
                recordTerminalPartial();
                stopDrivenMotion();
            } else if (state == NavigationState.PARTIAL && routeExhausted()) {
                // Standing at the end of the best route there is, between one
                // search and the next: whether there is a way on is theirs to say.
            } else {
                transition(NavigationState.STUCK);
            }
        }
    }

    /**
     * Rebuilds the current route, paced by search completion rather than by a
     * fixed number of ticks. A request arriving while a search is still in
     * flight is remembered and submitted once that search settles, so the
     * cadence follows however long searches actually take.
     */
    public void recomputePath() {
        recomputePath(RouteReplanEvent.Reason.REQUESTED);
    }

    /**
     * Announces a replan and submits its search, unless the search in flight
     * or a shed backoff makes it wait for {@link #retryDeferredReplan()}.
     */
    private void recomputePath(RouteReplanEvent.Reason reason) {
        if (target == null) return;
        if (bodyChanged()) discardRouteForPreviousBody();
        replanRequested = true;
        announceReplan(reason);
        if (searchSettledOrAbandoned()) submitSearch();
    }

    /**
     * Submits a replan that had to wait. The request itself was announced
     * when it was made, so all this announces is what the wait added: that
     * shed work is being retried, or that the search waited on is presumed
     * lost and is being replaced.
     */
    private void retryDeferredReplan() {
        if (bodyChanged()) discardRouteForPreviousBody();
        if (!searchSettledOrAbandoned()) return;
        if (pending != null) {
            announceReplan(RouteReplanEvent.Reason.SEARCH_STALLED);
        } else if (shedBackoffUntilTick > 0) {
            announceReplan(RouteReplanEvent.Reason.SHED_RETRY);
        }
        submitSearch();
    }

    private void announceReplan(RouteReplanEvent.Reason reason) {
        emit(RouteReplanEvent.class, () -> new RouteReplanEvent(this, reason));
    }

    private void submitSearch() {
        // A listener told of the replan may have stopped the navigation.
        Point destination = target;
        if (destination == null) return;
        Instance instance = entity.getInstance();
        if (instance == null) {
            transition(NavigationState.FAILED);
            return;
        }
        lastSubmitTick = tick;
        shedBackoffUntilTick = 0;
        replanRequested = false;
        refreshRequested = false;
        activeNavigationProfile = snapshotDynamicTerrain(activeModifiers.applyTo(currentBaseProfile()));
        generation++;
        replanner.beginSegment(entity.getPosition().distance(destination));
        NavigationRequest request = requests.build(activeNavigationProfile, instance,
                planningStart(destination), destination, entity.getBoundingBox(), activeInfluences,
                replanner.searchRangeMultiplier(), geometry.isEntityInWater());
        searchArea = request;
        plannedBox = request.boundingBox();
        pending = submitter.submit(entity.getUuid(), request,
                routeExhausted() ? ROUTELESS_PRIORITY : REPLAN_PRIORITY);
        // Keep following the last accepted route while the replacement is
        // computed. If no usable route exists, COMPUTING remains the only
        // meaningful state.
        if (routeExhausted()) {
            transition(NavigationState.COMPUTING);
            stopDrivenMotion();
        }
    }

    /** Whether the search behind the current request may be replaced. */
    private boolean searchSettledOrAbandoned() {
        if (tick <= lastSubmitTick || tick < shedBackoffUntilTick) return false;
        return pending == null || SearchLatency.abandoned(
                tick - lastSubmitTick, schedulingOptions.minimumSearchStallTicks(), metrics);
    }

    /**
     * The position a replacement route should be planned from: the node of
     * the current route the entity will have reached by the time the search
     * lands, rather than the position it occupies now. Arms the splice this
     * controller applies when the matching plan arrives, and falls back to the
     * entity's own position whenever no node can carry one. A changed
     * collision box invalidates the old route before the next search starts.
     *
     * <p>Callers that submit their own searches for this controller, rather
     * than through {@link #recomputePath()}, must plan from this point and
     * hand the result to {@link #follow(NavigationPlan)}.</p>
     */
    public Point planningStart(Point destination) {
        if (target != null && bodyChanged()) discardRouteForPreviousBody();
        splicer.disarm();
        planningStartTick = tick;
        Point position = entity.getPosition();
        // A changed block may have invalidated the very route a splice would
        // retain, so the world revision that requested this replan also
        // withdraws the entity's licence to keep walking the old one.
        if (spliceSuppressed) {
            spliceSuppressed = false;
            return position;
        }
        if (routeExhausted() || destination == null) return position;
        int latencyTicks = observedLatencyTicks();
        if (!RouteSplicer.worthSplicing(latencyTicks, movementPerTick, startTolerance())) {
            return position;
        }
        Point splice = splicer.arm(
                nodes, nodeIndex, position, destination, movementPerTick, latencyTicks, tick);
        return splice == null ? position : splice;
    }

    /**
     * Search latency this system actually observes, in whole ticks. Read only
     * when a route exists that could carry a splice, and only on the tick a
     * search is submitted, so following costs nothing.
     */
    private int observedLatencyTicks() {
        return splicer.expectedLatencyTicks(
                (int) SearchLatency.ticks(metrics.searchLatencyPercentileMicros(0.90)));
    }

    /** Records how many ticks the route just applied spent in flight. */
    private void observeSearchLanding() {
        if (planningStartTick < 0) return;
        splicer.observeLatency(tick - planningStartTick);
        planningStartTick = -1;
    }

    /**
     * Joins a landed route to the one still being followed at the node the
     * landed search was started from. The entity's position on the route is
     * unchanged, so the indices it holds are rebased rather than reset and
     * the waypoint it was walking toward stays the waypoint it walks toward.
     */
    private boolean spliceInto(List<PathNode> landed, boolean truncatedForSun) {
        RouteSplicer.Join join = splicer.join(nodes, nodeIndex, landed, tick);
        if (join == null) return false;
        int joinedIndex = nodeIndex - join.offset();
        if (joinedIndex < 0 || joinedIndex >= join.nodes().size()) return false;
        Point position = entity.getPosition();
        Point waypoint = join.nodes().get(joinedIndex).asVec();
        // The follower can physically shortcut beyond an armed seam without
        // consuming every graph waypoint leading to it. In that case index
        // rebasing is arithmetically valid but the retained current waypoint
        // lies behind the entity, sometimes across the wall it just passed.
        // Refuse that stale prefix and let adoption request a route from the
        // entity's live position instead of steering backwards into it.
        if (position.distance(waypoint) > startTolerance() || !geometry.canSweepTo(position, waypoint)) {
            return false;
        }
        installNodes(join.nodes());
        nodeIndex = joinedIndex;
        activePlatformJumpNode = rebase(activePlatformJumpNode, join.offset());
        platformJumpAlignmentNode = rebase(platformJumpAlignmentNode, join.offset());
        lastGroundImpulseNode = rebase(lastGroundImpulseNode, join.offset());
        pathTruncatedForSun = truncatedForSun;
        // Neither watchdog is reset: the entity is still walking toward the
        // same waypoint it was, so a splice must not extend the deadline of a
        // follower that has genuinely stopped making headway.
        return true;
    }

    private static int rebase(int nodeIndex, int offset) {
        return nodeIndex < 0 ? -1 : Math.max(-1, nodeIndex - offset);
    }

    /** How far from a plan's start this follower will still begin it. */
    private double startTolerance() {
        BoundingBox box = entity.getBoundingBox();
        return Math.max(1.5, Math.max(box.width(), box.depth()));
    }

    private boolean startsWithinTolerance(List<PathNode> route) {
        return !route.isEmpty()
                && entity.getPosition().distance(route.getFirst().asVec()) <= startTolerance();
    }

    /**
     * Withdraws the next replan's licence to keep walking the current route,
     * for callers whose own world revision says the retained stretch may no
     * longer be legal.
     */
    public void suppressNextSplice() {
        spliceSuppressed = true;
    }

    /** Splice bookkeeping, for tests and operators. */
    public SpliceCounts spliceCounts() {
        return splicer.counts();
    }

    private boolean routeExhausted() {
        return nodes.isEmpty() || nodeIndex >= nodes.size();
    }

    /**
     * Requests a recomputation when a changed block is close enough to affect
     * the unconsumed portion of the current path. Call it from the thread
     * that ticks this controller.
     */
    public void onBlockChanged(Point changedBlock) {
        if (changedBlock != null && routeMayCross(changedBlock)) {
            replanForBlockChange();
        }
    }

    /**
     * The thread-safe form {@link NavigationSystem} uses: the edit may come
     * from any thread and any instance, so it is only judged here and acted
     * on by the next {@link #tick()}, which is also where its event fires.
     */
    void blockChanged(Instance instance, Point changedBlock) {
        if (!blockChangePending.get() && entity.getInstance() == instance
                && routeMayCross(changedBlock)) {
            blockChangePending.set(true);
        }
    }

    /**
     * Whether a block lies near enough to the stretch still to be walked to
     * matter, or lies within the reach of an unresolved search.
     */
    private boolean routeMayCross(Point changedBlock) {
        Point destination = target;
        if (destination == null || state.terminal()) return false;
        int x = changedBlock.blockX(), y = changedBlock.blockY(), z = changedBlock.blockZ();
        BoundingBox box = entity.getBoundingBox();
        NavigationRequest search = searchArea;
        if (search != null) {
            // An in-flight search has no published route yet. An exhausted search
            // can become reachable through a doorway away from its old endpoint.
            double radius = search.maxPathLength() + 2;
            Point start = search.start();
            if (Math.abs(x - start.x()) <= radius + box.width()
                    && Math.abs(y - start.y()) <= radius + box.height()
                    && Math.abs(z - start.z()) <= radius + box.depth()) return true;
        }

        List<PathNode> route = nodes;
        int first = nodeIndex;
        Point position = entity.getPosition();
        double px = position.x(), py = position.y(), pz = position.z();
        double apex = activeNavigationProfile.groundCapabilities().platformJump().apexClearance();
        // Include the entity's live position for the segment into the route.
        // A partial route's tail is tested separately below.
        RouteBounds bounds = routeBounds;
        if (first < route.size() && bounds != null && bounds.route == route
                && bounds.misses(x, y, z, position, box, apex)) {
            first = route.size();
            PathNode end = route.getLast();
            px = end.x();
            py = end.y();
            pz = end.z();
        }
        for (int i = first; i < route.size(); i++) {
            PathNode next = route.get(i);
            double jump = next.movement() == PathNode.Movement.JUMP ? apex : 0;
            if (touchesRoute(y, py, next.y(), box.minY(), box.maxY() + jump)
                    && crossesFootprint(x, z, px, pz, next.x(), next.z(), box)) return true;
            px = next.x();
            py = next.y();
            pz = next.z();
        }
        // Replayed partial plans have no local search snapshot.
        return state == NavigationState.PARTIAL
                && touchesRoute(x, px, destination.x(), box.minX(), box.maxX())
                && touchesRoute(y, py, destination.y(), box.minY(), box.maxY())
                && touchesRoute(z, pz, destination.z(), box.minZ(), box.maxZ());
    }

    private static boolean crossesFootprint(int x, int z, double fromX, double fromZ,
                                            double toX, double toZ, BoundingBox box) {
        if (!touchesRoute(x, fromX, toX, box.minX(), box.maxX())
                || !touchesRoute(z, fromZ, toZ, box.minZ(), box.maxZ())) return false;
        double dx = toX - fromX, dz = toZ - fromZ;
        if (dx == 0 || dz == 0) return true;
        // For a diagonal, also project onto the axis perpendicular to travel.
        // A block in a far corner of the segment's bounds misses the swept body.
        double offsetX = (x - fromX) + 0.5 - (box.minX() + box.maxX()) * 0.5;
        double offsetZ = (z - fromZ) + 0.5 - (box.minZ() + box.maxZ()) * 0.5;
        // Each half-extent includes half the edited block and one neighboring block.
        double reach = Math.abs(dz) * (box.width() * 0.5 + 1.5) + Math.abs(dx) * (box.depth() * 0.5 + 1.5);
        return Math.abs(dx * offsetZ - dz * offsetX) <= reach;
    }

    private static boolean touchesRoute(int block, double from, double to, double low, double high) {
        // Include the neighboring support and hazard blocks read during classification.
        return block + 2.0 > Math.min(from, to) + low && block - 1.0 < Math.max(from, to) + high;
    }

    private void replanForBlockChange() {
        if (target == null || state.terminal()) return;
        cancelPending();
        splicer.disarm();
        targetUnreachable = false;
        unreachableRecorded = false;
        partialContinuationPrefetched = false;
        spliceSuppressed = true;
        recomputePath(RouteReplanEvent.Reason.BLOCK_CHANGE);
    }

    private void acceptPending() {
        if (pending == null || !pending.isDone()) return;
        CompletableFuture<PathResult> completed = pending;
        pending = null;
        try {
            PathResult path = completed.join();
            // Backpressure, not a result: keep the route already being
            // followed and retry once the recompute limit allows.
            if (path.shed()) {
                replanRequested = true;
                shedBackoffUntilTick = tick + schedulingOptions.shedBackoffTicks();
                emit(PathShedEvent.class, () -> new PathShedEvent(this, shedBackoffUntilTick));
                return;
            }
            NavigationRequest completedArea = searchArea;
            if (widenedForNothing(path)) {
                // The wider search was for a way through. Its best guess at
                // somewhere nearer is not worth leaving a place already
                // reached for, least of all down a drop there is no way back
                // up, so the entity stays and the route it has stands.
                routeStop = path.stop();
                if (nodes.isEmpty() && routeBeforeWidening != null) {
                    installNodes(routeBeforeWidening);
                    nodeIndex = nodes.size();
                }
                if (replanner.shouldExpandVerticalDetour(path, target)) {
                    widenFromHere();
                } else if (state == NavigationState.COMPUTING) {
                    transition(NavigationState.PARTIAL);
                }
                return;
            }
            adoptPath(path);
            if (path.status() == PathStatus.FOUND && searchArea == completedArea) searchArea = null;
            emit(PathComputedEvent.class,
                    () -> new PathComputedEvent(this, path.status(), path.stop(), nodes));
            if (!wallClimberFallback && state == NavigationState.PARTIAL
                    && replanner.shouldExpandVerticalDetour(path, target)) {
                widenFromHere();
            }
        } catch (CancellationException exception) {
            transition(fallbackState(NavigationState.CANCELLED));
        } catch (CompletionException exception) {
            transition(fallbackState(NavigationState.FAILED));
        }
    }

    /** Whether a search widened past its usual budget still ends short without closing real ground. */
    private boolean widenedForNothing(PathResult path) {
        if (replanner.searchRangeMultiplier() <= 1 || path.status() != PathStatus.PARTIAL
                || wallClimberFallback || target == null) return false;
        if (path.nodes().isEmpty()) return true;
        return entity.getPosition().distance(target) - path.nodes().getLast().asVec().distance(target) < 2;
    }

    /** Doubles the search budget and restarts from an empty route, keeping the old one to fall back on. */
    private void widenFromHere() {
        replanner.widen();
        if (!nodes.isEmpty()) routeBeforeWidening = nodes;
        dropRoute();
        recomputePath(RouteReplanEvent.Reason.PARTIAL_CONTINUATION);
    }

    private void adoptPath(PathResult path) {
        routeBeforeWidening = null;
        observeSearchLanding();
        routeStop = path.stop();
        targetUnreachable = false;
        partialContinuationPrefetched = false;
        PathPostProcessor.Result processed = PathPostProcessor.process(
                entity.getInstance(), activeNavigationProfile, entity.getPosition(), path.nodes());
        boolean routed = path.status() == PathStatus.FOUND || path.status() == PathStatus.PARTIAL
                || path.status() == PathStatus.TIMED_OUT;
        boolean spliceRequested = splicer.isArmed();
        if (routed && spliceInto(processed.nodes(), processed.truncatedForSun())) {
            transition(followState(path.status()));
            return;
        }
        splicer.disarm();
        // A refused splice leaves a route that begins where the entity was
        // going to be rather than where it is, so adopting it would install
        // the very mismatch splicing exists to remove. The route already
        // being followed is kept instead and a replacement is planned from
        // the entity itself. An entity with no route left still takes it: a
        // route it must walk to beats no route at all.
        if (spliceRequested && routed && !routeExhausted() && !startsWithinTolerance(processed.nodes())) {
            replanRequested = true;
            return;
        }
        installNodes(processed.nodes());
        pathTruncatedForSun = processed.truncatedForSun();
        nodeIndex = Math.min(1, nodes.size());
        progress.resetWaypoint();
        // Route construction can span more than one progress window. The
        // first movement command is applied by Minestom after this
        // controller tick, so retaining the pre-search timestamp could
        // declare the entity stuck before that command moves it.
        progress.resetProgress(entity.getPosition(), tick);
        if (routed) {
            transition(followState(path.status()));
        } else if (path.status() == PathStatus.CANCELLED) {
            transition(NavigationState.CANCELLED);
        } else {
            transition(fallbackState(NavigationState.FAILED));
        }
    }

    /** The state in which a route that was found whole, or only in part, is followed. */
    private static NavigationState followState(PathStatus status) {
        return status == PathStatus.FOUND ? NavigationState.FOLLOWING : NavigationState.PARTIAL;
    }

    /**
     * Starts the next bounded segment while this one still has enough route to
     * cover the expected search wait. The accepted tail remains active and the
     * landed result uses the normal splice path, so computation never creates
     * an intentional stop at a partial endpoint.
     */
    private void prefetchPartialContinuation() {
        if (state != NavigationState.PARTIAL || wallClimberFallback || partialContinuationPrefetched
                || pending != null || replanRequested || target == null || routeExhausted()
                || pathTruncatedForSun) {
            return;
        }
        double safetyTail = Math.max(8, (observedLatencyTicks() + 2) * movementPerTick);
        if (RouteLength.exceeds(entity.getPosition(), nodes, nodeIndex, safetyTail)) return;

        partialContinuationPrefetched = true;
        // When no segment is offered the endpoint remains usable. Terminal
        // state is published only after the follower actually consumes it.
        requestContinuation(nodes.getLast().asVec(), false);
    }

    /**
     * Requests the next bounded segment of a partial route, judged from
     * {@code from}. Returns false when the planner offers none.
     */
    private boolean requestContinuation(Point from, boolean routeConsumed) {
        PartialRouteReplanner.Continuation continuation =
                replanner.continueLongPartialRoute(from, target, nodes, routeStop, routeConsumed);
        if (continuation == PartialRouteReplanner.Continuation.STOP) return false;
        if (continuation == PartialRouteReplanner.Continuation.WIDEN) {
            replanner.widen();
            // A wider search made from the end of a consumed route starts from an empty one.
            if (routeExhausted()) {
                if (!nodes.isEmpty()) routeBeforeWidening = nodes;
                dropRoute();
            }
        }
        recomputePath(RouteReplanEvent.Reason.PARTIAL_CONTINUATION);
        return true;
    }

    private NavigationState fallbackState(NavigationState terminal) {
        return wallClimberFallback ? NavigationState.PARTIAL : terminal;
    }

    /**
     * Applies a state change and reports the outcome of one navigation exactly
     * once, when an active navigation reaches a terminal state. Re-targeting an
     * unfinished route is not an outcome.
     */
    private void transition(NavigationState next) {
        if (state == next) return;
        boolean active = !state.terminal();
        state = next;
        if (active) metrics.controllerOutcome(next, travelRequired);
        // After the state is published, so a listener reading state() sees the
        // state it was told about rather than the one being left.
        switch (next) {
            case COMPLETED -> emit(NavigationCompletedEvent.class, () -> new NavigationCompletedEvent(this));
            case STUCK -> emit(NavigationStuckEvent.class, () -> new NavigationStuckEvent(this));
            case FAILED -> emit(NavigationFailedEvent.class, () -> new NavigationFailedEvent(this));
            case CANCELLED -> emit(NavigationCancelledEvent.class, () -> new NavigationCancelledEvent(this));
            case IDLE, COMPUTING, FOLLOWING, PARTIAL -> {
            }
        }
    }

    private void followPath() {
        if (nodeIndex >= nodes.size()) {
            finishConsumedRoute();
            return;
        }
        PathNode node = nodes.get(nodeIndex);
        Point waypoint = node.asVec();
        manipulator.openAt(entity.getInstance(), activeNavigationProfile.mobProfile(), waypoint,
                entity.getBoundingBox());
        Point position = entity.getPosition();
        boolean climbableWaypoint = geometry.isClimbableWaypoint(node);
        PathNode next = nodeIndex + 1 < nodes.size() ? nodes.get(nodeIndex + 1) : null;
        if (geometry.reachedWaypoint(node, next, waypoint, position, climbableWaypoint)
                || geometry.canSkipAheadOf(node, next, position)) {
            nodeIndex++;
            resetWaypoint();
            return;
        }
        progress.armWaypointTimeout(position, waypoint);
        driveWaypointMovement(node, waypoint, climbableWaypoint);
        if (!progress.waypointTimedOut()) return;
        // A timed-out waypoint earns a search from where the entity actually
        // stands. A few of them, since the first is often asked for mid-jump
        // or mid-fall and answered for somewhere the entity no longer is, and
        // the count starts over once one of them has got it moving again.
        if (recoveryPosition != null && position.distance(recoveryPosition) >= RECOVERY_PROGRESS) {
            waypointRecoveries = 0;
        }
        if (waypointRecoveries >= MAX_WAYPOINT_RECOVERIES) {
            transition(NavigationState.STUCK);
            return;
        }
        waypointRecoveries++;
        recoveryPosition = position;
        splicer.disarm();
        spliceSuppressed = true;
        abandonRoute();
        recomputePath(RouteReplanEvent.Reason.REQUESTED);
    }

    private void finishConsumedRoute() {
        if (pathTruncatedForSun) {
            transition(NavigationState.COMPLETED);
            return;
        }
        if (state == NavigationState.PARTIAL) {
            if (pending != null || replanRequested) {
                transition(NavigationState.COMPUTING);
                stopDrivenMotion();
                return;
            }
            if (wallClimberFallback) {
                if (!targetUnreachable) WALK.move(movementContext, target, true);
                return;
            }
            if (requestContinuation(entity.getPosition(), true)) return;
            recordTerminalPartial();
        }
        restoreGravity();
        stopDrivenMotion();
        if (state != NavigationState.PARTIAL) {
            transition(NavigationState.COMPLETED);
        }
    }

    private void driveWaypointMovement(PathNode node, Point waypoint, boolean climbableWaypoint) {
        if (node.movement() == PathNode.Movement.JUMP) {
            restoreGravity();
            PLATFORM_JUMP.move(movementContext, waypoint);
        } else if (node.movement() == PathNode.Movement.CLIMB) {
            suppressGravity();
            CLIMB.move(movementContext, waypoint);
        } else if (geometry.isSpatialNode(node)) {
            suppressGravity();
            VOLUME.move(movementContext, waypoint);
        } else {
            restoreGravity();
            if (climbableWaypoint) {
                CLIMB.moveIntoClimbable(movementContext, waypoint);
            } else {
                WALK.move(movementContext, waypoint);
            }
        }
    }

    /**
     * Records, once per navigation, that no further search will bring this
     * follower closer to its target. Taken where that is decided rather than
     * left to the stall watchdog, which two hundred ticks later could only
     * call it a stall. The counter is held to one per navigation while the
     * flag tracks the live situation, so a route landing afterwards clears
     * what a caller reads without double-counting the navigation.
     */
    private void recordTerminalPartial() {
        targetUnreachable = true;
        if (unreachableRecorded) return;
        unreachableRecorded = true;
        emit(TargetUnreachableEvent.class, () -> new TargetUnreachableEvent(this));
        metrics.controllerTargetUnreachable();
    }

    private void stopDrivenMotion() {
        if (movementExecutionMode == MovementExecutionMode.PHYSICS_VELOCITY) {
            entity.setVelocity(geometry.movesThroughVolume()
                    ? Vec.ZERO : new Vec(0, entity.getVelocity().y(), 0));
        }
    }

    private void suppressGravity() {
        if (gravityOverridden) return;
        previousNoGravity = entity.hasNoGravity();
        entity.setNoGravity(true);
        gravityOverridden = true;
    }

    private void restoreGravity() {
        if (!gravityOverridden) return;
        entity.setNoGravity(previousNoGravity);
        gravityOverridden = false;
    }

    private boolean goalReached() {
        if (target == null) return false;
        boolean volume = geometry.alwaysMovesThroughVolume();
        BoundingBox box = entity.getBoundingBox();
        double tolerance = Math.max(volume ? 0.7 : 0.5, Math.max(box.width(), box.depth()) / 2);
        Point position = entity.getPosition();
        if (!volume) return position.distanceSquared(target) <= tolerance * tolerance;
        // Match the final waypoint projected from the planner's graph anchor.
        Point anchor = Footprint.graphPosition(target, box);
        double distanceSquared = position.distanceSquared(anchor.blockX() + Footprint.width(box) * 0.5,
                anchor.blockY(), anchor.blockZ() + Footprint.depth(box) * 0.5);
        return distanceSquared <= tolerance * tolerance;
    }

    private NavigationProfile currentBaseProfile() {
        NavigationProfile base = refreshBuiltinProfile
                ? BuiltinNavigationProfiles.forEntity(entity) : navigationProfile;
        Entity vehicle = entity.getVehicle();
        return BuiltinNavigationProfiles.withVehicleTerrainProfile(
                base, vehicle == null ? null : vehicle.getEntityType());
    }

    private NavigationProfile snapshotDynamicTerrain(NavigationProfile profile) {
        return BuiltinNavigationProfiles.withLiveTerrainState(
                profile, entity.getEntityType(), entity.isOnFire(), geometry.isEntityInWater());
    }

    void eventSink(NavigationEventSink sink) {
        events = sink == null ? NavigationEventSink.NONE : sink;
    }

    private void emit(Class<? extends NavigationEvent> type, Supplier<NavigationEvent> event) {
        if (events.listening(type)) events.emit(event.get());
    }

    /** The entity this controller drives. */
    public Entity entity() {
        return entity;
    }

    public NavigationState state() {
        return state;
    }

    /**
     * Whether the planner has stopped offering segments toward the current
     * target. Read it beside {@link #state()} to tell the two ways a follower
     * goes quiet apart: {@code PARTIAL} with this set means the search cannot
     * reach the goal from where the entity stands and the caller should pick
     * another one, while {@link NavigationState#STUCK} means the entity is
     * physically wedged on a route it was given. It is only proof of
     * unreachability when {@link #routeStop()} reads
     * {@link PathStop#FRONTIER_EXHAUSTED}; otherwise it is the planner
     * declining to spend another bounded segment on this target. In
     * particular {@link PathStop#TERRAIN_UNLOADED} means the route ran into
     * chunks that are not loaded: call {@link #moveTo(Point)} again once they
     * are.
     *
     * <p>Cleared by {@link #moveTo(Point)}, by {@link #follow(NavigationPlan)},
     * and by any route that lands afterwards.</p>
     */
    public boolean targetUnreachable() {
        return targetUnreachable;
    }

    /** Why the search behind the current route stopped. */
    public PathStop routeStop() {
        return routeStop;
    }

    /**
     * Cumulative telemetry of the service this controller plans with. Outcomes
     * are counted here rather than sampled from a controller registry, so no
     * reference to any controller is retained anywhere.
     */
    public NavigationMetrics metrics() {
        return metrics;
    }

    public int generation() {
        return generation;
    }

    public int nodeIndex() {
        return nodeIndex;
    }

    public List<PathNode> nodes() {
        return nodes;
    }

    /**
     * Abandons any search in flight and restores gravity. A navigation still
     * in progress ends {@link NavigationState#CANCELLED}; one that already
     * completed, stalled, or failed keeps that outcome.
     */
    @Override
    public void close() {
        stop();
    }

    /** Stops navigation on the tick thread. A later moveTo or follow starts a new route. */
    public void stop() {
        quarry = null;
        planningOwnRoute = false;
        refreshRequested = false;
        cancelPending();
        if (target != null && !state.terminal()) stopDrivenMotion();
        restoreGravity();
        dropRoute();
        target = null;
        plannedBox = null;
        partialContinuationPrefetched = false;
        targetUnreachable = false;
        activeInfluences = List.of();
        activeModifiers = NavigationModifiers.NONE;
        replanRequested = false;
        blockChangePending.set(false);
        lastSubmitTick = -1;
        shedBackoffUntilTick = 0;
        planningStartTick = -1;
        spliceSuppressed = false;
        splicer.disarm();
        cancelNavigation();
    }

    /**
     * Ends the navigation in progress as cancelled. A controller that never
     * navigated has no outcome to report, and one whose navigation already
     * finished keeps the outcome it reported.
     */
    private void cancelNavigation() {
        if (state == NavigationState.IDLE) {
            state = NavigationState.CANCELLED;
        } else if (!state.terminal()) {
            transition(NavigationState.CANCELLED);
        }
    }

    private final class ControllerMovementContext implements MovementContext {
        @Override
        public Entity entity() {
            return entity;
        }

        @Override
        public double movementPerTick() {
            return movementPerTick;
        }

        @Override
        public MovementExecutionMode executionMode() {
            return movementExecutionMode;
        }

        @Override
        public NavigationProfile profile() {
            return activeNavigationProfile;
        }

        @Override
        public PathNode currentNode() {
            return nodeIndex < nodes.size() ? nodes.get(nodeIndex) : null;
        }

        @Override
        public PathNode previousNode() {
            return nodeIndex > 0 && nodeIndex <= nodes.size() ? nodes.get(nodeIndex - 1) : null;
        }

        @Override
        public boolean wallClimberFallback() {
            return wallClimberFallback;
        }

        @Override
        public boolean claimGroundImpulse() {
            // One jump per waypoint, and another only once the last has had
            // time to land: a body that came down short of the top it was
            // jumping for has to be able to try again.
            if (lastGroundImpulseNode == nodeIndex && tick - lastGroundImpulseTick < GROUND_IMPULSE_INTERVAL_TICKS) {
                return false;
            }
            lastGroundImpulseNode = nodeIndex;
            lastGroundImpulseTick = tick;
            return true;
        }

        @Override
        public boolean platformJumpStarted() {
            return activePlatformJumpNode == nodeIndex;
        }

        @Override
        public int countPlatformJumpAlignment() {
            if (platformJumpAlignmentNode != nodeIndex) {
                platformJumpAlignmentNode = nodeIndex;
                platformJumpAlignmentTicks = 0;
            }
            return ++platformJumpAlignmentTicks;
        }

        @Override
        public void startPlatformJump(double horizontalSpeed) {
            activePlatformJumpSpeed = horizontalSpeed;
            activePlatformJumpNode = nodeIndex;
        }

        @Override
        public double platformJumpSpeed() {
            return activePlatformJumpSpeed;
        }

        @Override
        public void requestRecompute() {
            recomputePath(RouteReplanEvent.Reason.REQUESTED);
        }
    }
}

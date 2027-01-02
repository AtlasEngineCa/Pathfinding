package ca.atlasengine.pathfinding;

import ca.atlasengine.pathfinding.event.NavigationEvent;
import ca.atlasengine.pathfinding.event.PathComputedEvent;
import ca.atlasengine.pathfinding.event.RouteReplanEvent;
import ca.atlasengine.pathfinding.internal.adaptive.NavigationPlanParity;
import ca.atlasengine.pathfinding.internal.adaptive.SharedMeshHandle;
import ca.atlasengine.pathfinding.internal.adaptive.SharedMeshRequest;
import ca.atlasengine.pathfinding.internal.metrics.NavigationMetrics;
import ca.atlasengine.pathfinding.metrics.NavigationMetricsSnapshot;
import ca.atlasengine.pathfinding.profile.NavigationMode;
import ca.atlasengine.pathfinding.profile.NavigationProfile;
import ca.atlasengine.pathfinding.result.PathNode;
import ca.atlasengine.pathfinding.result.PathResult;
import ca.atlasengine.pathfinding.result.PathStatus;
import ca.atlasengine.pathfinding.result.PathStop;
import ca.atlasengine.pathfinding.search.NavigationRequest;
import net.minestom.server.coordinate.Point;
import net.minestom.server.coordinate.Pos;
import net.minestom.server.coordinate.Vec;
import net.minestom.server.entity.EntityCreature;
import net.minestom.server.entity.EntityType;
import net.minestom.server.instance.Instance;
import net.minestom.server.instance.block.Block;
import net.minestom.testing.Env;
import net.minestom.testing.EnvTest;
import org.junit.jupiter.api.Test;

import java.lang.management.ManagementFactory;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedList;
import java.util.List;
import java.util.SplittableRandom;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

@EnvTest
class NavigationSystemTest {
    @Test
    void primaryFacadeNavigatesBuiltinEntityEndToEnd(Env env) {
        Instance instance = TestWorlds.loadedFlat(env, 1);
        EntityCreature entity = TestWorlds.spawn(instance, EntityType.ZOMBIE,
                new Pos(0.5, 40, 0.5));

        try (NavigationSystem navigation = NavigationSystem.create(NavigationConfig.builder()
                .parallelism(1)
                .queueCapacity(8)
                .controllerDefaults(ControllerConfig.builder().movementPerTick(0.2).build())
                .build())) {
            EntityNavigationController controller =
                    navigation.controller(entity, TestWorlds.MANUAL);
            controller.moveTo(new Pos(8.5, 40, 0.5));

            org.junit.jupiter.api.Assertions.assertTimeoutPreemptively(
                    Duration.ofSeconds(5), () -> {
                        for (int tick = 0; tick < 600; tick++) {
                            controller.tick();
                            env.tick();
                            if (controller.state()
                                    == NavigationState.COMPLETED) return;
                            if (controller.state()
                                    == NavigationState.COMPUTING) {
                                Thread.sleep(1);
                            }
                        }
                    });

            assertEquals(NavigationState.COMPLETED, controller.state());
            assertTrue(entity.getPosition().distance(
                    new Pos(8.5, 40, 0.5)) < 1.5);
            assertEquals(1, navigation.config().parallelism());
        }
    }

    @Test
    void builderRejectsUnsafeWorkerAndMovementSettings() {
        assertThrows(IllegalArgumentException.class,
                () -> NavigationConfig.builder().parallelism(0));
        assertThrows(IllegalArgumentException.class,
                () -> NavigationConfig.builder().queueCapacity(0));
        assertThrows(IllegalArgumentException.class,
                () -> NavigationConfig.builder()
                        .maximumDeferredControllerRequests(0));
        assertThrows(IllegalArgumentException.class,
                () -> NavigationConfig.builder()
                        .maximumConcurrentControllerSearches(0));
        assertThrows(IllegalArgumentException.class,
                () -> NavigationConfig.builder().minimumSearchStallTicks(0));
        assertThrows(IllegalArgumentException.class,
                () -> NavigationConfig.builder().shedBackoffTicks(0));
        assertThrows(IllegalArgumentException.class,
                () -> ControllerConfig.builder().movementPerTick(0));
        assertThrows(IllegalArgumentException.class,
                () -> NavigationConfig.builder().sharedMesh(null));
    }

    @Test
    void controllerSchedulingSettingsAreObservable() {
        try (NavigationSystem navigation = NavigationSystem.create(NavigationConfig.builder()
                .parallelism(4)
                .maximumConcurrentControllerSearches(2)
                .maximumDeferredControllerRequests(12_345)
                .minimumSearchStallTicks(17)
                .shedBackoffTicks(9)
                .build())) {
            assertEquals(2, navigation.config().scheduling().maximumConcurrentSearches());
            assertEquals(12_345,
                    navigation.config().scheduling().maximumDeferredRequests());
            assertEquals(17, navigation.config().scheduling().minimumSearchStallTicks());
            assertEquals(9, navigation.config().scheduling().shedBackoffTicks());
            assertEquals(0, navigation.activeControllerSearches());
            assertEquals(0, navigation.deferredControllerSearches());
        }
    }

    @Test
    void computedPlanCanBeFedDirectlyToFollowerWithoutAnotherSearch(Env env)
            throws InterruptedException {
        Instance instance = TestWorlds.loadedFlat(env, 1);
        EntityCreature entity = TestWorlds.spawn(instance, EntityType.ZOMBIE,
                new Pos(0.5, 40, 0.5));
        NavigationProfile profile = NavigationProfile.of(entity);

        try (NavigationSystem navigation = NavigationSystem.create(NavigationConfig.builder()
                .parallelism(1).queueCapacity(8).controllerDefaults(ControllerConfig.builder().movementPerTick(0.2).build()).build())) {
            NavigationRequest request = NavigationRequest.builder(instance,
                            entity.getPosition(), new Pos(8.5, 40, 0.5),
                            entity.getBoundingBox(), profile)
                    .maxPathLength(32)
                    .build();
            NavigationPlan plan = navigation.plan(request).join();
            assertTrue(plan.usable(), plan::toString);
            EntityNavigationController controller = navigation.controller(entity, TestWorlds.MANUAL);

            controller.follow(plan);
            for (int attempt = 0;
                 navigation.metrics().queue().activeSearches() != 0 && attempt < 100; attempt++) {
                Thread.sleep(1);
            }
            assertEquals(0, navigation.metrics().queue().activeSearches());
            assertEquals(0, navigation.metrics().queue().queuedSearches());
            org.junit.jupiter.api.Assertions.assertTimeoutPreemptively(
                    Duration.ofSeconds(5), () -> {
                        for (int tick = 0; tick < 600; tick++) {
                            controller.tick();
                            env.tick();
                            if (controller.state() == NavigationState.COMPLETED) return;
                        }
                    });

            assertEquals(NavigationState.COMPLETED, controller.state());
            assertTrue(entity.getPosition().distance(
                    new Pos(8.5, 40, 0.5)) < 1.5);
            assertEquals(1, controller.generation());
        }
    }

    @Test
    void adaptiveFacadePromotesRealAStarPlansAndReturnsFollowerReadyReuse(Env env) {
        Instance instance = TestWorlds.loadedFlat(env, 1);
        NavigationProfile profile =
                NavigationProfile.of(EntityType.ZOMBIE);
        NavigationRequest request = NavigationRequest.builder(instance,
                        new Pos(0.5, 40, 0.5), new Pos(12.5, 40, 0.5),
                        EntityType.ZOMBIE.boundingBox(), profile)
                .maxPathLength(32).build();
        SharedMeshPolicy adaptive = SharedMeshPolicy.builder()
                .promotionRequests(2).retentionRequests(1).build();

        try (NavigationSystem navigation = NavigationSystem.create(NavigationConfig.builder()
                .parallelism(1).queueCapacity(8)
                .sharedMesh(adaptive).build())) {
            SharedMeshHandle first = navigation.sharedMesh().plan(SharedMeshRequest.builder(request)
                    .actor("mob-1")
                    .target("player")
                    .worldRevision(1)
                    .currentTick(0)
                    .build());
            SharedMeshHandle second = navigation.sharedMesh().plan(
                    SharedMeshRequest.builder(request)
                            .actor("mob-2")
                            .target("player")
                            .worldRevision(1)
                            .currentTick(1)
                            .build());
            assertTrue(first.plan().join().usable());
            assertTrue(second.plan().join().usable());

            SharedMeshHandle shared = navigation.sharedMesh().plan(
                    SharedMeshRequest.builder(request)
                            .actor("mob-3")
                            .target("player")
                            .worldRevision(1)
                            .currentTick(2)
                            .build());
            assertEquals(SharedMeshSource.SHARED_TARGET_FIELD,
                    shared.source());
            NavigationPlan replay = shared.plan().join();
            assertTrue(replay.usable());
            assertTrue(request.target().distance(replay.target()) < 1.0e-9);
            assertEquals(1, navigation.sharedMesh().status()
                    .regions().promotedRegions());

            first.close();
            second.close();
            shared.close();
        }
    }

    @Test
    void adaptiveThreeDimensionalRouteIsReusedByLiveFlyingFollower(Env env) {
        Instance instance = TestWorlds.loadedFlat(env, 2);
        EntityCreature bee = new EntityCreature(EntityType.BEE);
        Pos start = new Pos(0.5, 45, 0.5);
        Pos target = new Pos(12.5, 49, 5.5);
        bee.setInstance(instance, start).join();
        NavigationProfile profile = NavigationProfile.of(bee);
        NavigationRequest request = NavigationRequest.builder(instance,
                        start, target, bee.getBoundingBox(), profile)
                .maxPathLength(48).nodeSearchRange(48).build();
        SharedMeshPolicy adaptive = SharedMeshPolicy.builder()
                .promotionRequests(2).retentionRequests(1).build();

        try (NavigationSystem navigation = NavigationSystem.create(NavigationConfig.builder()
                .parallelism(1).queueCapacity(8)
                .sharedMesh(adaptive).build())) {
            navigation.sharedMesh().plan(SharedMeshRequest.builder(request)
                    .actor("bee-seed-1")
                    .target("player")
                    .worldRevision(1)
                    .currentTick(0)
                    .build())
                    .plan().join();
            navigation.sharedMesh().plan(SharedMeshRequest.builder(request)
                    .actor("bee-seed-2")
                    .target("player")
                    .worldRevision(1)
                    .currentTick(1)
                    .build())
                    .plan().join();
            SharedMeshHandle shared = navigation.sharedMesh().plan(
                    SharedMeshRequest.builder(request)
                            .actor(bee.getUuid())
                            .target("player")
                            .worldRevision(1)
                            .currentTick(2)
                            .build());
            assertEquals(SharedMeshSource.SHARED_TARGET_FIELD,
                    shared.source());
            NavigationPlan plan = shared.plan().join();
            assertTrue(plan.nodes().stream().anyMatch(node ->
                    node.graphY() != start.blockY()
                            || node.graphZ() != start.blockZ()));
            assertTrue(plan.nodes().stream().allMatch(node ->
                    node.movement() == PathNode.Movement.FLY));

            EntityNavigationController controller = navigation.controller(bee, TestWorlds.MANUAL);
            controller.follow(plan);
            org.junit.jupiter.api.Assertions.assertTimeoutPreemptively(
                    Duration.ofSeconds(5), () -> {
                        for (int tick = 0; tick < 800; tick++) {
                            controller.tick();
                            env.tick();
                            if (controller.state() == NavigationState.COMPLETED) return;
                        }
                    });

            assertEquals(NavigationState.COMPLETED, controller.state());
            assertTrue(bee.getPosition().distance(target) < 1.5,
                    () -> "flying shared follower ended at " + bee.getPosition());
            shared.close();
        }
    }

    @Test
    void systemSnapshotCoversSearchesLatencyAndAdaptiveReuseAtOnce(Env env) {
        Instance instance = TestWorlds.loadedFlat(env, 1);
        NavigationProfile profile =
                NavigationProfile.of(EntityType.ZOMBIE);
        NavigationRequest request = NavigationRequest.builder(instance,
                        new Pos(0.5, 40, 0.5), new Pos(12.5, 40, 0.5),
                        EntityType.ZOMBIE.boundingBox(), profile)
                .maxPathLength(32).build();
        SharedMeshPolicy adaptive = SharedMeshPolicy.builder()
                .promotionRequests(2).retentionRequests(1).build();

        try (NavigationSystem navigation = NavigationSystem.create(NavigationConfig.builder()
                .parallelism(1).queueCapacity(8)
                .sharedMesh(adaptive).build())) {
            NavigationMetricsSnapshot before = navigation.metrics();
            assertEquals(0, before.searches().submitted());

            SharedMeshHandle first = navigation.sharedMesh().plan(SharedMeshRequest.builder(request)
                    .actor("mob-1")
                    .target("player")
                    .worldRevision(1)
                    .currentTick(0)
                    .build());
            SharedMeshHandle second = navigation.sharedMesh().plan(
                    SharedMeshRequest.builder(request)
                            .actor("mob-2")
                            .target("player")
                            .worldRevision(1)
                            .currentTick(1)
                            .build());
            first.plan().join();
            second.plan().join();
            SharedMeshHandle shared = navigation.sharedMesh().plan(
                    SharedMeshRequest.builder(request)
                            .actor("mob-3")
                            .target("player")
                            .worldRevision(1)
                            .currentTick(2)
                            .build());
            shared.plan().join();

            NavigationMetricsSnapshot after = navigation.metrics();
            var sources = after.sharedMesh();
            assertEquals(3, sources.total());
            assertEquals(1, sources.sharedTargetField());
            assertTrue(sources.sharedHitRate() > 0.3
                    && sources.sharedHitRate() < 0.34, sources::toString);
            assertEquals(sources.individualSearch()
                            + sources.parityCertificationSearch()
                            + sources.untrackedFallback(),
                    after.searches().submitted(),
                    "only search-backed dispatches enter the worker pool");
            assertTrue(after.searches().submitted()
                    >= after.searches().terminated());
            assertTrue(after.latency().count()
                    <= after.searches().completed());
            assertTrue(after.latency().maximumMicros() > 0);
            assertTrue(after.latency().p99Micros()
                    >= after.latency().p50Micros());
            assertEquals(1, after.queue().parallelism());
            assertEquals(8, after.queue().queueCapacity(),
                    "the builder's queue bound must be readable from a "
                            + "snapshot, not only known out of band");
            assertEquals(8, navigation.config().queueCapacity());
            assertEquals(0, after.stalePlans());
            assertTrue(after.elapsedSecondsSince(before) >= 0);
            assertEquals(2, after.searches().submitted()
                            - before.searches().submitted(),
                    "counters are cumulative, so a window is a difference");

            first.close();
            second.close();
            shared.close();
        }
    }

    @Test
    void controllerOutcomesAreCountedWithoutRetainingAnyController(Env env) {
        Instance instance = TestWorlds.loadedFlat(env, 1);
        EntityCreature entity = TestWorlds.spawn(instance, EntityType.ZOMBIE,
                new Pos(0.5, 40, 0.5));

        try (NavigationSystem navigation = NavigationSystem.create(NavigationConfig.builder()
                .parallelism(1).queueCapacity(8).controllerDefaults(ControllerConfig.builder().movementPerTick(0.2).build()).build())) {
            EntityNavigationController controller =
                    navigation.controller(entity, TestWorlds.MANUAL);
            controller.moveTo(new Pos(6.5, 40, 0.5));
            org.junit.jupiter.api.Assertions.assertTimeoutPreemptively(
                    Duration.ofSeconds(5), () -> {
                        for (int tick = 0; tick < 600; tick++) {
                            controller.tick();
                            env.tick();
                            if (controller.state()
                                    == NavigationState.COMPLETED) return;
                            if (controller.state()
                                    == NavigationState.COMPUTING) {
                                Thread.sleep(1);
                            }
                        }
                    });
            assertEquals(NavigationState.COMPLETED, controller.state());

            var outcomes = navigation.metrics().controllerOutcomes();
            assertEquals(1, outcomes.completed());
            assertEquals(1, outcomes.total());
            assertEquals(0.0, outcomes.stallRate());
            assertEquals(0.0, outcomes.travelStallRate());
            assertTrue(outcomes.travelling() <= outcomes.total());

            controller.close();
            assertEquals(1, navigation.metrics()
                            .controllerOutcomes().total(),
                    "closing a finished navigation is not a second outcome");

            EntityNavigationController unused = navigation.controller(entity, TestWorlds.MANUAL);
            unused.close();
            assertEquals(1, navigation.metrics()
                            .controllerOutcomes().total(),
                    "a controller that never navigated has no outcome");

            EntityNavigationController abandoned =
                    navigation.controller(entity, TestWorlds.MANUAL);
            abandoned.moveTo(new Pos(9.5, 40, 0.5));
            abandoned.close();
            assertEquals(1, navigation.metrics()
                    .controllerOutcomes().cancelled());

            EntityCreature detached = new EntityCreature(EntityType.ZOMBIE);
            EntityNavigationController orphan = navigation.controller(detached, TestWorlds.MANUAL);
            orphan.moveTo(new Pos(1.5, 40, 1.5));
            assertEquals(NavigationState.FAILED, orphan.state());
            assertEquals(1, navigation.metrics()
                    .controllerOutcomes().failed());
            assertEquals(3, navigation.metrics()
                    .controllerOutcomes().total());
        }
    }

    @Test
    void automaticEntityHandleFollowsMovingTargetAndCleansUpOnRemoval(Env env)
            throws InterruptedException {
        Instance instance = TestWorlds.loadedFlat(env, 2);
        EntityCreature actor = new EntityCreature(EntityType.ZOMBIE);
        EntityCreature seedActorOne = new EntityCreature(EntityType.ZOMBIE);
        EntityCreature seedActorTwo = new EntityCreature(EntityType.ZOMBIE);
        EntityCreature target = new EntityCreature(EntityType.ZOMBIE);
        Pos start = new Pos(0.5, 40, 0.5);
        Pos destination = new Pos(10.5, 40, 0.5);
        actor.setInstance(instance, start).join();
        seedActorOne.setInstance(instance, start).join();
        seedActorTwo.setInstance(instance, start).join();
        target.setInstance(instance, destination).join();
        for (int settle = 0; settle < 5; settle++) env.tick();
        SharedMeshPolicy adaptive = SharedMeshPolicy.builder()
                .promotionRequests(2).retentionRequests(1).build();

        try (NavigationSystem navigation = NavigationSystem.create(NavigationConfig.builder()
                .parallelism(1).queueCapacity(8)
                .sharedMesh(adaptive).build())) {
            SharedMeshPursuit seedOne = new SharedMeshPursuit(navigation, seedActorOne, target, 1, 0, MoveOptions.DEFAULT);
            SharedMeshPursuit seedTwo = new SharedMeshPursuit(navigation, seedActorTwo, target, 1, 1, MoveOptions.DEFAULT);
            for (int tick = 2; tick < 200
                    && navigation.sharedMesh().status().regions()
                    .promotedRegions() == 0; tick++) {
                seedOne.tick(1, tick);
                seedTwo.tick(1, tick);
                env.tick();
                if (navigation.metrics().queue().activeSearches() != 0
                        || navigation.metrics().queue().queuedSearches() != 0) Thread.sleep(1);
            }
            assertEquals(1, navigation.sharedMesh().status()
                    .regions().promotedRegions());

            SharedMeshPursuit automatic = new SharedMeshPursuit(navigation, actor, target, 1, 2, MoveOptions.DEFAULT);
            assertEquals(SharedMeshSource.SHARED_TARGET_FIELD,
                    automatic.source(), navigation.sharedMesh().status()
                            .regions()::toString);
            org.junit.jupiter.api.Assertions.assertTimeoutPreemptively(
                    Duration.ofSeconds(5), () -> {
                        for (int tick = 3; tick < 700; tick++) {
                            automatic.tick(1, tick);
                            env.tick();
                            if (automatic.state()
                                    == NavigationState.COMPLETED) return;
                        }
                    });
            assertEquals(NavigationState.COMPLETED, automatic.state());

            target.refreshPosition(new Pos(12.5, 40, 0.5));
            automatic.tick(1, 701);
            assertEquals(3, navigation.sharedMesh().status().regions().actors(),
                    "moving a target must replace, not duplicate, membership");

            automatic.tick(2, 702);
            assertEquals(SharedMeshSource.INDIVIDUAL_SEARCH,
                    automatic.source(),
                    "a world revision must invalidate and resubmit even when "
                            + "the target remains in the same cell");
            assertEquals(0, navigation.sharedMesh().status().regions()
                    .promotedRegions());

            actor.remove();
            automatic.tick(2, 703);
            assertTrue(automatic.closed());
            assertEquals(2, navigation.sharedMesh().status().regions().actors());
            seedOne.close();
            seedTwo.close();
            assertEquals(0, navigation.sharedMesh().status().regions().actors());
        }
    }

    @Test
    void sharedMeshIsInertUntilTheBuilderOptsIn(Env env) {
        Instance instance = flatInstance(env);
        NavigationRequest request = crossingRequest(instance);

        try (NavigationSystem navigation = NavigationSystem.create(NavigationConfig.builder()
                .parallelism(1).queueCapacity(8).build())) {
            SharedMeshNavigation mesh = navigation.sharedMesh();
            assertFalse(mesh.enabled(),
                    "the mesh must never be reached without an opt-in");

            for (int actor = 0; actor < 4; actor++) {
                SharedMeshHandle handle = mesh.plan(meshRequest(
                        request, "mob-" + actor, actor));
                assertEquals(SharedMeshSource.UNSHARED_SEARCH,
                        handle.source());
                assertTrue(handle.plan().join().usable());
                handle.close();
            }

            SharedMeshStatus status = mesh.status();
            assertEquals(0, status.meshRequests());
            assertEquals(4, status.bypassedRequests());
            assertEquals(0.0, status.sharedHitRate());
            assertEquals(0, status.regions().regions(),
                    () -> "a disabled mesh retained state: " + status);
            assertEquals(4, navigation.metrics()
                    .sharedMesh().unsharedSearch());
        }
    }

    @Test
    void preferringSharedNeverBypassesTheParityGate(Env env) {
        Instance instance = flatInstance(env);
        NavigationRequest request = crossingRequest(instance);

        try (NavigationSystem navigation = NavigationSystem.create(NavigationConfig.builder()
                .parallelism(1).queueCapacity(8)
                .sharedMesh(seeding()).build())) {
            SharedMeshNavigation mesh = navigation.sharedMesh();

            SharedMeshHandle cold = mesh.plan(meshRequest(
                    request, "seed-1", 0));
            assertEquals(SharedMeshSource.INDIVIDUAL_SEARCH,
                    cold.source(),
                    "preferring the mesh cannot conjure an uncertified plan");
            assertTrue(cold.plan().join().usable());
            mesh.plan(meshRequest(request, "seed-2", 1)).plan().join();

            NavigationRequest moved = NavigationRequest.builder(instance,
                            new Pos(0.5000001, 40, 0.5),
                            new Pos(12.5, 40, 0.5),
                            EntityType.ZOMBIE.boundingBox(),
                            NavigationProfile.of(
                                    EntityType.ZOMBIE))
                    .maxPathLength(32).build();
            SharedMeshHandle shifted = mesh.plan(meshRequest(
                    moved, "shifted", 2));
            assertEquals(SharedMeshSource.PARITY_CERTIFICATION_SEARCH,
                    shifted.source(),
                    "a source the mesh holds no certificate for must search");
            assertTrue(shifted.plan().join().usable());
            assertEquals(0, mesh.status().sharedPlans());
            cold.close();
            shifted.close();
        }
    }

    @Test
    void disablingAtRuntimeStopsSharingAndReleasesEveryRegion(Env env) {
        Instance instance = flatInstance(env);
        NavigationRequest request = crossingRequest(instance);

        try (NavigationSystem navigation = NavigationSystem.create(NavigationConfig.builder()
                .parallelism(1).queueCapacity(8)
                .sharedMesh(seeding()).build())) {
            SharedMeshNavigation mesh = navigation.sharedMesh();
            mesh.plan(meshRequest(request, "seed-1", 0)).plan().join();
            mesh.plan(meshRequest(request, "seed-2", 1)).plan().join();
            assertEquals(SharedMeshSource.SHARED_TARGET_FIELD,
                    mesh.plan(meshRequest(request, "shared", 2)).source());
            assertEquals(1, mesh.status().regions().promotedRegions());

            mesh.disable();

            assertFalse(mesh.enabled());
            assertEquals(0, mesh.status().regions().regions(),
                    "disabling must release every retained region");
            SharedMeshHandle switched = mesh.plan(meshRequest(
                    request, "shared", 3));
            assertEquals(SharedMeshSource.UNSHARED_SEARCH,
                    switched.source(),
                    "the same call site must stop reaching the mesh");
            assertTrue(switched.plan().join().usable());

            mesh.enable();

            assertTrue(mesh.enabled());
            SharedMeshHandle restarted = mesh.plan(meshRequest(
                    request, "shared", 4));
            assertEquals(SharedMeshSource.INDIVIDUAL_SEARCH,
                    restarted.source(),
                    "re-enabling starts cold, not from released regions");
            assertTrue(restarted.plan().join().usable());
            switched.close();
            restarted.close();
        }
    }

    @Test
    void meshApiReachesTheSamePlanAsTheRawCoordinator(Env env) {
        Instance instance = flatInstance(env);
        NavigationRequest request = crossingRequest(instance);

        try (NavigationSystem navigation = NavigationSystem.create(NavigationConfig.builder()
                .parallelism(1).queueCapacity(8)
                .sharedMesh(seeding()).build());
             AsyncEntityPathfindingService service =
                     new AsyncEntityPathfindingService(1, 8)) {
            NavigationPlan throughMesh =
                    AdaptiveMeshTestSupport.promoteAndReplayThroughMesh(
                            navigation.sharedMesh(), request);
            NavigationPlan throughCoordinator =
                    AdaptiveMeshTestSupport.promoteAndReplay(service, request);

            assertTrue(NavigationPlanParity.semanticallyEquivalent(
                            throughCoordinator, throughMesh),
                    () -> "facade=" + throughMesh.nodes()
                            + " coordinator=" + throughCoordinator.nodes());
            assertEquals(2, navigation.metrics().searches().submitted(),
                    "the replayed request must not have searched");
        }
    }

    private static Instance flatInstance(Env env) {
        Instance instance = TestWorlds.loadedFlat(env, 1);
        return instance;
    }

    private static NavigationRequest crossingRequest(Instance instance) {
        return NavigationRequest.builder(instance,
                        new Pos(0.5, 40, 0.5), new Pos(12.5, 40, 0.5),
                        EntityType.ZOMBIE.boundingBox(),
                        NavigationProfile.of(
                                EntityType.ZOMBIE))
                .maxPathLength(32).build();
    }

    private static SharedMeshPolicy seeding() {
        return SharedMeshPolicy.builder()
                .promotionRequests(2).retentionRequests(1).build();
    }

    private static SharedMeshRequest meshRequest(
            NavigationRequest request, Object actorKey, long tick) {
        return SharedMeshRequest.builder(request)
                .actor(actorKey).target("player")
                .worldRevision(1).currentTick(tick).build();
    }

    @Test
    void controllerConfigAppliesEverySetting(Env env) {
        Instance instance = TestWorlds.loadedFlat(env, 1);
        EntityCreature mob = TestWorlds.spawn(instance, EntityType.ZOMBIE,
                new Pos(0.5, 41, 0.5));
        mob.setNoGravity(true);
        env.tick();

        NavigationProfile flying = NavigationProfile.of(EntityType.ZOMBIE)
                .toBuilder().mode(NavigationMode.FLYING).build();
        List<NavigationEvent> computed = new CopyOnWriteArrayList<>();
        try (NavigationSystem navigation = NavigationSystem.create(NavigationConfig.builder()
                .parallelism(1).queueCapacity(8).build())) {
            navigation.eventNode().addListener(
                    PathComputedEvent.class, computed::add);
            EntityNavigationController controller = navigation.controller(mob, ControllerConfig.builder().autoTick(false)
                    .profile(flying)
                    .movementPerTick(0.3)
                    .executionMode(MovementExecutionMode.DIRECT_COLLISION)
                    .startNodeRandom(new SplittableRandom(7))
                    .build());
            controller.moveTo(new Pos(8.5, 43, 0.5));
            TestWorlds.awaitRoute(env, controller);

            assertTrue(controller.nodes().stream()
                            .allMatch(node -> node.movement()
                                    == PathNode.Movement.FLY),
                    "the fixed profile planned the route: "
                            + controller.nodes());
            assertFalse(computed.isEmpty(),
                    "a built controller reports to the system's event node");
            Pos before = mob.getPosition();
            controller.tick();
            assertTrue(mob.getPosition().distance(before) > 0,
                    "direct execution moved the entity itself");
            assertTrue(mob.getPosition().distance(before) <= 0.3 + 1.0e-9,
                    "at the configured speed");
            assertEquals(0, mob.getVelocity().length(), 1.0e-9,
                    "direct execution leaves no velocity behind");
            controller.close();
        } finally {
            mob.remove();
        }
    }

    @Test
    void controllerConfigRejectsInvalidSettings(Env env) {
        Instance instance = TestWorlds.loadedFlat(env, 0);
        EntityCreature mob = TestWorlds.spawn(instance, EntityType.ZOMBIE,
                new Pos(0.5, 40, 0.5));
        try (NavigationSystem navigation = NavigationSystem.create()) {
            assertThrows(IllegalArgumentException.class,
                    () -> navigation.controller(null));
            assertThrows(IllegalArgumentException.class,
                    () -> navigation.controller(mob, null));
            ControllerConfig.Builder builder = ControllerConfig.builder();
            assertThrows(IllegalArgumentException.class,
                    () -> builder.profile(null));
            assertThrows(IllegalArgumentException.class,
                    () -> builder.reachRange(-1));
            assertThrows(IllegalArgumentException.class,
                    () -> builder.movementPerTick(0));
            assertThrows(IllegalArgumentException.class,
                    () -> builder.movementPerTick(Double.NaN));
            assertThrows(IllegalArgumentException.class,
                    () -> builder.executionMode(null));
            assertThrows(IllegalArgumentException.class,
                    () -> builder.startNodeRandom(null));
        } finally {
            mob.remove();
        }
    }

    @Test
    void idleControllersDoNotSlowDownOrAllocateOnBlockChangeNotifications(Env env) {
        Instance instance = TestWorlds.loadedFlat(env, 1);
        List<EntityCreature> idleMobs = new ArrayList<>(1_000);
        List<EntityNavigationController> idleControllers = new ArrayList<>(1_000);
        try (NavigationSystem navigation = NavigationSystem.create(NavigationConfig.builder()
                .parallelism(1).queueCapacity(8).build())) {
            for (int i = 0; i < 1_000; i++) {
                EntityCreature mob = new EntityCreature(EntityType.ZOMBIE);
                idleMobs.add(mob);
                idleControllers.add(navigation.controller(mob, TestWorlds.MANUAL));
            }
            assertEquals(0, navigation.activeBlockChangeControllers(),
                    "idle controllers must not be scanned on block changes");

            Point edit = new Vec(6, 40, 0);
            List<Point> batch = List.of(edit, new Vec(6, 41, 0), new Vec(6, 42, 0));

            // Warm up before measuring elapsed time and allocations.
            for (int i = 0; i < 1_000; i++) {
                navigation.notifyBlockChanged(instance, edit);
                navigation.notifyBlocksChanged(instance, batch);
            }

            long beforeBytes = allocatedBytes();
            long startNanos = System.nanoTime();
            for (int i = 0; i < 1_000; i++) {
                navigation.notifyBlockChanged(instance, edit);
            }
            for (int i = 0; i < 1_000; i++) {
                navigation.notifyBlocksChanged(instance, batch);
            }
            long elapsedMillis = Duration.ofNanos(System.nanoTime() - startNanos).toMillis();
            long allocated = allocatedBytes() - beforeBytes;

            assertEquals(0, navigation.activeBlockChangeControllers());
            assertTrue(elapsedMillis < 500,
                    () -> "2,000 idle notifications took " + elapsedMillis + " ms");
            if (beforeBytes >= 0) {
                assertTrue(allocated < 65_536,
                        () -> "2,000 idle notifications allocated " + allocated + " bytes");
            }
            for (EntityNavigationController controller : idleControllers) {
                assertEquals(NavigationState.IDLE, controller.state());
            }
        } finally {
            idleControllers.forEach(EntityNavigationController::close);
            idleMobs.forEach(EntityCreature::remove);
        }
    }

    @Test
    void batchBlockChangesNotifyOnlyAffectedActiveControllerInMatchingInstance(Env env) {
        Instance worldA = TestWorlds.loadedFlat(env, 1);
        Instance worldB = TestWorlds.loadedFlat(env, 1);
        EntityCreature mobA = TestWorlds.spawn(worldA, EntityType.ZOMBIE, new Pos(0.5, 40, 0.5));
        EntityCreature mobB = TestWorlds.spawn(worldB, EntityType.ZOMBIE, new Pos(0.5, 40, 0.5));
        List<EntityNavigationController> idleControllers = new ArrayList<>(1_000);
        try (NavigationSystem navigation = NavigationSystem.create(NavigationConfig.builder()
                .parallelism(1).queueCapacity(16).build())) {
            for (int i = 0; i < 1_000; i++) {
                idleControllers.add(navigation.controller(new EntityCreature(EntityType.ZOMBIE), TestWorlds.MANUAL));
            }
            assertEquals(0, navigation.activeBlockChangeControllers());

            List<EntityNavigationController> blockChangeReplanners = new CopyOnWriteArrayList<>();
            navigation.eventNode().addListener(RouteReplanEvent.class, event -> {
                if (event.reason() == RouteReplanEvent.Reason.BLOCK_CHANGE) {
                    blockChangeReplanners.add(event.controller());
                }
            });

            EntityNavigationController controllerA = navigation.controller(mobA, TestWorlds.MANUAL);
            EntityNavigationController controllerB = navigation.controller(mobB, TestWorlds.MANUAL);
            controllerA.moveTo(new Pos(12.5, 40, 0.5));
            controllerB.moveTo(new Pos(12.5, 40, 0.5));
            assertEquals(2, navigation.activeBlockChangeControllers());

            TestWorlds.awaitRoute(env, controllerA);
            TestWorlds.awaitRoute(env, controllerB);
            int generationA = controllerA.generation();
            int generationB = controllerB.generation();

            List<Point> batch = new ArrayList<>(200);
            for (int i = 0; i < 100; i++) {
                batch.add(new Vec(40 + i, 40, 40)); // far from route
            }
            for (int y = 40; y < 43; y++) {
                worldA.setBlock(6, y, 0, Block.STONE);
                batch.add(new Vec(6, y, 0)); // crosses controllerA's route
            }
            for (int i = 0; i < 97; i++) {
                batch.add(new Vec(6, 40, 20 + i));
            }

            navigation.notifyBlocksChanged(worldA, batch);
            controllerA.tick();
            controllerB.tick();
            env.tick();

            assertEquals(generationA + 1, controllerA.generation(),
                    "affected active controller in worldA must replan once for the batch");
            assertEquals(generationB, controllerB.generation(),
                    "active controller in worldB must not be notified for worldA edits");
            assertEquals(List.of(controllerA), blockChangeReplanners);

            // Reaching a terminal state removes the controller from active tracking.
            TestWorlds.tickUntil(env, controllerA,
                    () -> controllerA.state() == NavigationState.COMPLETED,
                    () -> "controllerA never completed: " + controllerA.state());
            assertEquals(1, navigation.activeBlockChangeControllers());

            controllerB.close();
            assertEquals(0, navigation.activeBlockChangeControllers());
        } finally {
            idleControllers.forEach(EntityNavigationController::close);
            mobA.remove();
            mobB.remove();
        }
    }

    @Test
    void closingControllerImmediatelyRemovesItFromActiveBlockChangeTracking(Env env) {
        Instance instance = TestWorlds.loadedFlat(env, 1);
        EntityCreature mob = TestWorlds.spawn(instance, EntityType.ZOMBIE, new Pos(0.5, 40, 0.5));
        try (NavigationSystem navigation = NavigationSystem.create(NavigationConfig.builder()
                .parallelism(1).queueCapacity(8).build())) {
            EntityNavigationController controller = navigation.controller(mob, TestWorlds.MANUAL);
            assertEquals(0, navigation.activeBlockChangeControllers());

            controller.moveTo(new Pos(12.5, 40, 0.5));
            assertEquals(1, navigation.activeBlockChangeControllers());

            controller.close();
            assertEquals(0, navigation.activeBlockChangeControllers(),
                    "close() must immediately remove controller from active tracking");

            // Reusing the controller re-registers it, and closing removes it again.
            controller.moveTo(new Pos(8.5, 40, 0.5));
            assertEquals(1, navigation.activeBlockChangeControllers());
            controller.close();
            assertEquals(0, navigation.activeBlockChangeControllers());
        } finally {
            mob.remove();
        }
    }

    @Test
    void acceptPendingDiscardsResultComputedForPreviousInstance(Env env) {
        Instance worldA = TestWorlds.loadedFlat(env, 1);
        Instance worldB = TestWorlds.loadedFlat(env, 1);
        EntityCreature mob = TestWorlds.spawn(worldA, EntityType.ZOMBIE, new Pos(0.5, 40, 0.5));
        List<CompletableFuture<PathResult>> searches = new ArrayList<>();
        List<NavigationRequest> submittedRequests = new ArrayList<>();
        List<NavigationEvent> computedEvents = new CopyOnWriteArrayList<>();
        EntityNavigationController controller = new EntityNavigationController(
                mob,
                ControllerConfig.builder().autoTick(false).build(),
                new NavigationMetrics(),
                (key, request, priority) -> {
                    submittedRequests.add(request);
                    CompletableFuture<PathResult> future = new CompletableFuture<>();
                    searches.add(future);
                    return future;
                },
                new ControllerSchedulingOptions(8, 1, 600, 20));
        controller.eventSink(new NavigationEventSink() {
            @Override
            public boolean listening(Class<? extends NavigationEvent> type) {
                return type == PathComputedEvent.class;
            }

            @Override
            public void emit(NavigationEvent event) {
                computedEvents.add(event);
            }
        });
        try {
            controller.moveTo(new Pos(8.5, 40, 0.5));
            assertEquals(1, searches.size());
            assertEquals(worldA, submittedRequests.getFirst().blocks());
            assertEquals(NavigationState.COMPUTING, controller.state());

            // Entity moves to a different instance while the worldA search is in flight.
            mob.setInstance(worldB, new Pos(0.5, 40, 0.5)).join();

            List<PathNode> worldANodes = List.of(
                    new PathNode(0.5, 40, 0.5, PathNode.Movement.WALK, 0, 40, 0),
                    new PathNode(4.5, 40, 0.5, PathNode.Movement.WALK, 4, 40, 0),
                    new PathNode(8.5, 40, 0.5, PathNode.Movement.WALK, 8, 40, 0));
            searches.getFirst().complete(new PathResult(
                    PathStatus.FOUND, worldANodes, 3, 12, List.of(), PathStop.REACHED));

            controller.tick();

            assertTrue(controller.nodes().isEmpty(),
                    "in-flight search from previous instance must be discarded");
            assertEquals(NavigationState.COMPUTING, controller.state());
            assertTrue(computedEvents.isEmpty(),
                    "discarded cross-instance search must not emit PathComputedEvent");
            assertEquals(2, searches.size(),
                    "discarding a stale cross-instance result must trigger a fresh search");
            assertEquals(worldB, submittedRequests.get(1).blocks(),
                    "replacement search must target the new instance");
        } finally {
            controller.close();
            if (!mob.isRemoved()) mob.remove();
        }
    }

    @Test
    void batchBlockChangesOnShortRouteDistinguishMissesAndHits(Env env) {
        Instance instance = TestWorlds.loadedFlat(env, 1);
        EntityCreature mob = TestWorlds.spawn(instance, EntityType.ZOMBIE, new Pos(0.5, 40, 0.5));
        try (NavigationSystem navigation = NavigationSystem.create(NavigationConfig.builder()
                .parallelism(1).queueCapacity(8).build())) {
            EntityNavigationController controller = navigation.controller(mob, TestWorlds.MANUAL);
            controller.moveTo(new Pos(10.5, 40, 0.5));
            TestWorlds.awaitRoute(env, controller);
            assertTrue(controller.nodes().size() > 1 && controller.nodes().size() < 32,
                    () -> "expected short (<32) route, got " + controller.nodes().size());

            int generation = controller.generation();

            // Multi-block batch well outside the route envelope (RandomAccess list).
            List<Point> missBatch = List.of(
                    new Vec(40, 40, 40),
                    new Vec(41, 40, 40),
                    new Vec(-20, 40, -20),
                    new Vec(5, 55, 0));
            navigation.notifyBlocksChanged(instance, missBatch);
            controller.tick();
            assertEquals(generation, controller.generation(),
                    "non-overlapping batch on a <32-node route must not trigger replan");

            // Non-RandomAccess collection that misses completely.
            LinkedList<Point> linkedMiss = new LinkedList<>(missBatch);
            navigation.notifyBlocksChanged(instance, linkedMiss);
            controller.tick();
            assertEquals(generation, controller.generation(),
                    "non-RandomAccess miss batch must not trigger replan");

            // Multi-block batch whose final entry crosses the short route.
            List<Point> hitBatch = new ArrayList<>(missBatch);
            hitBatch.add(new Vec(5, 40, 0));
            navigation.notifyBlocksChanged(instance, hitBatch);
            controller.tick();
            assertEquals(generation + 1, controller.generation(),
                    "overlapping batch on a <32-node route must trigger replan");

            controller.close();
        } finally {
            mob.remove();
        }
    }

    private static long allocatedBytes() {
        var bean = ManagementFactory.getThreadMXBean();
        if (bean instanceof com.sun.management.ThreadMXBean sun
                && sun.isThreadAllocatedMemorySupported()) {
            return sun.getCurrentThreadAllocatedBytes();
        }
        return -1;
    }
}

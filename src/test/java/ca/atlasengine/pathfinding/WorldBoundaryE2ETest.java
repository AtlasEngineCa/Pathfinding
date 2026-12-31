package ca.atlasengine.pathfinding;

import ca.atlasengine.pathfinding.event.RouteReplanEvent;
import ca.atlasengine.pathfinding.profile.NavigationProfile;
import ca.atlasengine.pathfinding.result.PathNode;
import ca.atlasengine.pathfinding.result.PathResult;
import ca.atlasengine.pathfinding.result.PathStatus;
import ca.atlasengine.pathfinding.result.PathStop;
import ca.atlasengine.pathfinding.search.NavigationRequest;
import net.minestom.server.coordinate.ChunkRange;
import net.minestom.server.coordinate.Pos;
import net.minestom.server.coordinate.Vec;
import net.minestom.server.entity.EntityCreature;
import net.minestom.server.entity.EntityType;
import net.minestom.server.instance.Instance;
import net.minestom.server.instance.block.Block;
import net.minestom.testing.Env;
import net.minestom.testing.EnvTest;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Where navigation meets the edges of the world it is given: chunks that are
 * not loaded, other instances, and edits made off the ticking thread.
 */
@EnvTest
class WorldBoundaryE2ETest {
    @Test
    void openingPassageRestartsExhaustedRoute(Env env) {
        Instance instance = TestWorlds.loadedFlat(env, 1);
        for (int x = -2; x <= 4; x++) {
            for (int z = -2; z <= 2; z++) {
                if (x != -2 && x != 4 && Math.abs(z) != 2) continue;
                for (int y = 40; y <= 44; y++) instance.setBlock(x, y, z, Block.STONE);
            }
        }
        EntityCreature mob = TestWorlds.spawn(instance, EntityType.ZOMBIE, new Pos(0.5, 40, 0.5));
        try (NavigationSystem navigation = NavigationSystem.create()) {
            navigation.watchBlockChanges(instance);
            AtomicInteger changes = new AtomicInteger();
            navigation.eventNode().addListener(RouteReplanEvent.class, e -> {
                if (e.reason() == RouteReplanEvent.Reason.BLOCK_CHANGE) changes.incrementAndGet();
            });
            EntityNavigationController controller = navigation.controller(mob, TestWorlds.MANUAL);
            controller.moveTo(new Vec(10.5, 40, 0.5));
            TestWorlds.tickUntil(env, controller, controller::targetUnreachable,
                    () -> "never exhausted the enclosed route: " + controller.state());
            instance.setBlock(4, 40, 0, Block.AIR);
            instance.setBlock(4, 41, 0, Block.AIR);
            TestWorlds.tickUntil(env, controller, () -> controller.state() == NavigationState.COMPLETED,
                    () -> "never walked through the opening: " + controller.state());
            assertEquals(1, changes.get());
        } finally {
            mob.remove();
        }
    }

    @Test
    void editInvalidatesFinishedSearchBeforeFirstTick(Env env) {
        PursuitHarness.SearchGate gate = new PursuitHarness.SearchGate();
        Instance instance = PursuitHarness.loadedGatedFlatInstance(env, gate);
        EntityCreature mob = TestWorlds.spawn(instance, EntityType.ZOMBIE, new Pos(0.5, 40, 0.5));
        try (NavigationSystem navigation = NavigationSystem.create()) {
            navigation.watchBlockChanges(instance);
            EntityNavigationController controller = navigation.controller(mob, TestWorlds.MANUAL);
            controller.moveTo(new Vec(10.5, 40, 0.5));
            gate.land(navigation);
            int initial = controller.generation();
            for (int y = 40; y <= 42; y++) instance.setBlock(4, y, 0, Block.STONE);
            try {
                controller.tick();
                assertTrue(controller.nodes().isEmpty(), "the pre-edit result was published");
                assertEquals(initial + 1, controller.generation());
            } finally {
                gate.openPermanently();
            }
            TestWorlds.tickUntil(env, controller, () -> controller.state() == NavigationState.COMPLETED,
                    () -> "never detoured around the new wall: " + controller.state());
        } finally {
            mob.remove();
        }
    }

    @ParameterizedTest
    @CsvSource({
            "FOUND, 16, 8, false",
            "FOUND, 16, 0, true",
            "FOUND, 0, 4, true",
            "PARTIAL, 31, 6, true"
    })
    void longRouteEditChecksIncludeLiveEntryAndPartialTail(PathStatus status, int x, int z,
                                                           boolean relevant, Env env) {
        Instance instance = TestWorlds.loadedFlat(env, 2);
        EntityCreature mob = TestWorlds.spawn(instance, EntityType.ZOMBIE, new Pos(0.5, 40, 0.5));
        try (NavigationSystem navigation = NavigationSystem.create()) {
            EntityNavigationController controller = navigation.controller(mob, TestWorlds.MANUAL);
            var nodes = java.util.stream.IntStream.range(0, 32)
                    .mapToObj(i -> new PathNode(i + 0.5, 40, 0.5, PathNode.Movement.WALK, i, 40, 0))
                    .toList();
            controller.follow(new NavigationPlan(mob.getPosition(), new Vec(31.5, 40, 12.5), mob.getBoundingBox(), NavigationProfile.of(mob),
                new PathResult(status, nodes, 0, 0, List.of(), status == PathStatus.FOUND ? PathStop.REACHED : PathStop.NOT_SEARCHED)));
            mob.teleport(new Pos(0.5, 40, 8.5)).join();
            int initial = controller.generation();
            controller.onBlockChanged(new Vec(x, 40, z));
            assertEquals(initial + (relevant ? 1 : 0), controller.generation());
        } finally {
            mob.remove();
        }
    }

    @ParameterizedTest
    @CsvSource({
            "0.6, 2.9, 42, 0, true",   // headroom
            "0.4, 0.5, 42, 0, false",  // the same ceiling clears a small mob
            "0.4, 0.5, 39, 0, true",   // support under the small mob
            "3.2, 1.0, 40, 2, true",   // intersects the wide mob's side
            "0.4, 0.5, 40, 2, false"
    })
    void sparseRouteEditsRespectBodyAndFooting(double width, double height, int y,
                                              int z, boolean relevant, Env env) {
        Instance instance = TestWorlds.loadedFlat(env, 1);
        EntityCreature mob = TestWorlds.spawn(instance, EntityType.ZOMBIE, new Pos(0.5, 40, 0.5));
        mob.setBoundingBox(width, height, width);
        try (NavigationSystem navigation = NavigationSystem.create()) {
            EntityNavigationController controller = navigation.controller(mob, TestWorlds.MANUAL);
            Vec target = new Vec(12.5, 40, 0.5);
            controller.follow(new NavigationPlan(mob.getPosition(), target, mob.getBoundingBox(), NavigationProfile.of(mob),
                new PathResult(PathStatus.FOUND, List.of(new PathNode(0.5, 40, 0.5, PathNode.Movement.WALK, 0, 40, 0),
                            new PathNode(12.5, 40, 0.5, PathNode.Movement.WALK, 12, 40, 0)), 0, 0, List.of(), PathStop.REACHED)));
            int initial = controller.generation();
            navigation.notifyBlockChanged(instance, new Vec(10, 42, 5));
            controller.tick();
            assertEquals(initial, controller.generation());
            navigation.notifyBlockChanged(instance, new Vec(10, y, z));
            controller.tick();
            assertEquals(initial + (relevant ? 1 : 0), controller.generation());
        } finally {
            mob.remove();
        }
    }

    @ParameterizedTest
    @CsvSource({
            "12, 12, 0.6, 10, 2, false",
            "-12, 12, 0.6, -10, 2, false",
            "12, -12, 0.6, 10, -2, false",
            "-12, -12, 0.6, -10, -2, false",
            "12, 12, 0.6, 10, 10, true",
            "12, 12, 0.6, 12, 12, true",
            "12, 12, 0.6, 8, 4, false",
            "12, 12, 3.2, 8, 4, true",
            "12, 6, 0.6, 10, 5, true",
            "12, 6, 0.6, 10, 1, false"
    })
    void diagonalRouteReactsToEditsAlongItsCorridor(int endX, int endZ, double width,
                                                     int editX, int editZ, boolean relevant, Env env) {
        Instance instance = TestWorlds.loadedFlat(env, 1);
        Pos start = new Pos(0.5, 40, 0.5);
        EntityCreature mob = TestWorlds.spawn(instance, EntityType.ZOMBIE, start);
        mob.setBoundingBox(width, 1.9, width);
        try (NavigationSystem navigation = NavigationSystem.create()) {
            navigation.watchBlockChanges(instance);
            EntityNavigationController controller = navigation.controller(mob, TestWorlds.MANUAL);
            PathNode end = new PathNode(endX + 0.5, 40, endZ + 0.5, PathNode.Movement.WALK,
                    endX, 40, endZ);
            controller.follow(new NavigationPlan(start, end.asVec(), mob.getBoundingBox(), NavigationProfile.of(mob),
                new PathResult(PathStatus.FOUND, List.of(new PathNode(start.x(), start.y(), start.z(), PathNode.Movement.WALK,
                            0, 40, 0), end), 0, 0, List.of(), PathStop.REACHED)));
            int before = controller.generation();
            instance.setBlock(editX, 40, editZ, Block.STONE);
            controller.tick();
            assertEquals(before + (relevant ? 1 : 0), controller.generation());
        } finally {
            mob.remove();
        }
    }

    @Test
    void unloadedTerrainIsAWallRatherThanAFailedSearch(Env env) throws Exception {
        Instance instance = env.createFlatInstance();
        instance.loadChunk(0, 0).join();
        EntityCreature mob = TestWorlds.spawn(instance, EntityType.ZOMBIE,
                new Pos(8.5, 40, 8.5));
        env.tick();
        Vec beyondLoaded = new Vec(40.5, 40, 8.5);

        try (NavigationSystem navigation = NavigationSystem.create(NavigationConfig.builder()
                .parallelism(1).queueCapacity(8).build())) {
            NavigationPlan direct = navigation.plan(NavigationRequest.builder(
                            instance, mob.getPosition(), beyondLoaded,
                            mob.getBoundingBox(),
                            NavigationProfile.of(mob)).build())
                    .get(10, TimeUnit.SECONDS);
            assertEquals(PathStatus.PARTIAL, direct.status(),
                    "a search reaching unloaded chunks ends short of them");
            assertEquals(PathStop.TERRAIN_UNLOADED, direct.stop(),
                    "unloaded terrain is not proof the target is unreachable");

            EntityNavigationController controller = navigation.controller(mob, TestWorlds.MANUAL);
            controller.moveTo(beyondLoaded);
            for (int i = 0; i < 200; i++) {
                controller.tick();
                env.tick();
            }
            assertNotEquals(NavigationState.FAILED, controller.state());
            assertTrue(mob.getPosition().x() > 14,
                    "the mob walked to the edge of loaded terrain, at "
                            + mob.getPosition());
            assertEquals(0, navigation.metrics().searches().failed(),
                    "no search threw");
            assertTrue(controller.targetUnreachable());
            assertEquals(PathStop.TERRAIN_UNLOADED, controller.routeStop(),
                    "the caller can tell an unloaded edge from a dead end");

            // Once the terrain loads, asking again finishes the journey.
            for (int chunkX = 1; chunkX <= 3; chunkX++) {
                instance.loadChunk(chunkX, 0).join();
            }
            controller.moveTo(beyondLoaded);
            TestWorlds.tickUntil(env, controller,
                    () -> controller.state() == NavigationState.COMPLETED,
                    () -> "never arrived once loaded: " + controller.state()
                            + " at " + mob.getPosition());
        } finally {
            mob.remove();
        }
    }

    @Test
    void anEditInAnotherInstanceLeavesRoutesAlone(Env env) {
        Instance first = env.createFlatInstance();
        Instance second = env.createFlatInstance();
        ChunkRange.chunksInRange(0, 0, 1, (x, z) -> {
            first.loadChunk(x, z).join();
            second.loadChunk(x, z).join();
        });
        EntityCreature mob = TestWorlds.spawn(first, EntityType.ZOMBIE,
                new Pos(0.5, 40, 0.5));
        env.tick();

        try (NavigationSystem navigation = NavigationSystem.create(NavigationConfig.builder()
                .parallelism(1).queueCapacity(8).build())) {
            navigation.watchBlockChanges(second);
            EntityNavigationController controller = navigation.controller(mob, TestWorlds.MANUAL);
            controller.moveTo(new Vec(12.5, 40, 0.5));
            TestWorlds.awaitRoute(env, controller);
            int before = controller.generation();

            // The same coordinates as the route, in a different world.
            for (int y = 40; y < 43; y++) second.setBlock(6, y, 0, Block.STONE);
            for (int i = 0; i < 5; i++) {
                controller.tick();
                env.tick();
            }
            assertEquals(before, controller.generation(),
                    "a route is only replanned for its own instance");
            controller.close();
        } finally {
            mob.remove();
        }
    }

    @Test
    void anEditOffTheTickThreadReplansOnIt(Env env) throws Exception {
        Instance instance = TestWorlds.loadedFlat(env, 1);
        EntityCreature mob = TestWorlds.spawn(instance, EntityType.ZOMBIE,
                new Pos(0.5, 40, 0.5));
        env.tick();

        List<Thread> replanThreads = new CopyOnWriteArrayList<>();
        try (NavigationSystem navigation = NavigationSystem.create(NavigationConfig.builder()
                .parallelism(1).queueCapacity(8).build())) {
            navigation.eventNode().addListener(RouteReplanEvent.class, e -> {
                if (e.reason() == RouteReplanEvent.Reason.BLOCK_CHANGE) {
                    replanThreads.add(Thread.currentThread());
                }
            });
            EntityNavigationController controller = navigation.controller(mob, TestWorlds.MANUAL);
            controller.moveTo(new Vec(12.5, 40, 0.5));
            TestWorlds.awaitRoute(env, controller);

            Thread editor = Thread.ofPlatform().start(() ->
                    navigation.notifyBlockChanged(instance, new Vec(6, 40, 0)));
            editor.join();
            assertTrue(replanThreads.isEmpty(),
                    "nothing is replanned on the editing thread");

            controller.tick();
            assertEquals(List.of(Thread.currentThread()), replanThreads,
                    "the replan is announced by the tick that performs it");
            controller.close();
        } finally {
            mob.remove();
        }
    }
}

package ca.atlasengine.pathfinding;

import ca.atlasengine.pathfinding.internal.movement.NavigationRequestFactory;
import ca.atlasengine.pathfinding.metrics.NavigationMetrics;
import ca.atlasengine.pathfinding.profile.BuiltinNavigationProfiles;
import ca.atlasengine.pathfinding.result.PathNode;
import ca.atlasengine.pathfinding.result.PathResult;
import ca.atlasengine.pathfinding.result.PathStatus;
import net.minestom.server.coordinate.Pos;
import net.minestom.server.entity.EntityCreature;
import net.minestom.server.entity.EntityType;
import net.minestom.server.instance.Instance;
import net.minestom.testing.Env;
import net.minestom.testing.EnvTest;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Tick-thread block reads next to the edge of the loaded area. Reading an
 * unloaded chunk through {@code Instance#getBlock} throws, so every read a
 * follower or a chase target makes there has to treat it as terrain instead.
 */
@EnvTest
class UnloadedTerrainFollowTest {
    @Test
    void aTargetStandingAgainstUnloadedTerrainStillHasASupportedPosition(Env env) {
        Instance instance = env.createFlatInstance();
        instance.loadChunk(0, 0).join();
        // The footprint reaches into the unloaded chunk west of this one.
        EntityCreature target = TestWorlds.spawn(instance, EntityType.ZOMBIE, new Pos(0.2, 40, 8.5));
        try {
            for (int tick = 0; tick < 5 && !target.isOnGround(); tick++) env.tick();
            assertTrue(target.isOnGround(), "the fixture needs a grounded target");

            assertEquals(new Pos(0.5, 40, 8.5).asVec(),
                    assertDoesNotThrow(() -> EntityTargets.supportedPosition(target)).asVec(),
                    "the loaded block under the target supports it");
        } finally {
            target.remove();
        }
    }

    @Test
    void aRouteWhoseChunkUnloadedIsWalkedIntoWithoutThrowing(Env env) {
        for (EntityType type : List.of(EntityType.ZOMBIE, EntityType.VILLAGER, EntityType.SPIDER)) {
            Instance instance = env.createFlatInstance();
            instance.loadChunk(0, 0).join();
            instance.loadChunk(1, 0).join();
            EntityCreature mob = TestWorlds.spawn(instance, type, new Pos(12.5, 40, 8.5));
            try (NavigationSystem navigation = NavigationSystem.builder()
                    .parallelism(1).queueCapacity(8).build()) {
                env.tick();
                EntityNavigationController controller = navigation.controller(mob);
                List<PathNode> route = route();
                controller.follow(new NavigationPlan(mob.getPosition(), new Pos(20.5, 40, 8.5),
                        mob.getBoundingBox(), BuiltinNavigationProfiles.forEntity(mob),
                        PathStatus.FOUND, route, route.size(), 0, List.of()));
                instance.unloadChunk(1, 0);

                assertDoesNotThrow(() -> {
                    for (int tick = 0; tick < 80; tick++) {
                        controller.tick();
                        env.tick();
                    }
                }, () -> type + " walked a stale route into unloaded terrain");
                controller.close();
            } finally {
                if (!mob.isRemoved()) mob.remove();
            }
        }
    }

    @Test
    void aReplanSplicedOntoANodeInAnUnloadedChunkStillSubmits(Env env) {
        Instance instance = env.createFlatInstance();
        instance.loadChunk(0, 0).join();
        instance.loadChunk(1, 0).join();
        EntityCreature mob = TestWorlds.spawn(instance, EntityType.ZOMBIE, new Pos(12.5, 40, 8.5));
        List<CompletableFuture<PathResult>> searches = new ArrayList<>();
        EntityNavigationController controller = new EntityNavigationController(mob,
                new NavigationMetrics(), BuiltinNavigationProfiles.forEntity(mob), 0.18, false,
                MovementExecutionMode.PHYSICS_VELOCITY, 0,
                NavigationRequestFactory.entityRandomOrNull(mob),
                (key, request, priority) -> {
                    CompletableFuture<PathResult> search = new CompletableFuture<>();
                    searches.add(search);
                    return search;
                },
                new ControllerSchedulingOptions(1, 1, 600, 20));
        try {
            controller.moveTo(new Pos(20.5, 40, 8.5));
            // A search this slow makes the next replan start from a node well ahead of the mob.
            for (int tick = 0; tick < 20; tick++) controller.tick();
            searches.getFirst().complete(new PathResult(PathStatus.FOUND, route(), 0, 0));
            controller.tick();
            assertEquals(NavigationState.FOLLOWING, controller.state());
            instance.unloadChunk(1, 0);

            assertDoesNotThrow(controller::recomputePath,
                    "the node a replan starts from can lie in a chunk that has since unloaded");
            assertEquals(2, searches.size(), "the replan was submitted");
            assertEquals(1, controller.spliceCounts().armed(),
                    "the fixture needs the replan to start from a node ahead of the mob");
        } finally {
            controller.close();
            if (!mob.isRemoved()) mob.remove();
        }
    }

    /** A straight walk east that crosses from chunk 0 into chunk 1 at x = 16. */
    private static List<PathNode> route() {
        List<PathNode> route = new ArrayList<>();
        for (int x = 12; x <= 20; x++) {
            route.add(new PathNode(x + 0.5, 40, 8.5, PathNode.Movement.WALK, x, 40, 8));
        }
        return route;
    }
}

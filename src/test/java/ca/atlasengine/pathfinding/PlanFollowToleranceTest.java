package ca.atlasengine.pathfinding;

import ca.atlasengine.pathfinding.event.NavigationCancelledEvent;
import ca.atlasengine.pathfinding.profile.NavigationProfile;
import ca.atlasengine.pathfinding.result.PathNode;
import ca.atlasengine.pathfinding.result.PathResult;
import ca.atlasengine.pathfinding.result.PathStatus;
import ca.atlasengine.pathfinding.result.PathStop;
import net.minestom.server.collision.BoundingBox;
import net.minestom.server.coordinate.Pos;
import net.minestom.server.coordinate.Vec;
import net.minestom.server.entity.Entity;
import net.minestom.server.entity.EntityCreature;
import net.minestom.server.entity.EntityType;
import net.minestom.server.instance.Instance;
import net.minestom.server.instance.block.Block;
import net.minestom.testing.Env;
import net.minestom.testing.EnvTest;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Pins the follower's refusal of a plan the entity has already walked away
 * from, in both directions across the tolerance.
 *
 * <p>The tolerance is {@code max(1.5, boundingBox.width())}, so a narrow mob
 * exercises the floor and a wide mob exercises its own width. The drift is
 * applied by moving the entity after the plan was built, which is exactly
 * what a search landing late does to a mob that kept walking.</p>
 */
@EnvTest
class PlanFollowToleranceTest {
    private static final Pos HOME = new Pos(0.5, 40, 0.5);
    /** Distance either side of the tolerance each fixture drifts. */
    private static final double MARGIN = 0.1;

    @Test
    void narrowFollowerRefusesDriftBeyondTheFixedFloor(Env env) {
        Instance instance = prepared(env);
        try (var service = new AsyncEntityPathfindingService(1, 8)) {
            EntityCreature zombie = spawn(
                    instance, EntityType.ZOMBIE, HOME);
            assertTrue(zombie.getBoundingBox().width() < 1.5,
                    "this fixture must exercise the floor, not the width");
            EntityNavigationController controller = controller(zombie, service);

            assertRefused(controller, service, zombie, 1.5 + MARGIN);
            assertFollowed(controller, service, zombie, 1.5 - MARGIN);
        }
    }

    @Test
    void wideFollowerAcceptsDriftUpToItsOwnWidth(Env env) {
        Instance instance = prepared(env);
        try (var service = new AsyncEntityPathfindingService(1, 8)) {
            EntityCreature ravager = spawn(
                    instance, EntityType.RAVAGER, HOME);
            double width = ravager.getBoundingBox().width();
            assertTrue(width - MARGIN > 1.5,
                    "this fixture must exercise the width, not the floor");
            EntityNavigationController controller = controller(ravager, service);

            assertRefused(controller, service, ravager, width + MARGIN);
            assertFollowed(controller, service, ravager, width - MARGIN);
        }
    }

    @ParameterizedTest
    @ValueSource(ints = {0, 1, 2, 3})
    void cachedPlanMustMatchTheCurrentCollisionBox(int change, Env env) {
        var mob = spawn(prepared(env), EntityType.ZOMBIE, HOME);
        var original = new BoundingBox(0.9999999, 1.8, 0.6);
        mob.setBoundingBox(original);
        var plan = driftedPlan(mob, 0);
        Vec offset = original.relativeStart();
        var replacement = switch (change) {
            case 0 -> new BoundingBox(original.width(), original.height(), original.depth(), offset.add(0.5, 0, 0));
            case 1 -> new BoundingBox(original.width(), original.height(), original.depth(), offset.add(0, 0.5, 0));
            case 2 -> new BoundingBox(original.width(), original.height(), original.depth(), offset.add(0, 0, 0.5));
            default -> new BoundingBox(1.0, original.height(), original.depth());
        };
        try (var service = new AsyncEntityPathfindingService(1, 8);
             var controller = controller(mob, service)) {
            mob.setBoundingBox(replacement);
            assertThrows(IllegalArgumentException.class, () -> controller.follow(plan));
            assertEquals(NavigationState.IDLE, controller.state());
            mob.setBoundingBox(new BoundingBox(original.relativeStart(), original.relativeEnd()));
            controller.follow(plan);
            assertEquals(NavigationState.FOLLOWING, controller.state());
        }
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void growthDiscardsNarrowRouteAndTakesTheWideDoor(boolean pending, Env env) throws InterruptedException {
        var gate = new PursuitHarness.SearchGate();
        Instance instance = PursuitHarness.loadedGatedFlatInstance(env, gate);
        buildTwoDoorways(instance);
        var mob = spawn(instance, EntityType.ZOMBIE, new Pos(1, 40, 1));
        try (var system = NavigationSystem.create(NavigationConfig.builder().parallelism(1).build());
             var controller = system.controller(mob, TestWorlds.MANUAL)) {
            Pos goal = new Pos(11, 40, 1);
            controller.moveTo(goal);
            if (!pending) {
                gate.land(system);
                controller.tick();
                assertTrue(controller.nodes().stream().anyMatch(n -> n.graphX() == 5 && n.graphZ() == 0));
            }
            int generation = controller.generation();
            mob.setBoundingBox(1.8, 1.95, 1.8);
            controller.tick();
            assertTrue(controller.nodes().isEmpty(), "retained route for the smaller body");
            assertTrue(controller.generation() > generation, "no replacement search for the larger body");
            gate.openPermanently();
            boolean usedWideDoor = false;
            for (int tick = 0; tick < 600 && !controller.state().terminal(); tick++) {
                controller.tick();
                env.tick();
                if (controller.state() == NavigationState.COMPUTING) Thread.sleep(1);
                if (Math.abs(mob.getPosition().x() - 5.5) < 0.5 && mob.getPosition().z() >= 4.8) {
                    usedWideDoor = true;
                }
            }
            assertEquals(NavigationState.COMPLETED, controller.state());
            assertTrue(usedWideDoor, mob.getPosition()::toString);
        } finally {
            gate.openPermanently();
            mob.remove();
        }
    }

    private static void buildTwoDoorways(Instance instance) {
        for (int z = -20; z <= 20; z++) {
            if (z >= 4 && z <= 6) continue;
            for (int y = z == 0 ? 42 : 40; y <= 45; y++) instance.setBlock(5, y, z, Block.STONE);
        }
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void pursuitReplansForHeightChangeWithStationaryTarget(boolean pending, Env env) throws InterruptedException {
        var gate = new PursuitHarness.SearchGate();
        Instance instance = PursuitHarness.loadedGatedFlatInstance(env, gate);
        buildTwoDoorways(instance);
        var actor = spawn(instance, EntityType.ZOMBIE, HOME);
        var target = spawn(instance, EntityType.ARMOR_STAND, HOME.add(11, 0, 0));
        try (var system = NavigationSystem.create(NavigationConfig.builder().parallelism(1).build());
             var pursuit = new SharedMeshPursuit(system, actor, target, 1, 0, MoveOptions.DEFAULT)) {
            var cancellations = new ArrayList<NavigationCancelledEvent>();
            system.eventNode().addListener(NavigationCancelledEvent.class, cancellations::add);
            if (!pending) {
                gate.land(system);
                pursuit.tick(1, 1);
                assertTrue(pursuit.nodes().stream().anyMatch(n -> n.graphX() == 5 && n.graphZ() == 0));
            }
            actor.setBoundingBox(actor.getBoundingBox().width(), 2.8, actor.getBoundingBox().depth());
            pursuit.tick(1, 2);
            assertTrue(pursuit.nodes().isEmpty());
            gate.openPermanently();
            for (int tick = 3; tick < 700 && pursuit.state() != NavigationState.COMPLETED; tick++) {
                pursuit.tick(1, tick);
                env.tick();
                if (pursuit.nodes().isEmpty()) Thread.sleep(1);
            }
            assertEquals(NavigationState.COMPLETED, pursuit.state());
            assertTrue(cancellations.isEmpty(), "resizing keeps the pursuit active");
            assertTrue(pursuit.nodes().stream().anyMatch(n -> n.graphX() == 5 && n.graphZ() >= 4));
        } finally {
            gate.openPermanently();
            actor.remove();
            target.remove();
        }
    }

    @Test
    void shrinkingRetriesAnExhaustedRouteWithoutANewDestination(Env env) throws InterruptedException {
        Instance instance = prepared(env);
        for (int x = -2; x <= 5; x++) {
            for (int z = -2; z <= 2; z++) {
                if (x != -2 && x != 5 && Math.abs(z) != 2 || x == 5 && z == 0) continue;
                for (int y = 40; y <= 45; y++) instance.setBlock(x, y, z, Block.STONE);
            }
        }
        var mob = spawn(instance, EntityType.ZOMBIE, HOME);
        mob.setBoundingBox(1.8, 1.8, 1.8);
        try (var system = NavigationSystem.create(NavigationConfig.builder().parallelism(1).build());
             var controller = system.controller(mob, TestWorlds.MANUAL)) {
            Pos goal = HOME.add(10, 0, 0);
            controller.moveTo(goal);
            for (int tick = 0; tick < 600 && !controller.targetUnreachable(); tick++) {
                controller.tick();
                env.tick();
                if (controller.state() == NavigationState.COMPUTING) Thread.sleep(1);
            }
            assertTrue(controller.targetUnreachable());
            mob.setBoundingBox(0.6, 1.8, 0.6);
            for (int tick = 0; tick < 600 && controller.state() != NavigationState.COMPLETED; tick++) {
                controller.tick();
                env.tick();
                if (controller.state() == NavigationState.COMPUTING) Thread.sleep(1);
            }
            assertEquals(NavigationState.COMPLETED, controller.state());
            assertTrue(mob.getPosition().distance(goal) < 1);
        }
    }

    private static void assertRefused(EntityNavigationController controller,
                                      AsyncEntityPathfindingService service, Entity entity, double drift) {
        NavigationPlan plan = driftedPlan(entity, drift);
        NavigationState before = controller.state();
        List<PathNode> route = controller.nodes();
        long stale = service.metrics().snapshot().stalePlans();

        IllegalArgumentException refusal = assertThrows(
                IllegalArgumentException.class, () -> controller.follow(plan));

        assertEquals("entity is too far from plan start", refusal.getMessage());
        assertEquals(stale + 1, service.metrics().snapshot().stalePlans(),
                "a refused plan must be counted exactly once");
        assertEquals(before, controller.state());
        assertEquals(route, controller.nodes());
    }

    private static void assertFollowed(EntityNavigationController controller,
                                       AsyncEntityPathfindingService service, Entity entity, double drift) {
        NavigationPlan plan = driftedPlan(entity, drift);
        long stale = service.metrics().snapshot().stalePlans();

        controller.follow(plan);

        assertEquals(NavigationState.FOLLOWING, controller.state());
        assertEquals(plan.nodes(), controller.nodes());
        assertEquals(stale, service.metrics().snapshot().stalePlans(),
                "an accepted plan must not be counted stale");
    }

    /**
     * A plan computed from {@link #HOME} after which the entity has moved
     * {@code drift} blocks sideways.
     */
    private static NavigationPlan driftedPlan(Entity entity, double drift) {
        entity.teleport(HOME).join();
        Pos target = HOME.withX(HOME.x() + 6);
        NavigationPlan plan = new NavigationPlan(HOME, target, entity.getBoundingBox(), NavigationProfile.of(entity),
                new PathResult(PathStatus.FOUND, List.of(node(HOME), node(target)), 2, 8, List.of(), PathStop.REACHED));
        entity.teleport(HOME.withZ(HOME.z() + drift)).join();
        assertEquals(drift, entity.getPosition().distance(plan.start()), 1.0e-9,
                "the fixture must place the entity exactly where it intends");
        return plan;
    }

    private static PathNode node(Pos point) {
        return new PathNode(point.x(), point.y(), point.z(),
                PathNode.Movement.WALK,
                point.blockX(), point.blockY(), point.blockZ());
    }

    private static EntityNavigationController controller(
            Entity entity, AsyncEntityPathfindingService service) {
        return TestWorlds.controller(entity, service,
                NavigationProfile.of(entity), 0.18);
    }

    private static EntityCreature spawn(
            Instance instance, EntityType type, Pos position) {
        EntityCreature creature = new EntityCreature(type);
        creature.setInstance(instance, position).join();
        return creature;
    }

    private static Instance prepared(Env env) {
        Instance instance = TestWorlds.loadedFlat(env, 3);
        return instance;
    }
}

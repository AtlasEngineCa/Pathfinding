package ca.atlasengine.pathfinding;

import ca.atlasengine.pathfinding.influence.NavigationArea;
import ca.atlasengine.pathfinding.influence.NavigationInfluence;
import ca.atlasengine.pathfinding.profile.NavigationModifiers;
import ca.atlasengine.pathfinding.profile.NavigationProfile;
import ca.atlasengine.pathfinding.profile.PlatformJumpCapabilities;
import ca.atlasengine.pathfinding.search.NavigationRequest;
import net.minestom.server.collision.BoundingBox;
import net.minestom.server.coordinate.Pos;
import net.minestom.server.coordinate.Vec;
import net.minestom.server.entity.EntityCreature;
import net.minestom.server.entity.EntityType;
import net.minestom.server.instance.Instance;
import net.minestom.server.instance.block.Block;
import net.minestom.testing.Env;
import net.minestom.testing.EnvTest;
import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;

/** The configuration objects and entry points a user of the library starts from. */
@EnvTest
class PublicApiTest {
    private static final Pos START = new Pos(0.5, 40, 0.5);

    @Test
    void defaultsNeedNoConfiguration() {
        NavigationConfig config = NavigationConfig.DEFAULT;
        assertTrue(config.parallelism() >= 1 && config.parallelism() <= 8);
        assertEquals(256, config.queueCapacity());
        assertNull(config.sharedMesh());
        ControllerConfig controller = config.controllerDefaults();
        assertSame(ControllerConfig.DEFAULT, controller);
        assertNull(controller.profile());
        assertEquals(NavigationModifiers.NONE, controller.modifiers());
        assertEquals(0.2, controller.movementPerTick());
        assertEquals(0, controller.reachRange());
        assertEquals(MovementExecutionMode.PHYSICS_VELOCITY, controller.executionMode());
    }

    /** A mob that makes its controller before it is spawned, and never ticks it. */
    @Test
    void aMobMayOwnItsControllerFromConstruction(Env env) throws Exception {
        Instance instance = TestWorlds.loadedFlat(env, 1);
        try (NavigationSystem navigation = NavigationSystem.create()) {
            class Guard extends EntityCreature {
                private final EntityNavigationController controller;

                Guard() {
                    super(EntityType.ZOMBIE);
                    controller = navigation.controller(this);
                }
            }
            Guard guard = new Guard();
            guard.setInstance(instance, START).join();
            guard.controller.moveTo(new Pos(6.5, 40, 0.5));
            for (int tick = 0; tick < 400 && guard.controller.state() != NavigationState.COMPLETED; tick++) {
                env.tick();
                if (guard.controller.state() == NavigationState.COMPUTING) Thread.sleep(1);
            }
            assertEquals(NavigationState.COMPLETED, guard.controller.state());
            guard.remove();
        }
    }

    @Test
    void aControllerConfigCopyKeepsEverySettingNotChanged() {
        ControllerConfig original = ControllerConfig.builder()
                .profile(NavigationProfile.of(EntityType.COW)).modifiers(waterIsFree()).movementPerTick(0.3)
                .reachRange(2).executionMode(MovementExecutionMode.DIRECT_COLLISION).build();
        ControllerConfig copy = original.toBuilder().movementPerTick(0.4).build();
        assertEquals(original.profile(), copy.profile());
        assertEquals(original.modifiers(), copy.modifiers());
        assertEquals(0.4, copy.movementPerTick());
        assertEquals(2, copy.reachRange());
        assertEquals(MovementExecutionMode.DIRECT_COLLISION, copy.executionMode());
    }

    @Test
    void moveOptionsRejectNullsAndCompareByValue() {
        assertThrows(IllegalArgumentException.class, () -> new MoveOptions(null, NavigationModifiers.NONE));
        assertThrows(IllegalArgumentException.class, () -> new MoveOptions(List.of(), null));
        assertThrows(IllegalArgumentException.class,
                () -> new MoveOptions(Arrays.asList((NavigationInfluence) null), NavigationModifiers.NONE));
        assertEquals(MoveOptions.of(NavigationInfluence.forbidBlocks(1, Block.CACTUS)),
                MoveOptions.builder().influence(NavigationInfluence.forbidBlocks(1, Block.CACTUS)).build());
        assertEquals(MoveOptions.DEFAULT, MoveOptions.builder().build());
    }

    /** A gap only a mob with the controller's jump ability gets across. */
    @Test
    void controllerModifiersApplyToEveryRoute(Env env) {
        Instance instance = TestWorlds.loadedFlat(env, 1);
        for (int z = -16; z < 32; z++) {
            for (int y = 30; y < 40; y++) instance.setBlock(4, y, z, Block.AIR);
        }
        NavigationModifiers jumping = NavigationModifiers.builder()
                .platformJump(PlatformJumpCapabilities.acrossGaps(1)).build();
        try (NavigationSystem navigation = NavigationSystem.create()) {
            EntityCreature mob = TestWorlds.spawn(instance, EntityType.ZOMBIE, START);
            EntityNavigationController plain = navigation.controller(mob, TestWorlds.MANUAL);
            plain.moveTo(new Pos(7.5, 40, 0.5));
            TestWorlds.awaitRoute(env, plain);
            assertTrue(plain.nodes().getLast().x() < 5, "no way across without the ability");
            plain.close();

            EntityNavigationController jumper = navigation.controller(mob,
                    TestWorlds.MANUAL.toBuilder().modifiers(jumping).build());
            jumper.moveTo(new Pos(7.5, 40, 0.5));
            TestWorlds.awaitRoute(env, jumper);
            assertTrue(jumper.nodes().getLast().x() > 7, () -> jumper.nodes().toString());
            jumper.close();
            mob.remove();
        }
    }

    @Test
    void aChaseObeysItsOptions(Env env) {
        Instance instance = TestWorlds.loadedFlat(env, 1);
        try (NavigationSystem navigation = NavigationSystem.create()) {
            EntityCreature mob = TestWorlds.spawn(instance, EntityType.ZOMBIE, START);
            EntityCreature quarry = TestWorlds.spawn(instance, EntityType.PIG, new Pos(8.5, 40, 0.5));
            NavigationArea wall = NavigationArea.blocks(new Vec(4, 40, -4), new Vec(4, 42, 4));
            EntityNavigationController controller = navigation.controller(mob, TestWorlds.MANUAL);
            controller.chase(quarry, MoveOptions.of(NavigationInfluence.forbid(wall)));
            TestWorlds.awaitRoute(env, controller);
            assertTrue(controller.nodes().stream().anyMatch(node -> Math.abs(node.z()) > 4.5),
                    () -> "the route must go around the closed area: " + controller.nodes());
            controller.close();
            mob.remove();
            quarry.remove();
        }
    }

    @Test
    void aRequestForAnEntityFindsTheWay(Env env) {
        Instance instance = TestWorlds.loadedFlat(env, 1);
        try (NavigationSystem navigation = NavigationSystem.create()) {
            EntityCreature mob = TestWorlds.spawn(instance, EntityType.ZOMBIE, START);
            Pos target = new Pos(8.5, 40, 0.5);
            NavigationRequest request = NavigationRequest.forEntity(mob, target).build();
            assertEquals(NavigationProfile.of(mob), request.profile());
            NavigationPlan plan = navigation.plan(request).join();
            assertTrue(plan.found());
            assertTrue(plan.usable());
            assertEquals(8, plan.nodes().getLast().blockX());
            assertTrue(navigation.plan(request, List.of(new Pos(4.5, 40, 4.5), target)).join().found());
            assertThrows(IllegalArgumentException.class, () -> NavigationRequest.forEntity(mob, target, null));
            mob.remove();
        }
    }

    /** Cancelling the plan must free its worker, not only forget the answer. */
    @Test
    void cancellingAPlanStopsItsSearch() throws Exception {
        CountDownLatch searching = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        Block.Getter slow = (x, y, z, condition) -> {
            searching.countDown();
            try {
                release.await(10, TimeUnit.SECONDS);
            } catch (InterruptedException ignored) {
                Thread.currentThread().interrupt();
            }
            return y == 39 ? Block.STONE : Block.AIR;
        };
        NavigationRequest request = NavigationRequest.builder(slow, START, new Pos(40.5, 40, 0.5),
                new BoundingBox(0.6, 1.95, 0.6), NavigationProfile.of(EntityType.ZOMBIE)).build();
        try (NavigationSystem navigation = NavigationSystem.create(
                NavigationConfig.builder().parallelism(1).build())) {
            CompletableFuture<NavigationPlan> plan = navigation.plan(request);
            assertTrue(searching.await(10, TimeUnit.SECONDS));
            assertTrue(plan.cancel(true));
            release.countDown();
            assertEquals(1, navigation.metrics().searches().cancelled());
        }
    }

    @Test
    void aControllerThatTicksItselfRefusesToBeTicked(Env env) {
        Instance instance = TestWorlds.loadedFlat(env, 1);
        try (NavigationSystem navigation = NavigationSystem.create()) {
            EntityCreature mob = TestWorlds.spawn(instance, EntityType.ZOMBIE, START);
            assertThrows(IllegalStateException.class, navigation.controller(mob)::tick);
            navigation.controller(mob, TestWorlds.MANUAL).tick();
            mob.remove();
        }
    }

    @Test
    void removingTheMobClosesItsController(Env env) {
        Instance instance = TestWorlds.loadedFlat(env, 1);
        try (NavigationSystem navigation = NavigationSystem.create()) {
            EntityCreature mob = TestWorlds.spawn(instance, EntityType.ZOMBIE, START);
            EntityNavigationController controller = navigation.controller(mob);
            controller.moveTo(new Pos(6.5, 40, 0.5));
            env.tick();
            assertFalse(controller.state().terminal());
            mob.remove();
            assertEquals(NavigationState.CANCELLED, controller.state());
        }
    }

    /** Closing hands the mob over, so a second controller must find nobody else steering. */
    @Test
    void aClosedControllerStopsTickingUntilItIsUsedAgain(Env env) throws Exception {
        Instance instance = TestWorlds.loadedFlat(env, 1);
        try (NavigationSystem navigation = NavigationSystem.create()) {
            EntityCreature mob = TestWorlds.spawn(instance, EntityType.ZOMBIE, START);
            EntityNavigationController controller = navigation.controller(mob);
            controller.moveTo(new Pos(6.5, 40, 0.5));
            controller.close();
            for (int tick = 0; tick < 5; tick++) env.tick();
            assertEquals(START.x(), mob.getPosition().x(), 1e-6);

            controller.moveTo(new Pos(3.5, 40, 0.5));
            arrive(env, controller);
            assertEquals(3.5, mob.getPosition().x(), 1);
            mob.remove();
        }
    }

    /** Two schedules on one mob would step it twice per tick. */
    @Test
    void closingAndMovingAgainInOneTickKeepsOneSchedule(Env env) throws Exception {
        Instance instance = TestWorlds.loadedFlat(env, 1);
        try (NavigationSystem navigation = NavigationSystem.create()) {
            EntityCreature mob = TestWorlds.spawn(instance, EntityType.ZOMBIE, START);
            EntityNavigationController controller = navigation.controller(mob);
            for (int round = 0; round < 5; round++) {
                controller.moveTo(new Pos(12.5, 40, 0.5));
                controller.close();
            }
            controller.moveTo(new Pos(12.5, 40, 0.5));
            for (int tick = 0; tick < 200 && controller.state() != NavigationState.FOLLOWING; tick++) {
                env.tick();
                Thread.sleep(1);
            }
            for (int tick = 0; tick < 5; tick++) env.tick();
            double before = mob.getPosition().x();
            for (int tick = 0; tick < 10; tick++) env.tick();
            assertEquals(10 * 0.2, mob.getPosition().x() - before, 0.5);
            mob.remove();
        }
    }

    @Test
    void closingTheSystemStopsItsMobs(Env env) throws Exception {
        Instance instance = TestWorlds.loadedFlat(env, 1);
        EntityCreature mob = TestWorlds.spawn(instance, EntityType.ZOMBIE, START);
        NavigationSystem navigation = NavigationSystem.create();
        EntityNavigationController controller = navigation.controller(mob);
        controller.moveTo(new Pos(12.5, 40, 0.5));
        for (int tick = 0; tick < 200 && controller.state() != NavigationState.FOLLOWING; tick++) {
            env.tick();
            Thread.sleep(1);
        }
        navigation.close();
        env.tick();
        assertEquals(NavigationState.CANCELLED, controller.state());
        for (int tick = 0; tick < 10; tick++) env.tick();
        double resting = mob.getPosition().x();
        for (int tick = 0; tick < 10; tick++) env.tick();
        assertEquals(resting, mob.getPosition().x(), 1e-3);
        mob.remove();
    }

    private static void arrive(Env env, EntityNavigationController controller) throws InterruptedException {
        for (int tick = 0; tick < 400 && controller.state() != NavigationState.COMPLETED; tick++) {
            env.tick();
            if (controller.state() == NavigationState.COMPUTING) Thread.sleep(1);
        }
        assertEquals(NavigationState.COMPLETED, controller.state());
    }

    @Test
    void meshPursuitsTickThemselvesAndNoticeWorldChanges(Env env) throws Exception {
        Instance instance = TestWorlds.loadedFlat(env, 1);
        try (NavigationSystem navigation = NavigationSystem.create(
                NavigationConfig.builder().sharedMesh(SharedMeshPolicy.DEFAULT).build())) {
            EntityCreature mob = TestWorlds.spawn(instance, EntityType.ZOMBIE, START);
            EntityCreature quarry = TestWorlds.spawn(instance, EntityType.PIG, new Pos(12.5, 40, 0.5));
            for (int settle = 0; settle < 3; settle++) env.tick();
            SharedMeshNavigation mesh = navigation.sharedMesh();
            SharedMeshPursuit pursuit = mesh.pursue(mob, quarry);
            assertThrows(IllegalStateException.class, pursuit::tick);
            for (int tick = 0; tick < 200 && pursuit.nodes().isEmpty(); tick++) {
                env.tick();
                Thread.sleep(5);
            }
            assertFalse(pursuit.nodes().isEmpty());
            for (int tick = 0; tick < 10; tick++) env.tick();
            assertTrue(mob.getPosition().x() > START.x() + 0.5, "the mob walks");
            long asked = mesh.status().meshRequests();
            env.tick();
            assertEquals(asked, mesh.status().meshRequests(), "nothing changed");
            mesh.worldChanged(instance);
            env.tick();
            assertEquals(asked + 1, mesh.status().meshRequests(), "a world change asks for a new path");
            mob.remove();
            assertTrue(pursuit.closed());
            assertEquals(0, mesh.status().regions().regions(), "the last pursuit takes its routes with it");
            quarry.remove();
        }
    }

    @Test
    void theRootPackageExposesOnlyWhatUsersNeed() {
        Set<Class<?>> hidden = Set.of(AsyncEntityPathfindingService.class, EntityTargets.class,
                ControllerPathScheduler.class, ControllerSchedulingOptions.class);
        for (Class<?> type : hidden) {
            assertFalse(java.lang.reflect.Modifier.isPublic(type.getModifiers()), type.getSimpleName());
        }
        for (var constructor : EntityNavigationController.class.getDeclaredConstructors()) {
            assertFalse(java.lang.reflect.Modifier.isPublic(constructor.getModifiers()),
                    "controllers come from NavigationSystem");
        }
    }

    private static NavigationModifiers waterIsFree() {
        return NavigationModifiers.builder()
                .terrainCost(ca.atlasengine.pathfinding.terrain.TerrainType.WATER, 0).build();
    }
}

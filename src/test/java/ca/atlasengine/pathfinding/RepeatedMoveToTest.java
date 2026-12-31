package ca.atlasengine.pathfinding;

import ca.atlasengine.pathfinding.event.NavigationCompletedEvent;
import ca.atlasengine.pathfinding.influence.NavigationInfluence;
import ca.atlasengine.pathfinding.profile.NavigationModifiers;
import ca.atlasengine.pathfinding.terrain.TerrainType;
import net.minestom.server.coordinate.Pos;
import net.minestom.server.entity.EntityCreature;
import net.minestom.server.entity.EntityType;
import net.minestom.server.instance.Instance;
import net.minestom.server.instance.block.Block;
import net.minestom.testing.Env;
import net.minestom.testing.EnvTest;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BooleanSupplier;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Sending a mob somewhere on every tick must cost searches only when there is something new to find out. */
@EnvTest
class RepeatedMoveToTest {
    private static final double Y = 42;
    private static final Pos START = new Pos(0.5, Y, 0.5);
    private static final Pos FAR = new Pos(20.5, Y, 0.5);

    @Test
    void aStandingTargetIsOnlyRefreshedNowAndThen(Env env) {
        try (Field field = new Field(env)) {
            field.run(60, () -> field.controller.moveTo(FAR));
            assertTrue(field.searches() <= 6, () -> field.searches() + " searches in 60 ticks");
            assertTrue(field.searches() >= 2, "a target asked for again was never refreshed");
            field.runUntil(200, () -> field.controller.state() == NavigationState.COMPLETED,
                    () -> field.controller.moveTo(FAR));
        }
    }

    @Test
    void anotherBlockIsSearchedForAtOnce(Env env) {
        try (Field field = new Field(env)) {
            field.run(3, () -> field.controller.moveTo(FAR));
            long before = field.searches();
            field.run(1, () -> field.controller.moveTo(FAR.add(0.2, 0, 0.2)));
            assertEquals(before, field.searches());
            field.run(1, () -> field.controller.moveTo(FAR.add(0, 0, 3)));
            assertEquals(before + 1, field.searches());
        }
    }

    @Test
    void changedRulesAreSearchedForAtOnceAndEqualOnesAreNot(Env env) {
        try (Field field = new Field(env)) {
            field.run(3, () -> field.controller.moveTo(FAR, MoveOptions.of(dryFeet(4))));
            long before = field.searches();
            field.run(1, () -> field.controller.moveTo(FAR, MoveOptions.of(dryFeet(4))));
            assertEquals(before, field.searches());
            field.run(1, () -> field.controller.moveTo(FAR, MoveOptions.of(dryFeet(5))));
            assertEquals(before + 1, field.searches());
            MoveOptions leash = MoveOptions.of(NavigationInfluence.stayNear(START, 40, START));
            field.run(1, () -> field.controller.moveTo(FAR, leash));
            assertEquals(before + 2, field.searches());
        }
    }

    @Test
    void aTargetAlreadyReachedCompletesEveryTimeWithoutASearch(Env env) {
        try (Field field = new Field(env)) {
            AtomicInteger completed = new AtomicInteger();
            field.system.eventNode().addListener(NavigationCompletedEvent.class, event -> completed.incrementAndGet());
            field.run(5, () -> field.controller.moveTo(START));
            assertEquals(0, field.searches());
            assertEquals(5, completed.get());
        }
    }

    @Test
    void anEntityMovedOffItsGoalBeforeTheTickStillPlans(Env env) {
        try (Field field = new Field(env)) {
            field.controller.moveTo(START);
            field.mob.teleport(new Pos(8.5, Y, 0.5)).join();
            field.runUntil(200, () -> field.controller.state() == NavigationState.COMPLETED, () -> {});
            assertTrue(field.searches() > 0);
            assertTrue(field.mob.getPosition().distance(START) < 1);
        }
    }

    @Test
    void anUnreachableTargetIsReportedToACallerThatKeepsAsking(Env env) {
        try (Field field = new Field(env)) {
            field.seal();
            field.runUntil(200, () -> field.controller.targetUnreachable(), () -> field.controller.moveTo(FAR));
            long before = field.searches();
            field.run(80, () -> field.controller.moveTo(FAR));
            assertTrue(field.searches() - before <= 12, () -> field.searches() - before + " searches in 80 ticks");
        }
    }

    /** An edit nobody reported, followed by a single call that arrives too soon to be searched for at once. */
    @Test
    void oneEarlyCallIsDelayedAndNotLost(Env env) {
        try (Field field = new Field(env)) {
            field.seal();
            field.controller.moveTo(FAR);
            field.runUntil(200, () -> field.controller.targetUnreachable(), () -> {});
            for (int y = 42; y < 45; y++) field.instance.setBlock(18, y, 0, Block.AIR);
            field.controller.moveTo(FAR);
            field.runUntil(300, () -> field.controller.state() == NavigationState.COMPLETED, () -> {});
        }
    }

    @Test
    void aChaseFollowsArrivesAndSetsOffAgain(Env env) {
        try (Field field = new Field(env)) {
            EntityCreature quarry = field.spawn(new Pos(8.5, Y, 0.5));
            field.controller.chase(quarry);
            field.runUntil(200, () -> field.controller.state() == NavigationState.COMPLETED, () -> {});
            long arrived = field.searches();
            field.run(30, () -> {});
            assertEquals(arrived, field.searches(), "standing beside the quarry took searches");
            quarry.teleport(new Pos(0.5, Y, 8.5)).join();
            field.run(1, () -> {});
            assertNotEquals(NavigationState.COMPLETED, field.controller.state());
            field.runUntil(200, () -> field.controller.state() == NavigationState.COMPLETED, () -> {});
            assertTrue(field.mob.getPosition().distance(quarry.getPosition()) < 1.5);
        }
    }

    @Test
    void aChaseEndsWithItsQuarryOrAnotherCommand(Env env) {
        try (Field field = new Field(env)) {
            EntityCreature quarry = field.spawn(FAR);
            field.controller.chase(quarry);
            field.run(3, () -> {});
            quarry.remove();
            field.run(1, () -> {});
            assertEquals(NavigationState.CANCELLED, field.controller.state());

            EntityCreature second = field.spawn(FAR);
            field.controller.chase(second);
            field.controller.moveTo(new Pos(0.5, Y, 6.5));
            field.runUntil(200, () -> field.controller.state() == NavigationState.COMPLETED, () -> {});
            field.run(5, () -> {});
            assertEquals(NavigationState.COMPLETED, field.controller.state());

            field.controller.chase(second);
            field.controller.stop();
            field.run(5, () -> {});
            assertFalse(field.controller.state() == NavigationState.FOLLOWING);
            assertThrows(IllegalArgumentException.class, () -> field.controller.chase(null));
            assertThrows(IllegalArgumentException.class, () -> field.controller.chase(field.mob));
        }
    }

    private static NavigationModifiers dryFeet(double cost) {
        return NavigationModifiers.builder().terrainCost(TerrainType.WATER, cost).build();
    }

    /** A flat world with one mob, where every search lands within the tick it was asked for. */
    private static final class Field implements AutoCloseable {
        final Env env;
        final Instance instance;
        final EntityCreature mob;
        final NavigationSystem system = NavigationSystem.create();
        final EntityNavigationController controller;

        Field(Env env) {
            this.env = env;
            instance = TestWorlds.loadedFlat(env, 3);
            for (int x = -10; x <= 30; x++) {
                for (int z = -10; z <= 10; z++) instance.setBlock(x, 41, z, Block.STONE);
            }
            mob = spawn(START);
            for (int i = 0; i < 3; i++) env.tick();
            controller = system.controller(mob, TestWorlds.MANUAL);
        }

        EntityCreature spawn(Pos position) {
            return TestWorlds.spawn(instance, EntityType.ZOMBIE, position);
        }

        /** Walls the far target in. */
        void seal() {
            for (int x = 18; x <= 22; x++) {
                for (int z = -2; z <= 2; z++) {
                    for (int y = 42; y <= 46; y++) {
                        if (x == 18 || x == 22 || Math.abs(z) == 2 || y == 46) instance.setBlock(x, y, z, Block.STONE);
                    }
                }
            }
        }

        long searches() {
            return system.metrics().searches().submitted();
        }

        void run(int ticks, Runnable eachTick) {
            for (int i = 0; i < ticks; i++) {
                eachTick.run();
                while (system.metrics().queue().activeSearches() + system.metrics().queue().queuedSearches() > 0) Thread.onSpinWait();
                controller.tick();
                env.tick();
            }
        }

        void runUntil(int ticks, BooleanSupplier done, Runnable eachTick) {
            for (int i = 0; i < ticks && !done.getAsBoolean(); i++) run(1, eachTick);
            assertTrue(done.getAsBoolean(), () -> "still " + controller.state() + " after " + ticks + " ticks at "
                    + mob.getPosition() + ", " + controller.routeStop());
        }

        @Override
        public void close() {
            controller.close();
            system.close();
            for (var entity : List.copyOf(instance.getEntities())) entity.remove();
            env.destroyInstance(instance);
        }
    }
}

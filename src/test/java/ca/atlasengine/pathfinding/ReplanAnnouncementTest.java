package ca.atlasengine.pathfinding;

import ca.atlasengine.pathfinding.event.NavigationEvent;
import ca.atlasengine.pathfinding.event.RouteReplanEvent;
import ca.atlasengine.pathfinding.event.RouteReplanEvent.Reason;
import ca.atlasengine.pathfinding.internal.movement.NavigationRequestFactory;
import ca.atlasengine.pathfinding.metrics.NavigationMetrics;
import ca.atlasengine.pathfinding.profile.BuiltinNavigationProfiles;
import ca.atlasengine.pathfinding.result.PathResult;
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

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * A replan that has to wait, for a search in flight or for a shed backoff, is
 * announced when it is decided and when it is retried, not on every tick spent
 * waiting, and with the reason that actually applies.
 */
@EnvTest
class ReplanAnnouncementTest {
    private static final int STALL_TICKS = 6;
    private static final int SHED_BACKOFF_TICKS = 5;

    private final List<Reason> reasons = new ArrayList<>();
    private final List<CompletableFuture<PathResult>> searches = new ArrayList<>();

    @Test
    void aReplanWaitingOnASearchInFlightIsAnnouncedOnce(Env env) {
        EntityCreature mob = spawn(env);
        try (EntityNavigationController controller = controller(mob)) {
            controller.moveTo(new Pos(8.5, 40, 0.5));
            controller.tick();
            controller.recomputePath();
            for (int tick = 0; tick < STALL_TICKS - 3; tick++) controller.tick();

            assertEquals(List.of(Reason.NEW_TARGET, Reason.REQUESTED), reasons,
                    "ticks spent waiting on the search in flight decide nothing new");
            assertEquals(1, searches.size(), "the search in flight has not been replaced");
        } finally {
            mob.remove();
        }
    }

    @Test
    void aShedSearchIsAnnouncedOnceWhenItsBackoffHasElapsed(Env env) {
        EntityCreature mob = spawn(env);
        try (EntityNavigationController controller = controller(mob)) {
            controller.moveTo(new Pos(8.5, 40, 0.5));
            searches.getFirst().complete(PathResult.SHED);
            controller.tick();
            for (int tick = 1; tick < SHED_BACKOFF_TICKS; tick++) controller.tick();

            assertEquals(List.of(Reason.NEW_TARGET), reasons,
                    "nothing is retried while the backoff is still running");
            assertEquals(1, searches.size());

            controller.tick();

            assertEquals(List.of(Reason.NEW_TARGET, Reason.SHED_RETRY), reasons);
            assertEquals(2, searches.size(), "the shed search is resubmitted after its backoff");
        } finally {
            mob.remove();
        }
    }

    @Test
    void replacingALostSearchIsAnnouncedAsAStall(Env env) {
        EntityCreature mob = spawn(env);
        try (EntityNavigationController controller = controller(mob)) {
            controller.moveTo(new Pos(8.5, 40, 0.5));
            controller.tick();
            controller.recomputePath();
            for (int tick = 0; tick < STALL_TICKS; tick++) controller.tick();

            assertEquals(List.of(Reason.NEW_TARGET, Reason.REQUESTED, Reason.SEARCH_STALLED),
                    reasons, "the search that never landed is replaced exactly once");
            assertEquals(2, searches.size());
        } finally {
            mob.remove();
        }
    }

    private static EntityCreature spawn(Env env) {
        Instance instance = TestWorlds.loadedFlat(env, 1);
        return TestWorlds.spawn(instance, EntityType.ZOMBIE, new Pos(0.5, 40, 0.5));
    }

    /** A controller whose searches never land unless the test completes them. */
    private EntityNavigationController controller(EntityCreature mob) {
        EntityNavigationController controller = new EntityNavigationController(mob,
                new NavigationMetrics(), BuiltinNavigationProfiles.forEntity(mob), 0.18, false,
                MovementExecutionMode.PHYSICS_VELOCITY, 0,
                NavigationRequestFactory.entityRandomOrNull(mob),
                (key, request, priority) -> {
                    CompletableFuture<PathResult> search = new CompletableFuture<>();
                    searches.add(search);
                    return search;
                },
                new ControllerSchedulingOptions(1, 1, STALL_TICKS, SHED_BACKOFF_TICKS));
        controller.eventSink(new NavigationEventSink() {
            @Override
            public boolean listening(Class<? extends NavigationEvent> type) {
                return type == RouteReplanEvent.class;
            }

            @Override
            public void emit(NavigationEvent event) {
                reasons.add(((RouteReplanEvent) event).reason());
            }
        });
        return controller;
    }
}

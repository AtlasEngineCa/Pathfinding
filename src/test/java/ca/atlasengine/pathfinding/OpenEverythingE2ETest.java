package ca.atlasengine.pathfinding;

import ca.atlasengine.pathfinding.profile.NavigationModifiers;
import ca.atlasengine.pathfinding.terrain.BlockManipulationCapabilities;
import net.minestom.server.coordinate.Pos;
import net.minestom.server.entity.EntityCreature;
import net.minestom.server.entity.EntityType;
import net.minestom.server.instance.Instance;
import net.minestom.server.instance.block.Block;
import net.minestom.testing.Env;
import net.minestom.testing.EnvTest;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * A sealed, roofed corridor with one openable across the middle of it, so the
 * only way from one end to the other is to open what is in the way.
 */
@EnvTest
class OpenEverythingE2ETest {
    private static final int FLOOR = 40;
    private static final Pos START = new Pos(0.5, FLOOR, 0.5);
    private static final Pos GOAL = new Pos(8.5, FLOOR, 0.5);
    private static final NavigationModifiers EVERYTHING = NavigationModifiers.builder()
            .blockManipulation(BlockManipulationCapabilities.EVERYTHING).canPassDoors(true).build();

    @ParameterizedTest
    @ValueSource(strings = {
            "minecraft:oak_door[facing=east]", "minecraft:iron_door[facing=east]",
            "minecraft:copper_door[facing=west,hinge=right]", "minecraft:oak_fence_gate[facing=east]",
            "minecraft:oak_trapdoor[facing=east,half=bottom,open=true]",
            "minecraft:iron_trapdoor[facing=west,half=top,open=true]"})
    void aMobThatOpensEverythingGetsThroughWhateverIsInTheWay(String barrier, Env env) {
        // An open trapdoor stands upright across the corridor; opening is what a mob does to a door,
        // so for these the way through is to leave them as they are and fit past, or not at all.
        Instance instance = corridor(env, Block.fromState(barrier), false);
        Outcome outcome = walk(env, instance, EntityType.ZOMBIE, EVERYTHING);
        if (barrier.contains("trapdoor")) {
            assertEquals(NavigationState.PARTIAL, outcome.state(), outcome::toString);
            assertTrue(outcome.unreachable(), "an upright panel under a roof is a wall whoever asks");
            return;
        }
        assertEquals(NavigationState.COMPLETED, outcome.state(), outcome::toString);
        assertEquals("true", instance.getBlock(4, FLOOR, 0).getProperty("open"));
    }

    @Test
    void ironStaysShutToAMobThatOnlyOpensDoors(Env env) {
        Instance instance = corridor(env, Block.fromState("minecraft:iron_door[facing=east]"), false);
        Outcome outcome = walk(env, instance, EntityType.ZOMBIE, NavigationModifiers.builder()
                .blockManipulation(BlockManipulationCapabilities.STANDARD).canPassDoors(true).build());
        assertEquals(NavigationState.PARTIAL, outcome.state(), outcome::toString);
        assertTrue(outcome.unreachable());
        assertEquals("false", instance.getBlock(4, FLOOR, 0).getProperty("open"));
    }

    @Test
    void aMobTooShortToReachTheUpperHalfStillOpensTheWholeDoor(Env env) {
        Instance instance = corridor(env, Block.fromState("minecraft:oak_door[facing=east]"), false);
        Outcome outcome = walk(env, instance, EntityType.CHICKEN, EVERYTHING);
        assertEquals(NavigationState.COMPLETED, outcome.state(), outcome::toString);
        assertEquals("true", instance.getBlock(4, FLOOR, 0).getProperty("open"));
        assertEquals("true", instance.getBlock(4, FLOOR + 1, 0).getProperty("open"),
                "half a door left shut is a door left broken");
    }

    @ParameterizedTest
    @ValueSource(strings = {"minecraft:oak_door[facing=east]", "minecraft:oak_fence_gate[facing=east]",
            "minecraft:iron_door[facing=east]"})
    void aFlyerOpensWhatIsInItsWayToo(String barrier, Env env) {
        // Walled above, a gate cannot be flown over, only through.
        Instance instance = corridor(env, Block.fromState(barrier), true);
        Outcome outcome = walk(env, instance, EntityType.BEE, EVERYTHING);
        assertEquals(NavigationState.COMPLETED, outcome.state(), outcome::toString);
        assertEquals("true", instance.getBlock(4, FLOOR, 0).getProperty("open"));
    }

    private record Outcome(NavigationState state, boolean unreachable, Pos position) {
    }

    private static Outcome walk(Env env, Instance instance, EntityType type, NavigationModifiers modifiers) {
        EntityCreature mob = TestWorlds.spawn(instance, type, START);
        try (var service = new AsyncEntityPathfindingService(1, 8);
             var controller = TestWorlds.builtinController(mob, service, 0.15)) {
            controller.moveTo(GOAL, MoveOptions.of(modifiers));
            TestWorlds.tickUntil(env, controller, () -> switch (controller.state()) {
                case COMPLETED, STUCK, FAILED -> true;
                case PARTIAL -> controller.targetUnreachable();
                default -> false;
            }, () -> "navigation never settled: " + controller.state() + " at " + mob.getPosition());
            return new Outcome(controller.state(), controller.targetUnreachable(), mob.getPosition());
        } finally {
            mob.remove();
        }
    }

    /**
     * Two blocks high inside, stone on every side, and the barrier across it at x=4.
     *
     * @param walledAbove whether a barrier one block tall has stone over it or the corridor's own head room
     */
    private static Instance corridor(Env env, Block barrier, boolean walledAbove) {
        Instance instance = TestWorlds.loadedFlat(env, 1);
        for (int x = -2; x <= 10; x++) {
            for (int z = -1; z <= 1; z++) {
                for (int y = FLOOR - 1; y <= FLOOR + 2; y++) {
                    boolean inside = z == 0 && x >= 0 && x <= 8 && y >= FLOOR && y <= FLOOR + 1;
                    instance.setBlock(x, y, z, inside ? Block.AIR : Block.STONE);
                }
            }
        }
        if (barrier.properties().containsKey("half") && barrier.properties().containsKey("hinge")) {
            instance.setBlock(4, FLOOR, 0, barrier.withProperty("half", "lower"));
            instance.setBlock(4, FLOOR + 1, 0, barrier.withProperty("half", "upper"));
        } else {
            instance.setBlock(4, FLOOR, 0, barrier);
            if (walledAbove) instance.setBlock(4, FLOOR + 1, 0, Block.STONE);
        }
        return instance;
    }
}

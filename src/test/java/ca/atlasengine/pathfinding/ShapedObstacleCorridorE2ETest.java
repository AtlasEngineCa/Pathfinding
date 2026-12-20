package ca.atlasengine.pathfinding;

import net.minestom.server.coordinate.Pos;
import net.minestom.server.entity.EntityCreature;
import net.minestom.server.entity.EntityType;
import net.minestom.server.instance.Instance;
import net.minestom.server.instance.block.Block;
import net.minestom.testing.Env;
import net.minestom.testing.EnvTest;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Blocks whose terrain type says "walk here" while their shape stands in the
 * way. A zombie in a corridor one block wide has to get over each of them, and
 * where a roof leaves no room to, it has to be told so rather than walk into
 * the block until it is declared stuck.
 */
@EnvTest
class ShapedObstacleCorridorE2ETest {
    private static final Pos START = new Pos(0.5, 40, 0.5);
    private static final Pos GOAL = new Pos(8.5, 40, 0.5);

    @ParameterizedTest
    @ValueSource(strings = {
            "minecraft:pointed_dripstone", "minecraft:pointed_dripstone[thickness=base]", "minecraft:cocoa",
            "minecraft:big_dripleaf", "minecraft:honey_block", "minecraft:brewing_stand", "minecraft:cauldron",
            "minecraft:composter", "minecraft:oak_trapdoor", "minecraft:repeater", "minecraft:candle",
            "minecraft:turtle_egg", "minecraft:amethyst_cluster"})
    void zombieGetsOverAShapeStandingInAnOpenCorridor(String obstacle, Env env) {
        Outcome outcome = walk(env, obstacle, false);
        assertEquals(NavigationState.COMPLETED, outcome.state(), outcome::toString);
    }

    /** Two blocks of headroom fit a zombie on the floor and nothing that raises it. */
    @ParameterizedTest
    @ValueSource(strings = {
            "minecraft:pointed_dripstone", "minecraft:cocoa", "minecraft:big_dripleaf", "minecraft:honey_block",
            "minecraft:oak_trapdoor", "minecraft:lily_pad", "minecraft:repeater", "minecraft:candle",
            "minecraft:daylight_detector", "minecraft:turtle_egg", "minecraft:amethyst_cluster"})
    void zombieIsNotSentUnderARoofAShapeWouldLiftItInto(String obstacle, Env env) {
        Outcome outcome = walk(env, obstacle, true);
        assertEquals(NavigationState.PARTIAL, outcome.state(), outcome::toString);
        assertTrue(outcome.targetUnreachable(), "the corridor is the only way and the zombie does not fit");
    }

    private record Outcome(NavigationState state, boolean targetUnreachable, Pos position) {
    }

    private static Outcome walk(Env env, String obstacle, boolean roofed) {
        Instance instance = TestWorlds.loadedFlat(env, 1);
        for (int x = -2; x <= 10; x++) {
            for (int z = -1; z <= 1; z++) {
                for (int y = 40; y <= 43; y++) {
                    boolean open = z == 0 && x >= 0 && x <= 8 && (y < 42 || !roofed);
                    instance.setBlock(x, y, z, open ? Block.AIR : Block.STONE);
                }
            }
        }
        instance.setBlock(4, 40, 0, Block.fromState(obstacle));
        EntityCreature zombie = TestWorlds.spawn(instance, EntityType.ZOMBIE, START);
        try (var service = new AsyncEntityPathfindingService(1, 8);
             var controller = TestWorlds.builtinController(zombie, service, 0.12)) {
            controller.moveTo(GOAL);
            TestWorlds.tickUntil(env, controller, () -> switch (controller.state()) {
                case COMPLETED, STUCK, FAILED -> true;
                case PARTIAL -> controller.targetUnreachable();
                default -> false;
            }, () -> "navigation never settled: " + controller.state());
            return new Outcome(controller.state(), controller.targetUnreachable(), zombie.getPosition());
        } finally {
            zombie.remove();
        }
    }
}

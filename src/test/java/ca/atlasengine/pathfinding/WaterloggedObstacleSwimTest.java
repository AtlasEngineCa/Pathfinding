package ca.atlasengine.pathfinding;

import net.minestom.server.coordinate.Pos;
import net.minestom.server.entity.EntityCreature;
import net.minestom.server.entity.EntityType;
import net.minestom.server.instance.Instance;
import net.minestom.server.instance.block.Block;
import net.minestom.testing.Env;
import net.minestom.testing.EnvTest;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * A waterlogged block is water to the fluid system and still solid to the
 * body. Vanilla routes fish straight into such blocks; a swimmer here must
 * treat the cell by the shape that stands where it would rest.
 */
@EnvTest
class WaterloggedObstacleSwimTest {
    private static final Pos START = new Pos(0.5, 40.2, 0.5);
    private static final Pos GOAL = new Pos(8.5, 40, 0.5);

    @ParameterizedTest(name = "{0} {1}={2} blocks={3}")
    @CsvSource({
            "minecraft:oak_slab, type, bottom, true",
            "minecraft:oak_leaves, persistent, true, true",
            "minecraft:oak_trapdoor, half, bottom, true",
            "minecraft:mangrove_roots, waterlogged, true, true",
            // Shapes the body passes under or beside leave the channel open.
            "minecraft:oak_slab, type, top, false",
            "minecraft:ladder, facing, north, false",
            "minecraft:water, level, 0, false",
    })
    void swimmerIsNotRoutedIntoAWaterloggedSolid(String block, String property, String value, boolean blocks,
                                                Env env) {
        Instance instance = channel(env, 0);
        instance.setBlock(4, 40, 0, waterlogged(block, property, value));
        EntityCreature cod = TestWorlds.spawn(instance, EntityType.COD, START);
        try (var service = new AsyncEntityPathfindingService(1, 8);
             var controller = TestWorlds.builtinController(cod, service, 0.12)) {
            controller.moveTo(GOAL);
            run(env, controller);
            if (blocks) {
                assertEquals(NavigationState.PARTIAL, controller.state(), cod.getPosition()::toString);
                assertTrue(controller.targetUnreachable(), "the only way on is through a solid");
                assertTrue(cod.getPosition().x() < 4, cod.getPosition()::toString);
            } else {
                assertEquals(NavigationState.COMPLETED, controller.state(), cod.getPosition()::toString);
            }
        } finally {
            cod.remove();
        }
    }

    @ParameterizedTest
    @CsvSource({"minecraft:oak_slab, type, bottom", "minecraft:oak_leaves, persistent, true"})
    void swimmerGoesAroundAWaterloggedSolid(String block, String property, String value, Env env) {
        Instance instance = channel(env, 1);
        instance.setBlock(4, 40, 0, waterlogged(block, property, value));
        EntityCreature cod = TestWorlds.spawn(instance, EntityType.COD, START);
        try (var service = new AsyncEntityPathfindingService(1, 8);
             var controller = TestWorlds.builtinController(cod, service, 0.12)) {
            controller.moveTo(GOAL);
            run(env, controller);
            assertEquals(NavigationState.COMPLETED, controller.state(), cod.getPosition()::toString);
            assertTrue(controller.nodes().stream().noneMatch(node ->
                    node.graphX() == 4 && node.graphY() == 40 && node.graphZ() == 0), "route entered the solid");
        } finally {
            cod.remove();
        }
    }

    /** A sealed water channel one block deep along x, from z = 0 to z = {@code lastLane}. */
    private static Instance channel(Env env, int lastLane) {
        Instance instance = TestWorlds.loadedFlat(env, 1);
        for (int x = -2; x <= 10; x++) {
            for (int z = -1; z <= lastLane + 1; z++) {
                for (int y = 39; y <= 41; y++) {
                    boolean water = y == 40 && x >= 0 && x <= 8 && z >= 0 && z <= lastLane;
                    instance.setBlock(x, y, z, water ? Block.WATER : Block.STONE);
                }
            }
        }
        return instance;
    }

    private static Block waterlogged(String name, String property, String value) {
        Block block = Block.fromKey(name).withProperty(property, value);
        return block.properties().containsKey("waterlogged") ? block.withProperty("waterlogged", "true") : block;
    }

    private static void run(Env env, EntityNavigationController controller) {
        TestWorlds.tickUntil(env, controller, () -> switch (controller.state()) {
            case COMPLETED, STUCK, FAILED -> true;
            case PARTIAL -> controller.targetUnreachable();
            default -> false;
        }, () -> "navigation never settled: " + controller.state());
    }
}

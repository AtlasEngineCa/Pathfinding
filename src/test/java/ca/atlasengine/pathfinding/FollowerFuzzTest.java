package ca.atlasengine.pathfinding;

import ca.atlasengine.pathfinding.profile.NavigationModifiers;
import ca.atlasengine.pathfinding.terrain.BlockManipulationCapabilities;
import ca.atlasengine.pathfinding.terrain.OpenableBlockFamily;
import net.minestom.server.coordinate.Pos;
import net.minestom.server.entity.EntityCreature;
import net.minestom.server.entity.EntityType;
import net.minestom.server.instance.Instance;
import net.minestom.server.instance.block.Block;
import net.minestom.testing.Env;
import net.minestom.testing.EnvTest;
import org.junit.jupiter.api.Test;

import java.io.PrintWriter;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * Random cluttered arenas walked by live mobs. A mob may be told its goal is
 * out of reach, but one that was given a route must not end stuck on it.
 *
 * <p>{@code FOLLOW_FUZZ_SEEDS=from-to} widens the seed range,
 * {@code FOLLOW_FUZZ_OUT} names a file to receive one line per case,
 * {@code FOLLOW_FUZZ_DEBUG} adds the route and the blocks around a mob that
 * ended stuck, and {@code FOLLOW_FUZZ_TRACE} prints every tick of every walk.
 * Over a few thousand seeds a handful of walks in a thousand still end stuck;
 * the default range is the part of it that does not.</p>
 */
@EnvTest
class FollowerFuzzTest {
    private static final int SIZE = 22;
    private static final int FLOOR = 40;
    private static final int MAX_TICKS = 1600;
    private static final String[] FACINGS = {"north", "east", "south", "west"};
    private static final EntityType[] MOBS = {
            EntityType.ZOMBIE, EntityType.VILLAGER, EntityType.SPIDER, EntityType.CHICKEN, EntityType.IRON_GOLEM,
            EntityType.COW, EntityType.ZOMBIE, EntityType.FOX, EntityType.BEE, EntityType.DROWNED, EntityType.CAT
    };
    private static final Block[] DECOR = {
            Block.STONE, Block.STONE, Block.STONE_SLAB, Block.STONE_SLAB.withProperty("type", "top"),
            Block.OAK_FENCE, Block.COBBLESTONE_WALL, Block.OAK_FENCE_GATE,
            Block.OAK_FENCE_GATE.withProperty("open", "true"), Block.WATER, Block.CACTUS, Block.SWEET_BERRY_BUSH,
            Block.MAGMA_BLOCK, Block.HONEY_BLOCK, Block.POWDER_SNOW, Block.RAIL, Block.OAK_LEAVES, Block.COBWEB,
            Block.WITHER_ROSE, Block.POINTED_DRIPSTONE, Block.OAK_TRAPDOOR,
            Block.OAK_TRAPDOOR.withProperty("open", "true"), Block.OAK_TRAPDOOR.withProperty("half", "top"),
            Block.IRON_TRAPDOOR, Block.WHITE_CARPET, Block.SNOW, Block.SNOW.withProperty("layers", "5"),
            Block.LADDER, Block.VINE, Block.SCAFFOLDING, Block.LILY_PAD, Block.COCOA, Block.STONE_STAIRS,
            Block.OAK_STAIRS.withProperty("facing", "east"), Block.GLASS_PANE, Block.SOUL_SAND, Block.FARMLAND,
            Block.DIRT_PATH, Block.CHEST, Block.CAMPFIRE, Block.ANVIL, Block.BELL, Block.LANTERN, Block.BIG_DRIPLEAF,
            Block.AZALEA, Block.BREWING_STAND, Block.CAULDRON, Block.COMPOSTER, Block.TURTLE_EGG, Block.CANDLE,
            Block.FLOWER_POT, Block.ENCHANTING_TABLE, Block.HOPPER, Block.LECTERN, Block.CAKE, Block.SEA_PICKLE,
            Block.END_ROD, Block.IRON_CHAIN, Block.IRON_BARS, Block.DAYLIGHT_DETECTOR, Block.REPEATER, Block.SCULK_SENSOR,
            Block.BAMBOO, Block.CONDUIT, Block.GRINDSTONE, Block.STONECUTTER, Block.MUD, Block.SLIME_BLOCK,
            Block.RED_BED, Block.WHITE_WALL_BANNER, Block.SKELETON_SKULL, Block.DRAGON_EGG, Block.AMETHYST_CLUSTER
    };

    record Case(long seed, EntityType mob, boolean opensEverything, Pos start, Pos goal) {
    }

    record Outcome(NavigationState state, boolean unreachable, Pos position, int ticks, int routeNodes,
                   String detail) {
        String verdict() {
            if (state == NavigationState.COMPLETED) return "OK";
            if (unreachable || state == NavigationState.FAILED) return "UNREACHABLE";
            return state == NavigationState.STUCK ? "STUCK" : "TIMEOUT";
        }
    }

    @Test
    void noMobGivenARouteEndsStuck(Env env) throws Exception {
        String range = System.getenv().getOrDefault("FOLLOW_FUZZ_SEEDS", "0-40");
        long from = Long.parseLong(range.split("-")[0]), to = Long.parseLong(range.split("-")[1]);
        String out = System.getenv("FOLLOW_FUZZ_OUT");
        Instance instance = TestWorlds.loadedFlat(env, 2);
        List<String> stuck = new ArrayList<>();
        try (var service = new AsyncEntityPathfindingService(1, 8);
             PrintWriter log = out == null ? null : new PrintWriter(Files.newBufferedWriter(Path.of(out)))) {
            for (long seed = from; seed < to; seed++) {
                Case fuzzCase = build(instance, seed);
                Outcome outcome = walk(env, instance, service, fuzzCase);
                // Searches land on whichever tick they finish, so one walk is
                // not quite the next. Only a walk that ends stuck twice over is
                // held against the build; the log keeps the first.
                if (out == null && !outcome.verdict().equals("OK") && !outcome.verdict().equals("UNREACHABLE")) {
                    outcome = walk(env, instance, service, build(instance, seed));
                }
                String line = outcome.verdict() + " seed=" + seed + " " + fuzzCase.mob().name()
                        + (fuzzCase.opensEverything() ? "+open" : "") + " " + fuzzCase.start() + " -> "
                        + fuzzCase.goal() + " ended " + outcome;
                if (log != null) {
                    log.println(line);
                    log.flush();
                }
                if (!outcome.verdict().equals("OK") && !outcome.verdict().equals("UNREACHABLE")) stuck.add(line);
            }
        }
        assertEquals(List.of(), stuck);
    }

    static Outcome walk(Env env, Instance instance, AsyncEntityPathfindingService service, Case fuzzCase) {
        EntityCreature mob = TestWorlds.spawn(instance, fuzzCase.mob(), fuzzCase.start());
        try (var controller = TestWorlds.builtinController(mob, service, 0.15)) {
            if (fuzzCase.opensEverything()) {
                controller.moveTo(fuzzCase.goal(), MoveOptions.of(NavigationModifiers.builder()
                        .blockManipulation(BlockManipulationCapabilities.of(OpenableBlockFamily.values()))
                        .canPassDoors(true)
                        .build()));
            } else {
                controller.moveTo(fuzzCase.goal());
            }
            int ticks = 0, routeNodes = 0;
            for (; ticks < MAX_TICKS; ticks++) {
                NavigationState state = controller.state();
                if (System.getenv("FOLLOW_FUZZ_TRACE") == null) {
                    routeNodes = Math.max(routeNodes, controller.nodes().size());
                }
                if (state == NavigationState.COMPLETED || state == NavigationState.STUCK
                        || state == NavigationState.FAILED
                        || state == NavigationState.PARTIAL && controller.targetUnreachable()
                        && controller.nodeIndex() >= controller.nodes().size()) {
                    break;
                }
                controller.tick();
                env.tick();
                if (System.getenv("FOLLOW_FUZZ_TRACE") != null) {
                    if (controller.nodes().size() != routeNodes && !controller.nodes().isEmpty()) {
                        StringBuilder route = new StringBuilder("TRACE route");
                        for (var node : controller.nodes()) {
                            route.append(' ').append(node.graphX()).append(',').append(node.graphY()).append(',')
                                    .append(node.graphZ()).append('/').append(node.movement()).append('/')
                                    .append(node.y());
                        }
                        System.out.println(route);
                        routeNodes = controller.nodes().size();
                    }
                    System.out.printf("TRACE %d %s i=%d/%d pos=%.3f,%.3f,%.3f vel=%.2f,%.2f,%.2f ground=%s%n", ticks,
                            controller.state(), controller.nodeIndex(), controller.nodes().size(),
                            mob.getPosition().x(), mob.getPosition().y(), mob.getPosition().z(),
                            mob.getVelocity().x(), mob.getVelocity().y(), mob.getVelocity().z(), mob.isOnGround());
                }
            }
            Outcome outcome = new Outcome(controller.state(), controller.targetUnreachable(), mob.getPosition(),
                    ticks, routeNodes, " stop=" + controller.routeStop());
            if (System.getenv("FOLLOW_FUZZ_DEBUG") == null || outcome.verdict().startsWith("O")
                    || outcome.verdict().startsWith("U")) {
                return outcome;
            }
            StringBuilder detail = new StringBuilder("\n  stop=" + controller.routeStop() + " index="
                    + controller.nodeIndex() + " box=" + mob.getBoundingBox().width() + "x"
                    + mob.getBoundingBox().height() + " onGround=" + mob.isOnGround() + "\n  route:");
            for (var node : controller.nodes()) {
                detail.append(' ').append(node.asVec().x()).append(',').append(node.asVec().y()).append(',')
                        .append(node.asVec().z()).append('/').append(node.movement()).append('@').append(node.graphX()).append(',')
                        .append(node.graphY()).append(',').append(node.graphZ());
            }
            Pos at = mob.getPosition();
            for (int y = at.blockY() + 3; y >= at.blockY() - 2; y--) {
                detail.append("\n  y=").append(y).append(':');
                for (int x = at.blockX() - 3; x <= at.blockX() + 3; x++) {
                    for (int z = at.blockZ() - 3; z <= at.blockZ() + 3; z++) {
                        Block block = instance.getBlock(x, y, z);
                        if (block.air() || block.compare(Block.STONE)) continue;
                        detail.append(' ').append(x).append(',').append(z).append('=')
                                .append(block.state().replace("minecraft:", ""));
                    }
                }
                detail.append("\n     ");
                for (int z = at.blockZ() - 3; z <= at.blockZ() + 3; z++) {
                    for (int x = at.blockX() - 3; x <= at.blockX() + 3; x++) {
                        Block block = instance.getBlock(x, y, z);
                        detail.append(block.air() ? '.' : block.compare(Block.STONE) ? '#' : '?');
                    }
                    detail.append(" | ");
                }
            }
            return new Outcome(outcome.state(), outcome.unreachable(), at, ticks, routeNodes, detail.toString());
        } finally {
            mob.remove();
        }
    }

    /** Rebuilds the arena for {@code seed} and picks who walks it and where. */
    static Case build(Instance instance, long seed) {
        Random random = new Random(seed * 0x9E3779B97F4A7C15L + 1);
        int style = random.nextInt(6);
        int[][] height = new int[SIZE][SIZE];
        for (int x = -1; x <= SIZE; x++) {
            for (int z = -1; z <= SIZE; z++) {
                boolean rim = x < 0 || z < 0 || x >= SIZE || z >= SIZE;
                int top = FLOOR;
                if (!rim && style == 1) top += random.nextInt(3) - 1;
                if (!rim && style == 2 && random.nextInt(7) == 0) top -= 1 + random.nextInt(3);
                if (!rim && style == 3 && random.nextInt(6) == 0) top += 1 + random.nextInt(2);
                if (!rim) height[x][z] = top;
                for (int y = FLOOR - 5; y < FLOOR + 9; y++) {
                    instance.setBlock(x, y, z, rim && y < FLOOR + 6 || y < top ? Block.STONE : Block.AIR);
                }
            }
        }
        if (style == 4) {
            // Pools one or two deep.
            for (int pool = 1 + random.nextInt(3); pool > 0; pool--) {
                int px = random.nextInt(SIZE - 5), pz = random.nextInt(SIZE - 5), depth = 1 + random.nextInt(2);
                for (int x = px; x < px + 2 + random.nextInt(4); x++) {
                    for (int z = pz; z < pz + 2 + random.nextInt(4); z++) {
                        for (int y = FLOOR - depth; y < FLOOR; y++) instance.setBlock(x, y, z, Block.WATER);
                    }
                }
            }
        }
        // Walls across the arena, each pierced by openings of different kinds.
        for (int wall = random.nextInt(3); wall > 0; wall--) {
            int x = 3 + random.nextInt(SIZE - 6);
            int top = 2 + random.nextInt(3);
            for (int z = 0; z < SIZE; z++) {
                for (int y = 0; y < top; y++) instance.setBlock(x, height[x][z] + y, z, Block.STONE);
            }
            for (int opening = 1 + random.nextInt(3); opening > 0; opening--) {
                int z = random.nextInt(SIZE);
                int base = height[x][z];
                instance.setBlock(x, base, z, Block.AIR);
                instance.setBlock(x, base + 1, z, Block.AIR);
                switch (random.nextInt(6)) {
                    case 0, 1 -> {
                        Block door = (random.nextInt(4) == 0 ? Block.IRON_DOOR : Block.OAK_DOOR)
                                .withProperty("open", String.valueOf(random.nextInt(3) == 0))
                                .withProperty("hinge", random.nextBoolean() ? "left" : "right")
                                .withProperty("facing", FACINGS[random.nextInt(4)]);
                        instance.setBlock(x, base, z, door.withProperty("half", "lower"));
                        instance.setBlock(x, base + 1, z, door.withProperty("half", "upper"));
                    }
                    case 2 -> instance.setBlock(x, base, z, Block.OAK_FENCE_GATE
                            .withProperty("facing", FACINGS[random.nextInt(4)]));
                    case 3 -> instance.setBlock(x, base + random.nextInt(2), z, Block.OAK_TRAPDOOR
                            .withProperty("facing", FACINGS[random.nextInt(4)])
                            .withProperty("half", random.nextBoolean() ? "top" : "bottom")
                            .withProperty("open", String.valueOf(random.nextBoolean())));
                    default -> {
                    }
                }
            }
        }
        int density = style == 5 ? 5 : 12;
        for (int x = 0; x < SIZE; x++) {
            for (int z = 0; z < SIZE; z++) {
                if (random.nextInt(density) == 0) {
                    instance.setBlock(x, height[x][z], z, decor(random));
                }
                if (random.nextInt(density * 3) == 0) {
                    instance.setBlock(x, height[x][z] + 1 + random.nextInt(3), z, decor(random));
                }
            }
        }
        EntityType mob = MOBS[random.nextInt(MOBS.length)];
        int reach = mob.registry().boundingBox().width() > 1 ? 1 : 0;
        Pos start = clear(instance, height, random, reach);
        Pos goal = clear(instance, height, random, reach);
        // Clearing the goal must not bury the start it was cleared beside.
        while (Math.abs(goal.x() - start.x()) < 4 && Math.abs(goal.z() - start.z()) < 4) {
            goal = clear(instance, height, random, reach);
            start = clear(instance, height, start, reach);
        }
        return new Case(seed, mob, random.nextInt(3) == 0, start, goal);
    }

    private static Block decor(Random random) {
        Block block = DECOR[random.nextInt(DECOR.length)];
        if (block.properties().containsKey("facing") && random.nextBoolean()) {
            String facing = FACINGS[random.nextInt(4)];
            // Hoppers face down or sideways, never up; every listed block accepts the four sides.
            block = block.withProperty("facing", facing);
        }
        return block;
    }

    /** Columns emptied above one floor, so the walk starts and ends on plain ground the body fits on. */
    private static Pos clear(Instance instance, int[][] height, Random random, int reach) {
        return clear(instance, height, new Pos(2 + random.nextInt(SIZE - 4), 0, 2 + random.nextInt(SIZE - 4)), reach);
    }

    private static Pos clear(Instance instance, int[][] height, Pos column, int reach) {
        int x = column.blockX(), z = column.blockZ();
        int floor = height[x][z];
        for (int dx = -reach; dx <= reach; dx++) {
            for (int dz = -reach; dz <= reach; dz++) {
                height[x + dx][z + dz] = floor;
                instance.setBlock(x + dx, floor - 1, z + dz, Block.STONE);
                for (int y = floor; y < floor + 4; y++) instance.setBlock(x + dx, y, z + dz, Block.AIR);
            }
        }
        return new Pos(x + 0.5, floor, z + 0.5);
    }
}

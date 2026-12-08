package ca.atlasengine.pathfinding;

import ca.atlasengine.pathfinding.profile.BuiltinNavigationProfiles;
import ca.atlasengine.pathfinding.profile.NavigationMode;
import ca.atlasengine.pathfinding.result.PathResult;
import ca.atlasengine.pathfinding.result.PathNode;
import ca.atlasengine.pathfinding.terrain.TerrainType;
import ca.atlasengine.pathfinding.search.EntityPathfinder;
import ca.atlasengine.pathfinding.search.EntityTraversalState;
import ca.atlasengine.pathfinding.search.NavigationRequest;
import ca.atlasengine.pathfinding.search.SearchControl;
import net.minestom.server.collision.BoundingBox;
import net.minestom.server.coordinate.Vec;
import net.minestom.server.entity.EntityType;
import net.minestom.server.instance.block.Block;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.ArrayDeque;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.function.Predicate;
import java.util.SplittableRandom;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.*;

class MobSizeRouteTest {
    enum Course { OPEN, SHORTCUT_AND_DETOUR, LOW_GATE, SEALED }

    record Body(double width, double height, double depth) {
        Vec waypointAt(int x, int z) {
            return new Vec(x + ((int) width + 1) * 0.5, 1, z + ((int) depth + 1) * 0.5);
        }
    }
    private static final Body[] BODIES = {
            new Body(0.25, 0.3, 0.25), new Body(0.6, 1.95, 0.6),
            new Body(0.99, 0.99, 0.99), new Body(1, 1, 1),
            new Body(1.8, 1.8, 1.8), new Body(2.8, 3.2, 2.8),
            new Body(0.6, 1.1, 2.8), new Body(2.8, 1.1, 0.6)
    };

    static Stream<Arguments> routes() {
        return Stream.of(EntityType.ZOMBIE, EntityType.BEE, EntityType.COD,
                        EntityType.SPIDER, EntityType.AXOLOTL)
                .flatMap(type -> Arrays.stream(BODIES).flatMap(body -> Arrays.stream(Course.values())
                        .flatMap(course -> Stream.of(false, true)
                                .map(rotated -> Arguments.of(type, body, course, rotated)))));
    }

    @ParameterizedTest(name = "{0} {1} {2} rotated={3}")
    @MethodSource("routes")
    void bodyFitsTheEntireRoute(EntityType type, Body body, Course course, boolean rotated) {
        var profile = BuiltinNavigationProfiles.forEntityType(type);
        boolean water = profile.mode() == NavigationMode.WATER;
        Block interior = water ? Block.WATER : Block.AIR;
        Block.Getter world = (x, y, z, condition) -> {
            int along = rotated ? z : x;
            int across = rotated ? x : z;
            if (along < -4 || along > 15 || across < -4 || across > 11 || y < 1 || y > 5)
                return Block.STONE;
            if (along != 5 || course == Course.OPEN) return interior;
            boolean shortcut = course != Course.SEALED && across == 0 && y <= 2;
            boolean detour = course == Course.SHORTCUT_AND_DETOUR && across >= 6 && across <= 9;
            return shortcut || detour ? interior : Block.STONE;
        };
        double lateralExtent = rotated ? body.width : body.depth;
        // Minecraft scans floor(extent + 1) cells, including at exactly one block.
        boolean fitsShortcut = lateralExtent < 1 && body.height < 2;
        boolean reachable = course == Course.OPEN || course == Course.SHORTCUT_AND_DETOUR
                || course == Course.LOW_GATE && fitsShortcut;
        var box = new BoundingBox(body.width, body.height, body.depth);
        Vec start = body.waypointAt(0, 0);
        Vec goal = rotated ? new Vec(0.5, 1, 10.5) : new Vec(10.5, 1, 0.5);
        var request = NavigationRequest.builder(world, start, goal, box, profile)
                .maxPathLength(48).maxVisitedMultiplier(8).build();
        var path = new EntityPathfinder().findPath(request, SearchControl.NONE);
        assertEquals(reachable, path.found(), () -> path.stop() + " " + path.nodes());
        assertClearRoute(world, box, path);
        if (course == Course.SHORTCUT_AND_DETOUR) {
            boolean usedDetour = path.nodes().stream().anyMatch(node ->
                    (rotated ? node.graphX() : node.graphZ()) >= 6);
            assertEquals(!fitsShortcut, usedDetour);
        }
    }

    static Stream<Arguments> restartPoints() {
        return Stream.of(EntityType.ZOMBIE, EntityType.SPIDER, EntityType.AXOLOTL,
                        EntityType.BEE, EntityType.COD)
                .flatMap(type -> Arrays.stream(BODIES).flatMap(body ->
                        Stream.of(-9, 0, 9).map(origin -> Arguments.of(type, body, origin))));
    }

    @ParameterizedTest(name = "{0} {1} replan at corner {2}")
    @MethodSource("restartPoints")
    void routeCanRestartExactlyAtItsOwnWaypoint(EntityType type, Body body, int origin) {
        var box = new BoundingBox(body.width, body.height, body.depth);
        Block interior = type == EntityType.COD ? Block.WATER : Block.AIR;
        Block.Getter world = (x, y, z, condition) ->
                x < origin || z < origin || y < 1 ? Block.STONE : interior;
        var profile = BuiltinNavigationProfiles.forEntityType(type);
        var target = new Vec(origin + 8, 1, origin + 5);
        Vec start = body.waypointAt(origin, origin);
        var engine = new EntityPathfinder();
        var path = engine.findPath(NavigationRequest.builder(world, start, target, box, profile).build(),
                SearchControl.NONE);
        assertTrue(path.found(), path::toString);
        assertEquals(start, path.nodes().getFirst().asVec());
        Vec seam = path.nodes().get(path.nodes().size() / 2).asVec();
        var replacement = engine.findPath(NavigationRequest.builder(world, seam, target, box, profile).build(),
                SearchControl.NONE);
        assertTrue(replacement.found(), replacement::toString);
        assertEquals(seam, replacement.nodes().getFirst().asVec());
    }

    static Stream<Arguments> splitFloors() {
        return Stream.of(0.6, 1.0, 1.8, 2.8).flatMap(width ->
                Stream.of(false, true).flatMap(rotated -> Stream.of(false, true)
                        .map(reversed -> Arguments.of(width, rotated, reversed))));
    }

    @ParameterizedTest(name = "body width {0} on a split floor rotated={1} reversed={2}")
    @MethodSource("splitFloors")
    void bodyRestsOnHighestSurfaceAcrossItsWidth(double width, boolean rotated, boolean reversed) {
        int lane = (int) width + 1;
        Body body = rotated ? new Body(width, 1.8, 0.6) : new Body(0.6, 1.8, width);
        var box = new BoundingBox(body.width, body.height, body.depth);
        Block slab = Block.STONE_SLAB.withProperty("type", "bottom");
        Block.Getter world = (x, y, z, condition) -> {
            int across = rotated ? x : z;
            if (across < 0 || across >= lane || y < 0) return Block.STONE;
            if (y == 0) return across == 0 ? slab : Block.STONE;
            return Block.AIR;
        };
        int from = reversed ? 8 : 0;
        int to = reversed ? 0 : 8;
        Vec start = body.waypointAt(rotated ? 0 : from, rotated ? from : 0)
                .withY(lane == 1 ? 0.5 : 1.0);
        Vec goal = new Vec(rotated ? 0 : to, 1, rotated ? to : 0);
        var request = NavigationRequest.builder(world, start, goal, box,
                BuiltinNavigationProfiles.forEntityType(EntityType.ZOMBIE)).build();
        var path = new EntityPathfinder().findPath(request, SearchControl.NONE);
        assertTrue(path.found(), path::toString);
        for (var node : path.nodes()) assertEquals(start.y(), node.y());
        assertClearRoute(world, box, path);
    }


    static Stream<Arguments> mazes() {
        return Stream.of(EntityType.ZOMBIE, EntityType.COD, EntityType.BEE)
                .flatMap(type -> Arrays.stream(BODIES).flatMap(body ->
                        Stream.of(19, 31, 43, 61, 73, 89, 103, 127)
                                .map(seed -> Arguments.of(type, body, seed))));
    }

    @ParameterizedTest(name = "{0} {1} maze seed {2}")
    @MethodSource("mazes")
    void seededMazeAgreesWithIndependentFloodFill(EntityType type, Body body, int seed) {
        boolean[][] open = new boolean[17][17];
        var random = new SplittableRandom(seed);
        for (int x = 0; x < open.length; x++) {
            for (int z = 0; z < open[x].length; z++) {
                open[x][z] = random.nextDouble() > 0.17 || (x < 5 && z < 5) || (x >= 12 && z >= 12);
            }
        }
        boolean swims = type == EntityType.COD;
        Block interior = swims ? Block.WATER : Block.AIR;
        Block.Getter world = (x, y, z, condition) ->
                x >= 0 && x < open.length && z >= 0 && z < open.length
                        && open[x][z] && y >= 1 && y <= 4 ? interior : Block.STONE;
        var box = new BoundingBox(body.width, body.height, body.depth);
        Vec start = body.waypointAt(1, 1);
        var request = NavigationRequest.builder(world, start, new Vec(13.5, 1, 13.5),
                box, BuiltinNavigationProfiles.forEntityType(type)).maxPathLength(256).build();
        var path = new EntityPathfinder().findPath(request, SearchControl.NONE);
        boolean reachable = canReach(new Vec(1, 1, 1), new Vec(13, 1, 13),
                p -> p.blockY() == 1 && fits(open, body, p.blockX(), p.blockZ()));
        assertEquals(reachable, path.found(), path::toString);
        assertClearRoute(world, box, path);
    }

    static Stream<Arguments> volumeMazes() {
        return Stream.of(EntityType.BEE, EntityType.COD).flatMap(type -> Arrays.stream(BODIES)
                .flatMap(body -> Stream.of(2, 3, 5, 7, 11, 13, 17, 19)
                        .map(seed -> Arguments.of(type, body, seed))));
    }

    @ParameterizedTest(name = "{0} {1} 3D passage seed {2}")
    @MethodSource("volumeMazes")
    void volumeMazeMatchesIndependentFloodFill(EntityType type, Body body, int seed) {
        var random = new SplittableRandom(seed);
        int sizeY = 8, sizeZ = 9;
        boolean[][][] solid = new boolean[17][sizeY][sizeZ];
        for (int x : new int[]{4, 8, 12}) {
            int gapHeight = random.nextInt(2, 6), gapWidth = random.nextInt(2, 6);
            int gapY = random.nextInt(sizeY - gapHeight + 1), gapZ = random.nextInt(sizeZ - gapWidth + 1);
            for (int y = 0; y < sizeY; y++) {
                for (int z = 0; z < sizeZ; z++) {
                    solid[x][y][z] = y < gapY || y >= gapY + gapHeight || z < gapZ || z >= gapZ + gapWidth;
                }
            }
        }
        Block medium = type == EntityType.BEE ? Block.AIR : Block.WATER;
        Block.Getter world = (x, y, z, condition) -> x >= 0 && x < solid.length && y >= 0 && y < sizeY
                && z >= 0 && z < sizeZ && !solid[x][y][z] ? medium : Block.STONE;
        var box = new BoundingBox(body.width, body.height, body.depth);
        Vec goal = new Vec(14, 1, 1);
        var request = NavigationRequest.builder(world, body.waypointAt(0, 1), goal, box,
                        BuiltinNavigationProfiles.forEntityType(type))
                .entityState(new EntityTraversalState(false, false, Set.of(), 0, sizeY - 1, List.of()))
                .maxPathLength(256).build();
        boolean reachable = canReach(new Vec(0, 1, 1), goal, p -> {
            int x = p.blockX(), y = p.blockY(), z = p.blockZ();
            if (y < 0 || y + body.height > sizeY) return false;
            for (int dx = 0; dx <= (int) body.width; dx++) {
                for (int dz = 0; dz <= (int) body.depth; dz++) {
                    for (int dy = 0; dy <= (int) body.height && y + dy < sizeY; dy++) {
                        if (world.getBlock(x + dx, y + dy, z + dz) == Block.STONE) return false;
                    }
                }
            }
            return true;
        });
        var path = new EntityPathfinder().findPath(request, SearchControl.NONE);
        assertEquals(reachable, path.found(), path::toString);
        assertClearRoute(world, box, path);
    }

    // Cardinal connectivity suffices: a legal diagonal also admits its component steps.
    private static boolean canReach(Vec start, Vec goal, Predicate<Vec> fits) {
        var seen = new HashSet<Vec>();
        var queue = new ArrayDeque<Vec>();
        queue.add(start);
        seen.add(start);
        var steps = List.of(new Vec(1, 0, 0), new Vec(-1, 0, 0), new Vec(0, 1, 0),
                new Vec(0, -1, 0), new Vec(0, 0, 1), new Vec(0, 0, -1));
        while (!queue.isEmpty()) {
            Vec cell = queue.remove();
            if (cell.equals(goal)) return true;
            for (Vec step : steps) {
                Vec next = cell.add(step);
                if (seen.add(next) && fits.test(next)) queue.add(next);
            }
        }
        return false;
    }

    private static boolean fits(boolean[][] open, Body body, int x, int z) {
        int farX = x + (int) body.width, farZ = z + (int) body.depth;
        if (x < 0 || z < 0 || farX >= open.length || farZ >= open.length) return false;
        for (int i = x; i <= farX; i++)
            for (int j = z; j <= farZ; j++)
                if (!open[i][j]) return false;
        return true;
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void wideSwimmerChecksTheFarSideOfABreachOrWaterloggedCell(boolean breach) {
        var box = new BoundingBox(1.8, 0.6, 1.8);
        Block.Getter world = (x, y, z, condition) -> {
            if (breach && x == 3 && z == 0) {
                if (y == -1) return Block.WATER;
                if (y == 0) return Block.AIR;
            }
            if (x == 3 && z == (breach ? 1 : 0) && y == 0)
                return Block.OAK_STAIRS.withProperty("waterlogged", "true");
            return x >= 0 && x <= 8 && y == 0 && z >= 0 && z < 2 ? Block.WATER : Block.STONE;
        };
        var request = NavigationRequest.builder(world, new Vec(1, 0, 1), new Vec(7, 0, 0), box,
                BuiltinNavigationProfiles.forEntityType(EntityType.DOLPHIN)).build();
        var path = new EntityPathfinder().findPath(request, SearchControl.NONE);
        assertFalse(path.found());
        assertTrue(path.nodes().stream().allMatch(node -> node.graphX() < 2), path::toString);
    }

    static Stream<Arguments> waterlineStarts() {
        return Arrays.stream(BODIES).flatMap(body -> Stream.of(-4, 0, 1)
                .map(feetY -> Arguments.of(body, feetY)));
    }

    @ParameterizedTest(name = "{0} restarts at waterline Y={1}")
    @MethodSource("waterlineStarts")
    void firstSwimWaypointReportsTheOccupiedTerrain(Body body, int feetY) {
        Block.Getter waterline = (x, y, z, condition) -> y <= 0 ? Block.WATER : Block.AIR;
        var box = new BoundingBox(body.width, body.height, body.depth);
        var request = NavigationRequest.builder(waterline, body.waypointAt(0, 0).withY(feetY),
                new Vec(0, feetY, 0), box, BuiltinNavigationProfiles.forEntityType(EntityType.DOLPHIN)).build();
        var path = new EntityPathfinder().findPath(request, SearchControl.NONE);
        assertTrue(path.found(), path::toString);
        assertEquals(1, path.nodes().size());
        boolean breaches = feetY + (int) body.height > 0;
        assertEquals(breaches ? TerrainType.BREACH : TerrainType.WATER, path.nodeCosts().getFirst().terrain());
        assertEquals(breaches ? PathNode.Movement.BREACH : PathNode.Movement.SWIM, path.nodes().getFirst().movement());
        assertEquals(0, path.nodeCosts().getFirst().malus());
    }

    static Stream<Arguments> surfaceBanks() {
        return Arrays.stream(BODIES).flatMap(body -> Stream.of(EntityType.DOLPHIN, EntityType.COD)
                .flatMap(type -> Stream.of(false, true).map(roof -> Arguments.of(body, type, roof))));
    }

    @ParameterizedTest(name = "{0} {1} crosses a bank with roof={2}")
    @MethodSource("surfaceBanks")
    void bankRequiresEnoughSubmergedClearanceOrBreaching(Body body, EntityType type, boolean roof) {
        int lane = (int) body.depth + 1;
        Block.Getter bank = (x, y, z, condition) -> {
            if (x < -2 || x > 14 || z < 0 || z >= lane || y < -4) return Block.STONE;
            if (x == 5 && (y < 0 || roof && y > 0)) return Block.STONE;
            return y <= 0 ? Block.WATER : Block.AIR;
        };
        var box = new BoundingBox(body.width, body.height, body.depth);
        var request = NavigationRequest.builder(bank, body.waypointAt(0, 0).withY(-3),
                new Vec(10, -3, 0), box, BuiltinNavigationProfiles.forEntityType(type)).build();
        var path = new EntityPathfinder().findPath(request, SearchControl.NONE);
        boolean fullySubmerged = body.height < 1;
        assertEquals(fullySubmerged || type == EntityType.DOLPHIN && !roof, path.found(), path::toString);
        assertClearRoute(bank, box, path);
        if (path.found() && !fullySubmerged) {
            assertTrue(path.nodes().stream().anyMatch(n -> n.movement() == PathNode.Movement.BREACH));
        }
    }

    private static void assertClearRoute(Block.Getter world, BoundingBox box, PathResult path) {
        Vec previous = path.nodes().getFirst().asVec();
        for (var node : path.nodes()) {
            Vec end = node.asVec();
            for (int sample = 1; sample <= 8; sample++) {
                assertClear(world, box, previous.lerp(end, sample / 8.0));
            }
            previous = end;
        }
    }

    private static void assertClear(Block.Getter world, BoundingBox box, Vec feet) {
        var min = feet.add(box.relativeStart());
        var max = feet.add(box.relativeEnd());
        for (int x = min.blockX(); x <= max.blockX(); x++) {
            for (int y = min.blockY(); y <= max.blockY(); y++) {
                for (int z = min.blockZ(); z <= max.blockZ(); z++) {
                    var shape = world.getBlock(x, y, z).collisionShape();
                    assertFalse(shape.intersectBox(feet.sub(x, y, z), box),
                            () -> "collision at " + feet + " for " + box);
                }
            }
        }
    }
}

package ca.atlasengine.pathfinding;

import ca.atlasengine.pathfinding.profile.BuiltinNavigationProfiles;
import ca.atlasengine.pathfinding.profile.GroundCapabilities;
import ca.atlasengine.pathfinding.profile.NavigationMode;
import ca.atlasengine.pathfinding.profile.NavigationProfile;
import ca.atlasengine.pathfinding.profile.PlatformJumpCapabilities;
import ca.atlasengine.pathfinding.terrain.MobTraversalProfile;
import ca.atlasengine.pathfinding.result.PathStatus;
import ca.atlasengine.pathfinding.result.PathStop;
import ca.atlasengine.pathfinding.search.EntityPathfinder;
import ca.atlasengine.pathfinding.search.EntityTraversalState;
import ca.atlasengine.pathfinding.search.NavigationRequest;
import ca.atlasengine.pathfinding.search.SearchControl;
import net.minestom.server.collision.BoundingBox;
import net.minestom.server.coordinate.Pos;
import net.minestom.server.coordinate.Vec;
import net.minestom.server.entity.EntityType;
import net.minestom.server.instance.block.Block;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.MethodSource;

import java.util.List;
import java.util.Set;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.*;

class BuildHeightBoundaryTest {
    enum Opening { SEALED, FLOOR, CEILING }

    static Stream<Arguments> volumeWalls() {
        return Stream.of(EntityType.BEE, EntityType.COD, EntityType.DOLPHIN).flatMap(type ->
                Stream.of(0.4, 1.8, 2.8).flatMap(height -> Stream.of(Opening.values())
                        .flatMap(opening -> Stream.of(-48, 36).map(minY ->
                                Arguments.of(type, height, opening, minY)))));
    }

    @ParameterizedTest(name = "{0} height {1} wall={2} minY={3}")
    @MethodSource("volumeWalls")
    void fullBodyFitsDimensionAndWallOpening(EntityType type, double height, Opening opening, int minY) {
        int maxY = minY + 5;
        Block medium = type == EntityType.BEE ? Block.AIR : Block.WATER;
        Block.Getter world = (x, y, z, condition) -> {
            if (y < minY || y > maxY) return medium;
            if (z < 0 || z > 1 || x < 0 || x > 8) return Block.STONE;
            if (x != 4) return medium;
            boolean gap = opening == Opening.FLOOR && y < minY + 2
                    || opening == Opening.CEILING && y > maxY - 2;
            return gap ? medium : Block.STONE;
        };
        var request = NavigationRequest.builder(world, new Pos(1, minY + 2, 1),
                        new Pos(6, minY + 2, 0), new BoundingBox(1.8, height, 1.8),
                        BuiltinNavigationProfiles.forEntityType(type))
                .entityState(new EntityTraversalState(false, false, Set.of(), minY, maxY, List.of()))
                .build();
        var path = new EntityPathfinder().findPath(request, SearchControl.NONE);
        assertEquals(opening != Opening.SEALED && height < 2, path.found(), path::toString);
        if (!path.found()) assertEquals(PathStop.FRONTIER_EXHAUSTED, path.stop());
        assertTrue(path.nodes().stream().allMatch(n -> n.y() >= minY && n.y() + height <= maxY + 1), path::toString);
    }

    static Stream<Arguments> groundCorridors() {
        return Stream.of(EntityType.ZOMBIE, EntityType.SPIDER, EntityType.FROG).flatMap(type ->
                Stream.of(Integer.MIN_VALUE + 1, -48, 36, Integer.MAX_VALUE - 3).flatMap(minY -> Stream.of(0.4, 1.8)
                        .map(width -> Arguments.of(type, minY, width))));
    }

    @ParameterizedTest(name = "{0} width {2} in three-block dimension at {1}")
    @MethodSource("groundCorridors")
    void groundRouteFitsExactlyWithoutReadingPastDimension(EntityType type, int minY, double width) {
        int maxY = minY + 2;
        Block.Getter world = (x, y, z, condition) -> {
            assertTrue(y >= minY && y <= maxY, () -> "out-of-world read at " + y);
            return y == minY ? Block.STONE : Block.AIR;
        };
        Pos start = new Pos(0.5, minY + 1, 0.5);
        var request = NavigationRequest.builder(world, start, start.add(6, 0, 0),
                        new BoundingBox(width, 2, width), BuiltinNavigationProfiles.forEntityType(type))
                .entityState(new EntityTraversalState(true, false, Set.of(), minY, maxY, List.of()))
                .build();
        var path = new EntityPathfinder().findPath(request, SearchControl.NONE);
        assertTrue(path.found(), path::toString);
        assertTrue(path.nodes().stream().allMatch(node -> node.y() == minY + 1));
    }

    @ParameterizedTest
    @CsvSource({"3, false", "4, true"})
    void platformJumpNeedsHeadroomThroughoutTheArc(int maxY, boolean fits) {
        Block.Getter islands = (x, y, z, condition) -> {
            assertTrue(y >= 0 && y <= maxY);
            return y == 0 && z == 0 && (x == 0 || x == 3) ? Block.STONE : Block.AIR;
        };
        var jump = PlatformJumpCapabilities.builder().maxHorizontalDistance(3).apexClearance(1).build();
        var profile = NavigationProfile.builder(NavigationMode.GROUND, MobTraversalProfile.DEFAULT,
                GroundCapabilities.STANDARD.withPlatformJump(jump)).build();
        var request = NavigationRequest.builder(islands, new Pos(0.5, 1, 0.5), new Pos(3.5, 1, 0.5),
                        new BoundingBox(0.6, 1.8, 0.6), profile)
                .entityState(new EntityTraversalState(true, false, Set.of(), 0, maxY, List.of()))
                .build();
        var path = new EntityPathfinder().findPath(request, SearchControl.NONE);
        assertEquals(fits, path.found(), path::toString);
    }

    static Stream<Arguments> thinDimensions() {
        return thinDimensionsFor(EntityType.BEE, EntityType.COD, EntityType.DOLPHIN);
    }

    private static Stream<Arguments> thinDimensionsFor(EntityType... types) {
        return Stream.of(types).flatMap(type ->
                Stream.of(Integer.MIN_VALUE + 1, -3, Integer.MAX_VALUE - 3)
                        .map(minY -> Arguments.of(type, minY)));
    }

    @ParameterizedTest(name = "{0} fits exactly at minY={1}")
    @MethodSource("thinDimensions")
    void exactHeightCanTravelAndSelectTheReachableTarget(EntityType type, int minY) {
        int maxY = minY + 2;
        Block medium = type == EntityType.BEE ? Block.AIR : Block.WATER;
        Block.Getter world = (x, y, z, condition) -> {
            assertTrue(y >= minY && y <= maxY, () -> "out-of-world read at " + y);
            return medium;
        };
        Pos start = new Pos(0.5, minY, 0.5);
        Pos unreachable = start.add(0, 1, 0);
        Pos reachable = start.add(5, 0, 0);
        var state = new EntityTraversalState(false, false, Set.of(), minY, maxY, List.of());
        var request = NavigationRequest.builder(world, start, unreachable, new BoundingBox(0.6, 3, 0.6),
                        BuiltinNavigationProfiles.forEntityType(type)).entityState(state).build();
        var path = new EntityPathfinder().findPathToAny(request, List.of(unreachable, reachable), SearchControl.NONE);
        assertTrue(path.found(), path::toString);
        assertEquals(reachable.asVec(), path.nodes().getLast().asVec());
        assertTrue(path.nodes().stream().allMatch(n -> n.y() == minY));
    }

    static Stream<Arguments> invalidStarts() {
        return Stream.concat(thinDimensions(), thinDimensionsFor(EntityType.ZOMBIE, EntityType.SPIDER, EntityType.FROG));
    }

    @ParameterizedTest(name = "{0} invalid starting body at minY={1}")
    @MethodSource("invalidStarts")
    void invalidStartingBoxCannotImmediatelyReachItsOwnCell(EntityType type, int minY) {
        int maxY = minY + 2;
        Block.Getter world = (x, y, z, condition) -> fail("invalid start read terrain at " + y);
        var state = new EntityTraversalState(false, false, Set.of(), minY, maxY, List.of());
        Pos start = new Pos(0.5, minY, 0.5);
        for (var box : List.of(new BoundingBox(0.6, 3.1, 0.6),
                new BoundingBox(0.6, 1, 0.6, new Vec(-0.3, -0.25, -0.3)),
                new BoundingBox(0.6, 1, 0.6, new Vec(-0.3, 2.1, -0.3)))) {
            var request = NavigationRequest.builder(world, start, start, box,
                    BuiltinNavigationProfiles.forEntityType(type)).entityState(state).build();
            var path = new EntityPathfinder().findPath(request, SearchControl.NONE);
            assertEquals(PathStatus.INVALID_REQUEST, path.status());
            assertTrue(path.nodes().isEmpty());
            assertEquals(0, path.visitedNodes());
        }
    }

    @Test
    void solidFluidColumnStopsAtTheWorldCeiling() {
        Block.Getter water = (x, y, z, condition) -> {
            assertTrue(y <= 20, "fluid surface scan escaped the world");
            return Block.WATER;
        };
        for (var standable : List.of(Set.<Block>of(), Set.of(Block.WATER))) {
            var request = NavigationRequest.builder(water, new Pos(0.5, 2, 0.5),
                            new Pos(0.5, 15, 0.5), new BoundingBox(0.5, 0.5, 0.5),
                            BuiltinNavigationProfiles.forEntityType(EntityType.CHICKEN))
                    .entityState(new EntityTraversalState(false, true, standable, 0, 15, List.of()))
                    .build();
            var result = new EntityPathfinder().findPath(request, SearchControl.NONE);
            assertEquals(15, result.nodes().getFirst().graphY());
        }
    }

    @Test
    void distantVerticalCoordinatesOnlyScanTheConfiguredWorld() {
        Block.Getter world = (x, y, z, condition) -> {
            assertTrue(Math.abs((long) y) < 32, "out-of-world block read at " + y);
            return y == 0 ? Block.STONE : Block.AIR;
        };
        for (int targetY : new int[]{Integer.MIN_VALUE, Integer.MAX_VALUE}) {
            var request = NavigationRequest.builder(world, new Pos(0.5, 1, 0.5),
                            new Pos(3.5, targetY, 0.5), new BoundingBox(0.6, 1.8, 0.6),
                            BuiltinNavigationProfiles.forEntityType(EntityType.ZOMBIE))
                    .entityState(new EntityTraversalState(true, false, Set.of(), -8, 15, List.of()))
                    .build();
            var path = new EntityPathfinder().findPath(request, SearchControl.NONE);
            assertTrue(path.found());
            assertEquals(1, path.nodes().getLast().graphY());
        }
    }

    @Test
    void groundSearchCannotStandAboveHighestBuildableBlock() {
        TestWorld world = new TestWorld().floor(-2, 6, -2, 2, 15,
                Block.STONE);
        NavigationRequest request = NavigationRequest.builder(world,
                        new Pos(0.5, 16, 0.5), new Pos(4.5, 16, 0.5),
                        new BoundingBox(0.6, 1.8, 0.6),
                        BuiltinNavigationProfiles.forEntityType(
                                EntityType.ZOMBIE))
                .entityState(new EntityTraversalState(true, false, Set.of(),
                        -16, 15, List.of()))
                .build();

        var result = new EntityPathfinder().findPath(request,
                SearchControl.NONE);

        assertNotEquals(PathStatus.FOUND, result.status(),
                "a ground route cannot place the mob wholly above max height");
    }
}

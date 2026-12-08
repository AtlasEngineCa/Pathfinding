package ca.atlasengine.pathfinding;

import ca.atlasengine.pathfinding.influence.BlockAvoidanceInfluence;
import ca.atlasengine.pathfinding.influence.InfluenceResult;
import ca.atlasengine.pathfinding.influence.NavigationInfluence;
import ca.atlasengine.pathfinding.influence.NavigationZoneInfluence;
import ca.atlasengine.pathfinding.influence.ReturnRadiusInfluence;
import ca.atlasengine.pathfinding.profile.BuiltinNavigationProfiles;
import ca.atlasengine.pathfinding.profile.NavigationProfile;
import ca.atlasengine.pathfinding.result.PathResult;
import ca.atlasengine.pathfinding.search.CancellationToken;
import ca.atlasengine.pathfinding.search.EntityPathfinder;
import ca.atlasengine.pathfinding.search.NavigationRequest;
import ca.atlasengine.pathfinding.search.SearchControl;
import net.minestom.server.collision.BoundingBox;
import net.minestom.server.coordinate.Pos;
import net.minestom.server.coordinate.Vec;
import net.minestom.server.entity.EntityType;
import net.minestom.server.instance.block.Block;
import org.junit.jupiter.api.Test;

import java.util.HashSet;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

class NavigationInfluenceTest {
    private static final BoundingBox BOX = new BoundingBox(0.6, 1.8, 0.6);

    @Test
    void avoidanceUsesBlockTypeAndClipsItsScanAtIntegerCoordinates() {
        var open = new BlockAvoidanceInfluence(Set.of(Block.OAK_DOOR.withProperty("open", "true")), 1, true, 0);
        var closed = new BlockAvoidanceInfluence(Set.of(Block.OAK_DOOR), 1, true, 0);
        assertEquals(open, closed);
        assertEquals(open.hashCode(), closed.hashCode());
        var atLimit = new Vec(Integer.MAX_VALUE, 0, Integer.MIN_VALUE);
        var visited = new HashSet<Vec>();
        Block.Getter world = (x, y, z, condition) -> {
            assertTrue(visited.add(new Vec(x, y, z)));
            return Block.AIR;
        };
        assertEquals(InfluenceResult.NONE, open.evaluate(world, atLimit, BOX));
        assertEquals(12, visited.size());
        assertTrue(open.evaluate((x, y, z, condition) -> Block.OAK_DOOR, atLimit, BOX).blocked());
    }

    @Test
    void blockAvoidanceRadiusAndCancellationBoundScanWork() {
        assertThrows(IllegalArgumentException.class,
                () -> new BlockAvoidanceInfluence(
                        Set.of(Block.LAVA),
                        BlockAvoidanceInfluence.MAX_RADIUS + 1,
                        true, 0));

        TestWorld world = flat();
        BlockAvoidanceInfluence influence = new BlockAvoidanceInfluence(
                Set.of(Block.LAVA), BlockAvoidanceInfluence.MAX_RADIUS,
                true, 0);
        long before = world.reads();
        InfluenceResult interrupted = influence.evaluate(
                world, new Vec(0.5, 1, 0.5), BOX,
                new SearchControl(CancellationToken.NONE,
                        System.nanoTime() - 1));

        assertTrue(interrupted.blocked());
        assertEquals(0, world.reads() - before,
                "an expired search must stop before the first cubic scan read");
    }

    @Test
    void aGroundSearchEvaluatesItsSnapshotInfluencesOncePerFlatCell() {
        Set<Vec> seen = new HashSet<>();
        NavigationInfluence influence = (blocks, point, box) -> {
            assertTrue(seen.add(point.asVec()), () -> "repeated influence evaluation at " + point);
            return InfluenceResult.penalty(1, "soft terrain");
        };
        var request = NavigationRequest.builder(flat(), new Vec(0.5, 1, 0.5),
                        new Vec(5.5, 1, 0.5), BOX, BuiltinNavigationProfiles.forEntityType(EntityType.ZOMBIE))
                .influences(List.of(influence)).build();
        assertTrue(new EntityPathfinder().findPath(request, SearchControl.NONE).found());
        assertTrue(seen.size() > 5);
    }

    @Test
    void returnRadiusDoesNotWrapAcrossOppositeIntegerLimits() {
        Vec home = new Vec(Integer.MIN_VALUE, 1, 0);
        var radius = new ReturnRadiusInfluence(home, home.add(4, 0, 0), 2);
        assertTrue(radius.evaluate(flat(), new Vec(Integer.MAX_VALUE, 1, 0), BOX).blocked());
    }

    @Test
    void entityDispatcherComposesDynamicInfluences() {
        TestWorld world = flat();
        NavigationZoneInfluence zone = new NavigationZoneInfluence(
                new Vec(3, 0, -1), new Vec(7, 4, 1), true, 0, "temporary-danger");
        NavigationRequest request = NavigationRequest.builder(
                        world, new Pos(0.5, 1, 0.5), new Pos(10.5, 1, 0.5), BOX,
                        BuiltinNavigationProfiles.forEntityType(
                                EntityType.ZOMBIE))
                .maxPathLength(30)
                .maxVisitedMultiplier(8)
                .influences(List.of(zone))
                .build();

        PathResult result = new EntityPathfinder().findPath(request, SearchControl.NONE);

        assertTrue(result.found(), result::toString);
        assertTrue(result.nodes().stream().noneMatch(node ->
                node.x() >= 3 && node.x() <= 7 && node.z() >= -1 && node.z() <= 1),
                result::toString);
    }

    @Test
    void returnRadiusBlocksOutwardTravelButAllowsReturnFromOutside() {
        TestWorld world = new TestWorld()
                .floor(-50, 50, -4, 4, 0, Block.STONE);
        Vec home = new Vec(0, 1, 0);
        Vec outside = new Vec(40.5, 1, 0.5);
        NavigationInfluence boundary =
                new ReturnRadiusInfluence(home, outside, 32);
        NavigationProfile zombie = BuiltinNavigationProfiles.forEntityType(
                EntityType.ZOMBIE);

        PathResult outward = new EntityPathfinder().findPath(
                NavigationRequest.builder(
                                world, outside, new Vec(45.5, 1, 0.5), BOX,
                                zombie)
                        .maxPathLength(20)
                        .maxVisitedMultiplier(8)
                        .influences(List.of(boundary))
                        .build(),
                SearchControl.NONE);
        PathResult returning = new EntityPathfinder().findPath(
                NavigationRequest.builder(
                                world, outside, new Vec(25.5, 1, 0.5), BOX,
                                zombie)
                        .maxPathLength(30)
                        .maxVisitedMultiplier(8)
                        .influences(List.of(boundary))
                        .build(),
                SearchControl.NONE);

        assertFalse(outward.found(), outward::toString);
        assertTrue(returning.found(), returning::toString);
        assertEquals(25, returning.nodes().getLast().graphX());
    }

    @Test
    void searchScopedBlockAvoidanceMatchesDirectScanAndReusesColumnReads() {
        TestWorld world = new TestWorld().floor(-20, 20, -20, 20, 0, Block.STONE);
        world.set(3, 1, 2, Block.LAVA);
        world.set(4, 2, 2, Block.FIRE);
        world.set(0, 85, 0, Block.CACTUS);
        world.set(-5, -45, 3, Block.LAVA);

        for (Set<Block> avoidedSet : List.of(
                Set.of(Block.LAVA),
                Set.of(Block.LAVA, Block.FIRE, Block.CACTUS))) {
            for (int radius : new int[]{0, 2, BlockAvoidanceInfluence.MAX_RADIUS}) {
                var direct = new BlockAvoidanceInfluence(avoidedSet, radius, false, 12.0);
                NavigationInfluence scoped = direct.forSearch();

                long directReadsBefore = world.reads();
                var directResults = new java.util.ArrayList<InfluenceResult>();
                for (int x = -6; x <= 6; x++) {
                    for (int z = -4; z <= 4; z++) {
                        directResults.add(direct.evaluate(world, new Vec(x + 0.5, 1, z + 0.5), BOX));
                    }
                }
                long directReads = world.reads() - directReadsBefore;

                long scopedReadsBefore = world.reads();
                int idx = 0;
                for (int x = -6; x <= 6; x++) {
                    for (int z = -4; z <= 4; z++) {
                        InfluenceResult expected = directResults.get(idx++);
                        InfluenceResult actual = scoped.evaluate(world, new Vec(x + 0.5, 1, z + 0.5), BOX);
                        assertEquals(expected, actual,
                                "mismatch at size=" + avoidedSet.size() + " radius=" + radius
                                        + " (" + x + ",1," + z + ")");
                    }
                }
                long scopedReads = world.reads() - scopedReadsBefore;
                if (radius >= 2) {
                    assertTrue(scopedReads * 4 < directReads,
                            "expected >4x fewer reads for radius=" + radius
                                    + ", got scoped=" + scopedReads + " vs direct=" + directReads);
                }

                // Recentering across >64 Y blocks and extreme integer limits.
                for (Vec probe : List.of(
                        new Vec(0.5, 85, 0.5),
                        new Vec(-5.5, -45, 3.5),
                        new Vec(0.5, 1, 0.5),
                        new Vec(Integer.MAX_VALUE, 0, Integer.MIN_VALUE))) {
                    assertEquals(
                            direct.evaluate(world, probe, BOX),
                            scoped.evaluate(world, probe, BOX),
                            "recenter/limit mismatch at " + probe);
                }

                // Cooperative cancellation still aborts before reading.
                long cancelBefore = world.reads();
                InfluenceResult cancelled = scoped.evaluate(
                        world, new Vec(0.5, 1, 0.5), BOX,
                        new SearchControl(CancellationToken.NONE, System.nanoTime() - 1));
                assertTrue(cancelled.blocked());
                assertEquals(0, world.reads() - cancelBefore);
            }
        }
    }

    private static TestWorld flat() {
        return new TestWorld().floor(-15, 15, -15, 15, 0, Block.STONE);
    }
}

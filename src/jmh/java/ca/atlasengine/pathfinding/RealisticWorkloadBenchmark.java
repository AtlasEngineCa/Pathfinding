package ca.atlasengine.pathfinding;

import ca.atlasengine.pathfinding.influence.BlockAvoidanceInfluence;
import ca.atlasengine.pathfinding.influence.EntityFearInfluence;
import ca.atlasengine.pathfinding.influence.EntitySnapshot;
import ca.atlasengine.pathfinding.influence.NavigationInfluence;
import ca.atlasengine.pathfinding.profile.BuiltinNavigationProfiles;
import ca.atlasengine.pathfinding.profile.GroundCapabilities;
import ca.atlasengine.pathfinding.profile.NavigationMode;
import ca.atlasengine.pathfinding.profile.NavigationProfile;
import ca.atlasengine.pathfinding.result.PathNode;
import ca.atlasengine.pathfinding.result.PathResult;
import ca.atlasengine.pathfinding.result.PathStatus;
import ca.atlasengine.pathfinding.result.PathStop;
import ca.atlasengine.pathfinding.search.EntityPathfinder;
import ca.atlasengine.pathfinding.search.EntityTraversalState;
import ca.atlasengine.pathfinding.search.NavigationRequest;
import ca.atlasengine.pathfinding.search.SearchControl;
import ca.atlasengine.pathfinding.terrain.MobTraversalProfile;
import net.minestom.server.collision.BoundingBox;
import net.minestom.server.coordinate.Pos;
import net.minestom.server.coordinate.Vec;
import net.minestom.server.entity.EntityType;
import net.minestom.server.instance.block.Block;
import org.openjdk.jmh.annotations.Benchmark;
import org.openjdk.jmh.annotations.BenchmarkMode;
import org.openjdk.jmh.annotations.Level;
import org.openjdk.jmh.annotations.Mode;
import org.openjdk.jmh.annotations.OutputTimeUnit;
import org.openjdk.jmh.annotations.Param;
import org.openjdk.jmh.annotations.Scope;
import org.openjdk.jmh.annotations.Setup;
import org.openjdk.jmh.annotations.State;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

/**
 * Realistic workload benchmarks covering movement modes, world features, and
 * server access patterns not exercised by the flat stone/air long-route suite:
 * swimming, breaching, amphibious shores, hazards, door-opening villagers,
 * unreachable room exhaustion, dynamic influences, chunked block storage,
 * short uneven combat pursuit, and multi-destination ground search.
 */
@BenchmarkMode(Mode.AverageTime)
@OutputTimeUnit(TimeUnit.MICROSECONDS)
public class RealisticWorkloadBenchmark {

    @Benchmark
    public int swimObstacles128(SwimObstacles state) {
        return verifyFound(state.engine.findPath(state.request, SearchControl.NONE),
                state.expectedNodes, state.expectedChecksum);
    }

    @Benchmark
    public int dolphinBreach128(DolphinBreach state) {
        PathResult result = state.engine.findPath(state.request, SearchControl.NONE);
        if (result.nodes().stream().noneMatch(n -> n.movement() == PathNode.Movement.BREACH)) {
            throw new IllegalStateException("dolphin fixture did not breach");
        }
        return verifyFound(result, state.expectedNodes, state.expectedChecksum);
    }

    @Benchmark
    public int amphibiousFrogShore128(AmphibiousFrog state) {
        return verifyFound(state.engine.findPath(state.request, SearchControl.NONE),
                state.expectedNodes, state.expectedChecksum);
    }

    @Benchmark
    public int hazardField128(HazardField state) {
        return verifyFound(state.engine.findPath(state.request, SearchControl.NONE),
                state.expectedNodes, state.expectedChecksum);
    }

    @Benchmark
    public int villagerDoors128(VillagerDoors state) {
        return verifyFound(state.engine.findPath(state.request, SearchControl.NONE),
                state.expectedNodes, state.expectedChecksum);
    }

    @Benchmark
    public int unreachableRoom64(UnreachableRoom state) {
        PathResult result = state.engine.findPath(state.request, SearchControl.NONE);
        if (result.status() != PathStatus.PARTIAL
                || result.stop() != PathStop.FRONTIER_EXHAUSTED
                || result.visitedNodes() != state.expectedVisited) {
            throw new IllegalStateException("unreachable room changed: " + result);
        }
        return result.visitedNodes() ^ result.examinedNeighbors() ^ checksum(result);
    }

    @Benchmark
    public int avoidanceAndFear64(AvoidanceAndFear state) {
        return verifyFound(state.engine.findPath(state.request, SearchControl.NONE),
                state.expectedNodes, state.expectedChecksum);
    }

    @Benchmark
    public int chunkedGround128(ChunkedGround state) {
        return verifyFound(state.engine.findPath(state.request, SearchControl.NONE),
                state.expectedNodes, state.expectedChecksum);
    }

    @Benchmark
    public int shortCombatUneven32(ShortCombatUneven state) {
        return verifyFound(state.engine.findPath(state.request, SearchControl.NONE),
                state.expectedNodes, state.expectedChecksum);
    }

    @Benchmark
    public int groundToAnyOf32(GroundToAny state) {
        return verifyFound(state.engine.findPathToAny(state.request, state.exits, SearchControl.NONE),
                state.expectedNodes, state.expectedChecksum);
    }

    private static int verifyFound(PathResult result, int expectedNodes, int expectedChecksum) {
        int cs = checksum(result);
        if (!result.found() || result.nodes().size() != expectedNodes || cs != expectedChecksum) {
            throw new IllegalStateException("incorrect result: " + result + " cs=" + cs
                    + " expected=" + expectedChecksum);
        }
        return cs ^ result.visitedNodes() ^ result.examinedNeighbors();
    }

    private static int checksum(PathResult result) {
        int checksum = 1;
        for (PathNode node : result.nodes()) {
            checksum = 31 * checksum + node.graphX();
            checksum = 31 * checksum + node.graphY();
            checksum = 31 * checksum + node.graphZ();
            checksum = 31 * checksum + node.movement().ordinal();
        }
        return checksum;
    }

    @State(Scope.Benchmark)
    public static class SwimObstacles {
        @Param({"0.6", "1.8"})
        public double extent;
        final PathfindingBenchmark.World world = new PathfindingBenchmark.World();
        final EntityPathfinder engine = new EntityPathfinder();
        NavigationRequest request;
        int expectedNodes;
        int expectedChecksum;

        @Setup(Level.Trial)
        public void setup() {
            for (int x = -4; x <= 136; x++) {
                for (int y = -6; y <= 6; y++) {
                    for (int z = -10; z <= 10; z++) {
                        world.set(x, y, z, Block.WATER);
                    }
                }
            }
            for (int x = 16; x < 128; x += 16) {
                for (int y = -3; y <= 3; y++) {
                    for (int z = -3; z <= 3; z++) {
                        world.set(x, y, z, Block.STONE);
                    }
                }
            }
            NavigationProfile profile = BuiltinNavigationProfiles.forEntityType(EntityType.COD);
            request = NavigationRequest.builder(world,
                            new Vec(0.5, 0.5, 0.5), new Vec(128.5, 0.5, 0.5),
                            new BoundingBox(extent, extent, extent), profile)
                    .entityState(new EntityTraversalState(false, true, Set.of(), -16, 16, List.of()))
                    .maxPathLength(200)
                    .maxVisitedMultiplier(8)
                    .build();
            PathResult ref = engine.findPath(request, SearchControl.NONE);
            if (!ref.found()) throw new IllegalStateException("swim fixture invalid: " + ref);
            expectedNodes = ref.nodes().size();
            expectedChecksum = checksum(ref);
        }
    }

    @State(Scope.Benchmark)
    public static class DolphinBreach {
        final PathfindingBenchmark.World world = new PathfindingBenchmark.World();
        final EntityPathfinder engine = new EntityPathfinder();
        NavigationRequest request;
        int expectedNodes;
        int expectedChecksum;

        @Setup(Level.Trial)
        public void setup() {
            for (int x = -4; x <= 136; x++) {
                for (int z = -6; z <= 6; z++) {
                    for (int y = -5; y <= 0; y++) world.set(x, y, z, Block.WATER);
                    world.set(x, -6, z, Block.STONE);
                }
            }
            // Shallow reefs forcing periodic surface breaching.
            for (int x = 16; x < 120; x += 24) {
                for (int z = -6; z <= 6; z++) {
                    for (int y = -5; y <= -1; y++) world.set(x, y, z, Block.STONE);
                }
            }
            NavigationProfile profile = BuiltinNavigationProfiles.forEntityType(EntityType.DOLPHIN);
            request = NavigationRequest.builder(world,
                            new Vec(0.5, -2.5, 0.5), new Vec(128.5, -2.5, 0.5),
                            new BoundingBox(0.9, 1.1, 0.9), profile)
                    .entityState(new EntityTraversalState(false, true, Set.of(), -16, 16, List.of()))
                    .maxPathLength(220)
                    .maxVisitedMultiplier(8)
                    .build();
            PathResult ref = engine.findPath(request, SearchControl.NONE);
            if (!ref.found()) throw new IllegalStateException("dolphin fixture invalid: " + ref);
            expectedNodes = ref.nodes().size();
            expectedChecksum = checksum(ref);
        }
    }

    @State(Scope.Benchmark)
    public static class AmphibiousFrog {
        final PathfindingBenchmark.World world = PathfindingBenchmark.World.flat(-4, 136, -10, 10);
        final EntityPathfinder engine = new EntityPathfinder();
        NavigationRequest request;
        int expectedNodes;
        int expectedChecksum;

        @Setup(Level.Trial)
        public void setup() {
            // Alternating shallow ponds and dry banks with lily pads.
            for (int band = 12; band < 120; band += 24) {
                for (int x = band; x < band + 10; x++) {
                    for (int z = -8; z <= 8; z++) {
                        world.set(x, 0, z, Block.WATER);
                        world.set(x, -1, z, Block.WATER);
                        world.set(x, -2, z, Block.STONE);
                    }
                }
                world.set(band + 4, 1, 0, Block.LILY_PAD);
            }
            NavigationProfile profile = BuiltinNavigationProfiles.forEntityType(EntityType.FROG);
            request = NavigationRequest.builder(world,
                            new Pos(0.5, 1, 0.5), new Pos(128.5, 1, 0.5),
                            new BoundingBox(0.5, 0.5, 0.5), profile)
                    .maxPathLength(200)
                    .maxVisitedMultiplier(8)
                    .build();
            PathResult ref = engine.findPath(request, SearchControl.NONE);
            if (!ref.found()) throw new IllegalStateException("frog fixture invalid: " + ref);
            expectedNodes = ref.nodes().size();
            expectedChecksum = checksum(ref);
        }
    }

    @State(Scope.Benchmark)
    public static class HazardField {
        final PathfindingBenchmark.World world = PathfindingBenchmark.World.flat(-4, 136, -16, 16);
        final EntityPathfinder engine = new EntityPathfinder();
        NavigationRequest request;
        int expectedNodes;
        int expectedChecksum;

        @Setup(Level.Trial)
        public void setup() {
            for (int x = 8; x < 124; x += 8) {
                int center = ((x / 8) & 1) == 0 ? 0 : 4;
                world.set(x, 1, center, Block.CACTUS);
                world.set(x, 2, center, Block.CACTUS);
                world.set(x + 2, 1, center - 4, Block.LAVA);
                world.set(x + 4, 1, center + 3, Block.FIRE);
                world.set(x + 5, 1, -center, Block.WATER);
            }
            NavigationProfile profile = BuiltinNavigationProfiles.forEntityType(EntityType.ZOMBIE);
            request = NavigationRequest.builder(world,
                            new Pos(0.5, 1, 0.5), new Pos(128.5, 1, 0.5),
                            new BoundingBox(0.6, 1.95, 0.6), profile)
                    .maxPathLength(220)
                    .maxVisitedMultiplier(8)
                    .build();
            PathResult ref = engine.findPath(request, SearchControl.NONE);
            if (!ref.found()) throw new IllegalStateException("hazard fixture invalid: " + ref);
            expectedNodes = ref.nodes().size();
            expectedChecksum = checksum(ref);
        }
    }

    @State(Scope.Benchmark)
    public static class VillagerDoors {
        final PathfindingBenchmark.World world = PathfindingBenchmark.World.flat(-4, 136, -10, 10);
        final EntityPathfinder engine = new EntityPathfinder();
        NavigationRequest request;
        int expectedNodes;
        int expectedChecksum;

        @Setup(Level.Trial)
        public void setup() {
            Block lowerDoor = Block.OAK_DOOR
                    .withProperty("facing", "east")
                    .withProperty("half", "lower")
                    .withProperty("hinge", "left")
                    .withProperty("open", "false");
            Block upperDoor = lowerDoor.withProperty("half", "upper");
            // Walls every 16 blocks, each pierced by a closed wooden door.
            for (int x = 16; x < 128; x += 16) {
                int doorZ = ((x / 16) & 1) == 0 ? 3 : -3;
                for (int z = -10; z <= 10; z++) {
                    if (z == doorZ) {
                        world.set(x, 1, z, lowerDoor);
                        world.set(x, 2, z, upperDoor);
                        world.set(x, 3, z, Block.STONE);
                    } else {
                        world.column(x, z, 1, 3, Block.STONE);
                    }
                }
            }
            NavigationProfile profile = BuiltinNavigationProfiles.forEntityType(EntityType.VILLAGER);
            request = NavigationRequest.builder(world,
                            new Pos(0.5, 1, 0.5), new Pos(128.5, 1, 0.5),
                            new BoundingBox(0.6, 1.95, 0.6), profile)
                    .maxPathLength(220)
                    .maxVisitedMultiplier(8)
                    .build();
            PathResult ref = engine.findPath(request, SearchControl.NONE);
            if (!ref.found()) throw new IllegalStateException("villager door fixture invalid: " + ref);
            expectedNodes = ref.nodes().size();
            expectedChecksum = checksum(ref);
        }
    }

    @State(Scope.Benchmark)
    public static class UnreachableRoom {
        final PathfindingBenchmark.World world = PathfindingBenchmark.World.flat(-20, 40, -20, 20);
        final EntityPathfinder engine = new EntityPathfinder();
        NavigationRequest request;
        int expectedVisited;

        @Setup(Level.Trial)
        public void setup() {
            // Enclosed 25x25 courtyard; goal lies outside the perimeter wall.
            for (int i = -12; i <= 12; i++) {
                world.column(i, -12, 1, 3, Block.STONE);
                world.column(i, 12, 1, 3, Block.STONE);
                world.column(-12, i, 1, 3, Block.STONE);
                world.column(12, i, 1, 3, Block.STONE);
            }
            NavigationProfile profile = BuiltinNavigationProfiles.forEntityType(EntityType.ZOMBIE);
            request = NavigationRequest.builder(world,
                            new Pos(0.5, 1, 0.5), new Pos(24.5, 1, 0.5),
                            new BoundingBox(0.6, 1.95, 0.6), profile)
                    .maxPathLength(64)
                    .maxVisitedMultiplier(8)
                    .build();
            PathResult ref = engine.findPath(request, SearchControl.NONE);
            if (ref.found() || ref.stop() != PathStop.FRONTIER_EXHAUSTED) {
                throw new IllegalStateException("unreachable fixture invalid: " + ref);
            }
            expectedVisited = ref.visitedNodes();
        }
    }

    @State(Scope.Benchmark)
    public static class AvoidanceAndFear {
        final PathfindingBenchmark.World world = PathfindingBenchmark.World.flat(-4, 72, -16, 16);
        final EntityPathfinder engine = new EntityPathfinder();
        NavigationRequest request;
        int expectedNodes;
        int expectedChecksum;

        @Setup(Level.Trial)
        public void setup() {
            for (int x = 12; x < 60; x += 12) {
                world.set(x, 1, ((x / 12) & 1) == 0 ? 1 : -1, Block.SOUL_CAMPFIRE);
            }
            List<EntitySnapshot> threats = new ArrayList<>();
            for (int i = 0; i < 16; i++) {
                double x = 8 + i * 3.5;
                double z = (i & 1) == 0 ? 3.5 : -3.5;
                threats.add(new EntitySnapshot(
                        new UUID(0, i + 1), EntityType.IRON_GOLEM, new Vec(x, 1, z)));
            }
            List<NavigationInfluence> influences = List.of(
                    new BlockAvoidanceInfluence(Set.of(Block.SOUL_CAMPFIRE), 2, false, 12.0),
                    new EntityFearInfluence(threats, 6.0, 1.5, 16.0));
            NavigationProfile profile = BuiltinNavigationProfiles.forEntityType(EntityType.ZOMBIE);
            request = NavigationRequest.builder(world,
                            new Pos(0.5, 1, 0.5), new Pos(64.5, 1, 0.5),
                            new BoundingBox(0.6, 1.95, 0.6), profile)
                    .influences(influences)
                    .maxPathLength(120)
                    .maxVisitedMultiplier(8)
                    .build();
            PathResult ref = engine.findPath(request, SearchControl.NONE);
            if (!ref.found()) throw new IllegalStateException("influence fixture invalid: " + ref);
            expectedNodes = ref.nodes().size();
            expectedChecksum = checksum(ref);
        }
    }

    /**
     * Simulates chunked Minestom storage: chunk map lookup + 16x16x16 section
     * indexing so redundant block reads incur realistic lookup cost rather than
     * a flat-array hit.
     */
    @State(Scope.Benchmark)
    public static class ChunkedGround {
        final ChunkedWorld world = new ChunkedWorld();
        final EntityPathfinder engine = new EntityPathfinder();
        NavigationRequest request;
        int expectedNodes;
        int expectedChecksum;

        @Setup(Level.Trial)
        public void setup() {
            for (int x = -8; x <= 136; x++) {
                for (int z = -20; z <= 20; z++) {
                    world.set(x, 0, z, Block.STONE);
                }
            }
            boolean upper = true;
            for (int x = 16; x < 128; x += 16) {
                int gap = upper ? 10 : -10;
                for (int z = -16; z <= 16; z++) {
                    if (Math.abs(z - gap) > 1) {
                        for (int y = 1; y <= 3; y++) world.set(x, y, z, Block.STONE);
                    }
                }
                upper = !upper;
            }
            NavigationProfile profile = BuiltinNavigationProfiles.forEntityType(EntityType.ZOMBIE);
            request = NavigationRequest.builder(world,
                            new Pos(0.5, 1, 0.5), new Pos(128.5, 1, 0.5),
                            new BoundingBox(0.6, 1.95, 0.6), profile)
                    .maxPathLength(260)
                    .maxVisitedMultiplier(8)
                    .build();
            PathResult ref = engine.findPath(request, SearchControl.NONE);
            if (!ref.found()) throw new IllegalStateException("chunked fixture invalid: " + ref);
            expectedNodes = ref.nodes().size();
            expectedChecksum = checksum(ref);
        }
    }

    @State(Scope.Benchmark)
    public static class ShortCombatUneven {
        final PathfindingBenchmark.World world = PathfindingBenchmark.World.flat(-4, 40, -12, 12);
        final EntityPathfinder engine = new EntityPathfinder();
        NavigationRequest request;
        int expectedNodes;
        int expectedChecksum;

        @Setup(Level.Trial)
        public void setup() {
            Block slab = Block.STONE_SLAB.withProperty("type", "bottom");
            Block stair = Block.STONE_STAIRS.withProperty("facing", "east");
            // Short hilly combat arena with slabs, stairs, and cover pillars.
            for (int x = 6; x <= 12; x++) {
                for (int z = -6; z <= 6; z++) world.set(x, 1, z, Block.STONE);
            }
            for (int z = -6; z <= 6; z++) {
                world.set(5, 1, z, slab);
                world.set(13, 1, z, stair);
            }
            for (int x = 18; x <= 24; x++) {
                for (int z = -4; z <= 4; z++) {
                    world.set(x, 1, z, Block.STONE);
                    if (x >= 20 && x <= 22) world.set(x, 2, z, Block.STONE);
                }
            }
            world.column(15, 0, 1, 3, Block.STONE);
            world.column(15, 1, 1, 3, Block.STONE);
            world.column(27, -1, 1, 3, Block.STONE);
            world.column(27, 0, 1, 3, Block.STONE);
            NavigationProfile profile = BuiltinNavigationProfiles.forEntityType(EntityType.ZOMBIE);
            request = NavigationRequest.builder(world,
                            new Pos(0.5, 1, 0.5), new Pos(32.5, 1, 0.5),
                            new BoundingBox(0.6, 1.95, 0.6), profile)
                    .maxPathLength(64)
                    .maxVisitedMultiplier(8)
                    .build();
            PathResult ref = engine.findPath(request, SearchControl.NONE);
            if (!ref.found()) throw new IllegalStateException("short combat fixture invalid: " + ref);
            expectedNodes = ref.nodes().size();
            expectedChecksum = checksum(ref);
        }
    }

    @State(Scope.Benchmark)
    public static class GroundToAny {
        final PathfindingBenchmark.World world = PathfindingBenchmark.World.flat(-4, 140, -24, 24);
        final EntityPathfinder engine = new EntityPathfinder();
        final List<Pos> exits = new ArrayList<>();
        NavigationRequest request;
        int expectedNodes;
        int expectedChecksum;

        @Setup(Level.Trial)
        public void setup() {
            for (int z = -20; z <= 20; z++) {
                if (Math.abs(z - 12) > 1 && Math.abs(z + 12) > 1) {
                    world.column(24, z, 1, 3, Block.STONE);
                }
            }
            for (int i = 0; i < 32; i++) {
                exits.add(new Pos(64.5 + i * 2, 10, (i % 7 - 3) * 4 + 0.5));
            }
            NavigationProfile profile = NavigationProfile.builder(
                            NavigationMode.GROUND, MobTraversalProfile.DEFAULT,
                            GroundCapabilities.STANDARD)
                    .pathToTargetsBelowSurface(false)
                    .build();
            request = NavigationRequest.builder(world,
                            new Pos(0.5, 1, 0.5), exits.getFirst(),
                            new BoundingBox(0.6, 1.95, 0.6), profile)
                    .maxPathLength(200)
                    .maxVisitedMultiplier(8)
                    .build();
            PathResult ref = engine.findPathToAny(request, exits, SearchControl.NONE);
            if (!ref.found()) throw new IllegalStateException("groundToAny fixture invalid: " + ref);
            expectedNodes = ref.nodes().size();
            expectedChecksum = checksum(ref);
        }
    }

    /** Chunk-map backed Block.Getter approximating Minestom's chunk/section lookups. */
    public static final class ChunkedWorld implements Block.Getter {
        private static final int MIN_Y = -16;
        private static final int HEIGHT = 64;
        private final Map<Long, Block[]> chunks = new HashMap<>();

        public void set(int x, int y, int z, Block block) {
            if (y < MIN_Y || y >= MIN_Y + HEIGHT) return;
            long key = chunkKey(x >> 4, z >> 4);
            Block[] chunk = chunks.computeIfAbsent(key, ignored -> new Block[16 * HEIGHT * 16]);
            chunk[localIndex(x, y, z)] = block == Block.AIR ? null : block;
        }

        @Override
        public Block getBlock(int x, int y, int z, Condition condition) {
            if (y < MIN_Y || y >= MIN_Y + HEIGHT) return Block.AIR;
            Block[] chunk = chunks.get(chunkKey(x >> 4, z >> 4));
            if (chunk == null) return Block.AIR;
            Block block = chunk[localIndex(x, y, z)];
            return block == null ? Block.AIR : block;
        }

        private static long chunkKey(int cx, int cz) {
            return ((long) cx << 32) | (cz & 0xFFFF_FFFFL);
        }

        private static int localIndex(int x, int y, int z) {
            return (((y - MIN_Y) << 8) | ((x & 15) << 4) | (z & 15));
        }
    }
}

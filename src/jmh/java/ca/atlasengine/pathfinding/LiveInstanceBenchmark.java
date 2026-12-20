package ca.atlasengine.pathfinding;

import ca.atlasengine.pathfinding.profile.GroundCapabilities;
import ca.atlasengine.pathfinding.profile.NavigationMode;
import ca.atlasengine.pathfinding.profile.NavigationProfile;
import ca.atlasengine.pathfinding.result.PathResult;
import ca.atlasengine.pathfinding.search.EntityPathfinder;
import ca.atlasengine.pathfinding.search.NavigationRequest;
import ca.atlasengine.pathfinding.search.SearchControl;
import ca.atlasengine.pathfinding.terrain.MobTraversalProfile;
import net.minestom.server.MinecraftServer;
import net.minestom.server.collision.BoundingBox;
import net.minestom.server.coordinate.Pos;
import net.minestom.server.instance.InstanceContainer;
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
import org.openjdk.jmh.annotations.Threads;

import java.util.concurrent.TimeUnit;

/**
 * Searches against a real {@link InstanceContainer} rather than an array-backed
 * getter, so the cost of reading live chunks is part of the measurement. The
 * threaded variants share one instance, as the workers of a navigation system
 * do.
 */
@BenchmarkMode(Mode.AverageTime)
@OutputTimeUnit(TimeUnit.MICROSECONDS)
@State(Scope.Benchmark)
public class LiveInstanceBenchmark {
    private static final int LENGTH = 96;

    /**
     * {@code instance} hands the search the instance itself, as the library's
     * own callers do. {@code opaque} hides it behind a plain getter, so every
     * read takes the instance's ordinary per-block path.
     */
    @Param({"instance", "opaque"})
    public String reads;

    private final EntityPathfinder engine = new EntityPathfinder();
    private NavigationRequest ground;
    private NavigationRequest flying;
    private int groundNodes;
    private int flyingNodes;

    @Setup(Level.Trial)
    public void setup() {
        MinecraftServer.init();
        InstanceContainer instance = MinecraftServer.getInstanceManager().createInstanceContainer();
        instance.setGenerator(unit -> unit.modifier().fillHeight(0, 64, Block.STONE));
        for (int chunkX = -2; chunkX <= (LENGTH >> 4) + 2; chunkX++) {
            for (int chunkZ = -3; chunkZ <= 3; chunkZ++) {
                instance.loadChunk(chunkX, chunkZ).join();
            }
        }
        // Staggered walls with alternating gaps, so the search has to explore
        // sideways and read well beyond the straight line.
        boolean upper = true;
        for (int x = 12; x < LENGTH; x += 12) {
            int gap = upper ? 12 : -12;
            for (int z = -20; z <= 20; z++) {
                if (Math.abs(z - gap) > 1) {
                    for (int y = 64; y < 68; y++) instance.setBlock(x, y, z, Block.STONE);
                }
            }
            upper = !upper;
        }
        Block.Getter blocks = reads.equals("opaque") ? instance::getBlock : instance;
        Pos start = new Pos(0.5, 64, 0.5);
        Pos target = new Pos(LENGTH + 0.5, 64, 0.5);
        NavigationProfile walking = NavigationProfile.builder(
                        NavigationMode.GROUND, MobTraversalProfile.DEFAULT, GroundCapabilities.STANDARD)
                .pathToTargetsBelowSurface(true)
                .build();
        ground = NavigationRequest.builder(blocks, start, target, new BoundingBox(0.6, 1.8, 0.6), walking)
                .maxPathLength(400)
                .maxVisitedMultiplier(8)
                .build();
        flying = NavigationRequest.builder(blocks, start.add(0, 2, 0), target.add(0, 2, 0),
                        new BoundingBox(0.9, 0.9, 0.9), walking.withNavigationType(NavigationMode.FLYING))
                .maxPathLength(400)
                .maxVisitedMultiplier(8)
                .build();
        groundNodes = found(engine.findPath(ground, SearchControl.NONE)).nodes().size();
        flyingNodes = found(engine.findPath(flying, SearchControl.NONE)).nodes().size();
    }

    @Benchmark
    public int ground() {
        return check(engine.findPath(ground, SearchControl.NONE), groundNodes);
    }

    @Benchmark
    @Threads(4)
    public int groundFourWorkers() {
        return check(engine.findPath(ground, SearchControl.NONE), groundNodes);
    }

    @Benchmark
    public int flying() {
        return check(engine.findPath(flying, SearchControl.NONE), flyingNodes);
    }

    @Benchmark
    @Threads(4)
    public int flyingFourWorkers() {
        return check(engine.findPath(flying, SearchControl.NONE), flyingNodes);
    }

    private static PathResult found(PathResult result) {
        if (!result.found()) throw new IllegalStateException("fixture invalid: " + result.status());
        return result;
    }

    private static int check(PathResult result, int expectedNodes) {
        if (found(result).nodes().size() != expectedNodes) {
            throw new IllegalStateException("route changed: " + result.nodes().size());
        }
        return result.visitedNodes();
    }
}

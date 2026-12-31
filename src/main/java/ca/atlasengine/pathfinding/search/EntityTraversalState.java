package ca.atlasengine.pathfinding.search;

import net.minestom.server.coordinate.Point;
import net.minestom.server.coordinate.Vec;
import net.minestom.server.instance.block.Block;

import java.util.List;
import java.util.Objects;
import java.util.Set;

import static ca.atlasengine.pathfinding.internal.Points.finite;

/**
 * What a search needs to know about an entity beyond its position.
 * {@link NavigationRequest#forEntity} fills it in.
 *
 * @param onGround                   whether it stands on something
 * @param inWater                    whether its feet are in water
 * @param standableFluids            fluids it walks on, such as lava for striders
 * @param minBuildHeight             the lowest block of the world
 * @param maxBuildHeight             the highest block of the world
 * @param pathfindingStartCandidates other blocks to start from if the entity's own will not do
 */
public record EntityTraversalState(
        boolean onGround,
        boolean inWater,
        Set<Block> standableFluids,
        int minBuildHeight,
        int maxBuildHeight,
        List<Point> pathfindingStartCandidates
) {
    /** The tallest world a search accepts, in blocks. */
    public static final int MAX_BUILD_HEIGHT_SPAN = 4096;
    public static final int OVERWORLD_MIN_BUILD_HEIGHT = -64;
    public static final int OVERWORLD_MAX_BUILD_HEIGHT = 319;

    /** Standing on dry ground in an overworld-sized world. */
    public static final EntityTraversalState GROUNDED =
            new EntityTraversalState(
                    true, false, Set.of(), OVERWORLD_MIN_BUILD_HEIGHT,
                    OVERWORLD_MAX_BUILD_HEIGHT, List.of());

    public EntityTraversalState {
        if (standableFluids == null
                || standableFluids.stream().anyMatch(Objects::isNull)
                || pathfindingStartCandidates == null
                || pathfindingStartCandidates.stream().anyMatch(point ->
                point == null || !finite(point))) {
            throw new IllegalArgumentException("snapshot data");
        }
        standableFluids = Set.copyOf(standableFluids);
        pathfindingStartCandidates = pathfindingStartCandidates.stream()
                .map(point -> (Point) new Vec(
                        point.blockX(), point.blockY(), point.blockZ()))
                .toList();
        long buildHeightSpan = (long) maxBuildHeight - minBuildHeight;
        if (maxBuildHeight < minBuildHeight
                || buildHeightSpan > MAX_BUILD_HEIGHT_SPAN
                || minBuildHeight == Integer.MIN_VALUE
                || maxBuildHeight == Integer.MAX_VALUE) {
            throw new IllegalArgumentException("build height");
        }
    }

    /** Whether the entity walks on this fluid, at any level. */
    public boolean canStandOn(Block block) {
        if (!block.liquid()) return false;
        for (Block fluid : standableFluids) {
            if (block.compare(fluid)) return true;
        }
        return false;
    }
}

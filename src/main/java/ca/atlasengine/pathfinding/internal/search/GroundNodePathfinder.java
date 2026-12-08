package ca.atlasengine.pathfinding.internal.search;

import ca.atlasengine.pathfinding.profile.NavigationMode;
import ca.atlasengine.pathfinding.result.PathResult;
import ca.atlasengine.pathfinding.search.EntityTraversalState;
import ca.atlasengine.pathfinding.search.NavigationRequest;
import ca.atlasengine.pathfinding.search.SearchControl;
import ca.atlasengine.pathfinding.terrain.BlockTraversalData;
import ca.atlasengine.pathfinding.terrain.MobTraversalProfile;
import net.minestom.server.coordinate.Point;
import net.minestom.server.coordinate.Vec;
import net.minestom.server.instance.block.Block;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * Ground and amphibious entry points into the shared A* driver.
 */
public final class GroundNodePathfinder {
    private GroundNodePathfinder() {
    }

    public static PathResult find(NavigationRequest request, List<? extends Point> targets,
                                  int maxVisited, SearchControl control) {
        if (!NodeEvaluator.startFitsBuildHeight(request)) return PathResult.INVALID_REQUEST;
        MobTraversalProfile profile = snapshotRailState(request);
        GroundNodeEvaluator evaluator;
        if (request.profile().mode() == NavigationMode.AMPHIBIOUS) {
            evaluator = new AmphibiousNodeEvaluator(request, profile, control);
            if (targets.size() == 1) {
                Point point = targets.getFirst();
                targets = List.of(new Vec(point.x(), Math.floor(point.y() + 0.5), point.z()));
            } else {
                List<Point> shifted = new ArrayList<>(targets.size());
                for (Point point : targets) {
                    shifted.add(new Vec(point.x(), Math.floor(point.y() + 0.5), point.z()));
                }
                targets = shifted;
            }
        } else {
            evaluator = new GroundNodeEvaluator(request, profile, control);
            if (!request.profile().pathToTargetsBelowSurface()) {
                targets = surfaceTargets(request, targets, control);
            }
        }
        return PathSearch.find(evaluator, targets, request.maxPathLength(), request.reachRange(), maxVisited, control);
    }

    private static List<? extends Point> surfaceTargets(NavigationRequest request,
                                                        List<? extends Point> targets,
                                                        SearchControl control) {
        if (targets.size() == 1) {
            return List.of(normalizeGroundTarget(request, targets.getFirst(), control));
        }
        // Positions in the same cell share a scan. Different starting heights
        // can converge on the same surface, which needs only one A* heuristic.
        Set<Point> seenCells = new HashSet<>(targets.size() * 2);
        Set<Point> uniqueSurfaces = new LinkedHashSet<>(targets.size() * 2);
        for (Point target : targets) {
            Point cell = target.asBlockVec();
            if (seenCells.add(cell)) {
                uniqueSurfaces.add(normalizeGroundTarget(request, cell, control));
            }
        }
        return List.copyOf(uniqueSurfaces);
    }

    private static Point normalizeGroundTarget(
            NavigationRequest request, Point destination, SearchControl control) {
        if (control.interrupted()) return destination;
        int x = destination.blockX();
        EntityTraversalState state = request.entityState();
        int y = Math.clamp(destination.blockY(), state.minBuildHeight(), state.maxBuildHeight());
        int z = destination.blockZ();
        Block.Getter blocks = request.blocks();
        Block block = blocks.getBlock(x, y, z, Block.Getter.Condition.TYPE);
        if (block.air()) {
            for (int below = y - 1; below >= state.minBuildHeight(); below--) {
                if ((below & 63) == 0 && control.interrupted()) return destination;
                if (!blocks.getBlock(x, below, z, Block.Getter.Condition.TYPE).air())
                    return new Vec(x, below + 1, z);
            }
            // In a void below the target, look upward for the first surface.
            while (block.air() && y < state.maxBuildHeight()) {
                if ((y & 63) == 0 && control.interrupted()) return destination;
                block = blocks.getBlock(x, ++y, z, Block.Getter.Condition.TYPE);
            }
            if (block.air()) return new Vec(x, y + 1, z);
        }
        while (block.solid()) {
            if (y == state.maxBuildHeight()) return new Vec(x, y + 1, z);
            if ((y & 63) == 0 && control.interrupted()) return destination;
            block = blocks.getBlock(x, ++y, z, Block.Getter.Condition.TYPE);
        }
        return new Vec(x, y, z);
    }

    private static MobTraversalProfile snapshotRailState(NavigationRequest request) {
        MobTraversalProfile profile = request.profile().mobProfile();
        if (profile.currentlyOnRail()) return profile;
        if (!BlockTraversalData.isRailAt(request.blocks(), request.start())) {
            return profile;
        }
        return MobTraversalProfile.builder(profile.name() + "_on_rail")
                .from(profile)
                .currentlyOnRail(true)
                .build();
    }
}

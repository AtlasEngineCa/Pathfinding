package ca.atlasengine.pathfinding.search;

import ca.atlasengine.pathfinding.internal.LoadedBlocks;
import ca.atlasengine.pathfinding.internal.search.FlyNodeEvaluator;
import ca.atlasengine.pathfinding.internal.search.GroundNodePathfinder;
import ca.atlasengine.pathfinding.internal.search.PathSearch;
import ca.atlasengine.pathfinding.internal.search.SpatialNodeEvaluator;
import ca.atlasengine.pathfinding.internal.search.SwimNodeEvaluator;
import ca.atlasengine.pathfinding.profile.NavigationMode;
import ca.atlasengine.pathfinding.result.PathResult;
import net.minestom.server.coordinate.Point;
import net.minestom.server.instance.block.Block;

import java.util.List;

import static ca.atlasengine.pathfinding.internal.Points.allFinite;

/**
 * Runs one search on the calling thread. Use it to search on threads of your
 * own; {@link ca.atlasengine.pathfinding.NavigationSystem#plan(NavigationRequest)}
 * does the same on the system's workers.
 *
 * <p>It keeps no state between searches, so one instance may be shared by any
 * number of threads.</p>
 */
public final class EntityPathfinder {
    /** Searches until the request's own limits end it. */
    public PathResult findPath(NavigationRequest request) {
        return findPath(request, SearchControl.NONE);
    }

    /** Searches until the request's limits or the control end it. */
    public PathResult findPath(NavigationRequest request, SearchControl control) {
        return findPathToAny(request, List.of(request.target()), control);
    }

    /**
     * Finds the way to whichever destination is best to reach, in one search
     * with one search's limits. The request's own target is not used.
     */
    public PathResult findPathToAny(NavigationRequest request, List<? extends Point> destinations) {
        return findPathToAny(request, destinations, SearchControl.NONE);
    }

    public PathResult findPathToAny(
            NavigationRequest request, List<? extends Point> destinations, SearchControl control) {
        if (!allFinite(destinations)) return PathResult.INVALID_REQUEST;
        Block.Getter loaded = LoadedBlocks.searchView(request.blocks());
        PathResult result = switch (request.profile().mode()) {
            case WATER, FLYING -> searchVolume(request.withBlocks(loaded), destinations, control);
            case GROUND, WALL_CLIMBER, AMPHIBIOUS -> searchGround(request, loaded, destinations, control);
        };
        return LoadedBlocks.qualify(loaded, result);
    }

    private static PathResult searchVolume(
            NavigationRequest request, List<? extends Point> destinations, SearchControl control) {
        SpatialNodeEvaluator evaluator = request.profile().mode() == NavigationMode.WATER
                ? new SwimNodeEvaluator(request, control) : new FlyNodeEvaluator(request, control);
        return PathSearch.find(evaluator, destinations,
                request.maxPathLength(), request.reachRange(), request.maxVisitedNodes(), control);
    }

    private static PathResult searchGround(NavigationRequest request, Block.Getter loaded,
                                           List<? extends Point> destinations, SearchControl control) {
        NavigationRequest bounded = request.withBlocks(LoadedBlocks.withinBuildHeight(loaded, request.entityState()));
        return GroundNodePathfinder.find(bounded, destinations, bounded.maxVisitedNodes(), control);
    }
}

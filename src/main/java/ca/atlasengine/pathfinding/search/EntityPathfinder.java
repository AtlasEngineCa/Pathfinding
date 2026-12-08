package ca.atlasengine.pathfinding.search;

import ca.atlasengine.pathfinding.internal.LoadedBlocks;
import ca.atlasengine.pathfinding.internal.search.GroundNodePathfinder;
import ca.atlasengine.pathfinding.result.PathResult;
import net.minestom.server.coordinate.Point;
import net.minestom.server.instance.block.Block;

import java.util.List;

import static ca.atlasengine.pathfinding.internal.Points.allFinite;

/**
 * Dispatches an entity navigation request to the selected movement model.
 */
public final class EntityPathfinder {
    private final SpatialPathfinder spatial = new SpatialPathfinder();

    public PathResult findPath(NavigationRequest request, SearchControl control) {
        return findPathToAny(request, List.of(request.target()), control);
    }

    /**
     * Searches once for any destination using one shared work budget.
     */
    public PathResult findPathToAny(
            NavigationRequest request, List<? extends Point> destinations,
            SearchControl control) {
        return switch (request.profile().mode()) {
            case WATER, FLYING -> spatial.findPathToAny(request, destinations, control);
            case GROUND, WALL_CLIMBER, AMPHIBIOUS -> findGround(request, destinations, control);
        };
    }

    private PathResult findGround(NavigationRequest request, List<? extends Point> destinations,
                                  SearchControl control) {
        if (!allFinite(destinations)) return PathResult.INVALID_REQUEST;
        Block.Getter loaded = LoadedBlocks.view(request.blocks());
        NavigationRequest bounded = request.withBlocks(LoadedBlocks.withinBuildHeight(loaded, request.entityState()));
        PathResult result = GroundNodePathfinder.find(bounded, destinations, bounded.maxVisitedNodes(), control);
        return LoadedBlocks.qualify(loaded, result);
    }

}

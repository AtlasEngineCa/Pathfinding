package ca.atlasengine.pathfinding.internal.search;

import ca.atlasengine.pathfinding.result.PathNode;
import ca.atlasengine.pathfinding.search.NavigationRequest;

import java.util.List;

/**
 * Graph contract driving {@link PathSearch}. One evaluator owns the node map,
 * the terrain classification, and the movement model of a single search.
 */
abstract class NodeEvaluator {
    static boolean startFitsBuildHeight(NavigationRequest request) {
        double y = request.start().y();
        return y + request.boundingBox().minY() >= request.entityState().minBuildHeight()
                && y + request.boundingBox().maxY() <= request.entityState().maxBuildHeight() + 1.0;
    }

    abstract SearchNode getStart();

    abstract List<SearchNode> getNeighbors(SearchNode current);

    /** Neighbour cells inspected by the most recent expansion. */
    abstract int lastExaminedNeighbors();

    abstract float edgeCost(SearchNode from, SearchNode to);

    abstract boolean exceedsPathLength(
            SearchNode start, SearchNode current, double maxPathLength);

    abstract PathNode waypoint(SearchNode node, PathNode previous);

    boolean relaxable(SearchNode neighbor) {
        return true;
    }

    float costMalus(SearchNode neighbor) {
        return (float) neighbor.malus;
    }
}

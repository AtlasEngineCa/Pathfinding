package ca.atlasengine.pathfinding.internal.search;

import ca.atlasengine.pathfinding.result.PathNode;
import ca.atlasengine.pathfinding.result.PathNodeCost;
import ca.atlasengine.pathfinding.result.PathResult;
import ca.atlasengine.pathfinding.result.PathStatus;
import ca.atlasengine.pathfinding.result.PathStop;
import ca.atlasengine.pathfinding.search.SearchControl;
import net.minestom.server.coordinate.Point;

import java.util.List;

/**
 * The single weighted-A* driver. Every movement model reaches it through a
 * {@link NodeEvaluator}.
 */
public final class PathSearch {
    /** Absolute runaway guard shared by every public search entry point. */
    static final int MAX_VISITED_NODES = 65_536;
    /** Destination pull: above one favors forward progress over broad search. */
    private static final float DESTINATION_PULL = 1.5F;

    private final NodeEvaluator evaluator;
    private final TargetSelection targets;
    private final double distanceLimit;
    private final int arrivalRadius;
    private final int expansionLimit;
    private final SearchControl control;
    private final SearchFrontier frontier = new SearchFrontier();
    private final SearchNode origin;
    private int expanded;
    private int examined;
    private boolean distanceRejected;

    private PathSearch(
            NodeEvaluator evaluator, List<? extends Point> destinations,
            double distanceLimit, int arrivalRadius, int expansionLimit,
            SearchControl control) {
        this.evaluator = evaluator;
        this.targets = new TargetSelection(destinations);
        this.distanceLimit = distanceLimit;
        this.arrivalRadius = arrivalRadius;
        this.expansionLimit = Math.min(expansionLimit, MAX_VISITED_NODES);
        this.control = control;
        this.origin = evaluator.getStart();
    }

    public static PathResult find(NodeEvaluator evaluator,
                                  List<? extends Point> destinations,
                                  double maxPathLength, int reachRange, int maxVisited,
                                  SearchControl control) {
        return new PathSearch(evaluator, destinations, maxPathLength,
                reachRange, maxVisited, control).execute();
    }

    private PathResult execute() {
        if (origin == null) return PathResult.INVALID_REQUEST;
        seedFrontier();
        for (int attempts = 1;
             attempts < expansionLimit && !frontier.isEmpty();
             attempts++) {
            PathResult interrupted = interruptedResult();
            if (interrupted != null) return interrupted;

            SearchNode current = frontier.takeBest();
            current.settled = true;
            expanded++;
            SearchNode reached = reachedTarget(current);
            if (reached != null) return result(PathStatus.FOUND, reached, PathStop.REACHED);
            if (evaluator.exceedsPathLength(
                    origin, current, distanceLimit)) {
                distanceRejected = true;
                continue;
            }

            List<SearchNode> adjacent = evaluator.getNeighbors(current);
            examined += evaluator.lastExaminedNeighbors();
            interrupted = interruptedResult();
            if (interrupted != null) return interrupted;
            for (int i = 0, n = adjacent.size(); i < n; i++) {
                consider(current, adjacent.get(i));
            }
        }
        PathResult interrupted = interruptedResult();
        if (interrupted != null) return interrupted;
        // A start-only budget still resolves the origin. Checking arrival there
        // costs no expansion and never promotes an unvisited neighbor.
        if (expanded == 0 && reachedTarget(origin) != null) {
            return result(PathStatus.FOUND, origin, PathStop.REACHED);
        }
        return result(PathStatus.PARTIAL, targets.selectUnreached(), frontierStop());
    }

    private SearchNode reachedTarget(SearchNode current) {
        // Euclidean distance is a lower bound on the Manhattan arrival test.
        return current.nearestDistance <= arrivalRadius
                ? targets.selectReached(current, arrivalRadius) : null;
    }

    private void seedFrontier() {
        origin.travelCost = 0;
        origin.chargedMalus = 0;
        origin.nearestDistance = targets.observe(origin);
        origin.rank = origin.nearestDistance;
        frontier.add(origin);
    }

    private PathResult interruptedResult() {
        PathStatus status = control.cancelled() ? PathStatus.CANCELLED
                : control.timedOut() ? PathStatus.TIMED_OUT : null;
        return status == null ? null : result(status,
                targets.selectUnreached(), PathStop.FRONTIER_TRUNCATED);
    }

    private void consider(SearchNode current, SearchNode next) {
        if (next.settled) return;
        float segmentLength = evaluator.edgeCost(current, next);
        float travelled = current.routeLength + segmentLength;
        if (travelled >= distanceLimit) {
            if (!next.inOpenSet()) distanceRejected = true;
            return;
        }
        if (!evaluator.relaxable(next)) return;

        float penalty = evaluator.costMalus(next);
        float routeCost = current.travelCost + segmentLength + penalty;
        if (next.inOpenSet() && routeCost >= next.travelCost) return;

        next.previous = current;
        next.depth = current.depth + 1;
        next.travelCost = routeCost;
        next.chargedMalus = penalty;
        next.routeLength = travelled;
        if (!next.inOpenSet()) next.nearestDistance = targets.observe(next);
        float score = routeCost + next.nearestDistance * DESTINATION_PULL;
        if (next.inOpenSet()) frontier.lowerScore(next, score);
        else {
            next.rank = score;
            frontier.add(next);
        }
    }

    /**
     * A frontier that survived the loop was cut short by the visit budget. One
     * that emptied is only proof of unreachability when the length bound never
     * withheld a cell, because that bound is measured from the start rather
     * than from the graph.
     */
    private PathStop frontierStop() {
        if (!frontier.isEmpty()) return PathStop.FRONTIER_TRUNCATED;
        return distanceRejected
                ? PathStop.LENGTH_BOUNDED : PathStop.FRONTIER_EXHAUSTED;
    }

    private PathResult result(PathStatus status, SearchNode end, PathStop stop) {
        SearchNode[] chain = new SearchNode[end.depth + 1];
        for (SearchNode node = end; node != null; node = node.previous) chain[node.depth] = node;
        PathNode[] waypoints = new PathNode[chain.length];
        PathNodeCost[] costs = new PathNodeCost[chain.length];
        PathNode previous = null;
        for (int i = 0; i < chain.length; i++) {
            SearchNode node = chain[i];
            previous = evaluator.waypoint(node, previous);
            waypoints[i] = previous;
            costs[i] = new PathNodeCost(node.x, node.y, node.z, node.type, node.chargedMalus);
        }
        return new PathResult(status, List.of(waypoints), expanded, examined, List.of(costs), stop);
    }
}

package ca.atlasengine.pathfinding.result;

import java.util.List;

/**
 * What a search found.
 *
 * @param status            whether there is a path, or why not
 * @param nodes             the waypoints, starting where the body stands; empty without a path
 * @param visitedNodes      positions the search expanded
 * @param examinedNeighbors steps the search weighed
 * @param nodeCosts         what each of {@code nodes} cost to enter, in the same order, or empty when no search ran
 * @param stop              why the search ended, which tells an unreachable target from a limit that was too low
 */
public record PathResult(
        PathStatus status,
        List<PathNode> nodes,
        int visitedNodes,
        int examinedNeighbors,
        List<PathNodeCost> nodeCosts,
        PathStop stop
) {
    public PathResult {
        nodes = List.copyOf(nodes);
        nodeCosts = List.copyOf(nodeCosts);
        if (stop == null) stop = PathStop.NOT_SEARCHED;
    }

    /** Every shed search completes with this one instance. */
    public static final PathResult SHED = withoutPath(PathStatus.SHED);

    /** The answer to a request that cannot be searched, such as one that starts outside the world. */
    public static final PathResult INVALID_REQUEST = withoutPath(PathStatus.INVALID_REQUEST);

    private static PathResult withoutPath(PathStatus status) {
        return new PathResult(status, List.of(), 0, 0, List.of(), PathStop.NOT_SEARCHED);
    }

    /** Whether the path reaches the target. */
    public boolean found() {
        return status == PathStatus.FOUND;
    }

    /** Whether the queue was full, so that no search ran. Keep the current path and ask again later. */
    public boolean shed() {
        return status == PathStatus.SHED;
    }
}

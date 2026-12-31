package ca.atlasengine.pathfinding;

import ca.atlasengine.pathfinding.profile.NavigationProfile;
import ca.atlasengine.pathfinding.result.PathNode;
import ca.atlasengine.pathfinding.result.PathNodeCost;
import ca.atlasengine.pathfinding.result.PathResult;
import ca.atlasengine.pathfinding.result.PathStatus;
import ca.atlasengine.pathfinding.result.PathStop;
import ca.atlasengine.pathfinding.search.NavigationRequest;
import net.minestom.server.collision.BoundingBox;
import net.minestom.server.coordinate.Point;

import java.util.List;

/**
 * A search result together with the request it answers. It holds no reference
 * to the world, so it can be stored and handed to
 * {@link EntityNavigationController#follow} later.
 *
 * @param start       where the path starts
 * @param target      where it was asked to lead
 * @param boundingBox the body it fits
 * @param profile     the profile it was planned for
 * @param result      the path, or why there is none
 */
public record NavigationPlan(
        Point start, Point target, BoundingBox boundingBox, NavigationProfile profile, PathResult result) {
    public NavigationPlan {
        if (start == null || target == null || boundingBox == null || profile == null || result == null
                || result.status() == null || result.visitedNodes() < 0 || result.examinedNeighbors() < 0
                || (!result.nodeCosts().isEmpty() && result.nodeCosts().size() != result.nodes().size())) {
            throw new IllegalArgumentException("invalid navigation plan");
        }
        start = start.asVec();
        target = target.asVec();
    }

    /** The plan a request and its result make. */
    public static NavigationPlan from(NavigationRequest request, PathResult result) {
        if (request == null || result == null) {
            throw new IllegalArgumentException("request and result");
        }
        return new NavigationPlan(
                request.start(), request.target(), request.boundingBox(), request.profile(), result);
    }

    public PathStatus status() {
        return result.status();
    }

    public PathStop stop() {
        return result.stop();
    }

    /** The waypoints, or an empty list. */
    public List<PathNode> nodes() {
        return result.nodes();
    }

    public List<PathNodeCost> nodeCosts() {
        return result.nodeCosts();
    }

    /** Whether the path reaches the target. */
    public boolean found() {
        return result.found();
    }

    /** Whether the queue was full, so that no search ran. Keep the current path and ask again later. */
    public boolean shed() {
        return result.shed();
    }

    /** Whether there is a path to follow, even one that ends short of the target. */
    public boolean usable() {
        return (status() == PathStatus.FOUND || status() == PathStatus.PARTIAL) && !nodes().isEmpty();
    }
}

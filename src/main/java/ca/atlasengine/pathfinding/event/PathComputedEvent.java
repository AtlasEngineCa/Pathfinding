package ca.atlasengine.pathfinding.event;

import ca.atlasengine.pathfinding.EntityNavigationController;
import ca.atlasengine.pathfinding.result.PathNode;
import ca.atlasengine.pathfinding.result.PathStatus;
import ca.atlasengine.pathfinding.result.PathStop;

import java.util.List;

/** The controller took up a new path. */
public final class PathComputedEvent extends EntityNavigationEvent {
    private final PathStatus status;
    private final PathStop stop;
    private final List<PathNode> nodes;

    public PathComputedEvent(EntityNavigationController controller, PathStatus status, PathStop stop,
                             List<PathNode> nodes) {
        super(controller);
        if (status == null || stop == null || nodes == null) {
            throw new IllegalArgumentException("path result fields");
        }
        this.status = status;
        this.stop = stop;
        this.nodes = List.copyOf(nodes);
    }

    /** Whether the path reaches the target. */
    public PathStatus status() {
        return status;
    }

    /** Why the search ended. */
    public PathStop stop() {
        return stop;
    }

    /** The path. */
    public List<PathNode> nodes() {
        return nodes;
    }
}

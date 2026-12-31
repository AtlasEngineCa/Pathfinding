package ca.atlasengine.pathfinding.event;

import ca.atlasengine.pathfinding.EntityNavigationController;

/**
 * The controller decided to search for a new path. What it finds is announced
 * later by a {@link PathComputedEvent} or {@link PathShedEvent}.
 */
public final class RouteReplanEvent extends EntityNavigationEvent {
    /** Why a new search was needed. */
    public enum Reason {
        /** The target is new, has moved, or was due for its regular refresh. */
        NEW_TARGET,
        /** A block changed near the path still to be walked. */
        BLOCK_CHANGE,
        /** The path ended short of the target, and the way may go on from there. */
        PARTIAL_CONTINUATION,
        /** A search took so long that it was replaced. */
        SEARCH_STALLED,
        /** The previous search was turned away because the queue was full. */
        SHED_RETRY,
        /** {@link EntityNavigationController#recomputePath()} was called. */
        REQUESTED,
        /** The mob's body changed size. */
        BOUNDING_BOX_CHANGED
    }

    private final Reason reason;

    public RouteReplanEvent(EntityNavigationController controller, Reason reason) {
        super(controller);
        if (reason == null) throw new IllegalArgumentException("reason");
        this.reason = reason;
    }

    public Reason reason() {
        return reason;
    }
}

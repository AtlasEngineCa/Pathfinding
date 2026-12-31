package ca.atlasengine.pathfinding;

/** How a controller's current movement is going. */
public enum NavigationState {
    /** Never given a target. */
    IDLE,
    /** Waiting for the first path to a new target. */
    COMPUTING,
    /** Walking a path that reaches the target. */
    FOLLOWING,
    /** Arrived. */
    COMPLETED,
    /**
     * On, or at the end of, a path that stops short of the target. While
     * {@link EntityNavigationController#targetUnreachable()} is false the
     * controller is still looking for the rest of the way.
     */
    PARTIAL,
    /** Has a path but cannot walk it, even after searching again from where it stands. */
    STUCK,
    /** The search went wrong. */
    FAILED,
    /** Stopped, by {@link EntityNavigationController#stop()} or because the mob died or was removed. */
    CANCELLED;

    /** Whether the movement is over. It stays so until the controller gets a new target or plan. */
    public boolean terminal() {
        return switch (this) {
            case COMPLETED, STUCK, FAILED, CANCELLED -> true;
            case IDLE, COMPUTING, FOLLOWING, PARTIAL -> false;
        };
    }
}

package ca.atlasengine.pathfinding.result;

/** What a search produced. {@link PathStop} says why it ended. */
public enum PathStatus {
    /** A path to the target. */
    FOUND,
    /** The best path there is, ending short of the target. */
    PARTIAL,
    /** Cancelled. The result holds the best path found until then. */
    CANCELLED,
    /** Out of time. The result holds the best path found until then. */
    TIMED_OUT,
    /** The request cannot be searched, for one because it starts outside the world. */
    INVALID_REQUEST,
    /** The queue was full, so no search ran. Keep the current path and ask again later. */
    SHED
}

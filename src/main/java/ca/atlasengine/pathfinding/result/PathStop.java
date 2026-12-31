package ca.atlasengine.pathfinding.result;

/**
 * Why a search ended. It tells an unreachable target, where another search is
 * pointless, from a limit that was too low.
 */
public enum PathStop {
    /** It reached the target. */
    REACHED,
    /** It looked everywhere the mob can go. There is no way from this start. */
    FRONTIER_EXHAUSTED,
    /** It ran out of positions or time, or was cancelled. A larger search may find a way. */
    FRONTIER_TRUNCATED,
    /** It looked everywhere within the longest path allowed. A longer one may exist. */
    LENGTH_BOUNDED,
    /** No search ran. */
    NOT_SEARCHED,
    /** It ran into chunks that are not loaded, which count as solid. There may be a way once they are. */
    TERRAIN_UNLOADED
}

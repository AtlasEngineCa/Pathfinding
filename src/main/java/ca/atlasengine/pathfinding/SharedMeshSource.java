package ca.atlasengine.pathfinding;

/** Where a shared mesh request got its path. Only {@link #SHARED_TARGET_FIELD} saves a search. */
public enum SharedMeshSource {
    /** A search of its own, whose path may be shared later. */
    INDIVIDUAL_SEARCH,
    /** A shared path. */
    SHARED_TARGET_FIELD,
    /**
     * A search in an area that already shares paths, because none of them is
     * known to match what this mob would have found.
     */
    PARITY_CERTIFICATION_SEARCH,
    /** A search whose path cannot be shared, because the mesh is full. */
    UNTRACKED_FALLBACK,
    /** A search while the mesh was switched off. */
    UNSHARED_SEARCH
}

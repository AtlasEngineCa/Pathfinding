package ca.atlasengine.pathfinding.internal.search;

import ca.atlasengine.pathfinding.influence.InfluenceResult;
import ca.atlasengine.pathfinding.terrain.TerrainType;

/**
 * One graph cell. Evaluator state and A* bookkeeping share the object to avoid
 * parallel maps and per-relaxation allocations.
 */
final class SearchNode {
    final int x;
    final int y;
    final int z;
    TerrainType type = TerrainType.BLOCKED;
    TerrainType classifiedType;
    InfluenceResult volumeInfluence;
    double influencedGroundMalus = Double.NaN;
    double malus = Double.NEGATIVE_INFINITY;
    /**
     * The malus charged when this node was last relaxed. Evaluators keep
     * mutating {@link #malus} after a node closes, so the accepted cost has
     * to be captured at relaxation time.
     */
    double chargedMalus;
    boolean containsWater;
    boolean hasOpenable;
    boolean hardBlocked;
    boolean settled;
    float travelCost;
    float nearestDistance;
    float rank;
    float routeLength;
    int depth;
    SearchNode previous;
    int frontierSlot = -1;
    double floor = Double.NaN;
    /**
     * How far a shape lying in the cell itself, a carpet or a closed
     * trapdoor, stands a body above {@link #floor}. Known once the cell is
     * classified.
     */
    double rise;
    /** Whether a block the body may share this cell with has a shape, known once the cell is classified. */
    boolean shaped;

    SearchNode(int x, int y, int z) {
        this.x = x;
        this.y = y;
        this.z = z;
    }

    boolean inOpenSet() {
        return frontierSlot >= 0;
    }
}

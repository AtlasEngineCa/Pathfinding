package ca.atlasengine.pathfinding.result;

import ca.atlasengine.pathfinding.terrain.TerrainType;

/**
 * What a search charged for entering one waypoint.
 *
 * @param graphX    the waypoint's {@link PathNode#graphX()}
 * @param graphY    the waypoint's {@link PathNode#graphY()}
 * @param graphZ    the waypoint's {@link PathNode#graphZ()}
 * @param terrain   what the search took the position to be
 * @param extraCost its cost on top of the distance, influences included
 */
public record PathNodeCost(int graphX, int graphY, int graphZ,
                           TerrainType terrain, double extraCost) {
    public PathNodeCost {
        if (terrain == null) throw new IllegalArgumentException("terrain");
        if (!Double.isFinite(extraCost)) {
            throw new IllegalArgumentException("extraCost must be finite");
        }
    }
}

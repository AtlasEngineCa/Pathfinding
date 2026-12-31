package ca.atlasengine.pathfinding.internal.search;

import ca.atlasengine.pathfinding.profile.NavigationProfile;
import ca.atlasengine.pathfinding.terrain.TerrainType;

/**
 * Allocation-free bitmask equivalent of {@code TerrainClassifier.select}.
 */
final class TerrainSelection {
    static final TerrainType[] VALUES = TerrainType.values();
    private static final int FENCE_BIT = 1 << TerrainType.FENCE.ordinal();
    private static final int UNPASSABLE_RAIL_BIT = 1 << TerrainType.UNPASSABLE_RAIL.ordinal();

    private TerrainSelection() {
    }

    static TerrainType select(int typesMask, TerrainType current,
                              NavigationProfile profile, boolean wide) {
        if ((typesMask & FENCE_BIT) != 0) return TerrainType.FENCE;
        if ((typesMask & UNPASSABLE_RAIL_BIT) != 0) return TerrainType.UNPASSABLE_RAIL;
        TerrainType selected = TerrainType.BLOCKED;
        double highest = profile.terrainCost(selected);
        int remaining = typesMask;
        while (remaining != 0) {
            int ordinal = Integer.numberOfTrailingZeros(remaining);
            remaining &= remaining - 1;
            TerrainType type = VALUES[ordinal];
            double malus = profile.terrainCost(type);
            if (malus < 0) return type;
            if (malus >= highest) {
                selected = type;
                highest = malus;
            }
        }
        if (wide) {
            boolean currentIsCheaper = profile.terrainCost(current) < highest;
            if (currentIsCheaper
                    && profile.terrainCost(TerrainType.BIG_MOBS_CLOSE_TO_DANGER) < highest) {
                return TerrainType.BIG_MOBS_CLOSE_TO_DANGER;
            }
        } else if (current == TerrainType.OPEN
                && selected != TerrainType.OPEN && highest == 0) {
            return TerrainType.OPEN;
        }
        return selected;
    }
}

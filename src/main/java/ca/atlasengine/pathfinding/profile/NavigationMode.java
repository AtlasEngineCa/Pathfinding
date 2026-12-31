package ca.atlasengine.pathfinding.profile;

/** How a mob gets around. */
public enum NavigationMode {
    /** Walks. */
    GROUND,
    /** Swims freely, and stays in the water. */
    WATER,
    /** Flies freely. */
    FLYING,
    /** Walks on land and on the bottom, and swims up and down through water. */
    AMPHIBIOUS,
    /** Walks, and climbs walls straight towards the target where its path ends, as spiders do. */
    WALL_CLIMBER
}

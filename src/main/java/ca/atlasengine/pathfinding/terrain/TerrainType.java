package ca.atlasengine.pathfinding.terrain;

import ca.atlasengine.pathfinding.profile.NavigationProfile;

/**
 * What a position in the world is to a mob. What each one costs is up to the
 * {@link NavigationProfile}; the costs named here are the defaults.
 */
public enum TerrainType {

    /** Solid. Closed. */
    BLOCKED,
    /** Air with nothing to stand on. Free. */
    OPEN,
    /** Ordinary ground. Free. */
    WALKABLE,
    /** A closed door, trapdoor or gate this mob opens. Free. */
    WALKABLE_DOOR,
    /** A trapdoor. Free. */
    TRAPDOOR,
    /** Inside powder snow. Closed. */
    POWDER_SNOW,
    /** On top of powder snow. Free. */
    ON_TOP_OF_POWDER_SNOW,
    /** A fence, wall or closed gate. Closed. */
    FENCE,
    /** Lava. Closed. */
    LAVA,
    /** Water. Costs 8. */
    WATER,
    /** Ground beside water. Free. */
    WATER_BORDER,
    /** A rail, for a mob that stands on one already. Free. */
    RAIL,
    /** A rail, for any other mob. Closed. */
    UNPASSABLE_RAIL,
    /** Beside fire. Costs 8. */
    FIRE_IN_NEIGHBOR,
    /** In fire, or on something as hot. Costs 16. */
    FIRE,
    /** Beside something that hurts. Costs 8. */
    DAMAGING_IN_NEIGHBOR,
    /** Touching something that hurts, such as a cactus. Closed. */
    DAMAGING,
    /** An open door. Free, unless the mob may not pass doors. */
    DOOR_OPEN,
    /** A closed door that opens by hand, for a mob that does not open it. Closed. */
    DOOR_WOOD_CLOSED,
    /** A closed iron door. Closed. */
    DOOR_IRON_CLOSED,
    /** The air just above water, for swimmers that leap out. Costs 4. */
    BREACH,
    /** Leaves. Closed. */
    LEAVES,
    /** Honey. Costs 8. */
    STICKY_HONEY,
    /** Cocoa pods. Free. */
    COCOA,
    /** Hurts a little, so careful mobs price it. Free otherwise. */
    DAMAGE_CAUTIOUS,
    /** On top of a trapdoor. Free. */
    ON_TOP_OF_TRAPDOOR,
    /** A mob wider than a block brushing past danger. Costs 4. */
    BIG_MOBS_CLOSE_TO_DANGER
}

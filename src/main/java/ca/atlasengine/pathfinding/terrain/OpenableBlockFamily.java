package ca.atlasengine.pathfinding.terrain;

/**
 * Block families carrying an {@code open} state a mob could toggle.
 *
 * <p>Only {@link #DOOR} is manipulated by baseline mobs. The others exist so
 * an integration can opt into behavior Minecraft itself never gives a mob.
 * The iron families are the ones a player's hand cannot work either: a server
 * with no redstone to open them decides for itself who may.</p>
 *
 * <p>Declaration order is API; new families are added at the end.</p>
 */
public enum OpenableBlockFamily {
    /** Every door a hand opens: wooden and copper. */
    DOOR,
    /** Every trapdoor a hand opens. */
    TRAPDOOR,
    FENCE_GATE,
    IRON_DOOR,
    IRON_TRAPDOOR
}

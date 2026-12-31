package ca.atlasengine.pathfinding.result;

import net.minestom.server.coordinate.Vec;

import java.util.Objects;

/**
 * One waypoint.
 *
 * <p>{@code x}, {@code y} and {@code z} are where the mob's feet go. The
 * {@code graph} coordinates name the block of the search grid the waypoint
 * came from. For a body wider than one block that is the lowest corner of the
 * blocks it fills, so use {@code x}, {@code y} and {@code z} to move.</p>
 *
 * @param movement how the mob gets here from the waypoint before
 */
public record PathNode(double x, double y, double z, Movement movement, int graphX, int graphY, int graphZ) {
    /** How a mob gets to a waypoint. */
    public enum Movement {
        WALK,
        /** Up a step, by jumping if it is a high one. */
        STEP_UP,
        /** Across a gap. */
        JUMP,
        /** Down from a ledge. */
        FALL,
        SWIM,
        /** Out through the water's surface. */
        BREACH,
        FLY,
        CLIMB
    }

    public PathNode {
        Objects.requireNonNull(movement, "movement");
    }

    /** The position to move to. */
    public Vec asVec() {
        return new Vec(x, y, z);
    }

    public int blockX() {
        return (int) Math.floor(x);
    }

    public int blockY() {
        return (int) Math.floor(y);
    }

    public int blockZ() {
        return (int) Math.floor(z);
    }
}

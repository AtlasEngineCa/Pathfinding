package ca.atlasengine.pathfinding.result;

import net.minestom.server.coordinate.Vec;

import java.util.Objects;

/**
 * An immutable waypoint.
 *
 * <p>{@code x/y/z} are the physical bottom-center coordinates sent to a
 * follower. {@code graphX/Y/Z} retain the evaluator node which produced that
 * waypoint. They differ on slabs, stairs, fluids, airborne starts, and for
 * wide entities whose baseline graph node is a minimum-volume corner.</p>
 */
public record PathNode(double x, double y, double z, Movement movement, int graphX, int graphY, int graphZ) {
    public enum Movement {
        WALK,
        STEP_UP,
        JUMP,
        FALL,
        SWIM,
        BREACH,
        FLY,
        CLIMB
    }

    public PathNode {
        Objects.requireNonNull(movement, "movement");
    }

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

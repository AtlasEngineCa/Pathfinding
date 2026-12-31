package ca.atlasengine.pathfinding.internal.influence;

import net.minestom.server.coordinate.Point;
import net.minestom.server.coordinate.Vec;

/**
 * Coordinate rules shared by the influence value types, stated once.
 *
 * <p>A block cell spans one whole unit, so the continuous volume enclosing
 * cells {@code first} through {@code last} ends one past the maximum cell on
 * every axis.</p>
 *
 * <p>Influences are compared when deciding whether two mobs may share a
 * route, and {@code -0.0} is a different key from {@code 0.0} although no
 * evaluation can tell them apart. Stored values therefore keep only the
 * positive zero.</p>
 */
public final class BlockCells {
    private BlockCells() {
    }

    public static Vec minimumCorner(Point first, Point second) {
        return new Vec(
                Math.min(first.blockX(), second.blockX()),
                Math.min(first.blockY(), second.blockY()),
                Math.min(first.blockZ(), second.blockZ()));
    }

    public static Vec maximumCorner(Point first, Point second) {
        return new Vec(
                Math.max(first.blockX(), second.blockX()) + 1.0,
                Math.max(first.blockY(), second.blockY()) + 1.0,
                Math.max(first.blockZ(), second.blockZ()) + 1.0);
    }

    public static double positiveZero(double value) {
        return value + 0.0;
    }

    /** The point as an immutable {@link Vec} without negative zeros. */
    public static Vec canonical(Point point) {
        return new Vec(positiveZero(point.x()), positiveZero(point.y()), positiveZero(point.z()));
    }
}

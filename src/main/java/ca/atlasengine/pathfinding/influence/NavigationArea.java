package ca.atlasengine.pathfinding.influence;

import ca.atlasengine.pathfinding.internal.influence.BlockCells;
import net.minestom.server.collision.BoundingBox;
import net.minestom.server.coordinate.Point;

import static ca.atlasengine.pathfinding.internal.Points.finite;

/**
 * An axis-aligned box, for {@link NavigationInfluence#forbid(NavigationArea)},
 * {@link NavigationInfluence#penalize(NavigationArea, double)} and
 * {@link NavigationInfluence#stayInside}.
 *
 * <p>Use {@link #blocks} to name whole blocks. The constructor takes exact
 * coordinates, where a block spans from its own coordinate to the next, so an
 * area from 4 to 6 ends at the near side of block 6.</p>
 *
 * @param minimum the corner with the lowest coordinates
 * @param maximum the opposite corner
 */
public record NavigationArea(Point minimum, Point maximum) {
    public NavigationArea {
        if (minimum == null || maximum == null || !finite(minimum) || !finite(maximum)
                || minimum.x() > maximum.x() || minimum.y() > maximum.y() || minimum.z() > maximum.z()) {
            throw new IllegalArgumentException("invalid navigation area");
        }
        minimum = BlockCells.canonical(minimum);
        maximum = BlockCells.canonical(maximum);
    }

    /** The blocks from one corner to the opposite one, both included, in any order. */
    public static NavigationArea blocks(Point firstBlock, Point lastBlock) {
        if (firstBlock == null || lastBlock == null || !finite(firstBlock) || !finite(lastBlock)) {
            throw new IllegalArgumentException("invalid navigation area");
        }
        return new NavigationArea(
                BlockCells.minimumCorner(firstBlock, lastBlock),
                BlockCells.maximumCorner(firstBlock, lastBlock));
    }

    /** Whether a body at {@code position} lies entirely inside. */
    public boolean contains(Point position, BoundingBox box) {
        if (position == null || box == null) return false;
        return position.x() + box.minX() >= minimum.x()
                && position.x() + box.maxX() <= maximum.x()
                && position.y() + box.minY() >= minimum.y()
                && position.y() + box.maxY() <= maximum.y()
                && position.z() + box.minZ() >= minimum.z()
                && position.z() + box.maxZ() <= maximum.z();
    }
}

package ca.atlasengine.pathfinding.internal.influence;

import ca.atlasengine.pathfinding.influence.InfluenceResult;
import ca.atlasengine.pathfinding.influence.NavigationArea;
import ca.atlasengine.pathfinding.influence.NavigationInfluence;
import net.minestom.server.collision.BoundingBox;
import net.minestom.server.coordinate.Point;
import net.minestom.server.instance.block.Block;

/** An area that is closed or costly as soon as any part of the body enters it. */
public record NavigationZoneInfluence(NavigationArea area, boolean forbidden, double cost)
        implements NavigationInfluence {
    public NavigationZoneInfluence {
        if (area == null || !Double.isFinite(cost) || cost < 0) {
            throw new IllegalArgumentException("invalid navigation zone");
        }
        cost = BlockCells.positiveZero(cost);
    }

    @Override
    public InfluenceResult evaluate(Block.Getter blocks, Point point, BoundingBox box) {
        if (!overlaps(point, box)) return InfluenceResult.NONE;
        return forbidden ? InfluenceResult.forbidden() : InfluenceResult.penalty(cost);
    }

    private boolean overlaps(Point position, BoundingBox box) {
        Point minimum = area.minimum();
        Point maximum = area.maximum();
        return position.x() + box.maxX() >= minimum.x()
                && position.x() + box.minX() <= maximum.x()
                && position.y() + box.maxY() >= minimum.y()
                && position.y() + box.minY() <= maximum.y()
                && position.z() + box.maxZ() >= minimum.z()
                && position.z() + box.minZ() <= maximum.z();
    }
}

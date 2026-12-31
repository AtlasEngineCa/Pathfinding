package ca.atlasengine.pathfinding.internal.influence;

import ca.atlasengine.pathfinding.influence.InfluenceResult;
import ca.atlasengine.pathfinding.influence.NavigationInfluence;
import net.minestom.server.collision.BoundingBox;
import net.minestom.server.coordinate.Area;
import net.minestom.server.coordinate.Point;
import net.minestom.server.instance.block.Block;

/**
 * A closed or costly Minestom {@link Area}, judged by the block the feet are
 * in. Every Minestom area is a value, so two influences over the same region
 * are equal.
 */
public record AreaInfluence(Area area, boolean forbidden, double cost) implements NavigationInfluence {
    public AreaInfluence {
        if (area == null || !Double.isFinite(cost) || cost < 0) {
            throw new IllegalArgumentException("invalid area influence");
        }
        cost = BlockCells.positiveZero(cost);
    }

    @Override
    public InfluenceResult evaluate(Block.Getter blocks, Point point, BoundingBox boundingBox) {
        if (!area.contains(point)) return InfluenceResult.NONE;
        return forbidden ? InfluenceResult.forbidden() : InfluenceResult.penalty(cost);
    }
}

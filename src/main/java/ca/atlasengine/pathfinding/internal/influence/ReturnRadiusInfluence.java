package ca.atlasengine.pathfinding.internal.influence;

import ca.atlasengine.pathfinding.influence.InfluenceResult;
import ca.atlasengine.pathfinding.influence.NavigationInfluence;
import net.minestom.server.collision.BoundingBox;
import net.minestom.server.coordinate.Point;
import net.minestom.server.instance.block.Block;

import static ca.atlasengine.pathfinding.internal.Points.finite;

/**
 * Keeps navigation within a home radius while still allowing an entity that
 * starts outside that radius to make progress back toward its home.
 */
public record ReturnRadiusInfluence(Point home, Point requestStart, double radius)
        implements NavigationInfluence {
    private static final InfluenceResult OUTSIDE = InfluenceResult.forbidden();

    public ReturnRadiusInfluence {
        if (home == null || requestStart == null
                || !finite(home) || !finite(requestStart)
                || !Double.isFinite(radius) || radius < 0) {
            throw new IllegalArgumentException("invalid return radius");
        }
        home = BlockCells.canonical(home);
        requestStart = BlockCells.canonical(requestStart);
        radius = BlockCells.positiveZero(radius);
    }

    @Override
    public InfluenceResult evaluate(Block.Getter blocks, Point point, BoundingBox box) {
        double candidateDistance = squaredDistance(home, point);
        boolean outside = candidateDistance > radius * radius;
        // A start already outside may still close in on home, never drift further out.
        boolean closer = candidateDistance < squaredDistance(home, requestStart);
        return outside && !closer ? OUTSIDE : InfluenceResult.NONE;
    }

    private static double squaredDistance(Point first, Point second) {
        double dx = (double) first.blockX() - second.blockX();
        double dy = (double) first.blockY() - second.blockY();
        double dz = (double) first.blockZ() - second.blockZ();
        return dx * dx + dy * dy + dz * dz;
    }
}

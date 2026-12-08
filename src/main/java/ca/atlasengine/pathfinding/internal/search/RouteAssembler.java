package ca.atlasengine.pathfinding.internal.search;

import ca.atlasengine.pathfinding.result.PathNode;
import ca.atlasengine.pathfinding.terrain.TerrainType;
import net.minestom.server.coordinate.Point;

/** Projects ground graph cells onto the collision floor and labels each incoming move. */
final class RouteAssembler {
    /** Height slack below which two waypoints count as level. */
    private static final double LEVEL_EPSILON = 1.0e-7;

    private final GroundNodeEvaluator evaluator;
    private final ClimbSupport climb;

    RouteAssembler(GroundNodeEvaluator evaluator, ClimbSupport climb) {
        this.evaluator = evaluator;
        this.climb = climb;
    }

    PathNode waypoint(SearchNode cell, PathNode previous) {
        Point point = climb.waypoint(cell.x, cell.y, cell.z);
        return new PathNode(point.x(), point.y(), point.z(), movement(cell, previous, point.y()),
                cell.x, cell.y, cell.z);
    }

    private PathNode.Movement movement(SearchNode cell, PathNode previous, double floor) {
        if (climb.isClimbMove(cell)) return PathNode.Movement.CLIMB;
        if (evaluator.isAmphibious() && evaluator.type(cell) == TerrainType.WATER)
            return PathNode.Movement.SWIM;
        if (previous == null) return PathNode.Movement.WALK;
        if (Math.abs(cell.x - previous.graphX()) > 1 || Math.abs(cell.z - previous.graphZ()) > 1)
            return PathNode.Movement.JUMP;
        if (floor > previous.y() + LEVEL_EPSILON) return PathNode.Movement.STEP_UP;
        if (floor < previous.y() - LEVEL_EPSILON) return PathNode.Movement.FALL;
        return PathNode.Movement.WALK;
    }
}

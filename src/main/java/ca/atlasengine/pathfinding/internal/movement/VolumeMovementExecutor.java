package ca.atlasengine.pathfinding.internal.movement;

import net.minestom.server.collision.CollisionUtils;
import net.minestom.server.coordinate.Point;
import net.minestom.server.coordinate.Vec;
import net.minestom.server.entity.Entity;

/**
 * Three-dimensional swimming and flying movement.
 */
public final class VolumeMovementExecutor implements MovementExecutor {
    @Override
    public void move(MovementContext context, Point destination) {
        Entity entity = context.entity();
        Point position = entity.getPosition();
        double dx = destination.x() - position.x();
        double dy = destination.y() - position.y();
        double dz = destination.z() - position.z();
        double distance = Math.sqrt(dx * dx + dy * dy + dz * dz);
        if (distance < ARRIVED_EPSILON) return;
        double amount = Math.min(context.movementPerTick(), distance);
        Vec movement = new Vec(dx / distance * amount, dy / distance * amount, dz / distance * amount);
        var probe = CollisionUtils.handlePhysics(entity, movement);
        if (probe.collisionX() || probe.collisionZ()) {
            double freeX = probe.collisionX() ? 0 : movement.x();
            double freeZ = probe.collisionZ() ? 0 : movement.z();
            double adjustedY = movement.y();
            if (Math.hypot(freeX, freeZ) < 0.5 * Math.hypot(movement.x(), movement.z())
                    && Math.abs(dy) > 1.0e-12) {
                // A normalized 3D vector can approach the exact top/bottom
                // edge of an aperture asymptotically while the axis it travels
                // along is blocked. Finish a small amount of vertical
                // clearance first, then resume on the following tick. The
                // free axis may still carry a sliver of drift, so it is the
                // lost share of the motion that decides, not a zero.
                adjustedY = Math.copySign(
                        Math.min(context.movementPerTick(), Math.max(Math.abs(dy), 0.05)), dy);
            }
            movement = new Vec(freeX, adjustedY, freeZ);
        }
        context.face(dx, dy, dz, true);
        MovementExecutor.applyDisplacement(context, movement);
    }
}

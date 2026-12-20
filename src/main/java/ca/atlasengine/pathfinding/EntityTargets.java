package ca.atlasengine.pathfinding;

import net.minestom.server.collision.BoundingBox;
import net.minestom.server.coordinate.CoordConversion;
import net.minestom.server.coordinate.Point;
import net.minestom.server.coordinate.Vec;
import net.minestom.server.entity.Entity;
import net.minestom.server.instance.Instance;
import net.minestom.server.instance.block.Block;

/**
 * Where to send a mob that is chasing another entity.
 *
 * <p>An entity's raw position is a poor destination: a target sneaking over an
 * edge stands above empty air. Pass {@link #supportedPosition(Entity)} to
 * {@link EntityNavigationController#moveTo} instead.</p>
 */
public final class EntityTargets {
    private static final double CONTACT_EPSILON = 1.0e-4;

    private EntityTargets() {
    }

    /**
     * Anchors a grounded entity to the block supporting its footprint. This
     * keeps a sneaking target over an edge associated with the surface it is
     * standing on rather than the empty column beneath its raw position.
     */
    public static Point supportedPosition(Entity entity) {
        if (entity == null) throw new IllegalArgumentException("entity");
        Point position = entity.getPosition();
        Instance instance = entity.getInstance();
        if (instance == null || !entity.isOnGround()) return position;

        BoundingBox box = entity.getBoundingBox();
        double feet = position.y() + box.minY();
        int supportY = (int) Math.floor(feet - CONTACT_EPSILON);
        int minX = (int) Math.floor(position.x() + box.minX() + CONTACT_EPSILON);
        int maxX = (int) Math.floor(position.x() + box.maxX() - CONTACT_EPSILON);
        int minZ = (int) Math.floor(position.z() + box.minZ() + CONTACT_EPSILON);
        int maxZ = (int) Math.floor(position.z() + box.maxZ() - CONTACT_EPSILON);

        int selectedX = position.blockX();
        int selectedZ = position.blockZ();
        double selectedDistance = Double.POSITIVE_INFINITY;
        for (int x = minX; x <= maxX; x++) {
            for (int z = minZ; z <= maxZ; z++) {
                // A footprint at the edge of the loaded area overhangs chunks that cannot be read.
                if (!instance.isChunkLoaded(
                        CoordConversion.globalToChunk(x), CoordConversion.globalToChunk(z))) {
                    continue;
                }
                Block support = instance.getBlock(x, supportY, z, Block.Getter.Condition.TYPE);
                double top = supportY + support.collisionShape().relativeEnd().y();
                if (top <= supportY || Math.abs(top - feet) > 0.05) continue;
                double dx = x + 0.5 - position.x();
                double dz = z + 0.5 - position.z();
                double distance = dx * dx + dz * dz;
                if (distance < selectedDistance) {
                    selectedDistance = distance;
                    selectedX = x;
                    selectedZ = z;
                }
            }
        }
        return Double.isFinite(selectedDistance)
                ? new Vec(selectedX + 0.5, position.y(), selectedZ + 0.5) : position;
    }
}

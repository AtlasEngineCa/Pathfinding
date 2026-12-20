package ca.atlasengine.pathfinding.influence;

import net.minestom.server.collision.BoundingBox;
import net.minestom.server.coordinate.Point;
import net.minestom.server.instance.block.Block;

import java.util.Comparator;
import java.util.List;
import java.util.Objects;

/**
 * Radial fear field around immutable entity snapshots.
 */
public final class EntityFearInfluence implements NavigationInfluence {
    private static final Comparator<EntitySnapshot> CANONICAL_ORDER =
            Comparator.comparing(EntitySnapshot::uuid)
                    .thenComparing(threat -> threat.type().key().asString())
                    .thenComparingDouble(threat -> threat.position().x())
                    .thenComparingDouble(threat -> threat.position().y())
                    .thenComparingDouble(threat -> threat.position().z());

    private final List<EntitySnapshot> threats;
    private final double[] threatX;
    private final double[] threatY;
    private final double[] threatZ;
    private final InfluenceResult[] forbiddenResults;
    private final double radius;
    private final double radiusSquared;
    private final double invRadius;
    private final double forbiddenRadius;
    private final double forbiddenRadiusSquared;
    private final double maximumPenalty;

    public EntityFearInfluence(
            List<EntitySnapshot> threats, double radius, double forbiddenRadius, double maximumPenalty) {
        if (threats == null || threats.stream().anyMatch(Objects::isNull)
                || !Double.isFinite(radius) || radius <= 0
                || !Double.isFinite(forbiddenRadius) || forbiddenRadius < 0 || forbiddenRadius > radius
                || !Double.isFinite(maximumPenalty) || maximumPenalty < 0) {
            throw new IllegalArgumentException("invalid fear influence");
        }
        // evaluate charges every threat, never the list, so the order a
        // caller collected them in is not part of this influence.
        this.threats = threats.stream().sorted(CANONICAL_ORDER).toList();
        int count = this.threats.size();
        this.threatX = new double[count];
        this.threatY = new double[count];
        this.threatZ = new double[count];
        this.forbiddenResults = new InfluenceResult[count];
        for (int i = 0; i < count; i++) {
            EntitySnapshot threat = this.threats.get(i);
            Point p = threat.position();
            threatX[i] = p.x();
            threatY[i] = p.y();
            threatZ[i] = p.z();
            forbiddenResults[i] = InfluenceResult.forbidden("feared_entity:" + threat.type().key());
        }
        this.radius = radius;
        this.radiusSquared = radius * radius;
        this.invRadius = 1.0 / radius;
        this.forbiddenRadius = BlockCells.positiveZero(forbiddenRadius);
        this.forbiddenRadiusSquared = forbiddenRadius * forbiddenRadius;
        this.maximumPenalty = BlockCells.positiveZero(maximumPenalty);
    }

    @Override
    public InfluenceResult evaluate(Block.Getter blocks, Point point, BoundingBox boundingBox) {
        double px = point.x();
        double py = point.y();
        double pz = point.z();
        double total = 0;
        double[] tx = this.threatX;
        double[] ty = this.threatY;
        double[] tz = this.threatZ;
        for (int i = 0, n = tx.length; i < n; i++) {
            double dx = px - tx[i];
            double dy = py - ty[i];
            double dz = pz - tz[i];
            double distSq = dx * dx + dy * dy + dz * dz;
            if (distSq <= forbiddenRadiusSquared) {
                return forbiddenResults[i];
            }
            if (distSq < radiusSquared) {
                double fraction = 1.0 - Math.sqrt(distSq) * invRadius;
                total += maximumPenalty * fraction * fraction;
            }
        }
        if (total == 0) return InfluenceResult.NONE;
        // Several huge penalties can sum past the largest double, which InfluenceResult refuses.
        return InfluenceResult.penalty(Math.min(total, Double.MAX_VALUE), "entity_fear");
    }

    /**
     * Exact equality over the captured threat list. Two fear fields are only
     * interchangeable when every threat identity and snapshot position agrees,
     * so a threat that moved at all separates them again. The list is held in
     * a canonical order, so the order two callers collected one threat set in
     * never separates them, while a threat listed twice, which is charged
     * twice, still does.
     */
    @Override
    public boolean equals(Object object) {
        return object instanceof EntityFearInfluence other
                && Double.compare(radius, other.radius) == 0
                && Double.compare(forbiddenRadius, other.forbiddenRadius) == 0
                && Double.compare(maximumPenalty, other.maximumPenalty) == 0
                && threats.equals(other.threats);
    }

    @Override
    public int hashCode() {
        return Objects.hash(threats, radius, forbiddenRadius, maximumPenalty);
    }
}

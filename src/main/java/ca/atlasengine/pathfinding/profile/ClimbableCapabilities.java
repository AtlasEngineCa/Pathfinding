package ca.atlasengine.pathfinding.profile;

import java.util.Objects;

/**
 * Whether a mob plans routes up and down ladders, vines and other climbable
 * blocks. Off for every built-in mob.
 *
 * <p>The cost multiplier compares climbing one block with walking one: above
 * 1 the mob prefers stairs, below 1 it prefers the ladder.</p>
 */
public final class ClimbableCapabilities {
    /** Never climbs. */
    public static final ClimbableCapabilities DISABLED = new ClimbableCapabilities(false, false, false, 1);

    /** Climbs both ways at the cost of walking. */
    public static final ClimbableCapabilities STANDARD = bothDirections(1);

    private final boolean enabled;
    private final boolean allowAscending;
    private final boolean allowDescending;
    private final double verticalCostMultiplier;

    private ClimbableCapabilities(boolean enabled, boolean allowAscending,
                                  boolean allowDescending, double verticalCostMultiplier) {
        if (!Double.isFinite(verticalCostMultiplier) || verticalCostMultiplier <= 0) {
            throw new IllegalArgumentException("verticalCostMultiplier");
        }
        if (!enabled && (allowAscending || allowDescending)) {
            throw new IllegalArgumentException("disabled climbables cannot enable a direction");
        }
        this.enabled = enabled;
        this.allowAscending = allowAscending;
        this.allowDescending = allowDescending;
        this.verticalCostMultiplier = verticalCostMultiplier;
    }

    /** Climbs up and down. */
    public static ClimbableCapabilities bothDirections(double verticalCost) {
        return new ClimbableCapabilities(true, true, true, verticalCost);
    }

    /** Climbs up, never down. */
    public static ClimbableCapabilities ascendOnly(double verticalCost) {
        return new ClimbableCapabilities(true, true, false, verticalCost);
    }

    /** Climbs down, never up. */
    public static ClimbableCapabilities descendOnly(double verticalCost) {
        return new ClimbableCapabilities(true, false, true, verticalCost);
    }

    /** Whether the mob climbs at all. */
    public boolean enabled() {
        return enabled;
    }

    public boolean allowAscending() {
        return allowAscending;
    }

    public boolean allowDescending() {
        return allowDescending;
    }

    public double verticalCostMultiplier() {
        return verticalCostMultiplier;
    }

    @Override
    public boolean equals(Object object) {
        if (this == object) return true;
        return object instanceof ClimbableCapabilities other
                && enabled == other.enabled
                && allowAscending == other.allowAscending
                && allowDescending == other.allowDescending
                && Double.compare(verticalCostMultiplier, other.verticalCostMultiplier) == 0;
    }

    @Override
    public int hashCode() {
        return Objects.hash(enabled, allowAscending, allowDescending, verticalCostMultiplier);
    }

    @Override
    public String toString() {
        return "ClimbableCapabilities[enabled=" + enabled
                + ", allowAscending=" + allowAscending
                + ", allowDescending=" + allowDescending
                + ", verticalCostMultiplier=" + verticalCostMultiplier + "]";
    }
}

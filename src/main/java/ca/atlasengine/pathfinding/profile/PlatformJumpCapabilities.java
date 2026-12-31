package ca.atlasengine.pathfinding.profile;

import java.util.Objects;

/**
 * Jumps across gaps. Off for every built-in mob.
 *
 * <pre>{@code
 * PlatformJumpCapabilities.acrossGaps(2).withRise(1).withDrop(2)
 * }</pre>
 *
 * <p>The mob jumps only where there is no floor to walk on, from and onto full
 * blocks, and only if its body fits along the whole arc.</p>
 */
public final class PlatformJumpCapabilities {
    /** Never jumps gaps. */
    public static final PlatformJumpCapabilities DISABLED = new PlatformJumpCapabilities(0, 0, 0, 0);

    private final double maxHorizontalDistance;
    private final double maxRise;
    private final double maxDrop;
    private final double apexClearance;

    private PlatformJumpCapabilities(double maxHorizontalDistance, double maxRise,
                                     double maxDrop, double apexClearance) {
        this.maxHorizontalDistance = limit(maxHorizontalDistance, 32);
        this.maxRise = limit(maxRise, 16);
        this.maxDrop = limit(maxDrop, 16);
        this.apexClearance = limit(apexClearance, 16);
    }

    private static double limit(double value, double maximum) {
        // The negated comparison also refuses NaN.
        if (!(value >= 0 && value <= maximum)) {
            throw new IllegalArgumentException("invalid platform jump capabilities");
        }
        // Adding zero turns -0.0 into 0.0, which equals() would otherwise tell apart.
        return value + 0.0;
    }

    /**
     * Jumps gaps up to this many blocks wide, landing at the same height. A
     * mob wider than one block needs one more for each extra block it fills.
     */
    public static PlatformJumpCapabilities acrossGaps(int gapCells) {
        if (gapCells < 0 || gapCells > 31) throw new IllegalArgumentException("gapCells");
        return new PlatformJumpCapabilities(gapCells + 1, 0, 0, 1);
    }

    /** A builder for exact limits. Those you do not set are zero. */
    public static Builder builder() {
        return new Builder();
    }

    /** The longest jump, from block to block: 2 crosses a gap of 1. */
    public double maxHorizontalDistance() {
        return maxHorizontalDistance;
    }

    /** Blocks the landing may be higher. */
    public double maxRise() {
        return maxRise;
    }

    /** Blocks the landing may be lower. */
    public double maxDrop() {
        return maxDrop;
    }

    /** Height of the arc above the higher of its two ends. */
    public double apexClearance() {
        return apexClearance;
    }

    /** The same, landing up to this many blocks higher. */
    public PlatformJumpCapabilities withRise(double rise) {
        return new PlatformJumpCapabilities(maxHorizontalDistance, rise, maxDrop, apexClearance);
    }

    /** The same, landing up to this many blocks lower. */
    public PlatformJumpCapabilities withDrop(double drop) {
        return new PlatformJumpCapabilities(maxHorizontalDistance, maxRise, drop, apexClearance);
    }

    /** The same with another arc height. */
    public PlatformJumpCapabilities withApexClearance(double clearance) {
        return new PlatformJumpCapabilities(maxHorizontalDistance, maxRise, maxDrop, clearance);
    }

    /** Whether the mob jumps any gap. */
    public boolean enabled() {
        return maxHorizontalDistance >= 2;
    }

    @Override
    public boolean equals(Object object) {
        if (this == object) return true;
        return object instanceof PlatformJumpCapabilities other
                && Double.compare(maxHorizontalDistance, other.maxHorizontalDistance) == 0
                && Double.compare(maxRise, other.maxRise) == 0
                && Double.compare(maxDrop, other.maxDrop) == 0
                && Double.compare(apexClearance, other.apexClearance) == 0;
    }

    @Override
    public int hashCode() {
        return Objects.hash(maxHorizontalDistance, maxRise, maxDrop, apexClearance);
    }

    @Override
    public String toString() {
        return "PlatformJumpCapabilities[maxHorizontalDistance=" + maxHorizontalDistance
                + ", maxRise=" + maxRise
                + ", maxDrop=" + maxDrop
                + ", apexClearance=" + apexClearance + "]";
    }

    /** Every limit starts at zero. */
    public static final class Builder {
        private double maxHorizontalDistance;
        private double maxRise;
        private double maxDrop;
        private double apexClearance;

        private Builder() {
        }

        public Builder maxHorizontalDistance(double value) {
            maxHorizontalDistance = value;
            return this;
        }

        public Builder maxRise(double value) {
            maxRise = value;
            return this;
        }

        public Builder maxDrop(double value) {
            maxDrop = value;
            return this;
        }

        public Builder apexClearance(double value) {
            apexClearance = value;
            return this;
        }

        public PlatformJumpCapabilities build() {
            return new PlatformJumpCapabilities(maxHorizontalDistance, maxRise, maxDrop, apexClearance);
        }
    }
}

package ca.atlasengine.pathfinding.influence;

/**
 * A {@link NavigationInfluence}'s answer about one position.
 *
 * @param blocked   whether the position may not be entered at all
 * @param costDelta what entering it costs on top of its terrain, negative to make it attractive
 */
public record InfluenceResult(boolean blocked, double costDelta) {
    /** The influence has nothing to say here. */
    public static final InfluenceResult NONE = new InfluenceResult(false, 0);

    private static final InfluenceResult FORBIDDEN = new InfluenceResult(true, 0);

    public InfluenceResult {
        if (!Double.isFinite(costDelta)) throw new IllegalArgumentException("costDelta");
    }

    /** Makes the position cost more. For scale, one step on open ground costs one per block. */
    public static InfluenceResult penalty(double cost) {
        return new InfluenceResult(false, cost);
    }

    /** Makes the position cost less. */
    public static InfluenceResult preference(double reward) {
        return new InfluenceResult(false, -Math.abs(reward));
    }

    /** Closes the position. */
    public static InfluenceResult forbidden() {
        return FORBIDDEN;
    }
}

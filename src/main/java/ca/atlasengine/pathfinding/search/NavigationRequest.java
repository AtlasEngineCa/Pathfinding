package ca.atlasengine.pathfinding.search;

import ca.atlasengine.pathfinding.influence.NavigationInfluence;
import ca.atlasengine.pathfinding.internal.Footprint;
import ca.atlasengine.pathfinding.internal.movement.NavigationRequestFactory;
import ca.atlasengine.pathfinding.profile.NavigationProfile;
import net.minestom.server.collision.BoundingBox;
import net.minestom.server.coordinate.Point;
import net.minestom.server.entity.Entity;
import net.minestom.server.instance.block.Block;

import java.util.List;
import java.util.Objects;

import static ca.atlasengine.pathfinding.internal.Points.finite;

/**
 * Everything one search needs to know. For an entity in the world,
 * {@link #forEntity(Entity, Point)} fills it in:
 *
 * <pre>{@code
 * NavigationPlan plan = navigation.plan(NavigationRequest.forEntity(mob, target).build()).join();
 * }</pre>
 *
 * <p>{@link #builder} takes the parts one by one, for bodies that are not
 * entities or worlds that are not instances. There the target names a block
 * of the search grid: for a body wider than a block, that is the lowest
 * corner of the blocks it fills, not its centre.</p>
 *
 * <p>The world is read from the searching thread, so {@code blocks} must allow
 * that. Minestom instances do.</p>
 *
 * @param blocks               the world to search
 * @param start                the body's feet
 * @param target               the block to reach
 * @param boundingBox          the body
 * @param profile              how the body navigates
 * @param maxPathLength        longest path to consider, in blocks from the start
 * @param reachRange           blocks from the target at which the search may end, added up over the axes
 * @param maxVisitedMultiplier scales how many positions the search may visit
 * @param influences           rules about places
 * @param seaLevel             used by profiles that prefer shallow water
 * @param entityState          the entity's situation when the request was made
 * @param nodeSearchRange      the search may visit sixteen positions per block of this range
 */
public record NavigationRequest(
        Block.Getter blocks,
        Point start,
        Point target,
        BoundingBox boundingBox,
        NavigationProfile profile,
        double maxPathLength,
        int reachRange,
        double maxVisitedMultiplier,
        List<NavigationInfluence> influences,
        int seaLevel,
        EntityTraversalState entityState,
        double nodeSearchRange
) {
    private static final int OVERWORLD_SEA_LEVEL = 63;

    /** The largest body a search accepts, in blocks along any side. */
    public static final double MAX_BOUNDING_BOX_EXTENT = 64;
    /** The largest body a search accepts, in blocks filled. */
    public static final int MAX_FOOTPRINT_CELLS = 4096;

    public NavigationRequest {
        if (blocks == null || start == null || target == null || boundingBox == null
                || profile == null || !Double.isFinite(maxPathLength) || maxPathLength <= 0
                || reachRange < 0 || !Double.isFinite(maxVisitedMultiplier)
                || maxVisitedMultiplier <= 0 || influences == null
                || influences.stream().anyMatch(Objects::isNull)
                || entityState == null || !Double.isFinite(nodeSearchRange)
                || nodeSearchRange <= 0
                || !finite(start) || !finite(target)
                || !valid(boundingBox)) {
            throw new IllegalArgumentException("invalid navigation request");
        }
        influences = List.copyOf(influences);
    }

    private static boolean valid(BoundingBox box) {
        return finite(box.relativeStart()) && finite(box.relativeEnd())
                && box.width() > 0 && box.height() > 0 && box.depth() > 0
                && box.width() <= MAX_BOUNDING_BOX_EXTENT
                && box.height() <= MAX_BOUNDING_BOX_EXTENT
                && box.depth() <= MAX_BOUNDING_BOX_EXTENT
                && footprintCells(box) <= MAX_FOOTPRINT_CELLS;
    }

    private static long footprintCells(BoundingBox box) {
        return (long) Footprint.width(box) * Footprint.height(box)
                * Footprint.depth(box);
    }

    /**
     * A request for an entity as it is now: its position, body, built-in
     * profile, follow range, and the height limits of its instance. Call it on
     * the entity's tick thread.
     *
     * @param target a world position, such as another entity's
     */
    public static Builder forEntity(Entity entity, Point target) {
        return NavigationRequestFactory.forEntity(entity, target, null);
    }

    /** The same with a profile of your own. */
    public static Builder forEntity(Entity entity, Point target, NavigationProfile profile) {
        if (profile == null) throw new IllegalArgumentException("profile");
        return NavigationRequestFactory.forEntity(entity, target, profile);
    }

    /**
     * A request for a body standing on the ground in an overworld-like world.
     * Paths may be 64 blocks long and must end in the target block.
     */
    public static Builder builder(
            Block.Getter blocks, Point start, Point target,
            BoundingBox boundingBox, NavigationProfile profile) {
        return new Builder(blocks, start, target, boundingBox, profile);
    }

    /**
     * Node expansions this request may spend: sixteen per block of node search
     * range, scaled by the visit multiplier.
     */
    int maxVisitedNodes() {
        return (int) (Math.floor(nodeSearchRange * 16) * maxVisitedMultiplier);
    }

    /** The same request reading the world through another getter. */
    NavigationRequest withBlocks(Block.Getter view) {
        return view == blocks ? this : new NavigationRequest(
                view, start, target, boundingBox, profile, maxPathLength,
                reachRange, maxVisitedMultiplier, influences, seaLevel,
                entityState, nodeSearchRange);
    }

    public static final class Builder {
        private final Block.Getter blocks;
        private final Point start;
        private final Point target;
        private final BoundingBox boundingBox;
        private final NavigationProfile profile;
        private double maxPathLength = 64;
        private int reachRange;
        private double maxVisitedMultiplier = 1;
        private List<NavigationInfluence> influences = List.of();
        private int seaLevel = OVERWORLD_SEA_LEVEL;
        private EntityTraversalState entityState = EntityTraversalState.GROUNDED;
        private double nodeSearchRange;
        private boolean explicitNodeSearchRange;

        private Builder(
                Block.Getter blocks, Point start, Point target,
                BoundingBox boundingBox, NavigationProfile profile) {
            this.blocks = blocks;
            this.start = start;
            this.target = target;
            this.boundingBox = boundingBox;
            this.profile = profile;
        }

        /** Defaults to 64 blocks. */
        public Builder maxPathLength(double value) {
            maxPathLength = value;
            return this;
        }

        /** Defaults to zero, the target block itself. */
        public Builder reachRange(int value) {
            reachRange = value;
            return this;
        }

        /** Scales how many positions the search may visit. Defaults to one. */
        public Builder maxVisitedMultiplier(double value) {
            maxVisitedMultiplier = value;
            return this;
        }

        /** Defaults to none. */
        public Builder influences(List<NavigationInfluence> value) {
            influences = value;
            return this;
        }

        /** Defaults to 63. */
        public Builder seaLevel(int value) {
            seaLevel = value;
            return this;
        }

        /** Defaults to {@link EntityTraversalState#GROUNDED}. */
        public Builder entityState(EntityTraversalState value) {
            entityState = value;
            return this;
        }

        /** Defaults to the longest path allowed, and at least 16. */
        public Builder nodeSearchRange(double value) {
            nodeSearchRange = value;
            explicitNodeSearchRange = true;
            return this;
        }

        public NavigationRequest build() {
            double effectiveNodeSearchRange = explicitNodeSearchRange
                    ? nodeSearchRange : Math.max(16, maxPathLength);
            return new NavigationRequest(
                    blocks, start, target, boundingBox, profile,
                    maxPathLength, reachRange, maxVisitedMultiplier,
                    influences, seaLevel, entityState,
                    effectiveNodeSearchRange);
        }
    }
}

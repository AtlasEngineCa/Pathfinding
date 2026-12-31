package ca.atlasengine.pathfinding.profile;

import ca.atlasengine.pathfinding.internal.profile.BuiltinNavigationProfiles;
import ca.atlasengine.pathfinding.internal.terrain.KeyedTerrainClassification;
import ca.atlasengine.pathfinding.internal.terrain.TerrainCosts;
import ca.atlasengine.pathfinding.terrain.BlockManipulationCapabilities;
import ca.atlasengine.pathfinding.terrain.OpenableBlockFamily;
import ca.atlasengine.pathfinding.terrain.TerrainClassification;
import ca.atlasengine.pathfinding.terrain.TerrainType;
import net.minestom.server.entity.Entity;
import net.minestom.server.entity.EntityType;

import java.util.Collections;
import java.util.EnumMap;
import java.util.Map;
import java.util.Objects;

/**
 * How a kind of mob navigates: whether it walks, swims or flies, what each
 * terrain costs it, and what its body can do.
 *
 * <p>Controllers use the profile of their entity's type unless told
 * otherwise, so you need this only for mobs that differ from every built-in
 * type. Start from the closest one and change what is different:</p>
 *
 * <pre>{@code
 * NavigationProfile ashcrawler = NavigationProfile.of(EntityType.STRIDER).toBuilder()
 *         .terrainCost(TerrainType.DAMAGING, 4)
 *         .canOpenDoors(true)
 *         .maxFallDistance(8)
 *         .platformJump(PlatformJumpCapabilities.acrossGaps(2))
 *         .build();
 * }</pre>
 *
 * <p>To change an ability or two of an ordinary mob, {@link NavigationModifiers}
 * are shorter, and they leave the rest following the entity's type.</p>
 *
 * <p>Terrain never grants an ability: a mob jumps a gap or climbs a ladder
 * only if its profile allows it. With the shared mesh on, mobs share routes
 * only while their profiles are equal. Profiles compare by value.</p>
 */
public final class NavigationProfile {
    /** The highest step allowed in a profile, in blocks. */
    public static final double MAX_STEP_HEIGHT = 16;

    /** The longest fall allowed in a profile, in blocks. */
    public static final double MAX_FALL_DISTANCE = 1024;

    /**
     * A plain walking mob with default terrain costs. It steps up one block,
     * falls up to five, cuts corners where there is room and walks through
     * open doors. It opens nothing, does not float, and neither jumps gaps
     * nor climbs.
     */
    public static final NavigationProfile DEFAULT = builder().build();

    private final Map<TerrainType, Double> terrainCosts;
    /** Every terrain's cost by ordinal: the defaults with {@link #terrainCosts} on top. */
    private final double[] costs;
    private final NavigationMode mode;
    private final BlockManipulationCapabilities blockManipulation;
    private final PlatformJumpCapabilities platformJump;
    private final ClimbableCapabilities climbables;
    private final TerrainClassification classification;
    private final double maxStepHeight;
    private final double maxFallDistance;
    private final boolean allowDiagonal;
    private final boolean horizontalEdgeCost;
    private final boolean canPassDoors;
    private final boolean canFloat;
    private final boolean canWalkOverFences;
    private final boolean standsOnLava;
    private final boolean currentlyOnRail;
    private final boolean prefersJumpToPreferredBlocks;
    private final boolean prefersShallowWater;
    private final boolean allowBreaching;
    private final boolean avoidSun;
    private final boolean directPathIgnoresFluids;
    private final boolean pathToTargetsBelowSurface;

    private NavigationProfile(Builder builder) {
        terrainCosts = Collections.unmodifiableMap(new EnumMap<>(builder.terrainCosts));
        costs = TerrainCosts.baselines();
        terrainCosts.forEach((type, cost) -> costs[type.ordinal()] = cost);
        mode = builder.mode;
        blockManipulation = builder.blockManipulation;
        platformJump = builder.platformJump;
        climbables = builder.climbables;
        classification = byDeclaredEquality(builder.classification);
        maxStepHeight = builder.maxStepHeight;
        maxFallDistance = builder.maxFallDistance;
        allowDiagonal = builder.allowDiagonal;
        horizontalEdgeCost = builder.horizontalEdgeCost;
        canPassDoors = builder.canPassDoors;
        canFloat = builder.canFloat;
        canWalkOverFences = builder.canWalkOverFences;
        standsOnLava = builder.standsOnLava;
        currentlyOnRail = builder.currentlyOnRail;
        prefersJumpToPreferredBlocks = builder.prefersJumpToPreferredBlocks;
        prefersShallowWater = builder.prefersShallowWater;
        allowBreaching = builder.allowBreaching;
        avoidSun = builder.avoidSun;
        directPathIgnoresFluids = builder.directPathIgnoresFluids;
        pathToTargetsBelowSurface = builder.pathToTargetsBelowSurface;
    }

    private static TerrainClassification byDeclaredEquality(TerrainClassification classification) {
        Object key = classification.equalityKey();
        boolean declared = key != null && key != classification;
        return declared ? new KeyedTerrainClassification(classification, key) : classification;
    }

    /** The built-in profile of an entity type. */
    public static NavigationProfile of(EntityType type) {
        return BuiltinNavigationProfiles.forEntityType(type);
    }

    /**
     * The built-in profile of an entity as it is now. It differs from its
     * type's while the mob has a combat target, when it accepts longer falls,
     * and for baby happy ghasts, which fly.
     */
    public static NavigationProfile of(Entity entity) {
        return BuiltinNavigationProfiles.forEntity(entity);
    }

    /** A builder that starts from {@link #DEFAULT}. */
    public static Builder builder() {
        return new Builder();
    }

    /** A builder that starts from this profile. */
    public Builder toBuilder() {
        Builder builder = new Builder();
        builder.terrainCosts.putAll(terrainCosts);
        builder.mode = mode;
        builder.blockManipulation = blockManipulation;
        builder.platformJump = platformJump;
        builder.climbables = climbables;
        builder.classification = classification;
        builder.maxStepHeight = maxStepHeight;
        builder.maxFallDistance = maxFallDistance;
        builder.allowDiagonal = allowDiagonal;
        builder.horizontalEdgeCost = horizontalEdgeCost;
        builder.canPassDoors = canPassDoors;
        builder.canFloat = canFloat;
        builder.canWalkOverFences = canWalkOverFences;
        builder.standsOnLava = standsOnLava;
        builder.currentlyOnRail = currentlyOnRail;
        builder.prefersJumpToPreferredBlocks = prefersJumpToPreferredBlocks;
        builder.prefersShallowWater = prefersShallowWater;
        builder.allowBreaching = allowBreaching;
        builder.avoidSun = avoidSun;
        builder.directPathIgnoresFluids = directPathIgnoresFluids;
        builder.pathToTargetsBelowSurface = pathToTargetsBelowSurface;
        return builder;
    }

    /** Whether the mob walks, swims, flies, or mixes them. */
    public NavigationMode mode() {
        return mode;
    }

    /** What stepping onto a terrain costs on top of the distance. Negative means closed. */
    public double terrainCost(TerrainType type) {
        return costs[type.ordinal()];
    }

    /** The terrain costs that were set, rather than left at their defaults. */
    public Map<TerrainType, Double> terrainCosts() {
        return terrainCosts;
    }

    /** Names for blocks the built-in rules do not know. */
    public TerrainClassification classification() {
        return classification;
    }

    /** What the mob opens. */
    public BlockManipulationCapabilities blockManipulation() {
        return blockManipulation;
    }

    public boolean canOpenDoors() {
        return blockManipulation.manipulates(OpenableBlockFamily.DOOR);
    }

    public PlatformJumpCapabilities platformJump() {
        return platformJump;
    }

    public ClimbableCapabilities climbables() {
        return climbables;
    }

    public double maxStepHeight() {
        return maxStepHeight;
    }

    public double maxFallDistance() {
        return maxFallDistance;
    }

    public boolean allowDiagonal() {
        return allowDiagonal;
    }

    public boolean horizontalEdgeCost() {
        return horizontalEdgeCost;
    }

    public boolean canPassDoors() {
        return canPassDoors;
    }

    public boolean canFloat() {
        return canFloat;
    }

    public boolean canWalkOverFences() {
        return canWalkOverFences;
    }

    public boolean standsOnLava() {
        return standsOnLava;
    }

    public boolean currentlyOnRail() {
        return currentlyOnRail;
    }

    public boolean prefersJumpToPreferredBlocks() {
        return prefersJumpToPreferredBlocks;
    }

    public boolean prefersShallowWater() {
        return prefersShallowWater;
    }

    public boolean allowBreaching() {
        return allowBreaching;
    }

    public boolean avoidSun() {
        return avoidSun;
    }

    public boolean directPathIgnoresFluids() {
        return directPathIgnoresFluids;
    }

    public boolean pathToTargetsBelowSurface() {
        return pathToTargetsBelowSurface;
    }

    @Override
    public boolean equals(Object object) {
        if (this == object) return true;
        return object instanceof NavigationProfile other
                && mode == other.mode
                && Double.compare(maxStepHeight, other.maxStepHeight) == 0
                && Double.compare(maxFallDistance, other.maxFallDistance) == 0
                && allowDiagonal == other.allowDiagonal
                && horizontalEdgeCost == other.horizontalEdgeCost
                && canPassDoors == other.canPassDoors
                && canFloat == other.canFloat
                && canWalkOverFences == other.canWalkOverFences
                && standsOnLava == other.standsOnLava
                && currentlyOnRail == other.currentlyOnRail
                && prefersJumpToPreferredBlocks == other.prefersJumpToPreferredBlocks
                && prefersShallowWater == other.prefersShallowWater
                && allowBreaching == other.allowBreaching
                && avoidSun == other.avoidSun
                && directPathIgnoresFluids == other.directPathIgnoresFluids
                && pathToTargetsBelowSurface == other.pathToTargetsBelowSurface
                && terrainCosts.equals(other.terrainCosts)
                && blockManipulation.equals(other.blockManipulation)
                && platformJump.equals(other.platformJump)
                && climbables.equals(other.climbables)
                && classification.equals(other.classification);
    }

    @Override
    public int hashCode() {
        return Objects.hash(terrainCosts, mode, blockManipulation, platformJump, climbables,
                classification, maxStepHeight, maxFallDistance, allowDiagonal,
                horizontalEdgeCost, canPassDoors, canFloat, canWalkOverFences,
                standsOnLava, currentlyOnRail, prefersJumpToPreferredBlocks, prefersShallowWater,
                allowBreaching, avoidSun, directPathIgnoresFluids, pathToTargetsBelowSurface);
    }

    /** The settings that differ from {@link #DEFAULT}. */
    @Override
    public String toString() {
        StringBuilder text = new StringBuilder("NavigationProfile[mode=").append(mode);
        if (!terrainCosts.isEmpty()) text.append(", terrainCosts=").append(terrainCosts);
        if (!blockManipulation.equals(DEFAULT.blockManipulation)) text.append(", blockManipulation=").append(blockManipulation);
        if (!platformJump.equals(DEFAULT.platformJump)) text.append(", platformJump=").append(platformJump);
        if (!climbables.equals(DEFAULT.climbables)) text.append(", climbables=").append(climbables);
        if (!classification.equals(DEFAULT.classification)) text.append(", classification=").append(classification);
        if (maxStepHeight != DEFAULT.maxStepHeight) text.append(", maxStepHeight=").append(maxStepHeight);
        if (maxFallDistance != DEFAULT.maxFallDistance) text.append(", maxFallDistance=").append(maxFallDistance);
        if (allowDiagonal != DEFAULT.allowDiagonal) text.append(", allowDiagonal=").append(allowDiagonal);
        if (horizontalEdgeCost != DEFAULT.horizontalEdgeCost) text.append(", horizontalEdgeCost=").append(horizontalEdgeCost);
        if (canPassDoors != DEFAULT.canPassDoors) text.append(", canPassDoors=").append(canPassDoors);
        if (canFloat != DEFAULT.canFloat) text.append(", canFloat=").append(canFloat);
        if (canWalkOverFences != DEFAULT.canWalkOverFences) text.append(", canWalkOverFences=").append(canWalkOverFences);
        if (standsOnLava != DEFAULT.standsOnLava) text.append(", standsOnLava=").append(standsOnLava);
        if (currentlyOnRail != DEFAULT.currentlyOnRail) text.append(", currentlyOnRail=").append(currentlyOnRail);
        if (prefersJumpToPreferredBlocks != DEFAULT.prefersJumpToPreferredBlocks) text.append(", prefersJumpToPreferredBlocks=").append(prefersJumpToPreferredBlocks);
        if (prefersShallowWater != DEFAULT.prefersShallowWater) text.append(", prefersShallowWater=").append(prefersShallowWater);
        if (allowBreaching != DEFAULT.allowBreaching) text.append(", allowBreaching=").append(allowBreaching);
        if (avoidSun != DEFAULT.avoidSun) text.append(", avoidSun=").append(avoidSun);
        if (directPathIgnoresFluids != DEFAULT.directPathIgnoresFluids) text.append(", directPathIgnoresFluids=").append(directPathIgnoresFluids);
        if (pathToTargetsBelowSurface != DEFAULT.pathToTargetsBelowSurface) text.append(", pathToTargetsBelowSurface=").append(pathToTargetsBelowSurface);
        return text.append(']').toString();
    }

    /** Starts from {@link NavigationProfile#DEFAULT}. */
    public static final class Builder {
        private final EnumMap<TerrainType, Double> terrainCosts = new EnumMap<>(TerrainType.class);
        private NavigationMode mode = NavigationMode.GROUND;
        private BlockManipulationCapabilities blockManipulation = BlockManipulationCapabilities.DISABLED;
        private PlatformJumpCapabilities platformJump = PlatformJumpCapabilities.DISABLED;
        private ClimbableCapabilities climbables = ClimbableCapabilities.DISABLED;
        private TerrainClassification classification = TerrainClassification.NONE;
        private double maxStepHeight = 1.0;
        private double maxFallDistance = 5.0;
        private boolean allowDiagonal = true;
        private boolean horizontalEdgeCost;
        private boolean canPassDoors = true;
        private boolean canFloat;
        private boolean canWalkOverFences;
        private boolean standsOnLava;
        private boolean currentlyOnRail;
        private boolean prefersJumpToPreferredBlocks;
        private boolean prefersShallowWater;
        private boolean allowBreaching;
        private boolean avoidSun;
        private boolean directPathIgnoresFluids;
        private boolean pathToTargetsBelowSurface;

        private Builder() {
        }

        /** Whether the mob walks, swims, flies, or mixes them. Defaults to walking. */
        public Builder mode(NavigationMode value) {
            if (value == null) throw new IllegalArgumentException("mode");
            mode = value;
            return this;
        }

        /**
         * What stepping onto this terrain costs, in blocks of detour the mob
         * would rather walk. Zero is free; negative closes it.
         */
        public Builder terrainCost(TerrainType type, double cost) {
            if (type == null || !Double.isFinite(cost)) {
                throw new IllegalArgumentException("invalid terrain cost");
            }
            // Adding zero turns -0.0 into 0.0, which equals() would otherwise tell apart.
            terrainCosts.put(type, cost + 0.0);
            return this;
        }

        /** Names for blocks the built-in rules do not know. */
        public Builder classification(TerrainClassification value) {
            if (value == null) throw new IllegalArgumentException("classification");
            classification = value;
            return this;
        }

        /** Blocks the mob steps or jumps up at once. Defaults to one. */
        public Builder maxStepHeight(double blocks) {
            maxStepHeight = within(blocks, MAX_STEP_HEIGHT, "maxStepHeight");
            return this;
        }

        /** Blocks the mob drops down at once. Defaults to five; built-in types that walk use three. */
        public Builder maxFallDistance(double blocks) {
            maxFallDistance = within(blocks, MAX_FALL_DISTANCE, "maxFallDistance");
            return this;
        }

        private static double within(double value, double maximum, String name) {
            // The negated comparison also refuses NaN, and adding zero turns -0.0 into 0.0.
            if (!(value >= 0 && value <= maximum)) throw new IllegalArgumentException(name);
            return value + 0.0;
        }

        /** Jumps across gaps. Off by default. */
        public Builder platformJump(PlatformJumpCapabilities value) {
            if (value == null) throw new IllegalArgumentException("platformJump");
            platformJump = value;
            return this;
        }

        /** Routes up and down ladders. Off by default. */
        public Builder climbables(ClimbableCapabilities value) {
            if (value == null) throw new IllegalArgumentException("climbables");
            climbables = value;
            return this;
        }

        /** Whether the mob opens doors by hand. Short for {@link #blockManipulation} with only doors changed. */
        public Builder canOpenDoors(boolean value) {
            blockManipulation = blockManipulation.withFamily(OpenableBlockFamily.DOOR, value);
            return this;
        }

        /** Everything the mob opens, replacing what was set before. */
        public Builder blockManipulation(BlockManipulationCapabilities value) {
            if (value == null) throw new IllegalArgumentException("blockManipulation");
            blockManipulation = value;
            return this;
        }

        /** Whether the mob walks diagonally between blocks. Defaults to true. */
        public Builder allowDiagonal(boolean value) {
            allowDiagonal = value;
            return this;
        }

        /**
         * Whether height is left out when a step's length is measured, so slopes
         * cost no more than flat ground.
         */
        public Builder horizontalEdgeCost(boolean value) {
            horizontalEdgeCost = value;
            return this;
        }

        /** Whether the mob may walk through doors, open ones included. Defaults to true. */
        public Builder canPassDoors(boolean value) {
            canPassDoors = value;
            return this;
        }

        /** Whether the mob stays at the water's surface rather than walking on the bottom. */
        public Builder canFloat(boolean value) {
            canFloat = value;
            return this;
        }

        /** Whether fences and walls are no obstacle to the search. */
        public Builder canWalkOverFences(boolean value) {
            canWalkOverFences = value;
            return this;
        }

        /** Whether the mob walks on lava, as striders do. */
        public Builder standsOnLava(boolean value) {
            standsOnLava = value;
            return this;
        }

        /** Whether the mob may step onto rails. Controllers set it for you while the mob stands on one. */
        public Builder currentlyOnRail(boolean value) {
            currentlyOnRail = value;
            return this;
        }

        /** Whether an amphibious mob likes to hop onto lily pads and the like, as frogs do. */
        public Builder prefersJumpToPreferredBlocks(boolean value) {
            prefersJumpToPreferredBlocks = value;
            return this;
        }

        /** Whether an amphibious mob avoids swimming more than ten blocks below sea level, as frogs do. */
        public Builder prefersShallowWater(boolean value) {
            prefersShallowWater = value;
            return this;
        }

        /** Whether a swimmer may route through the surface, as dolphins do. */
        public Builder allowBreaching(boolean value) {
            allowBreaching = value;
            return this;
        }

        /**
         * Keeps a mob that is under cover there: its route ends before the first
         * step under open sky, day or night.
         */
        public Builder avoidSun(boolean value) {
            avoidSun = value;
            return this;
        }

        /**
         * Lets the mob skip waypoints it can reach in a straight line through a
         * fluid. On for built-in swimmers.
         */
        public Builder directPathIgnoresFluids(boolean value) {
            directPathIgnoresFluids = value;
            return this;
        }

        /**
         * Aims a walking mob at the exact target. Otherwise a target in the air
         * means the ground below it, and one inside a block means the space above.
         */
        public Builder pathToTargetsBelowSurface(boolean value) {
            pathToTargetsBelowSurface = value;
            return this;
        }

        public NavigationProfile build() {
            return new NavigationProfile(this);
        }
    }
}

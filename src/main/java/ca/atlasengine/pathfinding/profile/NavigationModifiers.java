package ca.atlasengine.pathfinding.profile;

import ca.atlasengine.pathfinding.terrain.BlockManipulationCapabilities;
import ca.atlasengine.pathfinding.terrain.TerrainType;

import java.util.Arrays;
import java.util.Collections;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;

/**
 * Changes on top of a {@link NavigationProfile}. What you do not set stays as
 * the profile has it. This is the short way to give an ordinary mob an extra
 * ability, for good or for one trip:
 *
 * <pre>{@code
 * NavigationModifiers burglar = NavigationModifiers.builder()
 *         .canOpenDoors(true)
 *         .platformJump(PlatformJumpCapabilities.acrossGaps(2))
 *         .build();
 *
 * navigation.controller(mob, ControllerConfig.builder().modifiers(burglar).build());   // for good
 * controller.moveTo(target, MoveOptions.of(burglar));                                  // for one trip
 * }</pre>
 */
public final class NavigationModifiers {
    /** Changes nothing. */
    public static final NavigationModifiers NONE = builder().build();

    private final Map<TerrainType, Double> terrainCosts;
    private final Boolean canPassDoors;
    private final Boolean canOpenDoors;
    private final BlockManipulationCapabilities blockManipulation;
    private final Boolean canFloat;
    private final Boolean canWalkOverFences;
    private final Boolean avoidSun;
    private final PlatformJumpCapabilities platformJump;
    private final ClimbableCapabilities climbables;
    private final Boolean pathToTargetsBelowSurface;

    private NavigationModifiers(Builder builder) {
        terrainCosts = Collections.unmodifiableMap(new EnumMap<>(builder.terrainCosts));
        canPassDoors = builder.canPassDoors;
        canOpenDoors = builder.canOpenDoors;
        blockManipulation = builder.blockManipulation;
        canFloat = builder.canFloat;
        canWalkOverFences = builder.canWalkOverFences;
        avoidSun = builder.avoidSun;
        platformJump = builder.platformJump;
        climbables = builder.climbables;
        pathToTargetsBelowSurface = builder.pathToTargetsBelowSurface;
    }

    /** The terrain costs that were set. */
    public Map<TerrainType, Double> terrainCosts() {
        return terrainCosts;
    }

    /** A copy of a profile with these changes. */
    public NavigationProfile applyTo(NavigationProfile base) {
        if (base == null) throw new IllegalArgumentException("base");
        if (terrainCosts.isEmpty() && canPassDoors == null && canOpenDoors == null
                && blockManipulation == null && canFloat == null && canWalkOverFences == null
                && avoidSun == null && platformJump == null && climbables == null
                && pathToTargetsBelowSurface == null) {
            return base;
        }
        NavigationProfile.Builder profile = base.toBuilder();
        terrainCosts.forEach(profile::terrainCost);
        if (canPassDoors != null) profile.canPassDoors(canPassDoors);
        // Whole-family replacement first, so canOpenDoors refines it rather than being overwritten.
        if (blockManipulation != null) profile.blockManipulation(blockManipulation);
        if (canOpenDoors != null) profile.canOpenDoors(canOpenDoors);
        if (canFloat != null) profile.canFloat(canFloat);
        if (canWalkOverFences != null) profile.canWalkOverFences(canWalkOverFences);
        if (platformJump != null) profile.platformJump(platformJump);
        if (climbables != null) profile.climbables(climbables);
        if (avoidSun != null) profile.avoidSun(avoidSun);
        if (pathToTargetsBelowSurface != null) profile.pathToTargetsBelowSurface(pathToTargetsBelowSurface);
        return profile.build();
    }

    @Override
    public boolean equals(Object object) {
        if (this == object) return true;
        return object instanceof NavigationModifiers other && values().equals(other.values());
    }

    @Override
    public int hashCode() {
        return values().hashCode();
    }

    /** Every setting, null where unset, in a fixed order. */
    private List<Object> values() {
        return Arrays.asList(terrainCosts, canPassDoors, canOpenDoors, blockManipulation, canFloat,
                canWalkOverFences, avoidSun, platformJump, climbables, pathToTargetsBelowSurface);
    }

    public static Builder builder() {
        return new Builder();
    }

    public static final class Builder {
        private final EnumMap<TerrainType, Double> terrainCosts = new EnumMap<>(TerrainType.class);
        private Boolean canPassDoors;
        private Boolean canOpenDoors;
        private BlockManipulationCapabilities blockManipulation;
        private Boolean canFloat;
        private Boolean canWalkOverFences;
        private Boolean avoidSun;
        private PlatformJumpCapabilities platformJump;
        private ClimbableCapabilities climbables;
        private Boolean pathToTargetsBelowSurface;

        private Builder() {
        }

        /** What stepping onto this terrain costs. Zero is free; negative closes it. */
        public Builder terrainCost(TerrainType type, double cost) {
            if (type == null || !Double.isFinite(cost)) {
                throw new IllegalArgumentException("invalid terrain cost");
            }
            terrainCosts.put(type, cost);
            return this;
        }

        /** Whether the mob may walk through doors, open ones included. */
        public Builder canPassDoors(boolean value) {
            canPassDoors = value;
            return this;
        }

        /** Whether the mob opens doors by hand. */
        public Builder canOpenDoors(boolean value) {
            canOpenDoors = value;
            return this;
        }

        /** Everything the mob opens: doors, trapdoors, gates. {@link #canOpenDoors} is applied after it. */
        public Builder blockManipulation(BlockManipulationCapabilities capabilities) {
            if (capabilities == null) throw new IllegalArgumentException("block manipulation capabilities");
            blockManipulation = capabilities;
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

        /** See {@link NavigationProfile.Builder#avoidSun(boolean)}. */
        public Builder avoidSun(boolean value) {
            avoidSun = value;
            return this;
        }

        /** Jumps across gaps. */
        public Builder platformJump(PlatformJumpCapabilities capabilities) {
            if (capabilities == null) throw new IllegalArgumentException("platform jump capabilities");
            platformJump = capabilities;
            return this;
        }

        /** Routes up and down ladders. */
        public Builder climbables(ClimbableCapabilities capabilities) {
            if (capabilities == null) throw new IllegalArgumentException("climbable capabilities");
            climbables = capabilities;
            return this;
        }

        /** See {@link NavigationProfile.Builder#pathToTargetsBelowSurface(boolean)}. */
        public Builder pathToTargetsBelowSurface(boolean value) {
            pathToTargetsBelowSurface = value;
            return this;
        }

        public NavigationModifiers build() {
            return new NavigationModifiers(this);
        }
    }
}

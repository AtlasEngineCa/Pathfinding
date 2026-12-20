package ca.atlasengine.pathfinding.profile;

import ca.atlasengine.pathfinding.terrain.MobTraversalProfile;

import java.util.Objects;

/**
 * Complete high-level navigation selection for an entity family.
 *
 * <p>Not a record: five consecutive booleans would read as
 * {@code (false, false, true, false, false)} at a positional call site, where
 * nothing but argument order separates breaching from sun avoidance. Reach an
 * instance through {@link #builder(NavigationMode, MobTraversalProfile,
 * GroundCapabilities)}.</p>
 *
 * <p>Equality is component-wise and load-bearing: adaptive regions key on the
 * whole profile, so two mobs share a computed route only while their profiles
 * compare equal.</p>
 */
public final class NavigationProfile {
    private final NavigationMode mode;
    private final MobTraversalProfile mobProfile;
    private final GroundCapabilities groundCapabilities;
    private final boolean allowBreaching;
    private final boolean prefersShallowWater;
    private final boolean avoidSun;
    private final boolean directPathIgnoresFluids;
    private final boolean pathToTargetsBelowSurface;

    private NavigationProfile(Builder builder) {
        if (builder.mode == null || builder.mobProfile == null || builder.groundCapabilities == null) {
            throw new IllegalArgumentException("profile fields");
        }
        this.mode = builder.mode;
        this.mobProfile = builder.mobProfile;
        this.groundCapabilities = builder.groundCapabilities;
        this.allowBreaching = builder.allowBreaching;
        this.prefersShallowWater = builder.prefersShallowWater;
        this.avoidSun = builder.avoidSun;
        this.directPathIgnoresFluids = builder.directPathIgnoresFluids;
        this.pathToTargetsBelowSurface = builder.pathToTargetsBelowSurface;
    }

    /**
     * The three required pieces are arguments because they are distinct types;
     * every optional flag is named and defaults to false, so a built profile
     * states exactly what it turns on.
     */
    public static Builder builder(
            NavigationMode mode, MobTraversalProfile mobProfile, GroundCapabilities groundCapabilities) {
        return new Builder(mode, mobProfile, groundCapabilities);
    }

    public NavigationMode mode() {
        return mode;
    }

    public MobTraversalProfile mobProfile() {
        return mobProfile;
    }

    public GroundCapabilities groundCapabilities() {
        return groundCapabilities;
    }

    public boolean allowBreaching() {
        return allowBreaching;
    }

    public boolean prefersShallowWater() {
        return prefersShallowWater;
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

    public NavigationProfile withNavigationType(NavigationMode type) {
        return toBuilder(type, mobProfile, groundCapabilities).build();
    }

    public NavigationProfile withMobProfile(MobTraversalProfile profile) {
        return toBuilder(mode, profile, groundCapabilities).build();
    }

    public NavigationProfile withGroundCapabilities(GroundCapabilities capabilities) {
        if (groundCapabilities == capabilities) return this;
        return toBuilder(mode, mobProfile, capabilities).build();
    }

    public NavigationProfile withAvoidSun(boolean value) {
        return toBuilder(mode, mobProfile, groundCapabilities).avoidSun(value).build();
    }

    public NavigationProfile withPathToTargetsBelowSurface(boolean value) {
        return toBuilder(mode, mobProfile, groundCapabilities).pathToTargetsBelowSurface(value).build();
    }

    /** This profile's flags over the given required pieces. */
    private Builder toBuilder(
            NavigationMode mode, MobTraversalProfile mobProfile, GroundCapabilities groundCapabilities) {
        return new Builder(mode, mobProfile, groundCapabilities)
                .allowBreaching(allowBreaching)
                .prefersShallowWater(prefersShallowWater)
                .avoidSun(avoidSun)
                .directPathIgnoresFluids(directPathIgnoresFluids)
                .pathToTargetsBelowSurface(pathToTargetsBelowSurface);
    }

    @Override
    public boolean equals(Object object) {
        if (this == object) return true;
        return object instanceof NavigationProfile other
                && mode == other.mode
                && allowBreaching == other.allowBreaching
                && prefersShallowWater == other.prefersShallowWater
                && avoidSun == other.avoidSun
                && directPathIgnoresFluids == other.directPathIgnoresFluids
                && pathToTargetsBelowSurface == other.pathToTargetsBelowSurface
                && groundCapabilities.equals(other.groundCapabilities)
                && mobProfile.equals(other.mobProfile);
    }

    @Override
    public int hashCode() {
        return Objects.hash(mode, mobProfile, groundCapabilities, allowBreaching, prefersShallowWater,
                avoidSun, directPathIgnoresFluids, pathToTargetsBelowSurface);
    }

    @Override
    public String toString() {
        return "NavigationProfile[mode=" + mode
                + ", mobProfile=" + mobProfile
                + ", groundCapabilities=" + groundCapabilities
                + ", allowBreaching=" + allowBreaching
                + ", prefersShallowWater=" + prefersShallowWater
                + ", avoidSun=" + avoidSun
                + ", directPathIgnoresFluids=" + directPathIgnoresFluids
                + ", pathToTargetsBelowSurface=" + pathToTargetsBelowSurface + "]";
    }

    /** Every flag defaults to false. */
    public static final class Builder {
        private final NavigationMode mode;
        private final MobTraversalProfile mobProfile;
        private final GroundCapabilities groundCapabilities;
        private boolean allowBreaching;
        private boolean prefersShallowWater;
        private boolean avoidSun;
        private boolean directPathIgnoresFluids;
        private boolean pathToTargetsBelowSurface;

        private Builder(
                NavigationMode mode, MobTraversalProfile mobProfile, GroundCapabilities groundCapabilities) {
            this.mode = mode;
            this.mobProfile = mobProfile;
            this.groundCapabilities = groundCapabilities;
        }

        public Builder allowBreaching(boolean value) {
            allowBreaching = value;
            return this;
        }

        public Builder prefersShallowWater(boolean value) {
            prefersShallowWater = value;
            return this;
        }

        public Builder avoidSun(boolean value) {
            avoidSun = value;
            return this;
        }

        public Builder directPathIgnoresFluids(boolean value) {
            directPathIgnoresFluids = value;
            return this;
        }

        public Builder pathToTargetsBelowSurface(boolean value) {
            pathToTargetsBelowSurface = value;
            return this;
        }

        public NavigationProfile build() {
            return new NavigationProfile(this);
        }
    }
}

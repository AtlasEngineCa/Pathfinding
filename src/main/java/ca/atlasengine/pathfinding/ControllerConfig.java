package ca.atlasengine.pathfinding;

import ca.atlasengine.pathfinding.profile.NavigationModifiers;
import ca.atlasengine.pathfinding.profile.NavigationProfile;

import java.util.random.RandomGenerator;

/**
 * Settings of one {@link EntityNavigationController}. Every setting has a
 * default, so state only what you want to change:
 *
 * <pre>{@code
 * ControllerConfig courier = ControllerConfig.builder()
 *         .movementPerTick(0.3)
 *         .modifiers(NavigationModifiers.builder().canOpenDoors(true).build())
 *         .build();
 *
 * EntityNavigationController controller = navigation.controller(mob, courier);
 * }</pre>
 *
 * <p>A config holds nothing about one mob, so one instance can serve many.</p>
 */
public final class ControllerConfig {
    /** The entity type's own navigation at 0.2 blocks per tick. */
    public static final ControllerConfig DEFAULT = builder().build();

    private final NavigationProfile profile;
    private final NavigationModifiers modifiers;
    private final double movementPerTick;
    private final int reachRange;
    private final MovementExecutionMode executionMode;
    private final boolean autoTick;
    private final RandomGenerator startNodeRandom;

    private ControllerConfig(Builder builder) {
        profile = builder.profile;
        modifiers = builder.modifiers;
        movementPerTick = builder.movementPerTick;
        reachRange = builder.reachRange;
        executionMode = builder.executionMode;
        autoTick = builder.autoTick;
        startNodeRandom = builder.startNodeRandom;
    }

    public static Builder builder() {
        return new Builder();
    }

    /** A builder that starts from these settings. */
    public Builder toBuilder() {
        Builder builder = new Builder();
        builder.profile = profile;
        builder.modifiers = modifiers;
        builder.movementPerTick = movementPerTick;
        builder.reachRange = reachRange;
        builder.executionMode = executionMode;
        builder.autoTick = autoTick;
        builder.startNodeRandom = startNodeRandom;
        return builder;
    }

    /** The fixed profile, or {@code null} when the entity's type decides. */
    public NavigationProfile profile() {
        return profile;
    }

    /** Changes applied to the profile for every route. */
    public NavigationModifiers modifiers() {
        return modifiers;
    }

    /** Blocks moved per tick. */
    public double movementPerTick() {
        return movementPerTick;
    }

    /** Blocks from the target at which a route may end. */
    public int reachRange() {
        return reachRange;
    }

    /** How waypoints become movement. */
    public MovementExecutionMode executionMode() {
        return executionMode;
    }

    /** Whether the controller runs by itself with its mob's ticks. */
    public boolean autoTick() {
        return autoTick;
    }

    RandomGenerator startNodeRandom() {
        return startNodeRandom;
    }

    public static final class Builder {
        private NavigationProfile profile;
        private NavigationModifiers modifiers = NavigationModifiers.NONE;
        private double movementPerTick = 0.2;
        private int reachRange;
        private MovementExecutionMode executionMode = MovementExecutionMode.PHYSICS_VELOCITY;
        private boolean autoTick = true;
        private RandomGenerator startNodeRandom;

        private Builder() {
        }

        /**
         * A fixed profile, for a mob whose Minestom entity type does not
         * describe how it should move. By default the type decides, and the
         * profile follows the mob's live state: its fall limit, for one,
         * grows while it has a combat target.
         */
        public Builder profile(NavigationProfile value) {
            if (value == null) throw new IllegalArgumentException("profile");
            profile = value;
            return this;
        }

        /**
         * Abilities and terrain costs changed on top of the profile, for
         * every route. This is the short way to let an ordinary mob open
         * doors, jump gaps or climb. Those given to one
         * {@link EntityNavigationController#moveTo(net.minestom.server.coordinate.Point, MoveOptions) moveTo}
         * are applied after these. Defaults to {@link NavigationModifiers#NONE}.
         */
        public Builder modifiers(NavigationModifiers value) {
            if (value == null) throw new IllegalArgumentException("modifiers");
            modifiers = value;
            return this;
        }

        /** Speed in blocks per tick. Defaults to 0.2, which is four blocks a second. */
        public Builder movementPerTick(double blocks) {
            if (!Double.isFinite(blocks) || blocks <= 0) throw new IllegalArgumentException("movementPerTick");
            movementPerTick = blocks;
            return this;
        }

        /**
         * Lets a route end this many blocks from the target, counted along
         * the three axes and added up. Defaults to zero, the target's own
         * block.
         */
        public Builder reachRange(int blocks) {
            if (blocks < 0) throw new IllegalArgumentException("reachRange");
            reachRange = blocks;
            return this;
        }

        /** Defaults to {@link MovementExecutionMode#PHYSICS_VELOCITY}. */
        public Builder executionMode(MovementExecutionMode value) {
            if (value == null) throw new IllegalArgumentException("executionMode");
            executionMode = value;
            return this;
        }

        /**
         * Whether the controller runs by itself, at the end of every tick of
         * its mob. Defaults to true. Switch it off to call
         * {@link EntityNavigationController#tick()} yourself, for instance to
         * order it among other parts of your mob's AI or to pause it.
         */
        public Builder autoTick(boolean value) {
            autoTick = value;
            return this;
        }

        /** Source of the start cells sampled for small flyers. Defaults to one seeded from the entity's UUID. */
        Builder startNodeRandom(RandomGenerator value) {
            if (value == null) throw new IllegalArgumentException("startNodeRandom");
            startNodeRandom = value;
            return this;
        }

        public ControllerConfig build() {
            return new ControllerConfig(this);
        }
    }
}

package ca.atlasengine.pathfinding;

import ca.atlasengine.pathfinding.influence.NavigationInfluence;
import ca.atlasengine.pathfinding.profile.NavigationModifiers;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;

/**
 * What one movement command asks for beyond its destination: places to avoid
 * or keep to, and temporary changes to what the mob can or wants to do.
 *
 * <pre>{@code
 * controller.moveTo(target, MoveOptions.of(NavigationInfluence.forbidBlocks(1, Block.CACTUS)));
 *
 * controller.chase(owner, MoveOptions.builder()
 *         .influence(NavigationInfluence.avoidEntities(enemies, 8, 20))
 *         .modifiers(NavigationModifiers.builder().terrainCost(TerrainType.WATER, 0).build())
 *         .build());
 * }</pre>
 *
 * @param influences rules about places, each one asked about every step the search considers
 * @param modifiers  changes to the mob's profile, on top of {@link ControllerConfig#modifiers()}
 */
public record MoveOptions(List<NavigationInfluence> influences, NavigationModifiers modifiers) {
    /** No influences and no changes. */
    public static final MoveOptions DEFAULT = new MoveOptions(List.of(), NavigationModifiers.NONE);

    public MoveOptions {
        if (influences == null || modifiers == null) throw new IllegalArgumentException("move options");
        try {
            influences = List.copyOf(influences);
        } catch (NullPointerException nullElement) {
            throw new IllegalArgumentException("null influence", nullElement);
        }
    }

    /** Options with only influences. */
    public static MoveOptions of(NavigationInfluence... influences) {
        return builder().influences(List.of(influences)).build();
    }

    /** Options with only modifiers. */
    public static MoveOptions of(NavigationModifiers modifiers) {
        return new MoveOptions(List.of(), modifiers);
    }

    public static Builder builder() {
        return new Builder();
    }

    public static final class Builder {
        private final List<NavigationInfluence> influences = new ArrayList<>();
        private NavigationModifiers modifiers = NavigationModifiers.NONE;

        private Builder() {
        }

        /** Adds one influence. */
        public Builder influence(NavigationInfluence influence) {
            influences.add(influence);
            return this;
        }

        /** Adds several influences. */
        public Builder influences(Collection<? extends NavigationInfluence> values) {
            influences.addAll(values);
            return this;
        }

        public Builder modifiers(NavigationModifiers value) {
            modifiers = value;
            return this;
        }

        public MoveOptions build() {
            return new MoveOptions(influences, modifiers);
        }
    }
}

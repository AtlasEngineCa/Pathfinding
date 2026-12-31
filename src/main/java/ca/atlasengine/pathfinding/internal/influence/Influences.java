package ca.atlasengine.pathfinding.internal.influence;

import ca.atlasengine.pathfinding.influence.NavigationInfluence;

import java.util.ArrayList;
import java.util.List;
import java.util.function.UnaryOperator;

/** Whole-list operations on influences. */
public final class Influences {
    private Influences() {
    }

    /** Each influence replaced by its search-local view. */
    public static List<NavigationInfluence> forSearch(List<NavigationInfluence> influences) {
        return replacingEach(influences, NavigationInfluence::forSearch);
    }

    /** Each influence that declares a key other than itself replaced by a delegate comparing on that key. */
    public static List<NavigationInfluence> byDeclaredEquality(List<NavigationInfluence> influences) {
        if (influences == null) throw new IllegalArgumentException("influences");
        List<NavigationInfluence> keyed = replacingEach(influences, influence -> {
            Object key = influence.equalityKey();
            boolean declared = key != null && key != influence;
            return declared ? new KeyedInfluence(influence, key) : influence;
        });
        return keyed == influences ? influences : List.copyOf(keyed);
    }

    /** {@code influences} itself unless {@code view} replaces at least one element. */
    private static List<NavigationInfluence> replacingEach(
            List<NavigationInfluence> influences, UnaryOperator<NavigationInfluence> view) {
        List<NavigationInfluence> replaced = null;
        for (int index = 0; index < influences.size(); index++) {
            NavigationInfluence original = influences.get(index);
            NavigationInfluence viewed = view.apply(original);
            if (viewed != original && replaced == null) {
                replaced = new ArrayList<>(influences.subList(0, index));
            }
            if (replaced != null) replaced.add(viewed);
        }
        return replaced == null ? influences : replaced;
    }
}

package ca.atlasengine.pathfinding.terrain;

import ca.atlasengine.pathfinding.profile.NavigationProfile;
import java.util.Collections;
import java.util.EnumSet;
import java.util.Set;

/**
 * Which doors, trapdoors and gates a mob may open, and whether it closes them
 * behind itself. The mob must also be allowed to walk through them; see
 * {@link NavigationProfile.Builder#canPassDoors(boolean)}.
 *
 * @param families     the kinds it opens
 * @param closesBehind whether it closes what it opened once it is through
 * @param closeRange   blocks from which it still closes one; any farther and it stays open
 */
public record BlockManipulationCapabilities(
        Set<OpenableBlockFamily> families,
        boolean closesBehind,
        double closeRange
) {
    /** Three blocks. */
    public static final double DEFAULT_CLOSE_RANGE = 3.0;

    /** Opens nothing. */
    public static final BlockManipulationCapabilities DISABLED = of();

    /** Opens doors by hand and leaves them open. */
    public static final BlockManipulationCapabilities STANDARD = of(OpenableBlockFamily.DOOR);
    /** Opens every kind, iron included. */
    public static final BlockManipulationCapabilities EVERYTHING = of(OpenableBlockFamily.values());

    public BlockManipulationCapabilities {
        if (families == null) throw new IllegalArgumentException("families");
        if (!Double.isFinite(closeRange) || closeRange <= 0 || closeRange > 64) {
            throw new IllegalArgumentException("closeRange");
        }
        // EnumSet.copyOf refuses an empty collection that is not itself an EnumSet.
        families = families.isEmpty() ? Set.of() : Collections.unmodifiableSet(EnumSet.copyOf(families));
    }

    /** Opens these kinds and leaves them open. */
    public static BlockManipulationCapabilities of(OpenableBlockFamily... families) {
        return new BlockManipulationCapabilities(Set.of(families), false, DEFAULT_CLOSE_RANGE);
    }

    /** Whether it opens anything. */
    public boolean enabled() {
        return !families.isEmpty();
    }

    /** Whether it opens this kind. */
    public boolean manipulates(OpenableBlockFamily family) {
        return family != null && families.contains(family);
    }

    /** The same with one kind added or removed. */
    public BlockManipulationCapabilities withFamily(OpenableBlockFamily family, boolean allowed) {
        if (family == null) throw new IllegalArgumentException("family");
        if (manipulates(family) == allowed) return this;
        EnumSet<OpenableBlockFamily> updated = EnumSet.noneOf(OpenableBlockFamily.class);
        updated.addAll(families);
        if (allowed) {
            updated.add(family);
        } else {
            updated.remove(family);
        }
        return new BlockManipulationCapabilities(updated, closesBehind, closeRange);
    }

    /** The same, closing behind itself within {@link #DEFAULT_CLOSE_RANGE}. */
    public BlockManipulationCapabilities closingBehind() {
        return closingBehind(DEFAULT_CLOSE_RANGE);
    }

    /** The same, closing behind itself within a range. */
    public BlockManipulationCapabilities closingBehind(double range) {
        return new BlockManipulationCapabilities(families, true, range);
    }
}

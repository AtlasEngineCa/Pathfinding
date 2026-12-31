package ca.atlasengine.pathfinding.internal.terrain;

import ca.atlasengine.pathfinding.profile.NavigationProfile;
import ca.atlasengine.pathfinding.terrain.TerrainClassification;
import ca.atlasengine.pathfinding.terrain.TerrainType;
import net.minestom.server.instance.block.Block;

import java.util.IdentityHashMap;
import java.util.Map;

/**
 * Asks its delegate at most once per distinct block state and answers every
 * later query for that state from the memo. One search holds one of these, so
 * the classification a search starts with is the one it finishes with.
 *
 * <p>{@code Block.Getter.Condition.TYPE} hands back the interned state
 * instance, so identity both hits and stays cheap. A miss only costs one more
 * delegate call.</p>
 */
public final class MemoizedTerrainClassification implements TerrainClassification {
    private static final Object DECLINED = new Object();

    private final TerrainClassification delegate;
    private final Map<Block, Object> memo = new IdentityHashMap<>();

    public MemoizedTerrainClassification(TerrainClassification delegate) {
        this.delegate = delegate;
    }

    /** {@code profile} asking its classification at most once per block state, or itself when it has none. */
    public static NavigationProfile memoizing(NavigationProfile profile) {
        if (profile.classification() == TerrainClassification.NONE) return profile;
        return profile.toBuilder()
                .classification(new MemoizedTerrainClassification(profile.classification())).build();
    }

    @Override
    public TerrainType classify(Block block) {
        Object memoized = memo.get(block);
        if (memoized == null) {
            TerrainType resolved = delegate.classify(block);
            memo.put(block, resolved == null ? DECLINED : resolved);
            return resolved;
        }
        return memoized == DECLINED ? null : (TerrainType) memoized;
    }

    @Override
    public boolean equals(Object object) {
        return object instanceof MemoizedTerrainClassification other && delegate.equals(other.delegate);
    }

    @Override
    public int hashCode() {
        return delegate.hashCode();
    }
}

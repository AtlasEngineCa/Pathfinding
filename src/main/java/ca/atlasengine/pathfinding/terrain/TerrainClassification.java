package ca.atlasengine.pathfinding.terrain;

import ca.atlasengine.pathfinding.internal.terrain.BlockTerrainClassification;
import ca.atlasengine.pathfinding.internal.terrain.KeyedTerrainClassification;
import net.minestom.server.instance.block.Block;

import java.util.Map;

/**
 * Tells the search what a block is when the built-in rules get it wrong, for
 * custom blocks above all. The block then costs and behaves like any other of
 * that {@link TerrainType}. Its collision shape stays its own.
 *
 * <p>{@link #ofBlocks} covers most uses. A classification of your own must
 * depend on nothing but the block: a search asks once per block state and
 * reuses the answer.</p>
 *
 * <p>With the shared mesh on, mobs share routes only while their
 * classifications are equal. Those made by {@link #ofBlocks} compare by
 * value; a lambda equals only itself, unless it is {@link #keyed}.</p>
 */
@FunctionalInterface
public interface TerrainClassification {
    /** Leaves every block to the built-in rules. */
    TerrainClassification NONE = block -> null;

    /** What the block is, or {@code null} to leave it to the built-in rules. */
    TerrainType classify(Block block);

    /**
     * What decides whether another instance of this class counts as equal for
     * route sharing. Defaults to the classification itself, that is, its own
     * {@code equals}.
     */
    default Object equalityKey() {
        return this;
    }

    /**
     * Lets a lambda take part in route sharing. Two classifications made by the
     * same line of code count as equal while their keys are equal, so the key
     * must hold everything the lambda captured.
     */
    static TerrainClassification keyed(TerrainClassification classification, Object key) {
        return new KeyedTerrainClassification(classification, key);
    }

    /**
     * Names blocks one by one, in any of their states.
     *
     * <pre>{@code
     * TerrainClassification.ofBlocks(Map.of(
     *         Block.SCULK, TerrainType.DAMAGING,
     *         Block.SLIME_BLOCK, TerrainType.STICKY_HONEY));
     * }</pre>
     */
    static TerrainClassification ofBlocks(Map<Block, TerrainType> blocks) {
        if (blocks == null) throw new IllegalArgumentException("block classification");
        return new BlockTerrainClassification(blocks);
    }
}

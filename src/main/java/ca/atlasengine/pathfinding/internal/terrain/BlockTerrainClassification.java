package ca.atlasengine.pathfinding.internal.terrain;

import ca.atlasengine.pathfinding.terrain.TerrainClassification;
import ca.atlasengine.pathfinding.terrain.TerrainType;
import net.minestom.server.instance.block.Block;

import java.util.Map;

/**
 * A {@link TerrainClassification} over Minestom block constants.
 *
 * <p>Lookup is by block id rather than by the block itself, because block
 * equality includes state: {@code Block.WHEAT} is not equal to wheat at age
 * three, while both share an id.</p>
 */
public final class BlockTerrainClassification implements TerrainClassification {
    private final Map<Block, TerrainType> declared;
    private final TerrainType[] byId;

    public BlockTerrainClassification(Map<Block, TerrainType> blocks) {
        // Checked entry by entry: Map.of(...) throws on containsKey(null) instead of answering.
        for (Map.Entry<Block, TerrainType> entry : blocks.entrySet()) {
            if (entry.getKey() == null || entry.getValue() == null) {
                throw new IllegalArgumentException("block classification");
            }
        }
        declared = Map.copyOf(blocks);
        int length = declared.keySet().stream().mapToInt(block -> block.id() + 1).max().orElse(0);
        byId = new TerrainType[length];
        for (Map.Entry<Block, TerrainType> entry : declared.entrySet()) {
            int id = entry.getKey().id();
            TerrainType type = entry.getValue();
            // Two states of one block share an id, so naming them differently has no single answer.
            if (byId[id] != null && byId[id] != type) {
                throw new IllegalArgumentException(entry.getKey().key().asString()
                        + " is classified as both " + byId[id] + " and " + type);
            }
            byId[id] = type;
        }
    }

    @Override
    public TerrainType classify(Block block) {
        int id = block.id();
        return id < byId.length ? byId[id] : null;
    }

    @Override
    public Object equalityKey() {
        return declared;
    }

    @Override
    public boolean equals(Object object) {
        return object instanceof BlockTerrainClassification other && declared.equals(other.declared);
    }

    @Override
    public int hashCode() {
        return declared.hashCode();
    }

    @Override
    public String toString() {
        return "BlockTerrainClassification" + declared;
    }
}

package ca.atlasengine.pathfinding.internal.search;

import ca.atlasengine.pathfinding.result.PathNode;
import ca.atlasengine.pathfinding.search.NavigationRequest;
import ca.atlasengine.pathfinding.search.SearchControl;
import ca.atlasengine.pathfinding.internal.terrain.BlockTraversalData;
import ca.atlasengine.pathfinding.terrain.TerrainClassification;
import ca.atlasengine.pathfinding.terrain.TerrainType;
import net.minestom.server.collision.BoundingBox;
import net.minestom.server.coordinate.Point;
import net.minestom.server.coordinate.Vec;
import net.minestom.server.instance.block.Block;

import java.util.ArrayList;
import java.util.List;

/**
 * Volume evaluator for swimming movement.
 */
public final class SwimNodeEvaluator extends SpatialNodeEvaluator {
    /** Cell encoding: the terrain type's ordinal plus these two flags. */
    private static final int WATER_FLAG = 0x80;
    /**
     * A swimmable cell whose block also has a collision shape, such as a
     * waterlogged slab, trapdoor or leaves. Its fluid says water while its
     * shape can stand where the body would, so each anchor measures it.
     */
    private static final int SHAPED_FLAG = 0x40;
    private static final int TYPE_MASK = 0x3F;
    private static final int[][] SWIM_DIRECTIONS = {
            {0, -1, 0}, {0, 1, 0}, {0, 0, -1},
            {0, 0, 1}, {-1, 0, 0}, {1, 0, 0},
            {1, 0, -1}, {1, 0, 1},
            {-1, 0, 1}, {-1, 0, -1}
    };
    private static final int[][] SWIM_DIAGONAL_GATES =
            {{2, 5}, {3, 5}, {3, 4}, {2, 4}};
    private final List<SearchNode> neighbors = new ArrayList<>(10);
    private final SearchNode[] axialNeighbors = new SearchNode[6];
    private final SpatialCellCache cellCache;
    private boolean lastAnchorContainsWater;

    public SwimNodeEvaluator(NavigationRequest request, SearchControl control) {
        super(request, control);
        this.cellCache = new SpatialCellCache();
    }

    @Override
    SearchNode startNode() {
        SearchNode start = node(startPoint());
        start.type = cachedType(start);
        return start;
    }

    @Override
    int lastExaminedNeighbors() {
        return SWIM_DIRECTIONS.length;
    }

    @Override
    PathNode.Movement movement(SearchNode node) {
        return node.type == TerrainType.BREACH
                ? PathNode.Movement.BREACH : PathNode.Movement.SWIM;
    }

    @Override
    SearchNode neighborAt(int x, int y, int z) {
        SearchNode existing = nodes.get(x, y, z);
        return existing != null ? accepted(existing) : createNeighborAt(x, y, z);
    }

    /** Classified before a node exists, so a refused cell allocates nothing. */
    private SearchNode createNeighborAt(int x, int y, int z) {
        TerrainType type = volumeTypeAt(x, y, z);
        float cost = entryCost(type);
        if (cost < 0) return null;
        SearchNode created = node(x, y, z);
        created.classifiedType = type;
        created.containsWater = lastAnchorContainsWater;
        return enter(created, type, cost);
    }

    @Override
    SearchNode accepted(SearchNode node) {
        TerrainType type = cachedType(node);
        float cost = entryCost(type);
        if (cost < 0) {
            node.malus = -1;
            return null;
        }
        return enter(node, type, cost);
    }

    /** What the profile charges to swim into a cell of this type, or negative when it may not. */
    private float entryCost(TerrainType type) {
        boolean swimmable = type == TerrainType.WATER
                || type == TerrainType.BREACH && request.profile().allowBreaching();
        return swimmable ? (float) mobProfile.terrainCost(type) : -1;
    }

    private static SearchNode enter(SearchNode node, TerrainType type, float cost) {
        node.type = type;
        node.malus = Math.max(node.malus, cost);
        if (!node.containsWater) node.malus = (float) (node.malus + 8);
        return node;
    }

    @Override
    List<SearchNode> getNeighbors(SearchNode current) {
        neighbors.clear();
        for (int i = 0; i < 6; i++) {
            SearchNode axial = neighbor(current, SWIM_DIRECTIONS[i]);
            axialNeighbors[i] = axial;
            if (axial != null && !axial.settled) neighbors.add(axial);
        }
        // SWIM_DIRECTIONS diagonals are NE, SE, SW, NW. Their axial
        // prerequisites in the first six entries are N/E, S/E, S/W, N/W.
        for (int i = 0; i < SWIM_DIAGONAL_GATES.length; i++) {
            SearchNode first = axialNeighbors[SWIM_DIAGONAL_GATES[i][0]];
            SearchNode second = axialNeighbors[SWIM_DIAGONAL_GATES[i][1]];
            if (first == null || second == null || first.malus < 0 || second.malus < 0
                    || combinedInfluence(first).blocked() || combinedInfluence(second).blocked()) {
                continue;
            }
            // Both gates exist, so the diagonal is inside the coordinate range.
            int x = current.x + SWIM_DIRECTIONS[6 + i][0];
            int z = current.z + SWIM_DIRECTIONS[6 + i][2];
            SearchNode existing = nodes.get(x, current.y, z);
            if (existing != null && existing.settled) continue;
            SearchNode diagonal = neighborAt(x, current.y, z);
            if (diagonal != null) neighbors.add(diagonal);
        }
        return neighbors;
    }

    @Override
    TerrainType volumeType(SearchNode origin) {
        TerrainType type = volumeTypeAt(origin.x, origin.y, origin.z);
        origin.containsWater = lastAnchorContainsWater;
        return type;
    }

    private TerrainType volumeTypeAt(int ox, int oy, int oz) {
        if (control.interrupted()) return TerrainType.BLOCKED;
        if (width == 1 && height == 1 && depth == 1) {
            int encoded = swimCell(ox, oy, oz);
            lastAnchorContainsWater = (encoded & WATER_FLAG) != 0;
            TerrainType type = TerrainSelection.VALUES[encoded & TYPE_MASK];
            if (type == TerrainType.OPEN || restsInShape(encoded, ox, oy, oz, ox, oy, oz)) {
                return TerrainType.BLOCKED;
            }
            return type;
        }
        boolean breach = false;
        int scanned = 0;
        int scanHeight = scanHeight(oy);
        for (int dx = 0; dx < width; dx++) {
            int x = ox + dx;
            for (int dz = 0; dz < depth; dz++) {
                int z = oz + dz;
                boolean aboveSurface = false;
                for (int dy = 0; dy < scanHeight; dy++) {
                    if (control.interruptible() && (++scanned & 63) == 0 && control.interrupted()) {
                        return TerrainType.BLOCKED;
                    }
                    int encoded = swimCell(x, oy + dy, z);
                    if (dx == 0 && dy == 0 && dz == 0) {
                        lastAnchorContainsWater = (encoded & WATER_FLAG) != 0;
                    }
                    if (restsInShape(encoded, ox, oy, oz, x, oy + dy, z)) return TerrainType.BLOCKED;
                    TerrainType type = TerrainSelection.VALUES[encoded & TYPE_MASK];
                    if (type == TerrainType.BREACH) {
                        aboveSurface = true;
                        breach = true;
                    } else if (type == TerrainType.WATER) {
                        aboveSurface = false;
                    } else if (type != TerrainType.OPEN || !aboveSurface) {
                        return TerrainType.BLOCKED;
                    }
                }
            }
        }
        return breach ? TerrainType.BREACH : TerrainType.WATER;
    }

    /**
     * Whether the body, resting at this anchor's waypoint, overlaps the
     * collision shape in one of the cells it spans. A shape it only passes
     * beside or beneath, like a ladder or a slab overhead, leaves the cell
     * swimmable.
     */
    private boolean restsInShape(int encoded, int anchorX, int anchorY, int anchorZ, int x, int y, int z) {
        if ((encoded & SHAPED_FLAG) == 0) return false;
        Block block = request.blocks().getBlock(x, y, z, Block.Getter.Condition.TYPE);
        return block.collisionShape().intersectBox(
                new Vec(anchorX + width * 0.5 - x, anchorY - y, anchorZ + depth * 0.5 - z),
                request.boundingBox());
    }

    private int swimCell(int x, int y, int z) {
        int cached = cellCache.get(x, y, z);
        if (cached != SpatialCellCache.MISS) return cached;
        int encoded = classifySwimCell(x, y, z);
        cellCache.put(x, y, z, encoded);
        return encoded;
    }

    private int classifySwimCell(int x, int y, int z) {
        Block.Getter blocks = request.blocks();
        Block block = blocks.getBlock(x, y, z, Block.Getter.Condition.TYPE);
        boolean containsWater = BlockTraversalData.hasWaterFluid(block);
        TerrainClassification classification = mobProfile.classification();
        TerrainType type = classification == TerrainClassification.NONE ? null : classification.classify(block);
        boolean shaped = false;
        if (type != null) {
            // A block the owner names is taken at their word, shape and all.
            if (type != TerrainType.WATER && type != TerrainType.BREACH) type = TerrainType.BLOCKED;
        } else if (containsWater) {
            type = BlockTraversalData.isWaterPathfindable(block) ? TerrainType.WATER : TerrainType.BLOCKED;
            var shape = block.collisionShape();
            shaped = type == TerrainType.WATER && !shape.relativeStart().equals(shape.relativeEnd());
        } else if (block.air()) {
            type = y > minY && BlockTraversalData.isWaterPathfindable(
                    blocks.getBlock(x, y - 1, z, Block.Getter.Condition.TYPE))
                    ? TerrainType.BREACH : TerrainType.OPEN;
        } else {
            type = TerrainType.BLOCKED;
        }
        return type.ordinal() | (containsWater ? WATER_FLAG : 0) | (shaped ? SHAPED_FLAG : 0);
    }

    private Point startPoint() {
        Point point = request.start();
        BoundingBox box = request.boundingBox();
        return new Vec(Math.floor(point.x() + box.minX()),
                startHeight((int) Math.floor(point.y() + box.minY() + 0.5)),
                Math.floor(point.z() + box.minZ()));
    }
}

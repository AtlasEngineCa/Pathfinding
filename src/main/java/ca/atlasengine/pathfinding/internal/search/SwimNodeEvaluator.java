package ca.atlasengine.pathfinding.internal.search;

import ca.atlasengine.pathfinding.result.PathNode;
import ca.atlasengine.pathfinding.search.NavigationRequest;
import ca.atlasengine.pathfinding.search.SearchControl;
import ca.atlasengine.pathfinding.terrain.BlockTraversalData;
import ca.atlasengine.pathfinding.terrain.TerrainClassification;
import ca.atlasengine.pathfinding.terrain.TerrainType;
import net.minestom.server.coordinate.Point;
import net.minestom.server.coordinate.Vec;
import net.minestom.server.instance.block.Block;

import java.util.ArrayList;
import java.util.List;

/**
 * Volume evaluator for swimming movement.
 */
public final class SwimNodeEvaluator extends SpatialNodeEvaluator {
    private static final int WATER_FLAG = 0x80;
    private static final int TYPE_MASK = 0x7F;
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
        if (existing != null) return accepted(existing);
        return createNeighborAt(x, y, z);
    }

    private SearchNode createNeighborAt(int x, int y, int z) {
        TerrainType type = volumeTypeAt(x, y, z);
        boolean permitted = type == TerrainType.WATER
                || type == TerrainType.BREACH
                && request.profile().allowBreaching();
        float base = (float) mobProfile.malus(type);
        if (!permitted || base < 0) return null;
        SearchNode created = node(x, y, z);
        created.classifiedType = type;
        created.containsWater = lastAnchorContainsWater;
        created.type = type;
        created.malus = Math.max(created.malus, base);
        if (!created.containsWater) {
            created.malus = (float) (created.malus + 8);
        }
        return created;
    }

    @Override
    SearchNode accepted(SearchNode node) {
        TerrainType type = cachedType(node);
        boolean permitted = type == TerrainType.WATER
                || type == TerrainType.BREACH
                && request.profile().allowBreaching();
        float base = (float) mobProfile.malus(type);
        if (!permitted || base < 0) {
            node.malus = -1;
            return null;
        }
        node.type = type;
        node.malus = Math.max(node.malus, base);
        if (!node.containsWater) {
            node.malus = (float) (node.malus + 8);
        }
        return node;
    }

    @Override
    List<SearchNode> getNeighbors(SearchNode current) {
        neighbors.clear();
        for (int i = 0; i < 6; i++) {
            int[] direction = SWIM_DIRECTIONS[i];
            axialNeighbors[i] = neighbor(current, direction);
            if (axialNeighbors[i] != null && !axialNeighbors[i].settled) {
                neighbors.add(axialNeighbors[i]);
            }
        }
        // SWIM_DIRECTIONS diagonals are NE, SE, SW, NW. Their axial
        // prerequisites in the first six entries are N/E, S/E, S/W, N/W.
        for (int i = 0; i < SWIM_DIAGONAL_GATES.length; i++) {
            SearchNode first = axialNeighbors[SWIM_DIAGONAL_GATES[i][0]];
            SearchNode second = axialNeighbors[SWIM_DIAGONAL_GATES[i][1]];
            if (first == null || second == null
                    || first.malus < 0 || second.malus < 0
                    || combinedInfluence(first).blocked()
                    || combinedInfluence(second).blocked()) {
                continue;
            }
            int[] direction = SWIM_DIRECTIONS[6 + i];
            long nx = (long) current.x + direction[0];
            int ny = current.y + direction[1];
            long nz = (long) current.z + direction[2];
            if (nx != (int) nx || nz != (int) nz || !fitsHeight(ny)) continue;
            int dx = (int) nx;
            int dz = (int) nz;
            SearchNode existing = nodes.get(dx, ny, dz);
            if (existing != null && existing.settled) continue;
            SearchNode diagonal = existing != null ? accepted(existing) : createNeighborAt(dx, ny, dz);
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
            return type == TerrainType.OPEN ? TerrainType.BLOCKED : type;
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
                    if (control.interruptible() && (++scanned & 63) == 0
                            && control.interrupted()) return TerrainType.BLOCKED;
                    int encoded = swimCell(x, oy + dy, z);
                    if (dx == 0 && dy == 0 && dz == 0) {
                        lastAnchorContainsWater = (encoded & WATER_FLAG) != 0;
                    }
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
        if (type != null) {
            if (type != TerrainType.WATER && type != TerrainType.BREACH) type = TerrainType.BLOCKED;
        } else if (containsWater) {
            type = BlockTraversalData.isWaterPathfindable(block) ? TerrainType.WATER : TerrainType.BLOCKED;
        } else if (block.air()) {
            type = y > minY && BlockTraversalData.isWaterPathfindable(
                    blocks.getBlock(x, y - 1, z, Block.Getter.Condition.TYPE))
                    ? TerrainType.BREACH : TerrainType.OPEN;
        } else {
            type = TerrainType.BLOCKED;
        }
        return type.ordinal() | (containsWater ? WATER_FLAG : 0);
    }

    private Point startPoint() {
        Point point = request.start();
        return new Vec(
                Math.floor(point.x()
                        + request.boundingBox().relativeStart().x()),
                startHeight((int) Math.floor(point.y() + request.boundingBox().minY() + 0.5)),
                Math.floor(point.z()
                        + request.boundingBox().relativeStart().z()));
    }
}

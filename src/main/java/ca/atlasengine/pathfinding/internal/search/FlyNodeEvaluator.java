package ca.atlasengine.pathfinding.internal.search;

import ca.atlasengine.pathfinding.internal.Footprint;
import ca.atlasengine.pathfinding.result.PathNode;
import ca.atlasengine.pathfinding.search.NavigationRequest;
import ca.atlasengine.pathfinding.search.SearchControl;
import ca.atlasengine.pathfinding.terrain.TerrainClassification;
import ca.atlasengine.pathfinding.terrain.TerrainClassifier;
import ca.atlasengine.pathfinding.terrain.TerrainType;
import net.minestom.server.collision.BoundingBox;
import net.minestom.server.coordinate.Point;
import net.minestom.server.coordinate.Vec;
import net.minestom.server.instance.block.Block;

import java.util.ArrayList;
import java.util.List;

/**
 * Volume evaluator for free-flight movement.
 */
public final class FlyNodeEvaluator extends SpatialNodeEvaluator {
    private static final int[][] FLY_DIRECTIONS = {
            {0, 0, 1}, {-1, 0, 0}, {1, 0, 0},
            {0, 0, -1}, {0, 1, 0}, {0, -1, 0},
            {0, 1, 1}, {-1, 1, 0}, {1, 1, 0},
            {0, 1, -1},
            {0, -1, 1}, {-1, -1, 0}, {1, -1, 0},
            {0, -1, -1}, {1, 0, -1}, {1, 0, 1},
            {-1, 0, -1}, {-1, 0, 1},
            {1, 1, -1}, {1, 1, 1}, {-1, 1, -1},
            {-1, 1, 1}, {1, -1, -1}, {1, -1, 1},
            {-1, -1, -1}, {-1, -1, 1}
    };
    private static final int[] PREREQUISITES = prerequisiteMasks();

    private final List<SearchNode> neighbors = new ArrayList<>(26);
    private final GroundHazards hazards;
    private final SpatialCellCache cellCache;
    private final boolean negativeBlocksVolume;

    public FlyNodeEvaluator(NavigationRequest request, SearchControl control) {
        super(request, control);
        this.hazards = new GroundHazards(minY, maxY, request.start().blockY());
        this.cellCache = (width > 1 || height > 1 || depth > 1) ? new SpatialCellCache() : null;
        this.negativeBlocksVolume = mobProfile.malus(TerrainType.FENCE) < 0
                && mobProfile.malus(TerrainType.UNPASSABLE_RAIL) < 0;
    }

    @Override
    SearchNode startNode() {
        Point start = startPoint();
        SearchNode node = node(start);
        TerrainType type = node.classifiedType != null
                ? node.classifiedType : volumeType(node, false);
        node.classifiedType = type;
        node.type = type;
        node.malus = (float) mobProfile.malus(type);
        return node;
    }

    @Override
    int lastExaminedNeighbors() {
        return FLY_DIRECTIONS.length;
    }

    @Override
    PathNode.Movement movement(SearchNode node) {
        return PathNode.Movement.FLY;
    }

    @Override
    SearchNode neighborAt(int x, int y, int z) {
        SearchNode existing = nodes.get(x, y, z);
        if (existing != null) return accepted(existing);
        TerrainType type = volumeTypeAt(x, y, z, negativeBlocksVolume);
        float base = (float) mobProfile.malus(type);
        if (base < 0) return null;
        SearchNode created = node(x, y, z);
        created.classifiedType = type;
        created.type = type;
        created.malus = Math.max(created.malus, base);
        if (type == TerrainType.WALKABLE) created.malus = (float) (created.malus + 1);
        return created;
    }

    @Override
    SearchNode accepted(SearchNode node) {
        TerrainType type = cachedType(node);
        float base = (float) mobProfile.malus(type);
        if (base < 0) {
            node.malus = -1;
            return null;
        }
        node.type = type;
        node.malus = Math.max(node.malus, base);
        if (type == TerrainType.WALKABLE) node.malus = (float) (node.malus + 1);
        return node;
    }

    @Override
    List<SearchNode> getNeighbors(SearchNode current) {
        neighbors.clear();
        int passable = 0;
        for (int i = 0; i < FLY_DIRECTIONS.length; i++) {
            int required = PREREQUISITES[i];
            if ((passable & required) != required) continue;
            SearchNode candidate = neighbor(current, FLY_DIRECTIONS[i]);
            if (candidate == null) continue;
            // Axes and face diagonals can gate later directions even after settlement.
            if (i < 18 && !combinedInfluence(candidate).blocked()) passable |= 1 << i;
            if (!candidate.settled) neighbors.add(candidate);
        }
        return neighbors;
    }

    private static int[] prerequisiteMasks() {
        int[] masks = new int[FLY_DIRECTIONS.length];
        for (int i = 0; i < masks.length; i++) {
            int[] step = FLY_DIRECTIONS[i];
            for (int j = 0; j < i; j++) {
                int[] via = FLY_DIRECTIONS[j];
                if ((via[0] == 0 || via[0] == step[0])
                        && (via[1] == 0 || via[1] == step[1])
                        && (via[2] == 0 || via[2] == step[2])) masks[i] |= 1 << j;
            }
        }
        return masks;
    }

    private boolean canStartAt(Point point) {
        if (!fitsHeight(point.blockY())) return false;
        TerrainType type = cachedType(node(point));
        return mobProfile.malus(type) >= 0;
    }

    @Override
    TerrainType volumeType(SearchNode origin) {
        return volumeTypeAt(origin.x, origin.y, origin.z, negativeBlocksVolume);
    }

    private TerrainType volumeType(SearchNode origin, boolean earlyReject) {
        return volumeTypeAt(origin.x, origin.y, origin.z, earlyReject);
    }

    private TerrainType volumeTypeAt(int minX, int minY, int minZ, boolean earlyReject) {
        TerrainClassification classification = mobProfile.classification();
        if (control.interrupted()) return TerrainType.BLOCKED;
        if (width == 1 && height == 1 && depth == 1) {
            return TerrainClassifier.transform(flyTypeAt(minX, minY, minZ, classification), mobProfile);
        }
        TerrainType anchor = flightCell(minX, minY, minZ, classification);
        TerrainType first = TerrainClassifier.transform(anchor, mobProfile);
        if (earlyReject && mobProfile.malus(first) < 0) return first;
        int typesMask = 1 << first.ordinal();
        boolean mixed = false;
        int scanned = 0;
        int scanHeight = scanHeight(minY);
        for (int dx = 0; dx < width; dx++) {
            int x = minX + dx;
            for (int dy = 0; dy < scanHeight; dy++) {
                int y = minY + dy;
                for (int dz = 0; dz < depth; dz++) {
                    if (dx == 0 && dy == 0 && dz == 0) continue;
                    if (control.interruptible() && (++scanned & 63) == 0
                            && control.interrupted()) return TerrainType.BLOCKED;
                    TerrainType cell = TerrainClassifier.transform(
                            flightCell(x, y, minZ + dz, classification), mobProfile);
                    if (earlyReject && mobProfile.malus(cell) < 0) return cell;
                    if (cell != first) {
                        mixed = true;
                        typesMask |= 1 << cell.ordinal();
                    }
                }
            }
        }
        return !mixed ? first : TerrainSelection.select(typesMask, anchor, mobProfile, width > 1 || depth > 1);
    }

    // Adjacent anchors overlap. Each distinct cell needs its 3x3x3 hazard scan only once.
    private TerrainType flightCell(int x, int y, int z, TerrainClassification classification) {
        int cached = cellCache.get(x, y, z);
        if (cached != SpatialCellCache.MISS) {
            return TerrainSelection.VALUES[cached];
        }
        TerrainType type = flyTypeAt(x, y, z, classification);
        cellCache.put(x, y, z, type.ordinal());
        return type;
    }

    private TerrainType flyTypeAt(
            int x, int y, int z, TerrainClassification classification) {
        TerrainType type = TerrainClassifier.raw(request.blocks().getBlock(
                x, y, z, Block.Getter.Condition.TYPE), classification);
        if (type == TerrainType.OPEN
                && y > minY) {
            TerrainType below = TerrainClassifier.raw(request.blocks().getBlock(
                    x, y - 1, z, Block.Getter.Condition.TYPE), classification);
            if (below == TerrainType.FIRE || below == TerrainType.LAVA) {
                type = TerrainType.FIRE;
            } else if (below == TerrainType.DAMAGING) {
                type = TerrainType.DAMAGING;
            } else if (below == TerrainType.COCOA) {
                type = TerrainType.COCOA;
            } else if (below == TerrainType.FENCE) {
                boolean belowIsMobPosition = x == request.start().blockX()
                        && y - 1 == request.start().blockY()
                        && z == request.start().blockZ();
                if (!belowIsMobPosition) type = TerrainType.FENCE;
            } else {
                type = below != TerrainType.WALKABLE
                        && below != TerrainType.OPEN
                        && below != TerrainType.WATER
                        ? TerrainType.WALKABLE : TerrainType.OPEN;
            }
        }
        if (type == TerrainType.WALKABLE || type == TerrainType.OPEN) {
            type = hazards.at(request.blocks(), x, y, z, type, classification);
        }
        return type;
    }

    private Point startPoint() {
        Point point = request.start();
        int y = (int) Math.floor(point.y() + 0.5);
        if (mobProfile.canFloat()
                && request.entityState().inWater()) {
            y = point.blockY();
            while (y >= minY && y < maxY
                    && !control.interrupted()
                    && request.blocks().getBlock(
                    point.blockX(), y, point.blockZ(),
                    Block.Getter.Condition.TYPE).compare(Block.WATER)) {
                y++;
            }
        }
        Point anchor = Footprint.graphPosition(point, request.boundingBox());
        Point nominal = new Vec(anchor.blockX(), startHeight(y), anchor.blockZ());
        if (canStartAt(nominal)) return nominal;

        BoundingBox box = request.boundingBox();
        if (Footprint.meanExtent(box) >= 1) {
            double minX = point.x() + box.relativeStart().x();
            double maxX = point.x() + box.relativeEnd().x();
            double minZ = point.z() + box.relativeStart().z();
            double maxZ = point.z() + box.relativeEnd().z();
            int candidateY = point.blockY();
            Point[] candidates = {
                    new Vec(Math.floor(minX), candidateY, Math.floor(minZ)),
                    new Vec(Math.floor(minX), candidateY, Math.floor(maxZ)),
                    new Vec(Math.floor(maxX), candidateY, Math.floor(minZ)),
                    new Vec(Math.floor(maxX), candidateY, Math.floor(maxZ))
            };
            for (Point candidate : candidates) {
                if (canStartAt(candidate)) return candidate;
            }
        } else {
            for (Point candidate :
                    request.entityState().pathfindingStartCandidates()) {
                if (canStartAt(candidate)) return candidate;
            }
        }
        return nominal;
    }
}

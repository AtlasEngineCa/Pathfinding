package ca.atlasengine.pathfinding.internal.search;

import ca.atlasengine.pathfinding.internal.Footprint;
import ca.atlasengine.pathfinding.result.PathNode;
import ca.atlasengine.pathfinding.search.NavigationRequest;
import ca.atlasengine.pathfinding.search.SearchControl;
import ca.atlasengine.pathfinding.internal.terrain.BlockTraversalData;
import ca.atlasengine.pathfinding.terrain.TerrainClassification;
import ca.atlasengine.pathfinding.internal.terrain.TerrainClassifier;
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
    /** Set on a cell whose block is passable by type and has a shape a body could still rest in. */
    private static final int SHAPED_FLAG = 0x40;
    private static final int TYPE_MASK = 0x3F;

    private final List<SearchNode> neighbors = new ArrayList<>(26);
    private final GroundHazards hazards;
    private final SpatialCellCache cellCache;
    private final boolean negativeBlocksVolume;
    private final boolean opensBlocks;
    /** Whether the volume classified last held a block with a shape to fly around. */
    private boolean sawShape;

    public FlyNodeEvaluator(NavigationRequest request, SearchControl control) {
        super(request, control);
        this.hazards = new GroundHazards(minY, maxY, request.start().blockY());
        this.cellCache = (width > 1 || height > 1 || depth > 1) ? new SpatialCellCache() : null;
        this.opensBlocks = mobProfile.canPassDoors() && mobProfile.blockManipulation().enabled();
        this.negativeBlocksVolume = mobProfile.terrainCost(TerrainType.FENCE) < 0
                && mobProfile.terrainCost(TerrainType.UNPASSABLE_RAIL) < 0;
    }

    @Override
    SearchNode startNode() {
        SearchNode node = node(startPoint());
        cachedType(node);
        node.type = node.classifiedType;
        node.malus = (float) mobProfile.terrainCost(node.type);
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
        // Classified before a node exists, so a refused cell allocates nothing.
        TerrainType type = volumeTypeAt(x, y, z, negativeBlocksVolume);
        float cost = (float) mobProfile.terrainCost(type);
        if (cost < 0) return null;
        SearchNode created = node(x, y, z);
        created.classifiedType = type;
        created.shaped = sawShape;
        return enter(created, type, cost);
    }

    @Override
    SearchNode accepted(SearchNode node) {
        TerrainType type = cachedType(node);
        float cost = (float) mobProfile.terrainCost(type);
        if (cost < 0) {
            node.malus = -1;
            return null;
        }
        return enter(node, type, cost);
    }

    private static SearchNode enter(SearchNode node, TerrainType type, float cost) {
        node.type = type;
        node.malus = Math.max(node.malus, cost);
        // Hugging the ground is penalised, once more every time the cell is offered.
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
            // A cell's type says the body fits at its waypoint, not that it
            // gets there: an upright trapdoor on the cell's edge is beside
            // both waypoints and across the way between them.
            if ((current.shaped || candidate.shaped) && !clearBetween(current, candidate)) continue;
            // Axes and face diagonals can gate later directions even after settlement.
            if (i < 18 && !combinedInfluence(candidate).blocked()) passable |= 1 << i;
            if (!candidate.settled) neighbors.add(candidate);
        }
        return neighbors;
    }

    /** The block as the follower leaves it: opened, where this profile opens it. */
    private Block swung(Block block) {
        return opensBlocks ? BlockTraversalData.afterOpening(block, mobProfile.blockManipulation()) : block;
    }

    /** Whether the body meets no shape partway between two waypoints. */
    private boolean clearBetween(SearchNode from, SearchNode to) {
        BoundingBox box = request.boundingBox();
        Block.Getter blocks = request.blocks();
        for (int step = 1; step <= 3; step++) {
            Vec position = new Vec(from.x + (to.x - from.x) * step / 4.0 + width * 0.5,
                    from.y + (to.y - from.y) * step / 4.0,
                    from.z + (to.z - from.z) * step / 4.0 + depth * 0.5);
            int lastX = (int) Math.floor(position.x() + box.maxX());
            int lastY = (int) Math.floor(position.y() + box.maxY());
            int lastZ = (int) Math.floor(position.z() + box.maxZ());
            for (int x = (int) Math.floor(position.x() + box.minX()); x <= lastX; x++) {
                for (int y = (int) Math.floor(position.y()); y <= lastY; y++) {
                    for (int z = (int) Math.floor(position.z() + box.minZ()); z <= lastZ; z++) {
                        Block block = blocks.getBlock(x, y, z, Block.Getter.Condition.TYPE);
                        if (!block.air() && swung(block).collisionShape().intersectBox(position.sub(x, y, z), box)) {
                            return false;
                        }
                    }
                }
            }
        }
        return true;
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
        return fitsHeight(point.blockY()) && mobProfile.terrainCost(cachedType(node(point))) >= 0;
    }

    @Override
    TerrainType volumeType(SearchNode origin) {
        TerrainType type = volumeTypeAt(origin.x, origin.y, origin.z, negativeBlocksVolume);
        origin.shaped = sawShape;
        return type;
    }

    private TerrainType volumeTypeAt(int minX, int minY, int minZ, boolean earlyReject) {
        sawShape = false;
        TerrainClassification classification = mobProfile.classification();
        if (control.interrupted()) return TerrainType.BLOCKED;
        if (width == 1 && height == 1 && depth == 1) {
            return TerrainClassifier.transform(resting(
                    flyTypeAt(minX, minY, minZ, classification), minX, minY, minZ, minX, minY, minZ), mobProfile);
        }
        TerrainType anchor = resting(
                flightCell(minX, minY, minZ, classification), minX, minY, minZ, minX, minY, minZ);
        TerrainType first = TerrainClassifier.transform(anchor, mobProfile);
        if (earlyReject && mobProfile.terrainCost(first) < 0) return first;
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
                    if (control.interruptible() && (++scanned & 63) == 0 && control.interrupted()) {
                        return TerrainType.BLOCKED;
                    }
                    TerrainType cell = TerrainClassifier.transform(resting(
                            flightCell(x, y, minZ + dz, classification), minX, minY, minZ, x, y, minZ + dz),
                            mobProfile);
                    if (earlyReject && mobProfile.terrainCost(cell) < 0) return cell;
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
    private int flightCell(int x, int y, int z, TerrainClassification classification) {
        int cached = cellCache.get(x, y, z);
        if (cached != SpatialCellCache.MISS) return cached;
        int encoded = flyTypeAt(x, y, z, classification);
        cellCache.put(x, y, z, encoded);
        return encoded;
    }

    /**
     * The cell's type for a body whose waypoint is this anchor: blocked where
     * the body would rest inside the cell's shape. A trapdoor, a carpet or a
     * lily pad is passable by type and still not somewhere to hover at floor
     * height, while a slab overhead or a door panel beside the body leaves
     * the cell flyable.
     */
    private TerrainType resting(int encoded, int anchorX, int anchorY, int anchorZ, int x, int y, int z) {
        if ((encoded & SHAPED_FLAG) == 0) return TerrainSelection.VALUES[encoded];
        sawShape = true;
        if (swung(request.blocks().getBlock(x, y, z, Block.Getter.Condition.TYPE)).collisionShape().intersectBox(
                new Vec(anchorX + width * 0.5 - x, anchorY - y, anchorZ + depth * 0.5 - z),
                request.boundingBox())) {
            return TerrainType.BLOCKED;
        }
        return TerrainSelection.VALUES[encoded & TYPE_MASK];
    }

    /** The cell's own type, flagged when its block has a shape the anchor has to be tested against. */
    private int flyTypeAt(int x, int y, int z, TerrainClassification classification) {
        Block.Getter blocks = request.blocks();
        Block block = blocks.getBlock(x, y, z, Block.Getter.Condition.TYPE);
        TerrainType type = TerrainClassifier.raw(block, classification);
        // Closed doors reach WALKABLE_DOOR through transform(). The other
        // families a profile opens have no closed type of their own.
        if ((type == TerrainType.TRAPDOOR || type == TerrainType.FENCE) && opensBlocks
                && mobProfile.blockManipulation().manipulates(BlockTraversalData.openableFamily(block))) {
            type = TerrainType.WALKABLE_DOOR;
        }
        if (type == TerrainType.OPEN && y > minY) {
            TerrainType below = TerrainClassifier.raw(
                    blocks.getBlock(x, y - 1, z, Block.Getter.Condition.TYPE), classification);
            type = switch (below) {
                case FIRE, LAVA -> TerrainType.FIRE;
                case DAMAGING -> TerrainType.DAMAGING;
                case COCOA -> TerrainType.COCOA;
                // The fence the mob itself is perched in does not fence off the air above it.
                case FENCE -> request.start().sameBlock(x, y - 1, z) ? TerrainType.OPEN : TerrainType.FENCE;
                case WALKABLE, OPEN, WATER -> TerrainType.OPEN;
                default -> TerrainType.WALKABLE;
            };
        }
        if (type == TerrainType.WALKABLE || type == TerrainType.OPEN) {
            type = hazards.at(blocks, x, y, z, type, classification);
        }
        // A block the owner names is taken at their word, shape and all.
        boolean shaped = !block.air() && type != TerrainType.BLOCKED
                && swung(block).collisionShape().relativeEnd().y() > 0
                && (classification == TerrainClassification.NONE || classification.classify(block) == null);
        return type.ordinal() | (shaped ? SHAPED_FLAG : 0);
    }

    private Point startPoint() {
        Point point = request.start();
        int y = (int) Math.floor(point.y() + 0.5);
        if (mobProfile.canFloat() && request.entityState().inWater()) {
            y = point.blockY();
            while (y >= minY && y < maxY && !control.interrupted() && request.blocks().getBlock(
                    point.blockX(), y, point.blockZ(), Block.Getter.Condition.TYPE).compare(Block.WATER)) {
                y++;
            }
        }
        Point anchor = Footprint.graphPosition(point, request.boundingBox());
        Point nominal = new Vec(anchor.blockX(), startHeight(y), anchor.blockZ());
        if (canStartAt(nominal)) return nominal;

        // A large body tries the cells under its corners; a small one the
        // candidates sampled on its tick thread.
        BoundingBox box = request.boundingBox();
        List<? extends Point> candidates = request.entityState().pathfindingStartCandidates();
        if (Footprint.meanExtent(box) >= 1) {
            double minX = Math.floor(point.x() + box.minX());
            double maxX = Math.floor(point.x() + box.maxX());
            double minZ = Math.floor(point.z() + box.minZ());
            double maxZ = Math.floor(point.z() + box.maxZ());
            int y0 = point.blockY();
            candidates = List.of(new Vec(minX, y0, minZ), new Vec(minX, y0, maxZ),
                    new Vec(maxX, y0, minZ), new Vec(maxX, y0, maxZ));
        }
        for (Point candidate : candidates) {
            if (canStartAt(candidate)) return candidate;
        }
        return nominal;
    }
}

package ca.atlasengine.pathfinding.internal.search;

import ca.atlasengine.pathfinding.influence.InfluenceResult;
import ca.atlasengine.pathfinding.influence.NavigationInfluence;
import ca.atlasengine.pathfinding.internal.Footprint;
import ca.atlasengine.pathfinding.internal.LoadedBlocks;
import ca.atlasengine.pathfinding.result.PathNode;
import ca.atlasengine.pathfinding.search.NavigationRequest;
import ca.atlasengine.pathfinding.search.SearchControl;
import ca.atlasengine.pathfinding.terrain.MobTraversalProfile;
import ca.atlasengine.pathfinding.terrain.TerrainType;
import net.minestom.server.collision.BoundingBox;
import net.minestom.server.coordinate.Point;
import net.minestom.server.coordinate.Vec;
import net.minestom.server.instance.block.Block;

import java.util.List;

/**
 * Shared volume-search evaluator. Terrain types are immutable per coordinate,
 * while node maluses intentionally persist and may increase each time the
 * evaluator requests the same coordinate.
 */
public abstract class SpatialNodeEvaluator extends NodeEvaluator {
    private static final float[] UNIT_STEP_COST = {
            0.0F, 1.0F, (float) Math.sqrt(2.0), (float) Math.sqrt(3.0)
    };
    final NavigationRequest request;
    final SearchControl control;
    final int width, height, depth;
    final int minY, maxY;
    final Block.Getter boundedBlocks;
    private final int lowestAnchor, highestAnchor;
    /** Search-scoped, so one search classifies under one set of answers. */
    final MobTraversalProfile mobProfile;
    final List<NavigationInfluence> influences;
    final CoordinateNodeMap nodes;

    SpatialNodeEvaluator(NavigationRequest request, SearchControl control) {
        this.request = request;
        this.control = control;
        BoundingBox box = request.boundingBox();
        minY = request.entityState().minBuildHeight();
        maxY = request.entityState().maxBuildHeight();
        lowestAnchor = (int) Math.max(minY, Math.ceil(minY - box.minY()));
        highestAnchor = (int) Math.min(maxY, Math.floor(maxY + 1.0 - box.maxY()));
        boundedBlocks = LoadedBlocks.withinBuildHeight(request.blocks(), request.entityState());
        width = Footprint.width(box);
        height = Footprint.height(box);
        depth = Footprint.depth(box);
        this.mobProfile = request.profile().mobProfile()
                .withMemoizedClassification();
        this.influences = NavigationInfluence.forSearch(request.influences());
        int estimated = Math.max(256, (int) Math.min(4096.0,
                request.start().distance(request.target()) * 8.0));
        this.nodes = new CoordinateNodeMap(estimated);
    }

    @Override
    final SearchNode getStart() {
        if (lowestAnchor > highestAnchor || !startFitsBuildHeight(request)) return null;
        return startNode();
    }

    abstract SearchNode startNode();

    final int startHeight(int y) {
        return Math.clamp(y, lowestAnchor, highestAnchor);
    }

    final boolean fitsHeight(int y) {
        return y >= lowestAnchor && y <= highestAnchor;
    }

    final SearchNode neighbor(SearchNode current, int[] direction) {
        long x = (long) current.x + direction[0];
        int y = current.y + direction[1];
        long z = (long) current.z + direction[2];
        if (x != (int) x || z != (int) z || !fitsHeight(y)) return null;
        return neighborAt((int) x, y, (int) z);
    }

    SearchNode neighborAt(int x, int y, int z) {
        return accepted(node(x, y, z));
    }

    abstract SearchNode accepted(SearchNode node);

    // At the ceiling an exactly fitting box may just touch the next voxel.
    final int scanHeight(int y) {
        return Math.min(height, maxY - y + 1);
    }

    abstract TerrainType volumeType(SearchNode anchor);

    final TerrainType cachedType(SearchNode node) {
        if (node.classifiedType == null) node.classifiedType = volumeType(node);
        return node.classifiedType;
    }

    abstract PathNode.Movement movement(SearchNode node);

    final InfluenceResult combinedInfluence(SearchNode node) {
        if (influences.isEmpty()) return InfluenceResult.NONE;
        if (node.volumeInfluence == null) node.volumeInfluence = evaluateInfluences(node);
        return node.volumeInfluence;
    }

    private InfluenceResult evaluateInfluences(SearchNode node) {
        double cost = 0;
        Point movement = movementPoint(node);
        for (NavigationInfluence influence : influences) {
            InfluenceResult result = influence.evaluate(
                    boundedBlocks, movement, request.boundingBox(), control);
            if (result.blocked()) return result;
            cost += result.costDelta();
        }
        return cost == 0 ? InfluenceResult.NONE : InfluenceResult.penalty(cost, "combined_influences");
    }

    float malusAt(Point point) {
        SearchNode node = fitsHeight(point.blockY()) ? accepted(node(point)) : null;
        return node == null ? -1 : (float) node.malus;
    }

    final SearchNode node(Point point) {
        return node(point.blockX(), point.blockY(), point.blockZ());
    }

    final SearchNode node(int x, int y, int z) {
        SearchNode node = nodes.getOrCreate(x, y, z);
        if (node.malus == Double.NEGATIVE_INFINITY) {
            node.malus = 0;
        }
        return node;
    }

    @Override
    final boolean relaxable(SearchNode neighbor) {
        return !combinedInfluence(neighbor).blocked();
    }

    @Override
    final float costMalus(SearchNode neighbor) {
        return (float) Math.max(0, neighbor.malus + combinedInfluence(neighbor).costDelta());
    }

    @Override
    final float edgeCost(SearchNode from, SearchNode to) {
        int dx = to.x - from.x;
        int dy = to.y - from.y;
        int dz = to.z - from.z;
        int distSq = dx * dx + dy * dy + dz * dz;
        return distSq <= 3 ? UNIT_STEP_COST[distSq] : (float) Math.sqrt(distSq);
    }

    @Override
    final boolean exceedsPathLength(
            SearchNode start, SearchNode current, double maxPathLength) {
        return distance(current, start) >= maxPathLength;
    }

    @Override
    final PathNode waypoint(SearchNode node, PathNode previous) {
        Point waypoint = movementPoint(node);
        return new PathNode(waypoint.x(), waypoint.y(), waypoint.z(),
                movement(node), node.x, node.y, node.z);
    }

    private Point movementPoint(SearchNode node) {
        return new Vec(node.x + width * 0.5, node.y, node.z + depth * 0.5);
    }

    private static float distance(SearchNode a, SearchNode b) {
        float x = b.x - a.x;
        float y = b.y - a.y;
        float z = b.z - a.z;
        return (float) Math.sqrt(x * x + y * y + z * z);
    }
}

package ca.atlasengine.pathfinding.internal.search;

import ca.atlasengine.pathfinding.influence.InfluenceResult;
import ca.atlasengine.pathfinding.influence.NavigationInfluence;
import ca.atlasengine.pathfinding.internal.Footprint;
import ca.atlasengine.pathfinding.profile.GroundCapabilities;
import ca.atlasengine.pathfinding.result.PathNode;
import ca.atlasengine.pathfinding.search.EntityTraversalState;
import ca.atlasengine.pathfinding.search.NavigationRequest;
import ca.atlasengine.pathfinding.search.SearchControl;
import ca.atlasengine.pathfinding.terrain.BlockTraversalData;
import ca.atlasengine.pathfinding.terrain.MobTraversalProfile;
import ca.atlasengine.pathfinding.terrain.TerrainType;
import net.minestom.server.collision.BoundingBox;
import net.minestom.server.coordinate.Point;
import net.minestom.server.coordinate.Vec;
import net.minestom.server.instance.block.Block;

import java.util.ArrayList;
import java.util.List;

/**
 * Integer-grid evaluator for collision-aware ground movement.
 *
 * <p>This class owns the cell store and the neighbour scan: which directions
 * are tried, and which of the resulting candidates survive as edges. Each
 * further concern is a collaborator, because each answers a question that can
 * be asked — and tested — without the others:</p>
 *
 * <ul>
 *   <li>{@link StartCellResolver} — where a search begins.</li>
 *   <li>{@link ClearanceProbe} — whether a box fits, statically or swept.</li>
 *   <li>{@link GroundEdges} — which cell a step actually arrives in.</li>
 *   <li>{@link RouteAssembler} — the settled chain as follower waypoints.</li>
 *   <li>{@link ClimbSupport}, {@link PlatformJumpSupport} — opt-in edges.</li>
 * </ul>
 *
 * <p>Collision-floor heights are deliberately not graph coordinates: they are
 * used only when deciding whether a step is legal and when projecting a node
 * to a movement-control waypoint.</p>
 */
class GroundNodeEvaluator extends NodeEvaluator {
    private static final float SQRT_2 = (float) Math.sqrt(2.0);
    private static final float SQRT_3 = (float) Math.sqrt(3.0);
    private static final float[] UNIT_STEP_COST = {0.0F, 1.0F, SQRT_2, SQRT_3};

    static final Direction[] CARDINAL = {
            new Direction(0, -1), new Direction(1, 0),
            new Direction(0, 1), new Direction(-1, 0)
    };

    final Block.Getter blocks;
    /**
     * Clearance view of {@link #blocks}. Terrain classification keeps reading
     * the raw states, because an openable block is only routable while its
     * own state still says which family it belongs to.
     */
    final Block.Getter collisionBlocks;
    final Point startPosition;
    final BoundingBox box;
    final int width, depth;
    final GroundHazards hazards;
    final MobTraversalProfile profile;
    final GroundCapabilities capabilities;
    final List<NavigationInfluence> influences;
    final EntityTraversalState entityState;
    final SearchControl control;
    final int minY;
    final int maxY;
    private final int maxStepHeight;

    private final CoordinateNodeMap nodes;
    private final List<SearchNode> neighbors = new ArrayList<>(16);
    private final SearchNode[] cardinalNeighbors =
            new SearchNode[CARDINAL.length];

    private final ClearanceProbe clearance;
    private final StartCellResolver startCells;
    private final GroundEdges edges;
    private final RouteAssembler routes;
    private final ClimbSupport climb;
    private final PlatformJumpSupport platformJump;

    private SearchNode expanding;
    private int expandingStepHeight;
    private int lastExaminedNeighbors;

    GroundNodeEvaluator(NavigationRequest request, MobTraversalProfile profile, SearchControl control) {
        this.blocks = request.blocks();
        this.profile = profile.withMemoizedClassification();
        this.collisionBlocks = this.profile.collisionView(blocks);
        this.startPosition = request.start();
        this.box = request.boundingBox();
        this.width = Footprint.width(box);
        this.depth = Footprint.depth(box);
        this.capabilities = request.profile().groundCapabilities();
        this.influences = NavigationInfluence.forSearch(request.influences());
        this.entityState = request.entityState();
        this.minY = entityState.minBuildHeight();
        this.maxY = entityState.maxBuildHeight();
        this.maxStepHeight = (int) Math.ceil(Math.max(1, capabilities.maxStepHeight()));
        double targetDistance = startPosition.distance(request.target());
        this.hazards = new GroundHazards(minY, maxY, startPosition.blockY());
        this.control = control;
        int estimated = Math.max(256, (int) Math.min(4096.0, targetDistance * 4.0));
        this.nodes = new CoordinateNodeMap(estimated);

        boolean opensBlocks = this.profile.canPassDoors()
                && this.profile.blockManipulation().enabled();
        this.clearance = new ClearanceProbe(this, opensBlocks);
        this.startCells = new StartCellResolver(this);
        this.edges = new GroundEdges(this, clearance, capabilities);
        this.climb = new ClimbSupport(this, capabilities.climbables());
        this.platformJump = new PlatformJumpSupport(
                this, capabilities.platformJump());
        this.routes = new RouteAssembler(this, climb);
    }

    boolean isAmphibious() {
        return false;
    }

    @Override
    SearchNode getStart() {
        return startCells.resolve();
    }

    static boolean isWater(Block block) {
        return BlockTraversalData.hasWaterFluid(block);
    }

    @Override
    int lastExaminedNeighbors() {
        return lastExaminedNeighbors;
    }

    void countExamined() {
        lastExaminedNeighbors++;
    }

    @Override
    float edgeCost(SearchNode from, SearchNode to) {
        int dx = to.x - from.x;
        int dz = to.z - from.z;
        if ((dx < -1 || dx > 1 || dz < -1 || dz > 1)
                && capabilities.platformJump().enabled()) {
            return platformJump.arcLength(dx, to.y - from.y, dz);
        }
        int horSq = dx * dx + dz * dz;
        if (capabilities.horizontalEdgeCost()) {
            return horSq <= 2 ? UNIT_STEP_COST[horSq] : (float) Math.sqrt(horSq);
        }
        int dy = to.y - from.y;
        if (dy == 0) {
            return horSq <= 2 ? UNIT_STEP_COST[horSq] : (float) Math.sqrt(horSq);
        }
        if (horSq == 0 && capabilities.climbables().enabled()) {
            return (float) (Math.abs(dy)
                    * capabilities.climbables().verticalCostMultiplier());
        }
        int distSq = horSq + dy * dy;
        return distSq <= 3 ? UNIT_STEP_COST[distSq] : (float) Math.sqrt(distSq);
    }

    @Override
    boolean exceedsPathLength(
            SearchNode start, SearchNode current, double maxPathLength) {
        return distance(start, current) >= maxPathLength
                || current.routeLength >= maxPathLength;
    }

    @Override
    List<SearchNode> getNeighbors(SearchNode current) {
        lastExaminedNeighbors = capabilities.allowDiagonal() ? 8 : 4;
        expanding = current;
        expandingStepHeight = -1;
        double floor = floorLevel(current);
        boolean onClimbable = climb.onClimbable(current);
        neighbors.clear();
        scanSides(current, floor, onClimbable, cardinalNeighbors, neighbors);
        if (capabilities.allowDiagonal()) {
            scanCorners(current, floor, cardinalNeighbors, neighbors);
        }
        addVerticalNeighbors(current, neighbors, floor);
        climb.addNeighbors(current, onClimbable, neighbors);
        platformJump.addNeighbors(current, neighbors);
        return neighbors;
    }

    /**
     * How much upward reach the currently expanding node has, resolved lazily
     * only when a neighbor actually needs to step up. Honey holds a mob down,
     * and a blocked cell overhead leaves nowhere to rise into.
     */
    int currentStepHeight() {
        if (expandingStepHeight < 0) {
            if (expanding.type == TerrainType.STICKY_HONEY) {
                expandingStepHeight = 0;
            } else {
                boolean headRoom = profile.malus(
                        type(expanding.x, expanding.y + 1, expanding.z)) >= 0;
                // A fractional rise can occupy the block above the obstruction (for
                // example a full block topped by a lower slab). Probe every cell the
                // configured height can reach; GroundEdges still rejects candidates
                // whose measured collision floor exceeds the exact decimal limit.
                expandingStepHeight = headRoom ? maxStepHeight : 0;
            }
        }
        return expandingStepHeight;
    }

    private void scanSides(
            SearchNode current, double floor, boolean onClimbable,
            SearchNode[] sides, List<SearchNode> output) {
        for (int index = 0; index < CARDINAL.length; index++) {
            Direction heading = CARDINAL[index];
            SearchNode candidate = findAccepted(
                    current.x + heading.x(), current.y,
                    current.z + heading.z(), GroundEdges.LAZY_JUMP, floor,
                    heading, current.type);
            candidate = climb.adjustCardinal(
                    candidate, current, heading, onClimbable);
            sides[index] = candidate;
            if (validCardinal(candidate, current)) output.add(candidate);
        }
    }

    /**
     * Diagonals are gated on both adjoining cardinals, so a mob never clips a
     * corner it could not walk around in two moves.
     */
    private void scanCorners(
            SearchNode current, double floor, SearchNode[] sides,
            List<SearchNode> output) {
        for (int first = 0; first < sides.length; first++) {
            int second = (first + 1) % sides.length;
            if (!validDiagonalCardinals(
                    current, sides[first], sides[second])) continue;
            Direction a = CARDINAL[first];
            Direction b = CARDINAL[second];
            int dx = current.x + a.x() + b.x();
            int dz = current.z + a.z() + b.z();
            SearchNode existing = nodes.get(dx, current.y, dz);
            if (existing != null && existing.settled && existing.malus >= 0
                    && !existing.hardBlocked && existing.classifiedType != null
                    && existing.type == existing.classifiedType
                    && edges.standableSurface(existing.classifiedType)) {
                continue;
            }
            SearchNode candidate = findAccepted(
                    dx, current.y, dz, GroundEdges.LAZY_JUMP, floor,
                    a, current.type);
            if (validDiagonal(candidate)
                    && !clearance.swungPanelBlocks(current, candidate, sides[first], sides[second])) {
                output.add(candidate);
            }
        }
    }

    /** Overridden where a movement model adds vertical edges. */
    void addVerticalNeighbors(SearchNode current, List<SearchNode> result,
                              double floor) {
    }

    SearchNode findAccepted(int x, int y, int z, int jumpSize,
                            double sourceFloor, Direction direction,
                            TerrainType sourceType) {
        return edges.resolve(
                x, y, z, jumpSize, sourceFloor, direction, sourceType);
    }

    boolean validCardinal(SearchNode node, SearchNode current) {
        return node != null && !node.settled && !node.hardBlocked
                && (node.malus >= 0 || current.malus < 0)
                && !clearance.swungPanelBlocks(current, node);
    }

    private boolean validDiagonalCardinals(SearchNode current,
                                           SearchNode first, SearchNode second) {
        if (first == null || second == null || first.hardBlocked || second.hardBlocked
                || first.y > current.y || second.y > current.y
                || first.type == TerrainType.WALKABLE_DOOR
                || second.type == TerrainType.WALKABLE_DOOR) return false;
        if (Math.max(box.width(), box.depth()) > 1
                && (first.malus > 0 || second.malus > 0)) {
            return false;
        }
        return diagonalSide(current, first, second)
                && diagonalSide(current, second, first);
    }

    /**
     * A side is passable if it is below the current cell, enterable, or one of
     * a pair of fence posts a mob is slim enough to slip between.
     */
    private boolean diagonalSide(SearchNode current, SearchNode side,
                                 SearchNode other) {
        return side.y < current.y || side.malus >= 0
                || (side.type == TerrainType.FENCE
                && other.type == TerrainType.FENCE
                && Math.max(box.width(), box.depth()) < 0.5);
    }

    private static boolean validDiagonal(SearchNode diagonal) {
        return diagonal != null && !diagonal.settled && !diagonal.hardBlocked
                && diagonal.type != TerrainType.WALKABLE_DOOR
                && diagonal.malus >= 0;
    }

    /**
     * The cell with its cost resolved: baseline terrain cost, then every
     * influence layered on top. A blocking influence latches on the node, so a
     * cell refused once is not re-evaluated by later expansions.
     */
    SearchNode accepted(SearchNode node) {
        int x = node.x, y = node.y, z = node.z;
        double lower = y + box.relativeStart().y();
        double upper = y + box.relativeEnd().y();
        boolean outside = lower < minY || upper > maxY + 1.0;
        // Only a partial support surface in the highest usable block needs an
        // exact collision-floor read. Ordinary nodes stay on the cheap path.
        if (!outside && upper > maxY) {
            double floor = floorLevel(node);
            outside = floor + box.relativeEnd().y() > maxY + 1.0;
        }
        if (outside) {
            node.type = TerrainType.BLOCKED;
            node.hardBlocked = true;
            node.malus = -1;
            return node;
        }
        TerrainType type = type(node);
        node.type = type;
        double malus = profile.malus(type);
        if (malus >= 0 && !influences.isEmpty()) {
            if (Double.isNaN(node.influencedGroundMalus)) {
                node.influencedGroundMalus = groundInfluenceCost(node, malus);
            }
            malus = node.influencedGroundMalus;
        }
        node.malus = Math.max(node.malus, malus);
        return node;
    }

    private double groundInfluenceCost(SearchNode node, double malus) {
        Point projected = new Vec(node.x + width * 0.5, floorLevel(node),
                node.z + depth * 0.5);
        for (NavigationInfluence influence : influences) {
            InfluenceResult result = influence.evaluate(blocks, projected, box, control);
            if (result.blocked()) {
                node.hardBlocked = true;
                return -1;
            }
            malus += result.costDelta();
        }
        return Math.max(0, malus);
    }

    SearchNode getNode(int x, int y, int z) {
        return nodes.get(x, y, z);
    }

    SearchNode node(int x, int y, int z) {
        return nodes.getOrCreate(x, y, z);
    }

    /** Classification is immutable per cell, so it is cached on the node. */
    TerrainType type(int x, int y, int z) {
        return type(node(x, y, z));
    }

    TerrainType type(SearchNode node) {
        if (node.classifiedType == null) {
            node.classifiedType = classifyNode(node, null, null);
        }
        return node.classifiedType;
    }

    TerrainType typeWithBlocks(SearchNode node, Block bodyBlock, Block supportBelow) {
        if (node.classifiedType == null) {
            node.classifiedType = classifyNode(node, bodyBlock, supportBelow);
        }
        return node.classifiedType;
    }

    TerrainType classifyNode(SearchNode node, Block bodyBlock, Block supportBelow) {
        if (isAmphibious()) {
            return classifyAmphibiousNode(node, bodyBlock, supportBelow);
        }
        if (node.y + box.relativeStart().y() < minY
                || node.y + box.relativeEnd().y() > maxY + 1.0) {
            return TerrainType.BLOCKED;
        }
        return GroundTerrain.classifyNode(
                blocks, node, box, profile, false, control, hazards, bodyBlock, supportBelow);
    }

    TerrainType classifyAmphibiousNode(SearchNode node, Block bodyBlock, Block supportBelow) {
        return classify(node.x, node.y, node.z);
    }

    TerrainType classify(int x, int y, int z) {
        if (y + box.relativeStart().y() < minY
                || y + box.relativeEnd().y() > maxY + 1.0) {
            return TerrainType.BLOCKED;
        }
        return GroundTerrain.classify(blocks, x, y, z, box, profile, false, control, hazards);
    }

    TerrainType classifyAmphibious(int x, int y, int z) {
        return GroundTerrain.classify(blocks, x, y, z, box, profile, true, control, hazards);
    }

    double floorLevel(int x, int y, int z) {
        return floorLevel(node(x, y, z));
    }

    /** Highest supporting surface under this body, shared by edge checks and waypoints. */
    double floorLevel(SearchNode anchor) {
        if (Double.isNaN(anchor.floor)) {
            anchor.floor = GroundTerrain.floorLevel(blocks, anchor.x, anchor.y, anchor.z,
                    width, depth, profile.canFloat() || isAmphibious());
        }
        return anchor.floor;
    }

    /**
     * The height a follower is steered to. A climb waypoint sits at the cell
     * itself, and a cell with nothing beneath it keeps its own height rather
     * than projecting onto a floor that is not there.
     */
    double waypointY(int x, int y, int z) {
        if (climb.anchoredAt(x, y, z)) return y;
        Block below = blocks.getBlock(
                x, y - 1, z, Block.Getter.Condition.TYPE);
        if (below.air() && width == 1 && depth == 1) return y;
        double floor = floorLevel(x, y, z);
        return below.air() && floor == y - 1.0 ? y : floor;
    }

    boolean interrupted() {
        return control.interrupted();
    }

    @Override
    PathNode waypoint(SearchNode node, PathNode previous) {
        return routes.waypoint(node, previous);
    }

    private static double distance(SearchNode a, SearchNode b) {
        return Math.sqrt((double) (a.x - b.x) * (a.x - b.x)
                + (double) (a.y - b.y) * (a.y - b.y)
                + (double) (a.z - b.z) * (a.z - b.z));
    }

    record Direction(int x, int z) {
    }
}

package ca.atlasengine.pathfinding.internal.search;

import ca.atlasengine.pathfinding.influence.InfluenceResult;
import ca.atlasengine.pathfinding.influence.NavigationInfluence;
import ca.atlasengine.pathfinding.internal.Footprint;
import ca.atlasengine.pathfinding.internal.influence.Influences;
import ca.atlasengine.pathfinding.internal.terrain.MemoizedTerrainClassification;
import ca.atlasengine.pathfinding.internal.terrain.OpenedBlocks;
import ca.atlasengine.pathfinding.profile.NavigationProfile;
import ca.atlasengine.pathfinding.result.PathNode;
import ca.atlasengine.pathfinding.search.EntityTraversalState;
import ca.atlasengine.pathfinding.search.NavigationRequest;
import ca.atlasengine.pathfinding.search.SearchControl;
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
 * <p>This class owns the cell store, the neighbour scan (which directions are
 * tried, and which of the resulting candidates survive as edges) and the
 * projection of settled cells onto follower waypoints. Each further concern is
 * a collaborator, because each answers a question that can be asked — and
 * tested — without the others:</p>
 *
 * <ul>
 *   <li>{@link StartCellResolver} — where a search begins.</li>
 *   <li>{@link ClearanceProbe} — whether a box fits, statically or swept.</li>
 *   <li>{@link GroundEdges} — which cell a step actually arrives in.</li>
 *   <li>{@link ClimbSupport}, {@link PlatformJumpSupport} — opt-in edges.</li>
 * </ul>
 *
 * <p>Collision-floor heights are deliberately not graph coordinates: they are
 * used only when deciding whether a step is legal and when projecting a node
 * to a movement-control waypoint.</p>
 */
class GroundNodeEvaluator extends NodeEvaluator {
    /** Height slack below which two waypoints count as level. */
    private static final double LEVEL_EPSILON = 1.0e-7;

    static final Direction[] CARDINAL = {
            new Direction(0, -1), new Direction(1, 0), new Direction(0, 1), new Direction(-1, 0)
    };
    /** The corner between each cardinal and the next. */
    private static final Direction[] DIAGONAL = {
            new Direction(1, -1), new Direction(1, 1), new Direction(-1, 1), new Direction(-1, -1)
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
    final NavigationProfile profile;
    final NavigationProfile capabilities;
    final List<NavigationInfluence> influences;
    final EntityTraversalState entityState;
    final SearchControl control;
    final int minY, maxY;
    final GroundEdges edges;
    private final int maxStepHeight;

    private final CoordinateNodeMap nodes;
    private final List<SearchNode> neighbors = new ArrayList<>(16);
    private final SearchNode[] sides = new SearchNode[CARDINAL.length];

    private final ClearanceProbe clearance;
    private final StartCellResolver startCells;
    private final ClimbSupport climb;
    private final PlatformJumpSupport platformJump;

    private SearchNode expanding;
    private int expandingStepHeight;
    private int lastExaminedNeighbors;

    GroundNodeEvaluator(NavigationRequest request, NavigationProfile profile, SearchControl control) {
        this.blocks = request.blocks();
        this.profile = MemoizedTerrainClassification.memoizing(profile);
        this.collisionBlocks = OpenedBlocks.forClearance(this.profile, blocks);
        this.startPosition = request.start();
        this.box = request.boundingBox();
        this.width = Footprint.width(box);
        this.depth = Footprint.depth(box);
        this.capabilities = request.profile();
        this.influences = Influences.forSearch(request.influences());
        this.entityState = request.entityState();
        this.minY = entityState.minBuildHeight();
        this.maxY = entityState.maxBuildHeight();
        this.maxStepHeight = (int) Math.ceil(Math.max(1, capabilities.maxStepHeight()));
        this.hazards = new GroundHazards(minY, maxY, startPosition.blockY());
        this.control = control;
        double targetDistance = startPosition.distance(request.target());
        this.nodes = new CoordinateNodeMap(Math.max(256, (int) Math.min(4096.0, targetDistance * 4.0)));

        this.clearance = new ClearanceProbe(this);
        this.startCells = new StartCellResolver(this);
        this.edges = new GroundEdges(this, clearance, capabilities);
        this.climb = new ClimbSupport(this, capabilities.climbables());
        this.platformJump = new PlatformJumpSupport(this, capabilities.platformJump());
    }

    boolean isAmphibious() {
        return false;
    }

    @Override
    SearchNode getStart() {
        return startCells.resolve();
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
        int dy = to.y - from.y;
        int dz = to.z - from.z;
        if ((Math.abs(dx) > 1 || Math.abs(dz) > 1) && capabilities.platformJump().enabled()) {
            return platformJump.arcLength(dx, dy, dz);
        }
        int horizontalSquared = dx * dx + dz * dz;
        if (dy == 0 || capabilities.horizontalEdgeCost()) return stepLength(horizontalSquared);
        if (horizontalSquared == 0 && capabilities.climbables().enabled()) {
            return (float) (Math.abs(dy) * capabilities.climbables().verticalCostMultiplier());
        }
        return stepLength(horizontalSquared + dy * dy);
    }

    @Override
    boolean exceedsPathLength(SearchNode start, SearchNode current, double maxPathLength) {
        double dx = start.x - current.x;
        double dy = start.y - current.y;
        double dz = start.z - current.z;
        return Math.sqrt(dx * dx + dy * dy + dz * dz) >= maxPathLength
                || current.routeLength >= maxPathLength;
    }

    @Override
    List<SearchNode> getNeighbors(SearchNode current) {
        lastExaminedNeighbors = capabilities.allowDiagonal() ? 8 : 4;
        expanding = current;
        expandingStepHeight = -1;
        // Where the body rests, which a carpet or a closed trapdoor puts above the floor.
        double floor = floorLevel(current) + current.rise;
        boolean onClimbable = climb.onClimbable(current);
        neighbors.clear();
        scanSides(current, floor, onClimbable);
        if (capabilities.allowDiagonal()) scanCorners(current, floor);
        addVerticalNeighbors(current, neighbors, floor);
        climb.addNeighbors(current, onClimbable, neighbors);
        platformJump.addNeighbors(current, neighbors);
        return neighbors;
    }

    /**
     * How much upward reach the currently expanding node has, resolved lazily
     * only when a neighbor actually needs to step up. Honey holds a mob down,
     * and a blocked cell overhead leaves nowhere to rise into.
     *
     * <p>A fractional rise can occupy the block above the obstruction (for
     * example a full block topped by a lower slab), so every cell the
     * configured height can reach is probed; {@link GroundEdges} still rejects
     * candidates whose measured collision floor exceeds the exact limit.</p>
     */
    int currentStepHeight() {
        if (expandingStepHeight < 0) {
            boolean canRise = expanding.type != TerrainType.STICKY_HONEY
                    && profile.terrainCost(type(expanding.x, expanding.y + 1, expanding.z)) >= 0;
            expandingStepHeight = canRise ? maxStepHeight : 0;
        }
        return expandingStepHeight;
    }

    private void scanSides(SearchNode current, double floor, boolean onClimbable) {
        for (int index = 0; index < CARDINAL.length; index++) {
            Direction heading = CARDINAL[index];
            SearchNode candidate = edges.resolve(current.x + heading.x(), current.y, current.z + heading.z(),
                    GroundEdges.LAZY_JUMP, floor, heading, current.type);
            candidate = climb.adjustCardinal(candidate, current, heading, onClimbable);
            sides[index] = candidate;
            if (validCardinal(candidate, current)) neighbors.add(candidate);
        }
    }

    /**
     * Diagonals are gated on both adjoining cardinals, so a mob never clips a
     * corner it could not walk around in two moves.
     */
    private void scanCorners(SearchNode current, double floor) {
        for (int first = 0; first < sides.length; first++) {
            int second = (first + 1) % sides.length;
            if (!validDiagonalCardinals(current, sides[first], sides[second])) continue;
            Direction a = CARDINAL[first];
            Direction b = CARDINAL[second];
            int x = current.x + a.x() + b.x();
            int z = current.z + a.z() + b.z();
            SearchNode existing = nodes.get(x, current.y, z);
            if (existing != null && edges.settledOnSurface(existing)) continue;
            // The heading names the cell being left, which is where a jump needs its head room.
            SearchNode candidate = edges.resolve(
                    x, current.y, z, GroundEdges.LAZY_JUMP, floor, DIAGONAL[first], current.type);
            // A jump is made against the face of what is jumped onto. Across a
            // corner there is no face, and with a drop on either side of it
            // the body slides off into that instead of rising.
            if (validDiagonal(candidate)
                    && (floorLevel(candidate) + candidate.rise - floor <= GroundTerrain.STEP_HEIGHT
                    || floorLevel(sides[first]) >= floor - GroundTerrain.STEP_HEIGHT
                    && floorLevel(sides[second]) >= floor - GroundTerrain.STEP_HEIGHT)
                    && clearance.cornerClear(current, candidate)
                    && !clearance.swungPanelBlocks(current, candidate, sides[first], sides[second])) {
                neighbors.add(candidate);
            }
        }
    }

    /** Overridden where a movement model adds vertical edges. */
    void addVerticalNeighbors(SearchNode current, List<SearchNode> result, double floor) {
    }

    boolean validCardinal(SearchNode node, SearchNode current) {
        return node != null && !node.settled && !node.hardBlocked
                && (node.malus >= 0 || current.malus < 0)
                && !clearance.swungPanelBlocks(current, node, null, null);
    }

    private boolean validDiagonalCardinals(SearchNode current, SearchNode first, SearchNode second) {
        if (first == null || second == null || first.hardBlocked || second.hardBlocked
                || first.y > current.y || second.y > current.y
                || first.type == TerrainType.WALKABLE_DOOR
                || second.type == TerrainType.WALKABLE_DOOR) return false;
        if (Math.max(box.width(), box.depth()) > 1 && (first.malus > 0 || second.malus > 0)) return false;
        return diagonalSide(current, first, second) && diagonalSide(current, second, first);
    }

    /**
     * A side is passable if it is below the current cell, enterable, or one of
     * a pair of fence posts a mob is slim enough to slip between.
     */
    private boolean diagonalSide(SearchNode current, SearchNode side, SearchNode other) {
        return side.y < current.y || side.malus >= 0
                || (side.type == TerrainType.FENCE && other.type == TerrainType.FENCE
                && Math.max(box.width(), box.depth()) < 0.5);
    }

    private static boolean validDiagonal(SearchNode diagonal) {
        return diagonal != null && !diagonal.settled && !diagonal.hardBlocked
                && diagonal.type != TerrainType.WALKABLE_DOOR && diagonal.malus >= 0;
    }

    private boolean outsideBuildHeight(SearchNode node) {
        return node.y + box.minY() < minY || node.y + box.maxY() > maxY + 1.0;
    }

    /**
     * The cell with its cost resolved: baseline terrain cost, then every
     * influence layered on top. A blocking influence latches on the node, so a
     * cell refused once is not re-evaluated by later expansions.
     */
    SearchNode accepted(SearchNode node) {
        // Only a partial support surface in the highest usable block needs an
        // exact collision-floor read. Ordinary nodes stay on the cheap path.
        if (outsideBuildHeight(node) || node.y + box.maxY() > maxY
                && floorLevel(node) + box.maxY() > maxY + 1.0) {
            node.type = TerrainType.BLOCKED;
            node.hardBlocked = true;
            node.malus = -1;
            return node;
        }
        TerrainType type = type(node);
        node.type = type;
        double malus = profile.terrainCost(type);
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
        Point projected = new Vec(node.x + width * 0.5, floorLevel(node), node.z + depth * 0.5);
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

    TerrainType type(int x, int y, int z) {
        return type(node(x, y, z), null, null);
    }

    TerrainType type(SearchNode node) {
        return type(node, null, null);
    }

    /**
     * Classification is immutable per cell, so it is cached on the node. The
     * blocks are the cell's own and the one beneath it when the caller has
     * already read them, or null.
     */
    TerrainType type(SearchNode node, Block bodyBlock, Block supportBelow) {
        if (node.classifiedType == null) node.classifiedType = classify(node, bodyBlock, supportBelow);
        return node.classifiedType;
    }

    TerrainType classify(SearchNode node, Block bodyBlock, Block supportBelow) {
        if (outsideBuildHeight(node)) return TerrainType.BLOCKED;
        return GroundTerrain.classify(blocks, node.x, node.y, node.z, box, profile, false,
                capabilities.climbables().enabled(), control, hazards, bodyBlock, supportBelow, node);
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
        Block below = blocks.getBlock(x, y - 1, z, Block.Getter.Condition.TYPE);
        if (below.air() && width == 1 && depth == 1) return y;
        double floor = floorLevel(x, y, z);
        return below.air() && floor == y - 1.0 ? y : floor;
    }

    boolean interrupted() {
        return control.interrupted();
    }

    /** Projects a graph cell onto the collision floor and labels the move that entered it. */
    @Override
    PathNode waypoint(SearchNode cell, PathNode previous) {
        Point point = climb.waypoint(cell.x, cell.y, cell.z);
        return new PathNode(point.x(), point.y(), point.z(), movement(cell, previous, point.y()),
                cell.x, cell.y, cell.z);
    }

    private PathNode.Movement movement(SearchNode cell, PathNode previous, double floor) {
        // Only a platform jump crosses more than one cell, and it stays a jump
        // whatever stands in the cells it leaves or lands in.
        if (previous != null
                && (Math.abs(cell.x - previous.graphX()) > 1 || Math.abs(cell.z - previous.graphZ()) > 1)) {
            return PathNode.Movement.JUMP;
        }
        if (climb.isClimbMove(cell)) return PathNode.Movement.CLIMB;
        if (isAmphibious() && type(cell) == TerrainType.WATER) return PathNode.Movement.SWIM;
        if (previous == null) return PathNode.Movement.WALK;
        if (floor > previous.y() + LEVEL_EPSILON) return PathNode.Movement.STEP_UP;
        if (floor < previous.y() - LEVEL_EPSILON) return PathNode.Movement.FALL;
        return PathNode.Movement.WALK;
    }

    record Direction(int x, int z) {
    }
}

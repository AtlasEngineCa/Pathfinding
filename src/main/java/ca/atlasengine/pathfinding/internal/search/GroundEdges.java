package ca.atlasengine.pathfinding.internal.search;

import ca.atlasengine.pathfinding.profile.GroundCapabilities;
import ca.atlasengine.pathfinding.terrain.BlockTraversalData;
import ca.atlasengine.pathfinding.terrain.TerrainCosts;
import ca.atlasengine.pathfinding.terrain.TerrainType;
import net.minestom.server.collision.BoundingBox;
import net.minestom.server.coordinate.Point;
import net.minestom.server.coordinate.Vec;
import net.minestom.server.instance.block.Block;

/**
 * Decides which cell an entity actually arrives in when it moves one step in a
 * given direction — which is rarely the cell that was asked for.
 *
 * <p>Walking at a cell is a request, not an outcome. The cell may be enterable
 * as-is, or reachable only by stepping up onto it, or empty so the entity
 * falls through to whatever is below, or water it sinks through, or a barrier
 * it stops against. Each case resolves to a different node, and the order they
 * are tried in is the movement policy: a stable surface wins outright, a step
 * up is preferred to a fall, and settling is the last resort.</p>
 */
final class GroundEdges {
    /**
     * Default jump reach when a profile does not raise it. A step is a legal
     * move up to the taller of this and the profile's own step height. The
     * follower's jump peaks 1.15 blocks up and has to stay above the landing
     * long enough to get over it, which a block with a carpet on it allows
     * and an eighth of a block more does not.
     */
    private static final double DEFAULT_JUMP_HEIGHT = 1.0635;

    /**
     * How far a clearance probe is held off the surfaces that define it. The
     * jump-corridor box runs from the takeoff floor to the landing head
     * height; without this margin it would register the very floor it stands
     * on and the ceiling it is measured against. The ceiling gets twice the
     * margin because the floor below it has already consumed one.
     */
    private static final double SURFACE_EPSILON = 0.001;

    static final int LAZY_JUMP = -1;

    private final GroundNodeEvaluator evaluator;
    private final ClearanceProbe clearance;
    private final GroundCapabilities capabilities;
    private final BoundingBox box;
    private final double jumpHeight;
    private final boolean singleColumn;
    private final boolean floats;

    GroundEdges(GroundNodeEvaluator evaluator, ClearanceProbe clearance, GroundCapabilities capabilities) {
        this.evaluator = evaluator;
        this.clearance = clearance;
        this.capabilities = capabilities;
        this.box = evaluator.box;
        this.jumpHeight = Math.max(DEFAULT_JUMP_HEIGHT, capabilities.maxStepHeight());
        this.singleColumn = evaluator.width == 1 && evaluator.depth == 1;
        this.floats = evaluator.profile.canFloat() || evaluator.isAmphibious();
    }

    /**
     * The node reached by stepping toward {@code (x, y, z)}, or {@code null}
     * if the move is not available at all.
     *
     * @param jumpSize    remaining upward steps this move may still spend, or
     *                    {@link #LAZY_JUMP} to resolve lazily from the evaluator
     * @param sourceFloor collision-floor height of the cell being left
     */
    SearchNode resolve(int x, int y, int z, int jumpSize, double sourceFloor,
                       GroundNodeEvaluator.Direction direction, TerrainType sourceType) {
        SearchNode cell = evaluator.node(x, y, z);
        Block bodyBlock = null;
        Block supportBelow = null;
        // A single column's floor needs the same two blocks its classification
        // reads next, so they are fetched once here and handed on.
        if (Double.isNaN(cell.floor) && singleColumn) {
            if (floats) bodyBlock = evaluator.blocks.getBlock(x, y, z, Block.Getter.Condition.TYPE);
            if (bodyBlock != null && BlockTraversalData.hasWaterFluid(bodyBlock)) {
                cell.floor = y + 0.5;
            } else {
                supportBelow = evaluator.blocks.getBlock(x, y - 1, z, Block.Getter.Condition.TYPE);
                cell.floor = y - 1 + GroundTerrain.supportTop(supportBelow);
            }
        }
        if (evaluator.floorLevel(cell) - sourceFloor > jumpHeight) return null;
        // A settled cell takes no new edge, so whether this one has the head
        // room for it is never asked: it is only here to gate a diagonal.
        if (settledOnSurface(cell) && !ClearanceProbe.partialBarrier(sourceType)) return cell;

        TerrainType targetType = evaluator.type(cell, bodyBlock, supportBelow);
        SearchNode direct = directEntry(cell, targetType, sourceType);
        if (standableSurface(targetType)) return withHeadRoom(direct, sourceFloor, direction);
        int steps = remainingStepUpBudget(targetType, direct, jumpSize);
        if (steps > 0) return stepUp(x, y, z, steps, sourceFloor, direction, sourceType);
        return withHeadRoom(settle(x, y, z, targetType, direct), sourceFloor, direction);
    }

    /** A cell the search already expanded as plain standable ground, which no re-resolution can change. */
    boolean settledOnSurface(SearchNode cell) {
        return cell.settled && cell.malus >= 0 && !cell.hardBlocked
                && cell.classifiedType != null && cell.type == cell.classifiedType
                && standableSurface(cell.classifiedType);
    }

    /** The cell as-is, if the profile may occupy it and can get there. */
    private SearchNode directEntry(SearchNode cell, TerrainType targetType, TerrainType sourceType) {
        if (evaluator.profile.malus(targetType) < 0) return null;
        SearchNode candidate = evaluator.accepted(cell);
        // Leaving a partial barrier is the one case a per-cell type cannot
        // answer, because the barrier is inside the cell being left.
        if (ClearanceProbe.partialBarrier(sourceType) && candidate.malus >= 0
                && !clearance.reachableWithoutCollision(candidate)) return null;
        return candidate;
    }

    boolean standableSurface(TerrainType type) {
        return type == TerrainType.WALKABLE
                || (evaluator.isAmphibious() && type == TerrainType.WATER);
    }

    /**
     * Whether to spend an upward step here. Only worth trying when the cell is
     * not already enterable and the obstruction is one a mob can actually
     * mount — a fence is climbable only by profiles that say so, and the rest
     * are surfaces that give way underfoot rather than support a step.
     */
    private int remainingStepUpBudget(TerrainType type, SearchNode direct, int remainingSteps) {
        if (remainingSteps == 0 || direct != null && direct.malus >= 0
                || (type == TerrainType.FENCE && !evaluator.profile.canWalkOverFences())
                || type == TerrainType.UNPASSABLE_RAIL
                || type == TerrainType.TRAPDOOR
                || type == TerrainType.POWDER_SNOW) {
            return 0;
        }
        return remainingSteps < 0 ? evaluator.currentStepHeight() : remainingSteps;
    }

    /** Where the entity ends up when it neither enters nor steps up. */
    private SearchNode settle(int x, int y, int z, TerrainType type, SearchNode direct) {
        if (!floats && type == TerrainType.WATER) return sinkThroughWater(x, y, z, direct);
        if (type == TerrainType.OPEN) return fallToGround(x, y, z);
        if (ClearanceProbe.partialBarrier(type) && direct == null) return barrier(x, y, z, type);
        if (direct != null && unsupported(direct, type)) return throughPanel(fallToGround(x, y, z));
        return direct;
    }

    /**
     * Marks a landing reached by falling past a door, a trapdoor or a rail,
     * so the edge onto it is swept for that panel: the landing's own cells
     * were classified without it.
     */
    private static SearchNode throughPanel(SearchNode landing) {
        if (landing != null) landing.hasOpenable = true;
        return landing;
    }

    /**
     * Whether nothing holds a body up in a cell whose type lets it in. An
     * open door's panel or a rail is no floor, so over a drop, or over the
     * lower half of that same door, the cell is fallen through like air. A
     * closed trapdoor is a floor in its own right, and fluids carry whoever
     * is routed into them.
     */
    private boolean unsupported(SearchNode cell, TerrainType type) {
        if (type == TerrainType.WATER || type == TerrainType.LAVA
                || evaluator.floorLevel(cell) > cell.y - 1 + SURFACE_EPSILON) return false;
        for (int dx = 0; dx < evaluator.width; dx++) {
            for (int dz = 0; dz < evaluator.depth; dz++) {
                if (GroundTerrain.supportTop(evaluator.blocks.getBlock(
                        cell.x + dx, cell.y, cell.z + dz, Block.Getter.Condition.TYPE)) > 0) return false;
            }
        }
        return true;
    }

    private SearchNode stepUp(int x, int y, int z, int jumpSize, double sourceFloor,
                              GroundNodeEvaluator.Direction direction, TerrainType sourceType) {
        SearchNode above = resolve(x, y + 1, z, jumpSize - 1, sourceFloor, direction, sourceType);
        // A carpet on the block being jumped onto still leaves the jump
        // within reach, and a closed trapdoor there does not.
        if (above == null || evaluator.floorLevel(above) + above.rise - sourceFloor > jumpHeight) return null;
        if (Math.max(box.width(), box.depth()) >= 1
                || (above.type != TerrainType.OPEN && above.type != TerrainType.WALKABLE)) return above;

        // A narrow body can rise beside the obstruction, so the corridor from
        // the takeoff floor to the landing head height has to be clear too.
        double centerX = x - direction.x() + 0.5;
        double centerZ = z - direction.z() + 0.5;
        double from = evaluator.floorLevel((int) Math.floor(centerX), y + 1, (int) Math.floor(centerZ))
                + SURFACE_EPSILON;
        double to = box.height() + evaluator.floorLevel(above) - 2 * SURFACE_EPSILON;
        if (to <= from) return above;
        return clearance.occupied(new Vec(centerX, from, centerZ),
                new BoundingBox(box.width(), to - from, box.depth())) ? null : above;
    }

    /**
     * The node, unless the head meets something on the way between the two
     * heights a body rests at. A rise is made before the body moves across,
     * wherever along the move it first meets what it has to get onto, and a
     * drop only after it, so stepping onto a slab from under a lintel that
     * only just clears the head is no move at all, and neither is stepping
     * off a trapdoor under a beam the floor beyond would have cleared.
     *
     * @param sourceRest where the body rests in the cell being left
     */
    private SearchNode withHeadRoom(SearchNode node, double sourceRest, GroundNodeEvaluator.Direction direction) {
        if (node == null) return null;
        double rest = evaluator.floorLevel(node) + node.rise;
        double low = Math.min(sourceRest, rest), high = Math.max(sourceRest, rest);
        if (high - low <= SURFACE_EPSILON) return node;
        // Dropping from a floor level with its cell, the body crosses in the
        // very cells the node it leaves and the one it falls through were
        // classified by, which have answered already.
        if (rest < sourceRest && sourceRest == Math.rint(sourceRest)) return node;
        double head = low + box.height();
        double centerX = node.x + evaluator.width * 0.5, centerZ = node.z + evaluator.depth * 0.5;
        // Over the cell being left the head sweeps the whole of a rise,
        // anywhere from the middle of that cell to the face it rises against.
        double reachX = Math.max(0, 0.5 - box.width() / 2) * direction.x();
        double reachZ = Math.max(0, 0.5 - box.depth() / 2) * direction.z();
        if (rest > sourceRest && clearance.occupied(
                centerX - direction.x() + reachX / 2, head, centerZ - direction.z() + reachZ / 2,
                box.width() + Math.abs(reachX), high - low, box.depth() + Math.abs(reachZ))) return null;
        // Between two floors level with their cells that is all there is to
        // ask: the face is the cell boundary, and beyond it the body is in
        // cells the node it enters was classified by.
        if (sourceRest == Math.rint(sourceRest) && rest == Math.rint(rest)) return node;
        // Between the cells the body is level with the higher floor, never beside it.
        double clear = Math.max(head, high);
        return clearance.occupied(centerX - direction.x() * 0.5, clear, centerZ - direction.z() * 0.5,
                box.width() + Math.abs(direction.x()), high + box.height() - clear,
                box.depth() + Math.abs(direction.z())) ? null : node;
    }

    /** A non-floating entity descends until the water column ends. */
    private SearchNode sinkThroughWater(int x, int y, int z, SearchNode initialWater) {
        SearchNode best = initialWater;
        for (int currentY = y - 1; currentY > evaluator.minY; currentY--) {
            SearchNode cell = evaluator.node(x, currentY, z);
            if (evaluator.type(cell) != TerrainType.WATER) return best;
            best = evaluator.accepted(cell);
        }
        return best;
    }

    /**
     * Falls through empty cells to the first supporting one. A drop past the
     * profile's fall limit yields a blocked node rather than nothing, so the
     * cell is recorded as refused instead of being probed again by every
     * neighbouring expansion.
     */
    private SearchNode fallToGround(int x, int y, int z) {
        boolean through = false;
        for (int currentY = y - 1; currentY >= evaluator.minY; currentY--) {
            if (y - currentY > (int) capabilities.maxFallDistance()) {
                return blocked(x, currentY, z);
            }
            SearchNode cell = evaluator.node(x, currentY, z);
            TerrainType type = evaluator.type(cell);
            if (type == TerrainType.OPEN) continue;
            if (evaluator.profile.malus(type) < 0) return blocked(x, currentY, z);
            if (unsupported(cell, type)) {
                through = true;
                continue;
            }
            return through ? throughPanel(evaluator.accepted(cell)) : evaluator.accepted(cell);
        }
        return blocked(x, y, z);
    }

    /**
     * The refusal of one approach to a cell. A cell the search has not reached
     * is marked in place, which is what spares probing it again. A cell it
     * already reached by a legal edge keeps its standing, and the refusal is
     * a detached stand-in: rewriting the real node would have it expanded as
     * blocked terrain, from which every neighbour, lava included, is a way out.
     */
    private SearchNode blocked(int x, int y, int z) {
        SearchNode node = evaluator.node(x, y, z);
        if ((node.settled || node.inOpenSet()) && node.malus >= 0) {
            node = new SearchNode(x, y, z);
            node.settled = true;
        }
        node.type = TerrainType.BLOCKED;
        node.malus = -1;
        return node;
    }

    /**
     * A partial barrier the entity stops against. Pre-settled so the search
     * records the cell without ever expanding from it.
     */
    private SearchNode barrier(int x, int y, int z, TerrainType type) {
        SearchNode node = evaluator.node(x, y, z);
        node.type = type;
        node.malus = TerrainCosts.baseline(type);
        node.settled = true;
        return node;
    }
}

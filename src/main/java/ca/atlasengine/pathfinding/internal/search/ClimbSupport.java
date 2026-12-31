package ca.atlasengine.pathfinding.internal.search;

import ca.atlasengine.pathfinding.influence.InfluenceResult;
import ca.atlasengine.pathfinding.influence.NavigationInfluence;
import ca.atlasengine.pathfinding.internal.BoxCollision;
import ca.atlasengine.pathfinding.internal.terrain.BlockTraversalData;
import ca.atlasengine.pathfinding.internal.terrain.OpenedBlocks;
import ca.atlasengine.pathfinding.profile.ClimbableCapabilities;
import ca.atlasengine.pathfinding.terrain.TerrainType;
import net.minestom.server.collision.BoundingBox;
import net.minestom.server.coordinate.Point;
import net.minestom.server.coordinate.Vec;
import net.minestom.server.instance.block.Block;

import java.util.List;

/**
 * Planned climbing over tagged climbable blocks. This is an extension beyond
 * the ordinary ground graph: baseline movement leaves ladders to entity physics
 * and never emits vertical edges for them.
 */
final class ClimbSupport {
    private final GroundNodeEvaluator evaluator;
    private final ClimbableCapabilities capabilities;

    ClimbSupport(GroundNodeEvaluator evaluator, ClimbableCapabilities capabilities) {
        this.evaluator = evaluator;
        this.capabilities = capabilities;
    }

    boolean climbableAt(int x, int y, int z) {
        return BlockTraversalData.isClimbableAt(evaluator.blocks, x, y, z);
    }

    boolean onClimbable(SearchNode node) {
        return capabilities.enabled() && climbableAt(node.x, node.y, node.z);
    }

    SearchNode adjustCardinal(SearchNode neighbor, SearchNode current,
                              GroundNodeEvaluator.Direction direction, boolean currentOnClimbable) {
        if (!capabilities.enabled()) return neighbor;
        // A ladder-face anchor cannot execute an ordinary diagonal step
        // through the backing block onto its top. Climb clear of the top edge
        // first, then leave horizontally.
        if (currentOnClimbable && neighbor != null && neighbor.y > current.y) neighbor = null;
        int x = current.x + direction.x();
        int z = current.z + direction.z();
        if (climbableAt(x, current.y, z) || climbableAt(x, current.y - 1, z)) {
            SearchNode entry = entryNode(x, current.y, z);
            if (entry != null) return entry;
        }
        return neighbor;
    }

    void addNeighbors(SearchNode current, boolean currentOnClimbable, List<SearchNode> result) {
        if (!capabilities.enabled()) return;
        if (capabilities.allowAscending()) addVertical(current, currentOnClimbable, 1, result);
        if (capabilities.allowDescending()) addVertical(current, currentOnClimbable, -1, result);
    }

    private void addVertical(SearchNode current, boolean currentOnClimbable, int dy, List<SearchNode> result) {
        if (!connected(current.x, current.y, current.z, currentOnClimbable, dy)) return;
        evaluator.countExamined();
        SearchNode existing = evaluator.getNode(current.x, current.y + dy, current.z);
        if (existing != null && existing.settled) return;
        SearchNode next = entryNode(current.x, current.y + dy, current.z);
        if (evaluator.validCardinal(next, current) && !result.contains(next)) result.add(next);
    }

    private boolean connected(int x, int y, int z, boolean here, int dy) {
        boolean next = climbableAt(x, y + dy, z);
        if (!here && !next) return false;
        // One clear node beyond the end of a column permits a safe exit.
        // Do not use the same allowance to bridge an internal missing
        // cell between two tagged climbables.
        return !here || next || !climbableAt(x, y + dy * 2, z);
    }

    private SearchNode entryNode(int x, int y, int z) {
        BoundingBox box = evaluator.box;
        Point position = waypoint(x, y, z);
        if (occupiedWhileClimbing(position)) return null;
        SearchNode node = evaluator.node(x, y, z);
        node.type = TerrainType.OPEN;
        double malus = 0;
        for (NavigationInfluence influence : evaluator.influences) {
            InfluenceResult result = influence.evaluate(evaluator.blocks, position, box, evaluator.control);
            if (result.blocked()) {
                node.hardBlocked = true;
                node.malus = -1;
                return null;
            }
            malus += result.costDelta();
        }
        node.malus = Math.max(node.malus, Math.max(0, malus));
        return node.malus >= 0 && !node.hardBlocked ? node : null;
    }

    /**
     * The waypoint the evaluator's {@code result()} emits for this node.
     * Clearing any other point would clear one the follower never stands at.
     */
    Point waypoint(int x, int y, int z) {
        double dx = evaluator.width * 0.5;
        double dz = evaluator.depth * 0.5;
        Block block = evaluator.blocks.getBlock(x, y, z, Block.Getter.Condition.TYPE);
        // A mob that does not climb only walks through the ladder's cell, beside the rungs.
        if (capabilities.enabled() && block.compare(Block.LADDER)) {
            // Keep the entity just outside the ladder face during vertical sweeps.
            String facing = block.getProperty("facing");
            switch (facing == null ? "north" : facing) {
                case "west" -> dx = -anchorOffset(dx);
                case "east" -> dx = 1 + anchorOffset(dx);
                case "north" -> dz = -anchorOffset(dz);
                case "south" -> dz = 1 + anchorOffset(dz);
            }
        }
        return new Vec(x + dx, evaluator.waypointY(x, y, z), z + dz);
    }

    /**
     * Judges one climb node against the world the follower will sweep at it,
     * by the follower's own climb rule.
     * The follower opens the cells its box reaches as it drives to the
     * waypoint, so those are read in the states it opens them into. No other
     * cell is: nothing opens a block the mob never stands over, and reading
     * one as air emits a node the follower's identical test then refuses.
     */
    private boolean occupiedWhileClimbing(Point position) {
        Block.Getter opened = OpenedBlocks.atWaypoint(evaluator.profile, evaluator.blocks, position, evaluator.box);
        return !BoxCollision.climbClear(opened, evaluator.box, position);
    }

    boolean anchoredAt(int x, int y, int z) {
        return capabilities.enabled() && (climbableAt(x, y, z) || climbableAt(x, y - 1, z));
    }

    boolean isClimbMove(SearchNode node) {
        SearchNode previous = node.previous;
        if (previous == null || !capabilities.enabled()) return false;
        if (previous.x == node.x && previous.z == node.z && previous.y != node.y
                && (onClimbable(previous) || onClimbable(node))) return true;
        if (previous.y == node.y && (anchoredAt(previous.x, previous.y, previous.z)
                || anchoredAt(node.x, node.y, node.z))) return true;
        return node.y <= previous.y && Math.abs(node.x - previous.x) <= 1
                && Math.abs(node.z - previous.z) <= 1
                && anchoredAt(previous.x, previous.y, previous.z);
    }

    /**
     * Distance from the ladder cell to an anchored waypoint's center. A
     * planned climb hangs the mob's whole grid footprint outside that cell,
     * at the offset the evaluator emits on every unanchored axis, so the box
     * the probe clears and the box the follower drives are the same box.
     */
    private static double anchorOffset(double defaultOffset) {
        return defaultOffset + 0.01;
    }
}

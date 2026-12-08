package ca.atlasengine.pathfinding.internal.search;

import ca.atlasengine.pathfinding.internal.Footprint;
import ca.atlasengine.pathfinding.terrain.BlockTraversalData;
import ca.atlasengine.pathfinding.terrain.TerrainType;
import net.minestom.server.collision.BoundingBox;
import net.minestom.server.coordinate.Point;
import net.minestom.server.coordinate.Vec;
import net.minestom.server.instance.block.Block;

/**
 * Asks whether a box fits. Every question here is about geometry against the
 * world: the probe decides no traversal costs and does not mutate graph state.
 * It retains the evaluator for shared world data and interruption checks while
 * keeping clearance decisions separate from edge selection.
 *
 * <p>Two distinct questions live here. A <em>static</em> fit asks whether the
 * box overlaps anything at a resting position. A <em>swept</em> fit asks
 * whether the corridor between two cells is clear, which is a different
 * question whenever a block's shape depends on which way you cross it.</p>
 */
final class ClearanceProbe {
    private final GroundNodeEvaluator evaluator;
    private final Block.Getter blocks;
    private final Block.Getter collisionBlocks;
    private final BoundingBox box;
    private final Point startPosition;
    /** Whether any openable is ever read in its swung state. */
    private final boolean opensBlocks;

    ClearanceProbe(GroundNodeEvaluator evaluator, boolean opensBlocks) {
        this.evaluator = evaluator;
        this.blocks = evaluator.blocks;
        this.collisionBlocks = evaluator.collisionBlocks;
        this.box = evaluator.box;
        this.startPosition = evaluator.startPosition;
        this.opensBlocks = opensBlocks;
    }

    /**
     * Whether a shape stands inside the box at this position. Reads the
     * clearance view, so an openable this profile swings is measured in the
     * state the follower will leave it in.
     */
    boolean occupied(Point position, BoundingBox testedBox) {
        double px = position.x();
        double py = position.y();
        double pz = position.z();
        int minX = (int) Math.floor(testedBox.minX() + px);
        int minY = (int) Math.floor(testedBox.minY() + py);
        int minZ = (int) Math.floor(testedBox.minZ() + pz);
        int maxX = (int) Math.floor(testedBox.maxX() + px);
        int maxY = (int) Math.floor(testedBox.maxY() + py);
        int maxZ = (int) Math.floor(testedBox.maxZ() + pz);
        int scanned = 0;
        for (int blockX = minX; blockX <= maxX; blockX++) {
            for (int blockY = minY; blockY <= maxY; blockY++) {
                for (int blockZ = minZ; blockZ <= maxZ; blockZ++) {
                    if (evaluator.control.interruptible() && (scanned++ & 63) == 0
                            && evaluator.interrupted()) return true;
                    Block block = collisionBlocks.getBlock(
                            blockX, blockY, blockZ, Block.Getter.Condition.TYPE);
                    if (block.air()) continue;
                    if (block.collisionShape().intersectBox(
                            position.sub(blockX, blockY, blockZ), testedBox)) {
                        return true;
                    }
                }
            }
        }
        return false;
    }

    /**
     * Whether the entity could travel from where it stands to this node
     * without striking anything, sampled at box-sized intervals. Used only
     * where the source cell holds a partial barrier, since that is the case a
     * per-cell type cannot answer.
     */
    boolean reachableWithoutCollision(SearchNode target) {
        double dx = target.x - startPosition.x() + box.width() / 2;
        double dy = target.y - startPosition.y() + box.height() / 2;
        double dz = target.z - startPosition.z() + box.depth() / 2;
        double length = Math.sqrt(dx * dx + dy * dy + dz * dz);
        int steps = (int) Math.ceil(length / Footprint.meanExtent(box));
        if (steps <= 0) return true;
        Vec delta = new Vec(dx / steps, dy / steps, dz / steps);
        Point position = startPosition;
        for (int i = 0; i < steps; i++) {
            position = position.add(delta);
            if (occupied(position, box)) return false;
        }
        return true;
    }

    /**
     * Whether the panel an openable swings to stands in the corridor this move
     * sweeps. A node type says what a cell is, never which way you may enter
     * it, so the direction lives on the edge instead: an open trapdoor walls
     * off the axis it swung across while leaving the other one clear, and only
     * a box narrow enough to pass beside it may take that one.
     *
     * <p>An entity whose own resting box already overlaps a panel is not made
     * worse off by moving, so it keeps every edge it had.</p>
     */
    boolean swungPanelBlocks(SearchNode from, SearchNode to) {
        if (!opensBlocks || from == to) return false;
        if (from.y == to.y && !from.hasOpenable && !to.hasOpenable
                && from.classifiedType != null && to.classifiedType != null
                && Math.abs(from.x - to.x) + Math.abs(from.z - to.z) == 1
                && evaluator.floorLevel(from) == from.y
                && evaluator.floorLevel(to) == to.y) {
            return false;
        }
        return sweepHitsPanel(from, to) && !sweepHitsPanel(from, from);
    }

    boolean swungPanelBlocks(SearchNode from, SearchNode to,
                             SearchNode sideA, SearchNode sideB) {
        if (!opensBlocks || from == to) return false;
        if (from.y == to.y && !from.hasOpenable && !to.hasOpenable
                && !sideA.hasOpenable && !sideB.hasOpenable
                && from.classifiedType != null && to.classifiedType != null
                && sideA.classifiedType != null && sideB.classifiedType != null
                && sideA.y == from.y && sideB.y == from.y
                && evaluator.floorLevel(from) == from.y
                && evaluator.floorLevel(to) == to.y) {
            return false;
        }
        return sweepHitsPanel(from, to) && !sweepHitsPanel(from, from);
    }

    private boolean sweepHitsPanel(SearchNode from, SearchNode to) {
        double halfWidth = box.width() / 2;
        double halfDepth = box.depth() / 2;
        double centerX = evaluator.width * 0.5;
        double centerZ = evaluator.depth * 0.5;
        double minX = Math.min(from.x, to.x) + centerX - halfWidth;
        double maxX = Math.max(from.x, to.x) + centerX + halfWidth;
        double minZ = Math.min(from.z, to.z) + centerZ - halfDepth;
        double maxZ = Math.max(from.z, to.z) + centerZ + halfDepth;
        double fromFloor = evaluator.floorLevel(from);
        double toFloor = evaluator.floorLevel(to);
        double minY = Math.min(fromFloor, toFloor);
        double maxY = Math.max(fromFloor, toFloor) + box.height();
        int bMinX = (int) Math.floor(minX);
        int bMinY = (int) Math.floor(minY);
        int bMinZ = (int) Math.floor(minZ);
        int bMaxX = (int) Math.floor(maxX);
        int bMaxY = (int) Math.floor(maxY);
        int bMaxZ = (int) Math.floor(maxZ);
        Point position = null;
        BoundingBox swept = null;
        var manipulation = evaluator.profile.blockManipulation();
        for (int blockX = bMinX; blockX <= bMaxX; blockX++) {
            for (int blockY = bMinY; blockY <= bMaxY; blockY++) {
                for (int blockZ = bMinZ; blockZ <= bMaxZ; blockZ++) {
                    Block block = blocks.getBlock(
                            blockX, blockY, blockZ, Block.Getter.Condition.TYPE);
                    if (block.air()) continue;
                    if (!manipulation.manipulates(BlockTraversalData.openableFamily(block))) {
                        continue;
                    }
                    if (position == null) {
                        position = new Vec((minX + maxX) / 2, minY, (minZ + maxZ) / 2);
                        swept = new BoundingBox(maxX - minX, maxY - minY, maxZ - minZ);
                    }
                    if (BlockTraversalData.afterOpening(block, manipulation).collisionShape()
                            .intersectBox(position.sub(blockX, blockY, blockZ), swept)) {
                        return true;
                    }
                }
            }
        }
        return false;
    }

    /**
     * Whether a cell's barrier occupies only part of its volume. These are the
     * types a mob may be standing inside rather than against, so leaving one
     * needs the swept check above rather than a cell lookup.
     */
    static boolean partialBarrier(TerrainType type) {
        return type == TerrainType.FENCE
                || type == TerrainType.DOOR_WOOD_CLOSED
                || type == TerrainType.DOOR_IRON_CLOSED;
    }
}

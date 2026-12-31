package ca.atlasengine.pathfinding.internal.search;

import ca.atlasengine.pathfinding.internal.Footprint;
import ca.atlasengine.pathfinding.internal.terrain.BlockTraversalData;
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

    ClearanceProbe(GroundNodeEvaluator evaluator) {
        this.evaluator = evaluator;
        this.blocks = evaluator.blocks;
        this.collisionBlocks = evaluator.collisionBlocks;
        this.box = evaluator.box;
        this.startPosition = evaluator.startPosition;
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
                    Block block = collisionBlocks.getBlock(blockX, blockY, blockZ, Block.Getter.Condition.TYPE);
                    if (!block.air() && block.collisionShape().intersectBox(
                            position.sub(blockX, blockY, blockZ), testedBox)) {
                        return true;
                    }
                }
            }
        }
        return false;
    }

    /**
     * {@link #occupied(Point, BoundingBox)} for a box given by its centre,
     * base and size, which allocates nothing while every cell it spans is
     * air: the edge checks ask this of nearly every step up or down.
     */
    boolean occupied(double centerX, double baseY, double centerZ, double width, double height, double depth) {
        int minX = (int) Math.floor(centerX - width / 2), maxX = (int) Math.floor(centerX + width / 2);
        int minY = (int) Math.floor(baseY), maxY = (int) Math.floor(baseY + height);
        int minZ = (int) Math.floor(centerZ - depth / 2), maxZ = (int) Math.floor(centerZ + depth / 2);
        for (int blockX = minX; blockX <= maxX; blockX++) {
            for (int blockY = minY; blockY <= maxY; blockY++) {
                for (int blockZ = minZ; blockZ <= maxZ; blockZ++) {
                    if (!collisionBlocks.getBlock(blockX, blockY, blockZ, Block.Getter.Condition.TYPE).air()) {
                        return occupied(new Vec(centerX, baseY, centerZ), new BoundingBox(width, height, depth));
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
     * Whether a diagonal move misses the shapes in the cells at either end of
     * it. The two cardinal cells answer for themselves; a post in the near
     * corner of the cell being entered, a scaffolding leg or a pane, is in
     * neither of them and squarely in the way.
     */
    boolean cornerClear(SearchNode from, SearchNode to) {
        if (!from.shaped && !to.shaped) return true;
        double fromRest = evaluator.floorLevel(from) + from.rise;
        double toRest = evaluator.floorLevel(to) + to.rise;
        // Whatever a step would carry the body over is no obstacle to it.
        double y = Math.max(fromRest, toRest) + GroundTerrain.STEP_HEIGHT;
        double height = Math.max(0.05, box.height() - GroundTerrain.STEP_HEIGHT);
        // Halfway, the body is centred on the corner the four cells share,
        // which is where it is furthest from both waypoints.
        return !occupied(from.x + (to.x - from.x) * 0.5 + evaluator.width * 0.5, y,
                from.z + (to.z - from.z) * 0.5 + evaluator.depth * 0.5, box.width(), height, box.depth());
    }

    /**
     * Whether the panel of a door, trapdoor or gate stands in the corridor
     * this move sweeps, in the state the follower leaves it in: swung, for a
     * profile that opens it, and as it is for everyone else. A node type says
     * what a cell is, never which way you may enter it, so the direction
     * lives on the edge instead: an open trapdoor walls off the axis it swung
     * across while leaving the other one clear, and only a box narrow enough
     * to pass beside it may take that one.
     *
     * <p>An entity whose own resting box already overlaps a panel is not made
     * worse off by moving, so it keeps every edge it had.</p>
     *
     * @param sideA one of the two cardinal cells a diagonal move passes, or null for a cardinal move
     * @param sideB the other cardinal cell of a diagonal move, or null
     */
    boolean swungPanelBlocks(SearchNode from, SearchNode to, SearchNode sideA, SearchNode sideB) {
        if (from == to) return false;
        // Cells classified without meeting a panel hold none, and between
        // them every cell this move sweeps is one of theirs or one fallen
        // through as open air. A diagonal has its two sides to answer as well.
        boolean sidesClear = sideA == null
                ? Math.abs(from.x - to.x) + Math.abs(from.z - to.z) == 1
                : knownPanelFree(sideA) && knownPanelFree(sideB) && sideA.y == from.y && sideB.y == from.y;
        if (sidesClear && knownPanelFree(from) && knownPanelFree(to)) return false;
        return sweepHitsPanel(from, to) && !sweepHitsPanel(from, from);
    }

    /** Whether the cells this node was classified by held no panel and are all the cells its body is in. */
    private boolean knownPanelFree(SearchNode node) {
        // Resting lower than its cell, on a slab or a trapdoor beneath it, a body is partly in the cell below.
        return !node.hasOpenable && node.classifiedType != null && evaluator.floorLevel(node) == node.y;
    }

    private boolean sweepHitsPanel(SearchNode from, SearchNode to) {
        double centerX = evaluator.width * 0.5;
        double centerZ = evaluator.depth * 0.5;
        double minX = Math.min(from.x, to.x) + centerX - box.width() / 2;
        double maxX = Math.max(from.x, to.x) + centerX + box.width() / 2;
        double minZ = Math.min(from.z, to.z) + centerZ - box.depth() / 2;
        double maxZ = Math.max(from.z, to.z) + centerZ + box.depth() / 2;
        double fromFloor = evaluator.floorLevel(from);
        double toFloor = evaluator.floorLevel(to);
        double minY = Math.min(fromFloor, toFloor);
        double maxY = Math.max(fromFloor, toFloor) + box.height();
        int lastX = (int) Math.floor(maxX);
        int lastY = (int) Math.floor(maxY);
        int lastZ = (int) Math.floor(maxZ);
        Point position = null;
        BoundingBox swept = null;
        var manipulation = evaluator.profile.blockManipulation();
        boolean climbs = evaluator.capabilities.climbables().enabled();
        for (int blockX = (int) Math.floor(minX); blockX <= lastX; blockX++) {
            for (int blockY = (int) Math.floor(minY); blockY <= lastY; blockY++) {
                for (int blockZ = (int) Math.floor(minZ); blockZ <= lastZ; blockZ++) {
                    Block block = blocks.getBlock(blockX, blockY, blockZ, Block.Getter.Condition.TYPE);
                    if (block.air() || !panel(block, climbs)) continue;
                    if (position == null) {
                        position = new Vec((minX + maxX) / 2, minY, (minZ + maxZ) / 2);
                        swept = new BoundingBox(maxX - minX, maxY - minY, maxZ - minZ);
                    }
                    var shape = BlockTraversalData.afterOpening(block, manipulation).collisionShape();
                    if (!shape.intersectBox(position.sub(blockX, blockY, blockZ), swept)) continue;
                    if (manipulation.manipulates(BlockTraversalData.openableFamily(block))) return true;
                    // A panel nobody swings is terrain like any other: walked
                    // over where it lies flat, hopped where it stands no
                    // higher than a block and there is room to, and a wall
                    // across the way otherwise.
                    double floor = Math.max(fromFloor, toFloor);
                    double top = blockY + shape.relativeEnd().y();
                    if (top <= floor + GroundTerrain.STEP_HEIGHT) continue;
                    if (top > floor + 1 || BlockTraversalData.isDoor(block)
                            || occupied(position.withY(top), new BoundingBox(
                                    maxX - minX, box.height(), maxZ - minZ))) {
                        return true;
                    }
                }
            }
        }
        return false;
    }

    /**
     * A block whose shape is a thin panel on one side of its cell: a door, a
     * trapdoor or a fence gate, which turn with their state, and to a body
     * that does not climb it, a ladder. A climber's way past a ladder is the
     * climb's own to judge.
     */
    static boolean panel(Block block, boolean climbs) {
        return BlockTraversalData.isDoor(block) || BlockTraversalData.isTrapdoor(block)
                || BlockTraversalData.isFenceGate(block) || !climbs && block.compare(Block.LADDER);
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

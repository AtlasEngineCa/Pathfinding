package ca.atlasengine.pathfinding.internal.search;

import ca.atlasengine.pathfinding.internal.Footprint;
import ca.atlasengine.pathfinding.search.EntityTraversalState;
import ca.atlasengine.pathfinding.internal.terrain.BlockTraversalData;
import ca.atlasengine.pathfinding.terrain.TerrainType;
import net.minestom.server.collision.BoundingBox;
import net.minestom.server.coordinate.Point;
import net.minestom.server.instance.block.Block;

/**
 * Finds the cell a search begins from.
 *
 * <p>An entity's own position is a poor answer on its own. It may be
 * mid-fall, submerged, standing on a fluid it treats as ground, or straddling
 * a cell boundary so that the block it is nominally in is not the block it is
 * supported by. Each of those wants a different column scan, so the vertical
 * search is chosen from the entity's state first and only then run.</p>
 *
 * <p>The resolver always yields a node. A search that cannot begin anywhere
 * legal is still a search that must report a start, and refusing here would
 * turn a recoverable "no route" into a failure the caller cannot describe.</p>
 */
final class StartCellResolver {
    private final GroundNodeEvaluator evaluator;
    private final Block.Getter blocks;
    private final Point startPosition;
    private final BoundingBox box;
    private final EntityTraversalState entityState;

    StartCellResolver(GroundNodeEvaluator evaluator) {
        this.evaluator = evaluator;
        this.blocks = evaluator.blocks;
        this.startPosition = evaluator.startPosition;
        this.box = evaluator.box;
        this.entityState = evaluator.entityState;
    }

    SearchNode resolve() {
        int y = supportedY(startPosition.blockX(), startPosition.blockZ());
        Point anchor = Footprint.graphPosition(startPosition, box);
        SearchNode origin = evaluator.node(anchor.blockX(), y, anchor.blockZ());
        if (standable(origin)) return evaluator.accepted(origin);

        // The nominal column can be blocked while a corner of the box rests on
        // something legal, which is the ordinary case for a wide entity on a
        // ledge or in a doorway.
        for (int[] corner : footprintCorners()) {
            SearchNode candidate = evaluator.node(corner[0], y, corner[1]);
            if (standable(candidate)) return evaluator.accepted(candidate);
        }
        // Retain the nominal node so callers always receive a usable origin.
        return evaluator.accepted(origin);
    }

    /** The Y the entity is actually supported at, by whichever rule applies. */
    private int supportedY(int x, int z) {
        int y = startPosition.blockY();
        if (y >= entityState.minBuildHeight() && y <= entityState.maxBuildHeight()) {
            Block current = blocks.getBlock(x, y, z, Block.Getter.Condition.TYPE);
            boolean standOnFluid = entityState.canStandOn(current);
            if (standOnFluid || evaluator.profile.canFloat() && entityState.inWater()) {
                while (standOnFluid ? entityState.canStandOn(current) : BlockTraversalData.hasWaterFluid(current)) {
                    if (y == entityState.maxBuildHeight() || evaluator.interrupted()) return y;
                    current = blocks.getBlock(x, ++y, z, Block.Getter.Condition.TYPE);
                }
                return y - 1;
            }
        }
        // On the ground: the half-block bias picks the cell the feet are in
        // rather than the one the origin rounds to.
        if (entityState.onGround()) {
            return (int) Math.floor(startPosition.y() + 0.5);
        }
        return firstSupportBelow(x, z);
    }

    /** Mid-air: fall to the first cell that would stop the entity. */
    private int firstSupportBelow(int x, int z) {
        int y = startPosition.blockY();
        int cursorY = Math.min((int) Math.floor(startPosition.y() + 1), entityState.maxBuildHeight() + 1);
        while (cursorY > entityState.minBuildHeight() && !evaluator.interrupted()) {
            y = cursorY;
            cursorY--;
            Block below = blocks.getBlock(x, cursorY, z, Block.Getter.Condition.TYPE);
            if (below.air() || BlockTraversalData.isLandPathfindable(below)) continue;
            // A shape sharing the feet's own cell holds the entity up only if
            // it ends beneath them. Pressed against a wall post or a fence the
            // entity stands beside the shape, not on top of it.
            if (cursorY == startPosition.blockY()
                    && cursorY + below.collisionShape().relativeEnd().y() > startPosition.y() + 1.0e-3) {
                continue;
            }
            break;
        }
        return y;
    }

    private int[][] footprintCorners() {
        int minX = (int) Math.floor(startPosition.x() + box.minX());
        int maxX = (int) Math.floor(startPosition.x() + box.maxX());
        int minZ = (int) Math.floor(startPosition.z() + box.minZ());
        int maxZ = (int) Math.floor(startPosition.z() + box.maxZ());
        return new int[][]{{minX, minZ}, {minX, maxZ}, {maxX, minZ}, {maxX, maxZ}};
    }

    /**
     * OPEN is refused deliberately: a start cell with nothing underfoot would
     * let a search set out from mid-air and return a route the follower cannot
     * begin walking.
     */
    private boolean standable(SearchNode node) {
        TerrainType type = evaluator.type(node);
        return type != TerrainType.OPEN && evaluator.profile.terrainCost(type) >= 0;
    }
}

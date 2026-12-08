package ca.atlasengine.pathfinding.internal;

import ca.atlasengine.pathfinding.terrain.BlockTraversalData;
import net.minestom.server.collision.BoundingBox;
import net.minestom.server.coordinate.Point;
import net.minestom.server.instance.block.Block;

/**
 * Static overlap tests between an entity box and block collision shapes.
 * The planner and the follower both judge a resting position here, so the two
 * can never disagree about whether a box fits.
 */
public final class BoxCollision {
    private BoxCollision() {
    }

    /** Whether any block shape stands inside {@code box} at {@code position}. */
    public static boolean intersects(Block.Getter blocks, BoundingBox box,
                                     Point position) {
        return intersects(blocks, box, position, false);
    }

    /**
     * Whether a climber's box fits at {@code position}. Climbable blocks are
     * held rather than collided with, so they never obstruct.
     */
    public static boolean climbClear(Block.Getter blocks, BoundingBox box,
                                     Point position) {
        return !intersects(blocks, box, position, true);
    }

    private static boolean intersects(Block.Getter blocks, BoundingBox box,
                                      Point position, boolean skipClimbables) {
        double px = position.x();
        double py = position.y();
        double pz = position.z();
        int minX = (int) Math.floor(box.minX() + px);
        int minY = (int) Math.floor(box.minY() + py);
        int minZ = (int) Math.floor(box.minZ() + pz);
        int maxX = (int) Math.floor(box.maxX() + px);
        int maxY = (int) Math.floor(box.maxY() + py);
        int maxZ = (int) Math.floor(box.maxZ() + pz);
        for (int x = minX; x <= maxX; x++) {
            for (int y = minY; y <= maxY; y++) {
                for (int z = minZ; z <= maxZ; z++) {
                    Block block = blocks.getBlock(x, y, z, Block.Getter.Condition.TYPE);
                    if (block.air()) continue;
                    if (skipClimbables && BlockTraversalData.isClimbable(block)) continue;
                    if (block.collisionShape().intersectBox(position.sub(x, y, z), box)) {
                        return true;
                    }
                }
            }
        }
        return false;
    }
}

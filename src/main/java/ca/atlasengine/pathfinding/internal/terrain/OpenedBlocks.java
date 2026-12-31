package ca.atlasengine.pathfinding.internal.terrain;

import ca.atlasengine.pathfinding.profile.NavigationProfile;
import net.minestom.server.collision.BoundingBox;
import net.minestom.server.coordinate.Point;
import net.minestom.server.instance.block.Block;

/** The world as a mob that opens doors, gates or trapdoors will find it. */
public final class OpenedBlocks {
    private OpenedBlocks() {
    }

    /**
     * View used for physical clearance checks. A closed block the profile may
     * open reads as air, because the planner already routes through it as a
     * walkable door node and the follower opens it on arrival. Both halves
     * have to agree on which blocks qualify, so both read
     * {@link BlockTraversalData#isClosedManipulable}.
     *
     * <p>Air rather than the swung panel, deliberately. The two probes fed
     * from here are coarse: the swept-reach one hugs a cell corner along a
     * handful of samples, and the step-up head-room one sits inside the
     * corridor {@code swungPanelBlocks} already sweeps exactly. A panel here
     * refuses crossings the follower makes with room to spare, and catches
     * nothing that test does not.</p>
     */
    public static Block.Getter forClearance(NavigationProfile profile, Block.Getter blocks) {
        if (blocks == null) throw new IllegalArgumentException("blocks");
        if (!profile.canPassDoors() || !profile.blockManipulation().enabled()) return blocks;
        return (x, y, z, condition) -> {
            Block block = blocks.getBlock(x, y, z, condition);
            boolean opened = !block.air()
                    && BlockTraversalData.isClosedManipulable(block, profile.blockManipulation());
            return opened ? Block.AIR : block;
        };
    }

    /**
     * The cells a follower opens for one waypoint, in the states it opens them
     * into. Where {@link #forClearance} answers whether a profile may route
     * through a block at all, this answers what it will sweep once it is
     * standing there: an open door, trapdoor, or gate is a shape, not air, and
     * nothing outside the cells the box reaches is opened by standing at the
     * waypoint. A profile that opens nothing gets {@code blocks} itself.
     *
     * <p>{@link ReachedCells} is the single definition of those cells, so
     * {@code BlockManipulator} writes exactly the states this reads.</p>
     */
    public static Block.Getter atWaypoint(
            NavigationProfile profile, Block.Getter blocks, Point waypoint, BoundingBox box) {
        if (blocks == null) throw new IllegalArgumentException("blocks");
        if (waypoint == null) throw new IllegalArgumentException("waypoint");
        if (!profile.canPassDoors() || !profile.blockManipulation().enabled()) return blocks;
        ReachedCells cells = ReachedCells.at(waypoint, box);
        return (x, y, z, condition) -> {
            Block block = blocks.getBlock(x, y, z, condition);
            if (!cells.contains(x, y, z)) return block;
            return BlockTraversalData.afterOpening(block, profile.blockManipulation());
        };
    }
}

package ca.atlasengine.pathfinding.terrain;

import net.minestom.server.collision.BoundingBox;
import net.minestom.server.coordinate.Point;
import net.minestom.server.instance.block.Block;
import net.minestom.server.instance.block.BlockFace;

import java.lang.invoke.MethodHandles;
import java.lang.invoke.VarHandle;
import java.util.BitSet;
import java.util.Set;

/**
 * Block-family predicates used by the navigation terrain classifiers.
 *
 * <p>Structural families come from Minestom's block tags. Land
 * pathfindability is based on collision shape, with explicit handling for
 * partial-collision block families.</p>
 */
public final class BlockTraversalData {
    private static final BlockFace[] BLOCK_FACES = BlockFace.values();
    private static final Set<String> IMPASSABLE_IDS = Set.of(
            "cactus", "lava", "bamboo", "cake", "sea_pickle", "end_portal_frame",
            "end_rod", "hopper", "bell", "dirt_path",
            "cocoa", "grindstone", "enchanting_table", "respawn_anchor",
            "decorated_pot", "sculk_sensor", "calibrated_sculk_sensor", "stonecutter", "soul_sand",
            "azalea", "flowering_azalea", "farmland", "heavy_core",
            "chorus_plant", "chest", "trapped_chest", "ender_chest",
            "brewing_stand", "conduit", "lectern", "composter",
            "dragon_egg", "mud", "dried_ghast", "sniffer_egg",
            "piston", "sticky_piston", "piston_head", "moving_piston",
            // 26.4: StrawBedBlock (an AbstractBedBlock outside #beds) and
            // ShelfMushroomBlock both return false from isPathfindable.
            "straw_bed", "shelf_mushroom",
            "glass_pane", "white_stained_glass_pane", "orange_stained_glass_pane",
            "magenta_stained_glass_pane", "light_blue_stained_glass_pane",
            "yellow_stained_glass_pane", "lime_stained_glass_pane",
            "pink_stained_glass_pane", "gray_stained_glass_pane",
            "light_gray_stained_glass_pane", "cyan_stained_glass_pane",
            "purple_stained_glass_pane", "blue_stained_glass_pane",
            "brown_stained_glass_pane", "green_stained_glass_pane",
            "red_stained_glass_pane", "black_stained_glass_pane",
            "skeleton_skull", "skeleton_wall_skull", "wither_skeleton_skull",
            "wither_skeleton_wall_skull", "zombie_head", "zombie_wall_head",
            "player_head", "player_wall_head", "creeper_head", "creeper_wall_head",
            "dragon_head", "dragon_wall_head", "piglin_head", "piglin_wall_head"
    );
    private static final String[] IMPASSABLE_TAGS = {
            "stairs", "fences", "walls", "speleothems", "beds", "anvil", "campfires", "candle_cakes",
            "cauldrons", "flower_pots", "wall_hanging_signs", "bars",
            "lightning_rods", "lanterns", "copper_chests", "chains"
    };
    private static final BitSet TRAPDOORS = tag("trapdoors");
    private static final BitSet DOORS = tag("doors");
    private static final BitSet RAILS = tag("rails");
    private static final BitSet LEAVES = tag("leaves");
    private static final BitSet FENCES = tag("fences");
    private static final BitSet WALLS = tag("walls");
    private static final BitSet FENCE_GATES = tag("fence_gates");
    private static final BitSet SPELEOTHEMS = tag("speleothems");
    private static final BitSet CLIMBABLE = tag("climbable");
    private static final BitSet FIRE = tag("fire");
    private static final BitSet CAMPFIRES = tag("campfires");
    private static final BitSet WATER_FILLED = ids(Set.of(
            "water", "bubble_column", "kelp", "kelp_plant", "seagrass", "tall_seagrass"));
    private static final BitSet IMPASSABLE = barriers();
    private static final BitSet LAND_ONLY_BARRIERS = tag("slabs");

    private static final byte FLAG_COMPUTED = 1;
    private static final byte FLAG_HAS_WATER_FLUID = 1 << 1;
    private static final byte FLAG_WATER_PATHFINDABLE = 1 << 2;
    private static final byte FLAG_LAND_PATHFINDABLE = 1 << 3;
    private static final byte FLAG_OPEN = 1 << 4;
    private static final byte[] STATE_FLAGS = new byte[Block.statesCount()];
    private static final VarHandle BYTE_ARRAY =
            MethodHandles.arrayElementVarHandle(byte[].class);

    static {
        LAND_ONLY_BARRIERS.or(tag("wooden_shelves"));
        LAND_ONLY_BARRIERS.or(tag("copper_golem_statues"));
    }

    private static BitSet barriers() {
        BitSet bits = ids(IMPASSABLE_IDS);
        for (String name : IMPASSABLE_TAGS) bits.or(tag(name));
        return bits;
    }

    private BlockTraversalData() {
    }

    public static boolean isTrapdoor(Block block) {
        return contains(TRAPDOORS, block);
    }

    public static boolean isDoor(Block block) {
        return contains(DOORS, block);
    }

    /**
     * Copper doors are hand-openable too; the wooden-door tag alone is
     * therefore insufficient.
     */
    public static boolean isHandOpenableDoor(Block block) {
        return isDoor(block) && !block.compare(Block.IRON_DOOR);
    }

    /**
     * Only the iron trapdoor refuses hand opening.
     */
    public static boolean isHandOpenableTrapdoor(Block block) {
        return isTrapdoor(block) && !block.compare(Block.IRON_TRAPDOOR);
    }

    /**
     * The planner routes through these as if open; the follower opens them on
     * arrival. Both sides must agree, so both read this one predicate.
     */
    public static boolean isClosedHandOpenableDoor(Block block) {
        return isHandOpenableDoor(block) && !isOpen(block);
    }

    public static boolean isOpen(Block block) {
        if (block.air()) return false;
        return (stateFlags(block) & FLAG_OPEN) != 0;
    }

    /**
     * The family a hand could toggle, or {@code null} for everything else.
     * Fence gates have no block set type and are always hand-openable.
     */
    public static OpenableBlockFamily openableFamily(Block block) {
        if (isHandOpenableDoor(block)) return OpenableBlockFamily.DOOR;
        if (isHandOpenableTrapdoor(block)) return OpenableBlockFamily.TRAPDOOR;
        if (isFenceGate(block)) return OpenableBlockFamily.FENCE_GATE;
        return null;
    }

    /**
     * The state a manipulated openable stands in while the mob traverses it:
     * a closed one is about to be swung by the follower, an open one already
     * has been. Returns the block itself for every other family, so callers
     * that ignore the distinction keep reading the world.
     */
    public static Block afterOpening(
            Block block, BlockManipulationCapabilities capabilities) {
        if (!capabilities.manipulates(openableFamily(block))
                || isOpen(block)) {
            return block;
        }
        return block.withProperty("open", "true");
    }

    /**
     * Whether the panel an openable swings to would stand inside an entity
     * box placed at {@code relativePosition}, measured from this block's own
     * corner. An open trapdoor or door is a three-sixteenths panel across one
     * face, not air, so a profile that opens one has to fit past it; a fence
     * gate opens to nothing and never obstructs.
     *
     * <p>Only families {@code capabilities} names are considered, and callers
     * must already know the profile can pass doors, since a profile that
     * cannot never has one opened for it.</p>
     */
    public static boolean obstructsWhenOpen(
            Block block, BlockManipulationCapabilities capabilities,
            Point relativePosition, BoundingBox box) {
        if (!capabilities.manipulates(openableFamily(block))) return false;
        return afterOpening(block, capabilities).collisionShape()
                .intersectBox(relativePosition, box);
    }

    /** Extends {@link #isClosedHandOpenableDoor} to the opt-in families. */
    public static boolean isClosedManipulable(
            Block block, BlockManipulationCapabilities capabilities) {
        OpenableBlockFamily family = openableFamily(block);
        if (!capabilities.manipulates(family)) return false;
        return family == OpenableBlockFamily.DOOR
                ? isClosedHandOpenableDoor(block) : !isOpen(block);
    }

    public static boolean isRail(Block block) {
        return contains(RAILS, block);
    }

    /** Whether an entity standing at {@code position} is on a rail. */
    public static boolean isRailAt(Block.Getter blocks, Point position) {
        return isRail(blocks.getBlock(position, Block.Getter.Condition.TYPE))
                || isRail(blocks.getBlock(position.add(0, -1, 0),
                        Block.Getter.Condition.TYPE));
    }

    public static boolean isLeaves(Block block) {
        return contains(LEAVES, block);
    }

    public static boolean isFence(Block block) {
        return contains(FENCES, block) || contains(WALLS, block);
    }

    public static boolean isFenceGate(Block block) {
        return contains(FENCE_GATES, block);
    }

    public static boolean isSpeleothem(Block block) {
        return contains(SPELEOTHEMS, block);
    }

    /** Membership in the runtime {@code climbable} block tag. */
    public static boolean isClimbable(Block block) {
        return contains(CLIMBABLE, block);
    }

    /**
     * LivingEntity also treats an aligned open trapdoor immediately above a
     * ladder as climbable, although the trapdoor itself is not in the tag.
     */
    public static boolean isClimbableAt(
            Block.Getter blocks, int x, int y, int z) {
        Block block = blocks.getBlock(x, y, z, Block.Getter.Condition.TYPE);
        if (isClimbable(block)) return true;
        if (!isTrapdoor(block) || !isOpen(block)) return false;
        Block below = blocks.getBlock(
                x, y - 1, z, Block.Getter.Condition.TYPE);
        return below.compare(Block.LADDER)
                && below.getProperty("facing") != null
                && below.getProperty("facing").equals(
                block.getProperty("facing"));
    }

    public static boolean isLandPathfindable(Block block) {
        if (block.air()) return true;
        return (stateFlags(block) & FLAG_LAND_PATHFINDABLE) != 0;
    }

    private static boolean computeLandPathfindable(Block block, boolean open) {
        if (contains(IMPASSABLE, block) || contains(LAND_ONLY_BARRIERS, block)) return false;
        if (isDoor(block) || isTrapdoor(block) || isFenceGate(block)) return open;
        // Thin snow remains traversable below five layers.
        if (block.compare(Block.SNOW)) {
            return Integer.parseInt(property(block, "layers", "1")) < 5;
        }
        // The default BlockBehaviour rule is the negation of a full collision
        // cube. A full cube necessarily exposes all six full collision faces.
        for (BlockFace face : BLOCK_FACES) {
            if (!block.collisionShape().isFaceFull(face)) return true;
        }
        return false;
    }

    public static boolean isBurning(Block block) {
        if (contains(FIRE, block)
                || block.compare(Block.LAVA)
                || block.compare(Block.MAGMA_BLOCK)
                || block.compare(Block.LAVA_CAULDRON)) {
            return true;
        }
        return contains(CAMPFIRES, block)
                && Boolean.parseBoolean(property(block, "lit", "true"));
    }

    public static boolean hasWaterFluid(Block block) {
        if (block.air()) return false;
        return (stateFlags(block) & FLAG_HAS_WATER_FLUID) != 0;
    }

    /** Minecraft's WATER path computation predicate, also used to detect a breach above a cell. */
    public static boolean isWaterPathfindable(Block block) {
        if (block.air()) return false;
        return (stateFlags(block) & FLAG_WATER_PATHFINDABLE) != 0;
    }

    private static byte stateFlags(Block block) {
        int state = block.stateId();
        byte cached = (byte) BYTE_ARRAY.getOpaque(STATE_FLAGS, state);
        if ((cached & FLAG_COMPUTED) != 0) return cached;
        boolean open = Boolean.parseBoolean(property(block, "open", "false"));
        boolean waterFluid = contains(WATER_FILLED, block)
                || "true".equals(block.getProperty("waterlogged"));
        boolean waterPathfindable = block.compare(Block.POWDER_SNOW)
                || (waterFluid && !contains(IMPASSABLE, block));
        boolean landPathfindable = computeLandPathfindable(block, open);
        int bits = FLAG_COMPUTED;
        if (waterFluid) bits |= FLAG_HAS_WATER_FLUID;
        if (waterPathfindable) bits |= FLAG_WATER_PATHFINDABLE;
        if (landPathfindable) bits |= FLAG_LAND_PATHFINDABLE;
        if (open) bits |= FLAG_OPEN;
        byte result = (byte) bits;
        BYTE_ARRAY.setOpaque(STATE_FLAGS, state, result);
        return result;
    }

    private static BitSet tag(String name) {
        return BlockTagIndex.membership(name);
    }

    private static BitSet ids(Set<String> names) {
        BitSet bits = new BitSet();
        for (String name : names) {
            Block block = Block.fromKey(name);
            // Navigation data may lead the linked Minestom registry. An
            // absent block cannot appear in this runtime and needs no bit.
            if (block != null) bits.set(block.id());
        }
        return bits;
    }

    private static boolean contains(BitSet tag, Block block) {
        return tag.get(block.id());
    }

    private static String property(
            Block block, String name, String defaultValue) {
        String value = block.getProperty(name);
        return value == null ? defaultValue : value;
    }
}

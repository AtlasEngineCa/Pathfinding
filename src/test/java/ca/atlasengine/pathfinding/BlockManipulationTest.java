package ca.atlasengine.pathfinding;

import ca.atlasengine.pathfinding.internal.profile.BuiltinMobProfiles;
import ca.atlasengine.pathfinding.internal.terrain.BlockTraversalData;
import ca.atlasengine.pathfinding.internal.terrain.OpenedBlocks;
import ca.atlasengine.pathfinding.internal.terrain.TerrainClassifier;
import ca.atlasengine.pathfinding.profile.NavigationModifiers;
import ca.atlasengine.pathfinding.profile.NavigationProfile;
import ca.atlasengine.pathfinding.result.PathResult;
import ca.atlasengine.pathfinding.search.SearchControl;
import ca.atlasengine.pathfinding.terrain.BlockManipulationCapabilities;
import ca.atlasengine.pathfinding.terrain.OpenableBlockFamily;
import ca.atlasengine.pathfinding.terrain.TerrainType;
import net.minestom.server.collision.BoundingBox;
import net.minestom.server.coordinate.Vec;
import net.minestom.server.entity.EntityType;
import net.minestom.server.instance.block.Block;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Capability shape, planner transparency, and builder wiring for mobs that
 * change block states.
 */
class BlockManipulationTest {
    /** Sub-cell dimensions so classification covers exactly one block. */
    private static final BoundingBox CELL = new BoundingBox(0.4, 0.4, 0.4);
    private static final Block CLOSED_TRAPDOOR = Block.OAK_TRAPDOOR
            .withProperty("facing", "east")
            .withProperty("half", "bottom")
            .withProperty("open", "false");
    /** Swings along a corridor running down +x rather than across it. */
    private static final Block CROSSABLE_TRAPDOOR = CLOSED_TRAPDOOR
            .withProperty("facing", "north");
    private static final Block CLOSED_GATE = Block.OAK_FENCE_GATE
            .withProperty("facing", "north")
            .withProperty("open", "false");
    private static final Block CLOSED_DOOR = Block.OAK_DOOR
            .withProperty("facing", "east")
            .withProperty("hinge", "left")
            .withProperty("half", "lower")
            .withProperty("open", "false");

    @Test
    void capabilityConstantsMatchTheBuiltinDoorContract() {
        assertFalse(BlockManipulationCapabilities.DISABLED.enabled());
        assertTrue(BlockManipulationCapabilities.STANDARD.enabled());
        assertTrue(BlockManipulationCapabilities.STANDARD.manipulates(
                OpenableBlockFamily.DOOR));
        assertFalse(BlockManipulationCapabilities.STANDARD.manipulates(
                OpenableBlockFamily.TRAPDOOR));
        assertFalse(BlockManipulationCapabilities.STANDARD.manipulates(
                OpenableBlockFamily.FENCE_GATE));
        assertFalse(BlockManipulationCapabilities.STANDARD.closesBehind());
        assertEquals(3.0, BlockManipulationCapabilities.STANDARD.closeRange());
        assertThrows(IllegalArgumentException.class,
                () -> BlockManipulationCapabilities.STANDARD.closingBehind(0));
        assertThrows(IllegalArgumentException.class,
                () -> BlockManipulationCapabilities.STANDARD.closingBehind(
                        Double.NaN));
        assertThrows(UnsupportedOperationException.class,
                () -> BlockManipulationCapabilities.STANDARD.families()
                        .add(OpenableBlockFamily.TRAPDOOR));
    }

    @Test
    void builtinProfilesKeepTheirExistingDoorSemantics() {
        assertEquals(BlockManipulationCapabilities.DISABLED,
                NavigationProfile.DEFAULT.blockManipulation());
        assertEquals(BlockManipulationCapabilities.STANDARD,
                BuiltinMobProfiles.VILLAGER.blockManipulation());
        assertEquals(BlockManipulationCapabilities.STANDARD,
                BuiltinMobProfiles.PIGLIN.blockManipulation());
        assertEquals(BlockManipulationCapabilities.STANDARD,
                BuiltinMobProfiles.COPPER_GOLEM.blockManipulation());
        assertFalse(BuiltinMobProfiles.VILLAGER.blockManipulation()
                .closesBehind());
    }

    @Test
    void doorFlagAndFamilySetComposeAndSurviveInheritance() {
        NavigationProfile flagLast = NavigationProfile.builder()
                .blockManipulation(BlockManipulationCapabilities
                        .of(OpenableBlockFamily.DOOR, OpenableBlockFamily.TRAPDOOR, OpenableBlockFamily.FENCE_GATE).closingBehind())
                .canOpenDoors(false)
                .build();
        NavigationProfile flagFirst = NavigationProfile.builder()
                .canOpenDoors(true)
                .blockManipulation(BlockManipulationCapabilities.of(
                        OpenableBlockFamily.TRAPDOOR))
                .build();
        NavigationProfile inherited = flagLast.toBuilder().build();

        assertFalse(flagLast.canOpenDoors());
        assertTrue(flagLast.blockManipulation().manipulates(
                OpenableBlockFamily.TRAPDOOR));
        assertTrue(flagLast.blockManipulation().closesBehind());
        assertFalse(flagFirst.canOpenDoors());
        assertTrue(flagFirst.blockManipulation().manipulates(
                OpenableBlockFamily.TRAPDOOR));
        assertEquals(flagLast.blockManipulation(),
                inherited.blockManipulation());
        assertEquals(BlockManipulationCapabilities.STANDARD,
                NavigationProfile.builder().canOpenDoors(true)
                        .build().blockManipulation());
    }

    @Test
    void requestModifierGrantsManipulationWithoutMutatingTheSharedProfile() {
        NavigationProfile base = NavigationProfile.of(
                EntityType.ZOMBIE);
        NavigationModifiers modifier = NavigationModifiers.builder()
                .blockManipulation(BlockManipulationCapabilities.of(
                                OpenableBlockFamily.DOOR,
                                OpenableBlockFamily.FENCE_GATE)
                        .closingBehind())
                .build();

        NavigationProfile scoped = modifier.applyTo(base);

        assertTrue(scoped.blockManipulation().manipulates(
                OpenableBlockFamily.FENCE_GATE));
        assertTrue(scoped.blockManipulation().closesBehind());
        assertTrue(scoped.canOpenDoors());
        assertEquals(BlockManipulationCapabilities.DISABLED,
                base.blockManipulation());
        assertEquals(BlockManipulationCapabilities.DISABLED,
                NavigationProfile.DEFAULT.blockManipulation());
        assertSame(base, NavigationModifiers.NONE.applyTo(base));
    }

    @Test
    void classifierWidensOnlyTheConfiguredFamilies() {
        TestWorld world = new TestWorld()
                .set(0, 0, 0, Block.STONE).set(0, 1, 0, CLOSED_TRAPDOOR)
                .set(1, 0, 0, Block.STONE).set(1, 1, 0, CLOSED_GATE)
                .set(2, 0, 0, Block.STONE).set(2, 1, 0, Block.LILY_PAD)
                .set(3, 0, 0, Block.STONE).set(3, 1, 0, Block.OAK_FENCE)
                .set(4, 0, 0, Block.STONE).set(4, 1, 0, Block.IRON_TRAPDOOR);

        NavigationProfile plain = NavigationProfile.DEFAULT;
        NavigationProfile manipulating = NavigationProfile.builder()
                .blockManipulation(BlockManipulationCapabilities.of(
                        OpenableBlockFamily.DOOR, OpenableBlockFamily.TRAPDOOR, OpenableBlockFamily.FENCE_GATE))
                .build();

        assertEquals(TerrainType.TRAPDOOR, classify(world, 0, plain));
        assertEquals(TerrainType.FENCE, classify(world, 1, plain));
        assertEquals(TerrainType.WALKABLE_DOOR, classify(world, 0, manipulating));
        assertEquals(TerrainType.WALKABLE_DOOR, classify(world, 1, manipulating));
        assertEquals(TerrainType.TRAPDOOR, classify(world, 2, manipulating),
                "lily pads share the TRAPDOOR path type but not the family");
        assertEquals(TerrainType.FENCE, classify(world, 3, manipulating),
                "an ordinary fence is not a fence gate");
        assertEquals(TerrainType.TRAPDOOR, classify(world, 4, manipulating),
                "iron trapdoors cannot be opened by hand");
    }

    /**
     * The modern evaluator prices a closed trapdoor at zero, so the refusal
     * being lifted here has to come from a profile that rejects one.
     */
    @Test
    void groundSearchStopsRejectingManipulableTrapdoorsAndGates() {
        TestWorld world = new TestWorld()
                .floor(-1, 3, 0, 0, 0, Block.STONE)
                .set(1, 1, 0, CROSSABLE_TRAPDOOR)
                .set(2, 1, 0, CLOSED_GATE);
        NavigationProfile plain = NavigationProfile.builder()
                .terrainCost(TerrainType.TRAPDOOR, -1)
                .build();
        NavigationProfile manipulating = plain.toBuilder()
                .blockManipulation(BlockManipulationCapabilities.of(
                        OpenableBlockFamily.TRAPDOOR,
                        OpenableBlockFamily.FENCE_GATE))
                .build();

        PathResult opened = cross(world, manipulating);

        assertFalse(cross(world, plain).found());
        assertTrue(opened.found(), opened::toString);
    }

    @Test
    void collisionViewHidesOnlyClosedBlocksOfConfiguredFamilies() {
        TestWorld world = new TestWorld()
                .set(0, 1, 0, CLOSED_DOOR)
                .set(1, 1, 0, CLOSED_TRAPDOOR)
                .set(2, 1, 0, CLOSED_GATE)
                .set(3, 1, 0, CLOSED_DOOR.withProperty("open", "true"))
                .set(4, 1, 0, Block.IRON_DOOR.withProperty("open", "false"));

        Block.Getter doorsOnly =
                OpenedBlocks.forClearance(BuiltinMobProfiles.VILLAGER, world);
        Block.Getter everything = OpenedBlocks.forClearance(NavigationProfile.builder()
                .blockManipulation(BlockManipulationCapabilities.of(
                        OpenableBlockFamily.DOOR, OpenableBlockFamily.TRAPDOOR, OpenableBlockFamily.FENCE_GATE))
                .build(), world);

        assertTrue(block(doorsOnly, 0).air());
        assertFalse(block(doorsOnly, 1).air());
        assertFalse(block(doorsOnly, 2).air());
        assertTrue(block(everything, 0).air());
        assertTrue(block(everything, 1).air());
        assertTrue(block(everything, 2).air());
        assertFalse(block(everything, 3).air(),
                "an already open door keeps its own collision shape");
        assertFalse(block(everything, 4).air());
        assertSame(world, OpenedBlocks.forClearance(NavigationProfile.DEFAULT, world));
        assertSame(world, OpenedBlocks.forClearance(BuiltinMobProfiles.VILLAGER.toBuilder()
                .canPassDoors(false)
                .build(), world));
    }

    @Test
    void openableFamilyMatchesTheHandOpenableBlockSetTypes() {
        assertEquals(OpenableBlockFamily.DOOR,
                BlockTraversalData.openableFamily(Block.OAK_DOOR));
        assertEquals(OpenableBlockFamily.DOOR,
                BlockTraversalData.openableFamily(Block.COPPER_DOOR));
        assertEquals(OpenableBlockFamily.TRAPDOOR,
                BlockTraversalData.openableFamily(Block.OAK_TRAPDOOR));
        assertEquals(OpenableBlockFamily.TRAPDOOR,
                BlockTraversalData.openableFamily(Block.COPPER_TRAPDOOR));
        assertEquals(OpenableBlockFamily.FENCE_GATE,
                BlockTraversalData.openableFamily(Block.OAK_FENCE_GATE));
        // Iron has families of its own, which nothing opens unless told to.
        assertEquals(OpenableBlockFamily.IRON_DOOR, BlockTraversalData.openableFamily(Block.IRON_DOOR));
        assertEquals(OpenableBlockFamily.IRON_TRAPDOOR, BlockTraversalData.openableFamily(Block.IRON_TRAPDOOR));
        assertFalse(BlockManipulationCapabilities.of(OpenableBlockFamily.DOOR, OpenableBlockFamily.TRAPDOOR)
                .manipulates(BlockTraversalData.openableFamily(Block.IRON_DOOR)));
        assertTrue(BlockManipulationCapabilities.EVERYTHING
                .manipulates(BlockTraversalData.openableFamily(Block.IRON_TRAPDOOR)));
        assertNull(BlockTraversalData.openableFamily(Block.OAK_FENCE));
        assertNull(BlockTraversalData.openableFamily(Block.LILY_PAD));
    }

    private static PathResult cross(TestWorld world,
                                    NavigationProfile profile) {
        return GroundSearches.find(world, new Vec(-0.5, 1, 0.5), new Vec(3.5, 1, 0.5), CELL,
                profile, 16, 4, NavigationProfile.DEFAULT, SearchControl.NONE);
    }

    private TerrainType classify(TestWorld world, int x,
                                 NavigationProfile profile) {
        return TerrainClassifier.classifyAnchored(world, x, 1, 0, CELL, profile);
    }

    private static Block block(Block.Getter blocks, int x) {
        return blocks.getBlock(x, 1, 0, Block.Getter.Condition.TYPE);
    }
}

package ca.atlasengine.pathfinding;

import ca.atlasengine.pathfinding.internal.profile.BuiltinMobProfiles;
import ca.atlasengine.pathfinding.internal.terrain.TerrainClassifier;
import ca.atlasengine.pathfinding.internal.terrain.TerrainCosts;
import ca.atlasengine.pathfinding.profile.NavigationProfile;
import ca.atlasengine.pathfinding.profile.PlatformJumpCapabilities;
import ca.atlasengine.pathfinding.result.PathNode;
import ca.atlasengine.pathfinding.result.PathResult;
import ca.atlasengine.pathfinding.search.EntityPathfinder;
import ca.atlasengine.pathfinding.search.NavigationRequest;
import ca.atlasengine.pathfinding.search.SearchControl;
import ca.atlasengine.pathfinding.terrain.TerrainType;
import net.minestom.server.collision.BoundingBox;
import net.minestom.server.coordinate.Pos;
import net.minestom.server.entity.EntityType;
import net.minestom.server.instance.block.Block;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class TerrainPolicyTest {
    private static final BoundingBox MOB = new BoundingBox(0.6, 1.8, 0.6);

    /** Pins the stable defaults used when a profile supplies no override. */
    @Test
    void baselineCostsMatchTargetedGameVersion() {
        assertEquals(-1, TerrainCosts.baseline(TerrainType.BLOCKED));
        assertEquals(0, TerrainCosts.baseline(TerrainType.WALKABLE));
        assertEquals(-1, TerrainCosts.baseline(TerrainType.LAVA));
        assertEquals(8, TerrainCosts.baseline(TerrainType.WATER));
        assertEquals(0, TerrainCosts.baseline(TerrainType.WATER_BORDER));
        assertEquals(8, TerrainCosts.baseline(TerrainType.FIRE_IN_NEIGHBOR));
        assertEquals(16, TerrainCosts.baseline(TerrainType.FIRE));
        assertEquals(-1, TerrainCosts.baseline(TerrainType.DAMAGING));
        assertEquals(4, TerrainCosts.baseline(TerrainType.BREACH));
        assertEquals(8, TerrainCosts.baseline(TerrainType.STICKY_HONEY));
        assertEquals(4,
                TerrainCosts.baseline(TerrainType.BIG_MOBS_CLOSE_TO_DANGER));
        assertEquals(27, TerrainType.values().length);
    }

    /** Every category must be priced. */
    @Test
    void everyCategoryHasABaselineCost() {
        for (TerrainType type : TerrainType.values()) {
            assertDoesNotThrow(() -> TerrainCosts.baseline(type), type.name());
        }
    }

    /** A profile override must win over the baseline for that category only. */
    @Test
    void profileOverridesLayerOverBaseline() {
        NavigationProfile lavaWalker = NavigationProfile.builder()
                .terrainCost(TerrainType.LAVA, 0)
                .build();

        assertEquals(0, lavaWalker.terrainCost(TerrainType.LAVA));
        assertEquals(TerrainCosts.baseline(TerrainType.WATER),
                lavaWalker.terrainCost(TerrainType.WATER));
    }

    /**
     * TerrainType is exported, so ordinals are public API: they drive consumer
     * EnumMap iteration order, ordinal-indexed arrays, and numeric
     * serialization. Reordering breaks those silently rather than loudly, so
     * this pins the whole sequence. Append new categories at the end only.
     */
    @Test
    void declarationOrderIsStableBecauseOrdinalsAreExported() {
        String[] expected = {
                "BLOCKED", "OPEN", "WALKABLE", "WALKABLE_DOOR", "TRAPDOOR",
                "POWDER_SNOW", "ON_TOP_OF_POWDER_SNOW", "FENCE", "LAVA",
                "WATER", "WATER_BORDER", "RAIL", "UNPASSABLE_RAIL",
                "FIRE_IN_NEIGHBOR", "FIRE", "DAMAGING_IN_NEIGHBOR", "DAMAGING",
                "DOOR_OPEN", "DOOR_WOOD_CLOSED", "DOOR_IRON_CLOSED", "BREACH",
                "LEAVES", "STICKY_HONEY", "COCOA", "DAMAGE_CAUTIOUS",
                "ON_TOP_OF_TRAPDOOR", "BIG_MOBS_CLOSE_TO_DANGER"
        };

        assertArrayEquals(expected,
                java.util.Arrays.stream(TerrainType.values())
                        .map(Enum::name).toArray(String[]::new));
    }

    @Test
    void rawClassifierMatchesExpectedHazardFamilies() {
        assertEquals(TerrainType.DAMAGING, TerrainClassifier.raw(Block.CACTUS));
        assertEquals(TerrainType.DAMAGING, TerrainClassifier.raw(Block.SWEET_BERRY_BUSH));
        assertEquals(TerrainType.FIRE, TerrainClassifier.raw(Block.FIRE));
        assertEquals(TerrainType.FIRE, TerrainClassifier.raw(Block.MAGMA_BLOCK));
        assertEquals(TerrainType.LAVA, TerrainClassifier.raw(Block.LAVA));
        assertEquals(TerrainType.WATER, TerrainClassifier.raw(Block.WATER));
        assertEquals(TerrainType.STICKY_HONEY, TerrainClassifier.raw(Block.HONEY_BLOCK));
        assertEquals(TerrainType.DAMAGE_CAUTIOUS, TerrainClassifier.raw(Block.WITHER_ROSE));
        assertEquals(TerrainType.POWDER_SNOW, TerrainClassifier.raw(Block.POWDER_SNOW));
        assertEquals(TerrainType.RAIL, TerrainClassifier.raw(Block.RAIL));
        assertEquals(TerrainType.FENCE, TerrainClassifier.raw(Block.OAK_FENCE));
        assertEquals(TerrainType.DAMAGE_CAUTIOUS, TerrainClassifier.raw(Block.SULFUR_SPIKE));
    }

    @Test
    void airIsWalkableOnlyOverSomethingThatHoldsABodyUp() {
        TestWorld rail = new TestWorld().set(0, 0, 0, Block.RAIL);
        TestWorld fence = new TestWorld().set(0, 0, 0, Block.OAK_FENCE);
        TestWorld bamboo = new TestWorld().set(0, 0, 0, Block.BAMBOO);

        // A rail has a terrain type of its own and no shape to stand on.
        assertEquals(TerrainType.OPEN,
                TerrainClassifier.classify(rail, new Pos(0.5, 1, 0.5), MOB,
                        NavigationProfile.DEFAULT));
        assertEquals(TerrainType.WALKABLE,
                TerrainClassifier.classify(fence, new Pos(0.5, 1, 0.5), MOB,
                        NavigationProfile.DEFAULT));
        // A stalk in the corner of its cell is solid and still not under a body centred there.
        assertEquals(TerrainType.OPEN,
                TerrainClassifier.classify(bamboo, new Pos(0.5, 1, 0.5), MOB,
                        NavigationProfile.DEFAULT));
    }

    @Test
    void entityTypeRegistrySelectsSpecialProfiles() {
        assertSame(BuiltinMobProfiles.STRIDER,
                BuiltinMobProfiles.forEntityType(EntityType.STRIDER));
        assertSame(BuiltinMobProfiles.ENDERMAN,
                BuiltinMobProfiles.forEntityType(EntityType.ENDERMAN));
        assertSame(BuiltinMobProfiles.VILLAGER,
                BuiltinMobProfiles.forEntityType(EntityType.VILLAGER));
        assertSame(BuiltinMobProfiles.FOX, BuiltinMobProfiles.forEntityType(EntityType.FOX));
        assertSame(BuiltinMobProfiles.WATER_ANIMAL,
                BuiltinMobProfiles.forEntityType(EntityType.COD));
        assertSame(BuiltinMobProfiles.BEE, BuiltinMobProfiles.forEntityType(EntityType.BEE));
        assertSame(BuiltinMobProfiles.SNIFFER,
                BuiltinMobProfiles.forEntityType(EntityType.SNIFFER));
        assertSame(BuiltinMobProfiles.CAMEL, BuiltinMobProfiles.forEntityType(EntityType.CAMEL));
        assertSame(BuiltinMobProfiles.BREEZE, BuiltinMobProfiles.forEntityType(EntityType.BREEZE));
        assertSame(BuiltinMobProfiles.COPPER_GOLEM,
                BuiltinMobProfiles.forEntityType(EntityType.COPPER_GOLEM));
    }

    @Test
    void specializedMobCostsMatchExpectedProfiles() {
        assertEquals(-1, BuiltinMobProfiles.BEE.terrainCost(TerrainType.WATER));
        assertEquals(16, BuiltinMobProfiles.BEE.terrainCost(TerrainType.WATER_BORDER));
        assertEquals(-1, BuiltinMobProfiles.PARROT.terrainCost(TerrainType.COCOA));
        assertEquals(-1, BuiltinMobProfiles.SNIFFER.terrainCost(TerrainType.DAMAGE_CAUTIOUS));
        assertEquals(-1, BuiltinMobProfiles.GOAT.terrainCost(TerrainType.POWDER_SNOW));
        assertTrue(BuiltinMobProfiles.CAMEL.canWalkOverFences());
        assertEquals(0, BuiltinMobProfiles.RAVAGER.terrainCost(TerrainType.LEAVES));
        assertEquals(8, BuiltinMobProfiles.WITHER_SKELETON.terrainCost(TerrainType.LAVA));
        assertEquals(-1, BuiltinMobProfiles.BREEZE.terrainCost(TerrainType.FIRE));
        assertTrue(BuiltinMobProfiles.COPPER_GOLEM.canOpenDoors());
        assertEquals(-1, BuiltinMobProfiles.TURTLE.terrainCost(TerrainType.DOOR_OPEN));
    }

    @Test
    void customProfileOverridesAreImmutableAndModular() {
        NavigationProfile custom = BuiltinMobProfiles.ANIMAL.toBuilder()
                .terrainCost(TerrainType.FIRE, 0)
                .terrainCost(TerrainType.FIRE_IN_NEIGHBOR, 0)
                .build();
        assertEquals(0, custom.terrainCost(TerrainType.FIRE));
        assertEquals(-1, BuiltinMobProfiles.ANIMAL.terrainCost(TerrainType.FIRE));
        assertThrows(UnsupportedOperationException.class,
                () -> custom.terrainCosts().put(TerrainType.LAVA, 0.0));
    }

    @Test
    void camelUsesItsStepHeightToCrossFence() {
        TestWorld world = lane();
        for (int x = -2; x <= 8; x++) {
            world.column(x, -1, 1, 4, Block.STONE);
            world.column(x, 1, 1, 4, Block.STONE);
        }
        world.set(2, 1, 0, Block.OAK_FENCE);
        BoundingBox box = new BoundingBox(0.9, 1.8, 0.9);
        EntityPathfinder pathfinder = new EntityPathfinder();

        PathResult camel = pathfinder.findPath(NavigationRequest.builder(
                        world, new Pos(0.5, 1, 0.5), new Pos(5.5, 1, 0.5), box,
                        NavigationProfile.of(
                                EntityType.CAMEL))
                .maxPathLength(20)
                .maxVisitedMultiplier(8)
                .build(), SearchControl.NONE);
        PathResult cow = pathfinder.findPath(NavigationRequest.builder(
                        world, new Pos(0.5, 1, 0.5), new Pos(5.5, 1, 0.5), box,
                        NavigationProfile.of(EntityType.COW))
                .maxPathLength(20)
                .maxVisitedMultiplier(8)
                .build(), SearchControl.NONE);
        NavigationProfile tallButForbidden = NavigationProfile.builder().maxStepHeight(1.5).build();
        PathResult noFenceCapability = pathfinder.findPath(
                NavigationRequest.builder(
                                world, new Pos(0.5, 1, 0.5),
                                new Pos(5.5, 1, 0.5), box, tallButForbidden)
                        .maxPathLength(20)
                        .maxVisitedMultiplier(8)
                        .build(), SearchControl.NONE);

        assertTrue(camel.found(), camel::toString);
        assertTrue(camel.nodes().stream().anyMatch(node -> node.y() > 2),
                "camel must actually step over the 1.5-block collision shape");
        assertFalse(cow.found(), "ordinary one-block step height cannot cross a fence");
        assertFalse(noFenceCapability.found(),
                "step height alone must not bypass canWalkOverFences");
    }

    @Test
    void platformJumpCapabilityCannotBypassFencePermission() {
        TestWorld world = lane();
        for (int x = -2; x <= 8; x++) {
            world.column(x, -1, 1, 4, Block.STONE);
            world.column(x, 1, 1, 4, Block.STONE);
        }
        world.set(2, 1, 0, Block.OAK_FENCE);
        NavigationProfile jumping = NavigationProfile.DEFAULT
                .toBuilder().platformJump(PlatformJumpCapabilities.builder()
                        .maxHorizontalDistance(4)
                        .maxRise(1)
                        .maxDrop(2)
                        .apexClearance(1)
                        .build()).build();
        NavigationProfile profile = jumping.toBuilder().build();

        PathResult result = new EntityPathfinder().findPath(
                NavigationRequest.builder(world,
                                new Pos(0.5, 1, 0.5),
                                new Pos(5.5, 1, 0.5),
                                new BoundingBox(0.8, 1.8, 0.8), profile)
                        .maxPathLength(20)
                        .maxVisitedMultiplier(8)
                        .build(),
                SearchControl.NONE);

        assertFalse(result.found(), result::toString);
        assertTrue(result.nodes().stream().noneMatch(node ->
                        node.movement() == PathNode.Movement.JUMP),
                "a fence is an obstacle, not an unsupported platform gap");
    }

    @Test
    void discreteHorizontalVolumeUsesIndependentWidthAndDepth() {
        TestWorld world = new TestWorld().floor(
                -2, 4, -2, 4, 0, Block.STONE);
        world.set(0, 1, 1, Block.STONE);
        BoundingBox nonSquare = new BoundingBox(1.8, 1.8, 0.2);

        TerrainType type = TerrainClassifier.classifyAnchored(
                world, 0, 1, 0, nonSquare, NavigationProfile.DEFAULT);

        assertEquals(TerrainType.WALKABLE, type,
                "a custom shallow Z footprint must not include the adjacent "
                        + "row merely because the entity is wide on X");
    }

    @Test
    void wardenUsesHorizontalOnlyMovementEdgeCost() {
        assertTrue(NavigationProfile.of(EntityType.WARDEN).horizontalEdgeCost());
        assertFalse(NavigationProfile.of(EntityType.ZOMBIE).horizontalEdgeCost());
    }

    @Test
    void amphibiousWaterBorderIsClassifiedBeforeVolumeSelection() {
        TestWorld world = new TestWorld()
                .floor(-2, 4, -2, 4, 0, Block.STONE)
                .set(0, 1, 0, Block.WATER);
        BoundingBox wide = new BoundingBox(1.01, 0.5, 1.01);
        NavigationProfile profile = NavigationProfile.builder()
                .terrainCost(TerrainType.WATER, 0)
                .terrainCost(TerrainType.WATER_BORDER, 4)
                .build();

        TerrainType type = TerrainClassifier.classifyAnchoredAmphibious(
                world, 0, 1, 0, wide, profile, SearchControl.NONE);

        assertEquals(TerrainType.WATER_BORDER, type,
                "each WATER cell becomes WATER_BORDER before the complete "
                        + "entity volume is aggregated");
    }

    private static TestWorld lane() {
        return new TestWorld().floor(-2, 8, -3, 3, 0, Block.STONE);
    }
}

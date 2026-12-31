package ca.atlasengine.pathfinding;

import ca.atlasengine.pathfinding.internal.profile.BuiltinMobProfiles;
import ca.atlasengine.pathfinding.internal.profile.BuiltinNavigationProfiles;
import ca.atlasengine.pathfinding.profile.NavigationMode;
import ca.atlasengine.pathfinding.profile.NavigationProfile;
import ca.atlasengine.pathfinding.search.EntityPathfinder;
import ca.atlasengine.pathfinding.search.NavigationRequest;
import ca.atlasengine.pathfinding.search.SearchControl;
import ca.atlasengine.pathfinding.terrain.TerrainType;
import net.minestom.server.coordinate.Pos;
import net.minestom.server.instance.block.Block;
import net.minestom.server.entity.EntityCreature;
import net.minestom.server.entity.EntityType;
import net.minestom.server.entity.metadata.AgeableMobMeta;
import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Auditable expectations transcribed from the 26.2 entity constructors,
 * registerGoals methods, and navigation factories.
 */
class BuiltinProfileAuditTest {
    @Test
    void combatChangesWhichFallsAMobWillPlan() {
        TestWorld world = new TestWorld().set(0, 4, 0, Block.STONE)
                .floor(1, 3, 0, 0, 0, Block.STONE);
        var start = new Pos(0.5, 5, 0.5);
        var goal = new Pos(2.5, 1, 0.5);
        var creeper = new EntityCreature(EntityType.CREEPER);
        var zombie = new EntityCreature(EntityType.ZOMBIE);
        var finder = new EntityPathfinder();
        var passive = NavigationProfile.of(creeper);
        assertEquals(3, passive.maxFallDistance());
        assertFalse(finder.findPath(NavigationRequest.builder(world, start, goal,
                creeper.getBoundingBox(), passive).build(), SearchControl.NONE).found());

        creeper.setHealth(10);
        creeper.setTarget(zombie);
        var attacking = NavigationProfile.of(creeper);
        assertEquals(12, attacking.maxFallDistance());
        assertTrue(finder.findPath(NavigationRequest.builder(world, start, goal,
                creeper.getBoundingBox(), attacking).build(), SearchControl.NONE).found());
        assertEquals(3, passive.maxFallDistance());
        creeper.setTarget(null);
        assertSame(passive, NavigationProfile.of(creeper));
        zombie.setTarget(creeper);
        zombie.setHealth(1);
        assertEquals(3, NavigationProfile.of(zombie).maxFallDistance());
    }

    @Test
    void constructorMalusOverridesAreExact() {
        assertOverrides(BuiltinMobProfiles.ANIMAL,
                TerrainType.FIRE_IN_NEIGHBOR, 16,
                TerrainType.FIRE, -1);
        assertOverrides(BuiltinMobProfiles.WATER_ANIMAL,
                TerrainType.WATER, 0);
        assertOverrides(BuiltinMobProfiles.NAUTILUS,
                TerrainType.FIRE_IN_NEIGHBOR, 16,
                TerrainType.FIRE, -1,
                TerrainType.WATER, 0);
        assertOverrides(BuiltinMobProfiles.PIGLIN,
                TerrainType.FIRE_IN_NEIGHBOR, 16,
                TerrainType.FIRE, -1);
        assertOverrides(BuiltinMobProfiles.ZOMBIFIED_PIGLIN,
                TerrainType.LAVA, 8);
        assertOverrides(BuiltinMobProfiles.BLAZE,
                TerrainType.WATER, -1,
                TerrainType.LAVA, 8,
                TerrainType.FIRE_IN_NEIGHBOR, 0,
                TerrainType.FIRE, 0);
        assertOverrides(BuiltinMobProfiles.STRIDER,
                TerrainType.WATER, -1,
                TerrainType.LAVA, 0,
                TerrainType.FIRE_IN_NEIGHBOR, 0,
                TerrainType.FIRE, 0);
        assertOverrides(BuiltinMobProfiles.COPPER_GOLEM,
                TerrainType.FIRE_IN_NEIGHBOR, 16,
                TerrainType.DAMAGING_IN_NEIGHBOR, 16,
                TerrainType.FIRE, -1);
        assertOverrides(BuiltinMobProfiles.BREEZE,
                TerrainType.ON_TOP_OF_TRAPDOOR, -1,
                TerrainType.FIRE, -1);
    }

    @Test
    void inheritedAnimalOverridesAreNotAppliedToUnrelatedAquaticMobs() {
        assertEquals(16, BuiltinMobProfiles.NAUTILUS.terrainCost(TerrainType.FIRE_IN_NEIGHBOR));
        assertEquals(8, BuiltinMobProfiles.WATER_ANIMAL.terrainCost(TerrainType.FIRE_IN_NEIGHBOR));
        assertEquals(-1, BuiltinMobProfiles.NAUTILUS.terrainCost(TerrainType.FIRE));
        assertEquals(16, BuiltinMobProfiles.WATER_ANIMAL.terrainCost(TerrainType.FIRE));
        assertFalse(BuiltinMobProfiles.WATER_ANIMAL.canPassDoors());
        assertFalse(BuiltinMobProfiles.NAUTILUS.canPassDoors());
    }

    @Test
    void floatGoalCapabilityIsOnlyPresentForMobsThatInstallIt() {
        assertFalse(BuiltinMobProfiles.ANIMAL.canFloat());
        assertTrue(BuiltinMobProfiles.FLOATING_ANIMAL.canFloat());
        assertFalse(BuiltinMobProfiles.FROG.canFloat());
        assertFalse(BuiltinMobProfiles.TURTLE.canFloat());
        assertFalse(BuiltinMobProfiles.AXOLOTL.canFloat());
        assertTrue(BuiltinMobProfiles.FOX.canFloat());
        assertTrue(BuiltinMobProfiles.BEE.canFloat());
        assertTrue(BuiltinMobProfiles.WOLF.canFloat());
        assertTrue(BuiltinMobProfiles.CHICKEN.canFloat());
        assertTrue(BuiltinMobProfiles.ALLAY.canFloat());
        assertTrue(BuiltinMobProfiles.WITHER.canFloat());
        assertTrue(BuiltinMobProfiles.VEX.canFloat());
        assertTrue(BuiltinMobProfiles.HAPPY_GHAST.canFloat());
    }

    @Test
    void everyStaticDoorAndFenceAssignmentIsRepresented() {
        assertTrue(BuiltinMobProfiles.VILLAGER.canOpenDoors());
        assertTrue(BuiltinMobProfiles.PIGLIN.canOpenDoors());
        assertTrue(BuiltinMobProfiles.COPPER_GOLEM.canOpenDoors());
        assertFalse(NavigationProfile.DEFAULT.canOpenDoors());
        assertTrue(BuiltinMobProfiles.CAMEL.canWalkOverFences());
        assertFalse(BuiltinMobProfiles.ANIMAL.canWalkOverFences());
    }

    @Test
    void allSpecializedEntityMappingsMatchExpectedBehaviorFamilies() {
        assertProfile(BuiltinMobProfiles.FLOATING_ANIMAL,
                EntityType.COW, EntityType.SHEEP, EntityType.PIG, EntityType.HORSE,
                EntityType.DONKEY, EntityType.MULE, EntityType.RABBIT,
                EntityType.ARMADILLO, EntityType.LLAMA, EntityType.TRADER_LLAMA,
                EntityType.MOOSHROOM, EntityType.CAT, EntityType.OCELOT,
                EntityType.PANDA, EntityType.POLAR_BEAR, EntityType.SKELETON_HORSE,
                EntityType.ZOMBIE_HORSE);
        assertProfile(BuiltinMobProfiles.ANIMAL, EntityType.HOGLIN);
        assertProfile(BuiltinMobProfiles.CAMEL, EntityType.CAMEL, EntityType.CAMEL_HUSK);
        assertProfile(BuiltinMobProfiles.PIGLIN, EntityType.PIGLIN, EntityType.PIGLIN_BRUTE);
        assertProfile(BuiltinMobProfiles.NAUTILUS, EntityType.NAUTILUS,
                EntityType.ZOMBIE_NAUTILUS);
        assertProfile(BuiltinMobProfiles.FLOATING_DEFAULT,
                EntityType.SLIME, EntityType.MAGMA_CUBE, EntityType.SULFUR_CUBE,
                EntityType.SPIDER, EntityType.CAVE_SPIDER, EntityType.CREEPER);
        assertProfile(BuiltinMobProfiles.ALLAY, EntityType.ALLAY);
        assertProfile(BuiltinMobProfiles.WITHER, EntityType.WITHER);
        assertProfile(BuiltinMobProfiles.VEX, EntityType.VEX);
        assertProfile(BuiltinMobProfiles.HAPPY_GHAST, EntityType.HAPPY_GHAST);
    }

    @Test
    void navigationFactoryFlagsAndFamiliesAreExactForAuditedMobs() {
        assertFalse(NavigationProfile.of(EntityType.ZOMBIE).climbables().enabled());
        assertFalse(NavigationProfile.of(EntityType.HORSE).climbables().enabled(),
                "horses override LivingEntity.onClimbable to false");
        assertFalse(NavigationProfile.of(EntityType.SPIDER).climbables().enabled(),
                "spiders use collision wall climbing, not ladder graph edges");
        assertEquals(NavigationMode.WATER,
                NavigationProfile.of(EntityType.NAUTILUS).mode());
        assertEquals(NavigationMode.GROUND,
                NavigationProfile.of(EntityType.SQUID).mode(),
                "Squid inherits Mob's ground navigation; its swim movement is not path navigation");
        assertEquals(NavigationMode.GROUND,
                NavigationProfile.of(EntityType.GLOW_SQUID).mode(),
                "Glow squid inherits squid's non-navigation aquatic movement");
        assertEquals(NavigationMode.FLYING,
                NavigationProfile.of(EntityType.ALLAY).mode());
        assertEquals(NavigationMode.GROUND,
                NavigationProfile.of(EntityType.VEX).mode(),
                "Vex flies through its move control but does not install FlyingPathNavigation");
        assertFalse(NavigationProfile.of(EntityType.COD).canPassDoors());
        assertTrue(NavigationProfile.of(EntityType.COD)
                .directPathIgnoresFluids());
        assertFalse(NavigationProfile.of(EntityType.BEE)
                .directPathIgnoresFluids());

        NavigationProfile camelHusk =
                NavigationProfile.of(EntityType.CAMEL_HUSK);
        assertEquals(1.5, camelHusk.maxStepHeight());
        assertTrue(camelHusk.canWalkOverFences());

        assertEquals(NavigationMode.GROUND,
                NavigationProfile.of(EntityType.HAPPY_GHAST)
                        .mode(),
                "type-only selection represents the default adult state");
        EntityCreature ghast = new EntityCreature(EntityType.HAPPY_GHAST);
        assertEquals(NavigationMode.GROUND,
                NavigationProfile.of(ghast).mode());
        assertFalse(NavigationProfile.of(ghast)
                .directPathIgnoresFluids());
        ((AgeableMobMeta) ghast.getEntityMeta()).setBaby(true);
        assertEquals(NavigationMode.FLYING,
                NavigationProfile.of(ghast).mode());
        assertFalse(NavigationProfile.of(ghast)
                .directPathIgnoresFluids());
        assertEquals(48, BuiltinNavigationProfiles.requiredPathLength(ghast));
        assertEquals(48, BuiltinNavigationProfiles.requiredPathLength(
                new EntityCreature(EntityType.ALLAY)));
        assertEquals(48, BuiltinNavigationProfiles.requiredPathLength(
                new EntityCreature(EntityType.BEE)));
        assertEquals(48, BuiltinNavigationProfiles.requiredPathLength(
                new EntityCreature(EntityType.COPPER_GOLEM)));
        assertEquals(48, BuiltinNavigationProfiles.requiredPathLength(
                new EntityCreature(EntityType.VILLAGER)));
        assertEquals(40, BuiltinNavigationProfiles.requiredPathLength(
                new EntityCreature(EntityType.LLAMA)));
        assertEquals(40, BuiltinNavigationProfiles.requiredPathLength(
                new EntityCreature(EntityType.TRADER_LLAMA)));
        assertEquals(32, BuiltinNavigationProfiles.requiredPathLength(
                new EntityCreature(EntityType.FOX)));
        assertEquals(16, BuiltinNavigationProfiles.requiredPathLength(
                new EntityCreature(EntityType.ZOMBIE)));

        NavigationProfile sniffer =
                NavigationProfile.of(EntityType.SNIFFER);
        assertEquals(-1, sniffer.terrainCost(TerrainType.WATER));
        assertEquals(0, BuiltinNavigationProfiles.withLiveTerrainState(
                sniffer, EntityType.SNIFFER, true, false).terrainCost(TerrainType.WATER));
        assertEquals(0, BuiltinNavigationProfiles.withLiveTerrainState(
                sniffer, EntityType.SNIFFER, false, true).terrainCost(TerrainType.WATER));
        assertSame(sniffer, BuiltinNavigationProfiles.withLiveTerrainState(
                sniffer, EntityType.SNIFFER, false, false));
        assertEquals(-1, sniffer.terrainCost(TerrainType.WATER),
                "request snapshots must not mutate the baseline profile");

        NavigationProfile rider =
                NavigationProfile.of(EntityType.ZOMBIE);
        NavigationProfile striderRider =
                BuiltinNavigationProfiles.withVehicleTerrainProfile(
                        rider, EntityType.STRIDER);
        assertEquals(BuiltinMobProfiles.STRIDER.terrainCosts(), striderRider.terrainCosts());
        assertTrue(striderRider.standsOnLava());
        assertEquals(rider.maxFallDistance(), striderRider.maxFallDistance(),
                "the rider keeps its own body");
        assertEquals(0, striderRider.terrainCost(TerrainType.LAVA));
        assertSame(rider, BuiltinNavigationProfiles.withVehicleTerrainProfile(
                rider, EntityType.HORSE));
    }

    private static void assertProfile(NavigationProfile expected, EntityType... types) {
        for (EntityType type : types) {
            assertSame(expected, BuiltinMobProfiles.forEntityType(type), type.key().asString());
        }
    }

    private static void assertOverrides(NavigationProfile profile, Object... entries) {
        var expected = new java.util.EnumMap<TerrainType, Double>(TerrainType.class);
        for (int i = 0; i < entries.length; i += 2) {
            expected.put((TerrainType) entries[i], ((Number) entries[i + 1]).doubleValue());
        }
        assertEquals(Map.copyOf(expected), profile.terrainCosts(), profile.toString());
    }
}

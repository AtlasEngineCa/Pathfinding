package ca.atlasengine.pathfinding.internal.profile;

import ca.atlasengine.pathfinding.profile.NavigationProfile;
import ca.atlasengine.pathfinding.terrain.TerrainType;
import net.minestom.server.entity.EntityType;

import java.util.HashMap;
import java.util.Map;

/**
 * Common entity-profile selection for baseline Minecraft entity families.
 */
public final class BuiltinMobProfiles {
    public static final NavigationProfile FLOATING_DEFAULT = NavigationProfile.DEFAULT.toBuilder()
            .canFloat(true)
            .build();
    public static final NavigationProfile ANIMAL = NavigationProfile.builder()
            .terrainCost(TerrainType.FIRE_IN_NEIGHBOR, 16)
            .terrainCost(TerrainType.FIRE, -1)
            .build();
    public static final NavigationProfile FLOATING_ANIMAL = ANIMAL.toBuilder()
            .canFloat(true)
            .build();
    public static final NavigationProfile VILLAGER = ANIMAL.toBuilder()
            .canOpenDoors(true)
            .canFloat(true)
            .build();
    public static final NavigationProfile STRIDER = NavigationProfile.builder()
            .terrainCost(TerrainType.WATER, -1)
            .terrainCost(TerrainType.LAVA, 0)
            .terrainCost(TerrainType.FIRE_IN_NEIGHBOR, 0)
            .terrainCost(TerrainType.FIRE, 0)
            .standsOnLava(true)
            .build();
    public static final NavigationProfile BLAZE = NavigationProfile.builder()
            .terrainCost(TerrainType.WATER, -1)
            .terrainCost(TerrainType.LAVA, 8)
            .terrainCost(TerrainType.FIRE_IN_NEIGHBOR, 0)
            .terrainCost(TerrainType.FIRE, 0)
            .build();
    public static final NavigationProfile ENDERMAN = NavigationProfile.builder()
            .terrainCost(TerrainType.WATER, -1)
            .canFloat(true)
            .build();
    public static final NavigationProfile WATER_ANIMAL = NavigationProfile.builder()
            .terrainCost(TerrainType.WATER, 0)
            .canPassDoors(false)
            .build();
    public static final NavigationProfile NAUTILUS = ANIMAL.toBuilder()
            .terrainCost(TerrainType.WATER, 0)
            .canPassDoors(false)
            .build();
    public static final NavigationProfile AMPHIBIOUS = NavigationProfile.builder()
            .terrainCost(TerrainType.WATER, 0)
            .build();
    public static final NavigationProfile AXOLOTL = ANIMAL.toBuilder()
            .terrainCost(TerrainType.WATER, 0)
            .build();
    public static final NavigationProfile TURTLE = ANIMAL.toBuilder()
            .terrainCost(TerrainType.WATER, 0)
            .terrainCost(TerrainType.DOOR_IRON_CLOSED, -1)
            .terrainCost(TerrainType.DOOR_WOOD_CLOSED, -1)
            .terrainCost(TerrainType.DOOR_OPEN, -1)
            .build();
    public static final NavigationProfile FROG = ANIMAL.toBuilder()
            .terrainCost(TerrainType.WATER, 4)
            .terrainCost(TerrainType.TRAPDOOR, -1)
            .prefersJumpToPreferredBlocks(true)
            .build();
    public static final NavigationProfile FOX = ANIMAL.toBuilder()
            .terrainCost(TerrainType.DAMAGING_IN_NEIGHBOR, 0)
            .terrainCost(TerrainType.DAMAGING, 0)
            .canFloat(true)
            .build();
    public static final NavigationProfile WARDEN = NavigationProfile.builder()
            .terrainCost(TerrainType.UNPASSABLE_RAIL, 0)
            .terrainCost(TerrainType.DAMAGING, 8)
            .terrainCost(TerrainType.POWDER_SNOW, 8)
            .terrainCost(TerrainType.LAVA, 8)
            .terrainCost(TerrainType.FIRE, 0)
            .terrainCost(TerrainType.FIRE_IN_NEIGHBOR, 0)
            .canFloat(true)
            .build();
    public static final NavigationProfile BEE = ANIMAL.toBuilder()
            .terrainCost(TerrainType.FIRE, -1)
            .terrainCost(TerrainType.WATER, -1)
            .terrainCost(TerrainType.WATER_BORDER, 16)
            .terrainCost(TerrainType.COCOA, -1)
            .terrainCost(TerrainType.FENCE, -1)
            .canFloat(true)
            .build();
    public static final NavigationProfile PARROT = ANIMAL.toBuilder()
            .terrainCost(TerrainType.FIRE_IN_NEIGHBOR, -1)
            .terrainCost(TerrainType.FIRE, -1)
            .terrainCost(TerrainType.COCOA, -1)
            .canFloat(true)
            .build();
    public static final NavigationProfile SNIFFER = ANIMAL.toBuilder()
            .terrainCost(TerrainType.WATER, -1)
            .terrainCost(TerrainType.ON_TOP_OF_POWDER_SNOW, -1)
            .terrainCost(TerrainType.DAMAGE_CAUTIOUS, -1)
            .canFloat(true)
            .build();
    public static final NavigationProfile GOAT = ANIMAL.toBuilder()
            .terrainCost(TerrainType.POWDER_SNOW, -1)
            .terrainCost(TerrainType.ON_TOP_OF_POWDER_SNOW, -1)
            .canFloat(true)
            .build();
    public static final NavigationProfile WOLF = ANIMAL.toBuilder()
            .terrainCost(TerrainType.POWDER_SNOW, -1)
            .terrainCost(TerrainType.ON_TOP_OF_POWDER_SNOW, -1)
            .canFloat(true)
            .build();
    /** 26.4 Frostbite: a zombie that walks through powder snow. */
    public static final NavigationProfile FROSTBITE = NavigationProfile.builder()
            .terrainCost(TerrainType.POWDER_SNOW, 0)
            .terrainCost(TerrainType.ON_TOP_OF_POWDER_SNOW, 0)
            .build();
    public static final NavigationProfile CAMEL = ANIMAL.toBuilder()
            .canFloat(true)
            .canWalkOverFences(true)
            .build();
    public static final NavigationProfile CHICKEN = ANIMAL.toBuilder()
            .terrainCost(TerrainType.WATER, 0)
            .canFloat(true)
            .build();
    public static final NavigationProfile RAVAGER = NavigationProfile.builder()
            .terrainCost(TerrainType.LEAVES, 0)
            .canFloat(true)
            .build();
    public static final NavigationProfile WITHER_SKELETON = NavigationProfile.builder()
            .terrainCost(TerrainType.LAVA, 8)
            .build();
    public static final NavigationProfile ZOMBIFIED_PIGLIN = NavigationProfile.builder()
            .terrainCost(TerrainType.LAVA, 8)
            .build();
    public static final NavigationProfile PIGLIN = NavigationProfile.builder()
            .terrainCost(TerrainType.FIRE_IN_NEIGHBOR, 16)
            .terrainCost(TerrainType.FIRE, -1)
            .canOpenDoors(true)
            .build();
    public static final NavigationProfile ALLAY = NavigationProfile.builder()
            .canFloat(true)
            .build();
    public static final NavigationProfile WITHER = NavigationProfile.builder()
            .canFloat(true)
            .build();
    public static final NavigationProfile VEX = NavigationProfile.builder()
            .canFloat(true)
            .build();
    public static final NavigationProfile HAPPY_GHAST = ANIMAL.toBuilder()
            .canFloat(true)
            .build();
    public static final NavigationProfile BREEZE = NavigationProfile.builder()
            .terrainCost(TerrainType.ON_TOP_OF_TRAPDOOR, -1)
            .terrainCost(TerrainType.FIRE, -1)
            .build();
    public static final NavigationProfile COPPER_GOLEM = NavigationProfile.builder()
            .terrainCost(TerrainType.FIRE_IN_NEIGHBOR, 16)
            .terrainCost(TerrainType.DAMAGING_IN_NEIGHBOR, 16)
            .terrainCost(TerrainType.FIRE, -1)
            .canOpenDoors(true)
            .build();
    public static final NavigationProfile CREAKING = NavigationProfile.builder()
            .terrainCost(TerrainType.DAMAGING, 8)
            .terrainCost(TerrainType.POWDER_SNOW, 8)
            .terrainCost(TerrainType.LAVA, 8)
            .terrainCost(TerrainType.FIRE, 0)
            .terrainCost(TerrainType.FIRE_IN_NEIGHBOR, 0)
            .canFloat(true)
            .build();

    private static final Map<EntityType, NavigationProfile> PROFILES = profiles();

    private BuiltinMobProfiles() {
    }

    public static NavigationProfile forEntityType(EntityType entityType) {
        if (entityType == null) throw new IllegalArgumentException("entityType");
        return PROFILES.getOrDefault(entityType, NavigationProfile.DEFAULT);
    }

    private static Map<EntityType, NavigationProfile> profiles() {
        Map<EntityType, NavigationProfile> profiles = new HashMap<>();
        assign(profiles, STRIDER, EntityType.STRIDER);
        assign(profiles, BLAZE, EntityType.BLAZE);
        assign(profiles, ENDERMAN, EntityType.ENDERMAN);
        assign(profiles, WARDEN, EntityType.WARDEN);
        assign(profiles, CREAKING, EntityType.CREAKING);
        assign(profiles, FOX, EntityType.FOX);
        assign(profiles, BEE, EntityType.BEE);
        assign(profiles, PARROT, EntityType.PARROT);
        assign(profiles, SNIFFER, EntityType.SNIFFER);
        assign(profiles, GOAT, EntityType.GOAT);
        assign(profiles, WOLF, EntityType.WOLF);
        assign(profiles, FROSTBITE, EntityType.FROSTBITE);
        assign(profiles, CHICKEN, EntityType.CHICKEN);
        assign(profiles, RAVAGER, EntityType.RAVAGER);
        assign(profiles, WITHER_SKELETON, EntityType.WITHER_SKELETON);
        assign(profiles, ZOMBIFIED_PIGLIN, EntityType.ZOMBIFIED_PIGLIN);
        assign(profiles, PIGLIN, EntityType.PIGLIN, EntityType.PIGLIN_BRUTE);
        assign(profiles, BREEZE, EntityType.BREEZE);
        assign(profiles, COPPER_GOLEM, EntityType.COPPER_GOLEM);
        assign(profiles, ALLAY, EntityType.ALLAY);
        assign(profiles, WITHER, EntityType.WITHER);
        assign(profiles, VEX, EntityType.VEX);
        assign(profiles, HAPPY_GHAST, EntityType.HAPPY_GHAST);
        assign(profiles, VILLAGER, EntityType.VILLAGER, EntityType.WANDERING_TRADER);
        assign(profiles, CAMEL, EntityType.CAMEL, EntityType.CAMEL_HUSK);
        assign(profiles, FLOATING_DEFAULT,
                EntityType.SPIDER, EntityType.CAVE_SPIDER, EntityType.SILVERFISH, EntityType.ENDERMITE,
                EntityType.CREEPER, EntityType.WITCH, EntityType.PILLAGER, EntityType.EVOKER,
                EntityType.ILLUSIONER, EntityType.VINDICATOR, EntityType.SLIME, EntityType.MAGMA_CUBE,
                EntityType.SULFUR_CUBE);
        assign(profiles, WATER_ANIMAL,
                EntityType.COD, EntityType.SALMON, EntityType.PUFFERFISH, EntityType.TROPICAL_FISH,
                EntityType.SQUID, EntityType.GLOW_SQUID, EntityType.GUARDIAN, EntityType.ELDER_GUARDIAN,
                EntityType.TADPOLE, EntityType.DOLPHIN);
        assign(profiles, NAUTILUS, EntityType.NAUTILUS, EntityType.ZOMBIE_NAUTILUS);
        assign(profiles, AXOLOTL, EntityType.AXOLOTL);
        assign(profiles, AMPHIBIOUS, EntityType.DROWNED);
        assign(profiles, TURTLE, EntityType.TURTLE);
        assign(profiles, FROG, EntityType.FROG);
        assign(profiles, FLOATING_ANIMAL,
                EntityType.COW, EntityType.SHEEP, EntityType.PIG, EntityType.HORSE, EntityType.DONKEY,
                EntityType.MULE, EntityType.RABBIT, EntityType.ARMADILLO, EntityType.LLAMA,
                EntityType.TRADER_LLAMA, EntityType.MOOSHROOM, EntityType.CAT, EntityType.OCELOT,
                EntityType.PANDA, EntityType.POLAR_BEAR, EntityType.SKELETON_HORSE,
                EntityType.ZOMBIE_HORSE);
        assign(profiles, ANIMAL, EntityType.HOGLIN);
        return Map.copyOf(profiles);
    }

    private static void assign(Map<EntityType, NavigationProfile> profiles,
                               NavigationProfile profile, EntityType... types) {
        for (EntityType type : types) {
            if (profiles.put(type, profile) != null) {
                throw new IllegalStateException("two profiles for " + type);
            }
        }
    }
}

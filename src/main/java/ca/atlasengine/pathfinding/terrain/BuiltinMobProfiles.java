package ca.atlasengine.pathfinding.terrain;

import net.minestom.server.entity.EntityType;

import java.util.HashMap;
import java.util.Map;

/**
 * Common entity-profile selection for baseline Minecraft entity families.
 */
public final class BuiltinMobProfiles {
    private static final Map<EntityType, MobTraversalProfile> PROFILES = profiles();

    private BuiltinMobProfiles() {
    }

    public static MobTraversalProfile forEntityType(EntityType entityType) {
        if (entityType == null) throw new IllegalArgumentException("entityType");
        return PROFILES.getOrDefault(entityType, MobTraversalProfile.DEFAULT);
    }

    private static Map<EntityType, MobTraversalProfile> profiles() {
        Map<EntityType, MobTraversalProfile> profiles = new HashMap<>();
        assign(profiles, MobTraversalProfile.STRIDER, EntityType.STRIDER);
        assign(profiles, MobTraversalProfile.BLAZE, EntityType.BLAZE);
        assign(profiles, MobTraversalProfile.ENDERMAN, EntityType.ENDERMAN);
        assign(profiles, MobTraversalProfile.WARDEN, EntityType.WARDEN);
        assign(profiles, MobTraversalProfile.CREAKING, EntityType.CREAKING);
        assign(profiles, MobTraversalProfile.FOX, EntityType.FOX);
        assign(profiles, MobTraversalProfile.BEE, EntityType.BEE);
        assign(profiles, MobTraversalProfile.PARROT, EntityType.PARROT);
        assign(profiles, MobTraversalProfile.SNIFFER, EntityType.SNIFFER);
        assign(profiles, MobTraversalProfile.GOAT, EntityType.GOAT);
        assign(profiles, MobTraversalProfile.WOLF, EntityType.WOLF);
        assign(profiles, MobTraversalProfile.FROSTBITE, EntityType.FROSTBITE);
        assign(profiles, MobTraversalProfile.CHICKEN, EntityType.CHICKEN);
        assign(profiles, MobTraversalProfile.RAVAGER, EntityType.RAVAGER);
        assign(profiles, MobTraversalProfile.WITHER_SKELETON, EntityType.WITHER_SKELETON);
        assign(profiles, MobTraversalProfile.ZOMBIFIED_PIGLIN, EntityType.ZOMBIFIED_PIGLIN);
        assign(profiles, MobTraversalProfile.PIGLIN, EntityType.PIGLIN, EntityType.PIGLIN_BRUTE);
        assign(profiles, MobTraversalProfile.BREEZE, EntityType.BREEZE);
        assign(profiles, MobTraversalProfile.COPPER_GOLEM, EntityType.COPPER_GOLEM);
        assign(profiles, MobTraversalProfile.ALLAY, EntityType.ALLAY);
        assign(profiles, MobTraversalProfile.WITHER, EntityType.WITHER);
        assign(profiles, MobTraversalProfile.VEX, EntityType.VEX);
        assign(profiles, MobTraversalProfile.HAPPY_GHAST, EntityType.HAPPY_GHAST);
        assign(profiles, MobTraversalProfile.VILLAGER, EntityType.VILLAGER, EntityType.WANDERING_TRADER);
        assign(profiles, MobTraversalProfile.CAMEL, EntityType.CAMEL, EntityType.CAMEL_HUSK);
        assign(profiles, MobTraversalProfile.FLOATING_DEFAULT,
                EntityType.SPIDER, EntityType.CAVE_SPIDER, EntityType.SILVERFISH, EntityType.ENDERMITE,
                EntityType.CREEPER, EntityType.WITCH, EntityType.PILLAGER, EntityType.EVOKER,
                EntityType.ILLUSIONER, EntityType.VINDICATOR, EntityType.SLIME, EntityType.MAGMA_CUBE,
                EntityType.SULFUR_CUBE);
        assign(profiles, MobTraversalProfile.WATER_ANIMAL,
                EntityType.COD, EntityType.SALMON, EntityType.PUFFERFISH, EntityType.TROPICAL_FISH,
                EntityType.SQUID, EntityType.GLOW_SQUID, EntityType.GUARDIAN, EntityType.ELDER_GUARDIAN,
                EntityType.TADPOLE, EntityType.DOLPHIN);
        assign(profiles, MobTraversalProfile.NAUTILUS, EntityType.NAUTILUS, EntityType.ZOMBIE_NAUTILUS);
        assign(profiles, MobTraversalProfile.AXOLOTL, EntityType.AXOLOTL);
        assign(profiles, MobTraversalProfile.AMPHIBIOUS, EntityType.DROWNED);
        assign(profiles, MobTraversalProfile.TURTLE, EntityType.TURTLE);
        assign(profiles, MobTraversalProfile.FROG, EntityType.FROG);
        assign(profiles, MobTraversalProfile.FLOATING_ANIMAL,
                EntityType.COW, EntityType.SHEEP, EntityType.PIG, EntityType.HORSE, EntityType.DONKEY,
                EntityType.MULE, EntityType.RABBIT, EntityType.ARMADILLO, EntityType.LLAMA,
                EntityType.TRADER_LLAMA, EntityType.MOOSHROOM, EntityType.CAT, EntityType.OCELOT,
                EntityType.PANDA, EntityType.POLAR_BEAR, EntityType.SKELETON_HORSE,
                EntityType.ZOMBIE_HORSE);
        assign(profiles, MobTraversalProfile.ANIMAL, EntityType.HOGLIN);
        return Map.copyOf(profiles);
    }

    private static void assign(Map<EntityType, MobTraversalProfile> profiles,
                               MobTraversalProfile profile, EntityType... types) {
        for (EntityType type : types) {
            if (profiles.put(type, profile) != null) {
                throw new IllegalStateException("two profiles for " + type);
            }
        }
    }
}

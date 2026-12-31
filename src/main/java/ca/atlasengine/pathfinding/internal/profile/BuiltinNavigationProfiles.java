package ca.atlasengine.pathfinding.internal.profile;

import ca.atlasengine.pathfinding.profile.NavigationMode;
import ca.atlasengine.pathfinding.profile.NavigationProfile;
import ca.atlasengine.pathfinding.terrain.TerrainType;
import net.minestom.server.MinecraftServer;
import net.minestom.server.entity.Entity;
import net.minestom.server.entity.EntityCreature;
import net.minestom.server.entity.EntityType;
import net.minestom.server.entity.attribute.Attribute;
import net.minestom.server.entity.metadata.AgeableMobMeta;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Selects an evaluator and behavior profile for baseline entity families.
 */
public final class BuiltinNavigationProfiles {
    private BuiltinNavigationProfiles() {
    }

    private static final Map<EntityType, NavigationMode> MODES = Map.ofEntries(
            Map.entry(EntityType.SPIDER, NavigationMode.WALL_CLIMBER),
            Map.entry(EntityType.CAVE_SPIDER, NavigationMode.WALL_CLIMBER),
            Map.entry(EntityType.COD, NavigationMode.WATER),
            Map.entry(EntityType.SALMON, NavigationMode.WATER),
            Map.entry(EntityType.PUFFERFISH, NavigationMode.WATER),
            Map.entry(EntityType.TROPICAL_FISH, NavigationMode.WATER),
            Map.entry(EntityType.GUARDIAN, NavigationMode.WATER),
            Map.entry(EntityType.ELDER_GUARDIAN, NavigationMode.WATER),
            Map.entry(EntityType.DOLPHIN, NavigationMode.WATER),
            Map.entry(EntityType.TADPOLE, NavigationMode.WATER),
            Map.entry(EntityType.NAUTILUS, NavigationMode.WATER),
            Map.entry(EntityType.ZOMBIE_NAUTILUS, NavigationMode.WATER),
            Map.entry(EntityType.FROG, NavigationMode.AMPHIBIOUS),
            Map.entry(EntityType.AXOLOTL, NavigationMode.AMPHIBIOUS),
            Map.entry(EntityType.TURTLE, NavigationMode.AMPHIBIOUS),
            Map.entry(EntityType.DROWNED, NavigationMode.AMPHIBIOUS),
            Map.entry(EntityType.BEE, NavigationMode.FLYING),
            Map.entry(EntityType.ALLAY, NavigationMode.FLYING),
            Map.entry(EntityType.PARROT, NavigationMode.FLYING),
            Map.entry(EntityType.WITHER, NavigationMode.FLYING));

    private static final Map<EntityType, Double> SEARCH_RANGES = Map.of(
            EntityType.FOX, 32.0,
            EntityType.LLAMA, 40.0,
            EntityType.TRADER_LLAMA, 40.0,
            EntityType.ALLAY, 48.0,
            EntityType.BEE, 48.0,
            EntityType.COPPER_GOLEM, 48.0,
            EntityType.VILLAGER, 48.0);

    private static final int COMFORTABLE_FALL = 3;
    private static final Map<EntityType, NavigationProfile> PROFILES = new ConcurrentHashMap<>();

    public static NavigationProfile forEntityType(EntityType type) {
        if (type == null) throw new IllegalArgumentException("type");
        return PROFILES.computeIfAbsent(type, BuiltinNavigationProfiles::createProfile);
    }

    private static NavigationProfile createProfile(EntityType type) {
        NavigationMode mode = MODES.getOrDefault(type, NavigationMode.GROUND);
        boolean camel = type == EntityType.CAMEL || type == EntityType.CAMEL_HUSK;
        return BuiltinMobProfiles.forEntityType(type).toBuilder()
                .mode(mode)
                .maxStepHeight(camel ? 1.5 : 1)
                .maxFallDistance(COMFORTABLE_FALL)
                .horizontalEdgeCost(type == EntityType.WARDEN)
                .allowBreaching(type == EntityType.DOLPHIN)
                .prefersShallowWater(type == EntityType.FROG)
                .directPathIgnoresFluids(mode == NavigationMode.WATER || mode == NavigationMode.AMPHIBIOUS)
                .build();
    }

    /**
     * Selects a profile using live metadata when the navigation family is not
     * determined by entity type alone.
     */
    public static NavigationProfile forEntity(Entity entity) {
        if (entity == null) throw new IllegalArgumentException("entity");
        NavigationProfile base = forEntityType(entity.getEntityType());
        if (isBabyHappyGhast(entity)) return base.toBuilder().mode(NavigationMode.FLYING).build();
        if (!(entity instanceof EntityCreature mob) || mob.getTarget() == null
                || base.mode() == NavigationMode.FLYING || base.mode() == NavigationMode.WATER) {
            return base;
        }
        // Minecraft's Mob#getMaxFallDistance reserves health for combat.
        // Creepers spend all but their last health point regardless of difficulty.
        int fall;
        if (mob.getEntityType() == EntityType.CREEPER) {
            fall = (int) Math.floor(mob.getHealth() - 1 + COMFORTABLE_FALL);
        } else {
            float maxHealth = (float) mob.getAttribute(Attribute.MAX_HEALTH).getValue();
            int budget = (int) (mob.getHealth() - maxHealth * 0.33F);
            budget -= (3 - MinecraftServer.getDifficulty().getId()) * 4;
            fall = COMFORTABLE_FALL + Math.max(0, budget);
        }
        fall = Math.clamp(fall, 0, (int) NavigationProfile.MAX_FALL_DISTANCE);
        return fall == base.maxFallDistance() ? base : base.toBuilder().maxFallDistance(fall).build();
    }

    /**
     * Minimum terrain-search range configured by the entity's navigation.
     * The live follow-range attribute may increase this value.
     */
    public static double requiredPathLength(Entity entity) {
        if (entity == null) throw new IllegalArgumentException("entity");
        if (isBabyHappyGhast(entity)) return 48;
        return SEARCH_RANGES.getOrDefault(entity.getEntityType(), 16.0);
    }

    private static boolean isBabyHappyGhast(Entity entity) {
        return entity.getEntityType() == EntityType.HAPPY_GHAST
                && entity.getEntityMeta() instanceof AgeableMobMeta age && age.isBaby();
    }

    /** {@code profile}, or the traversal of the vehicle the entity rides when that supplies it. */
    public static NavigationProfile withVehicle(NavigationProfile profile, Entity entity) {
        Entity vehicle = entity.getVehicle();
        return withVehicleTerrainProfile(profile, vehicle == null ? null : vehicle.getEntityType());
    }

    /**
     * Applies terrain costs that depend on the entity's live state for one
     * immutable asynchronous request.
     */
    public static NavigationProfile withLiveTerrainState(
            NavigationProfile profile, EntityType entityType, boolean onFire, boolean inWater) {
        if (profile == null || entityType == null) throw new IllegalArgumentException("profile state");
        if (entityType != EntityType.SNIFFER || (!onFire && !inWater)) return profile;
        return profile.toBuilder().terrainCost(TerrainType.WATER, 0).build();
    }

    /**
     * Applies terrain-cost inheritance for a rider whose vehicle supplies its
     * traversal behavior.
     */
    public static NavigationProfile withVehicleTerrainProfile(
            NavigationProfile riderProfile, EntityType vehicleType) {
        if (riderProfile == null) throw new IllegalArgumentException("profile");
        if (vehicleType != EntityType.STRIDER) return riderProfile;
        // Terrain is the vehicle's to answer for; how the rider moves stays its own.
        return BuiltinMobProfiles.STRIDER.toBuilder()
                .mode(riderProfile.mode())
                .maxStepHeight(riderProfile.maxStepHeight())
                .maxFallDistance(riderProfile.maxFallDistance())
                .allowDiagonal(riderProfile.allowDiagonal())
                .horizontalEdgeCost(riderProfile.horizontalEdgeCost())
                .platformJump(riderProfile.platformJump())
                .climbables(riderProfile.climbables())
                .allowBreaching(riderProfile.allowBreaching())
                .prefersShallowWater(riderProfile.prefersShallowWater())
                .avoidSun(riderProfile.avoidSun())
                .directPathIgnoresFluids(riderProfile.directPathIgnoresFluids())
                .pathToTargetsBelowSurface(riderProfile.pathToTargetsBelowSurface())
                .build();
    }
}

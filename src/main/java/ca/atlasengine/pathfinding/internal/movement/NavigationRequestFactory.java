package ca.atlasengine.pathfinding.internal.movement;

import ca.atlasengine.pathfinding.influence.NavigationInfluence;
import ca.atlasengine.pathfinding.internal.Footprint;
import ca.atlasengine.pathfinding.internal.LoadedBlocks;
import ca.atlasengine.pathfinding.internal.profile.BuiltinNavigationProfiles;
import ca.atlasengine.pathfinding.internal.terrain.BlockTraversalData;
import ca.atlasengine.pathfinding.profile.NavigationMode;
import ca.atlasengine.pathfinding.profile.NavigationProfile;
import ca.atlasengine.pathfinding.search.EntityTraversalState;
import ca.atlasengine.pathfinding.search.NavigationRequest;
import net.minestom.server.collision.BoundingBox;
import net.minestom.server.coordinate.Point;
import net.minestom.server.entity.Entity;
import net.minestom.server.entity.LivingEntity;
import net.minestom.server.entity.attribute.Attribute;
import net.minestom.server.instance.Instance;
import net.minestom.server.instance.block.Block;

import java.util.List;
import java.util.Set;
import java.util.SplittableRandom;
import java.util.random.RandomGenerator;

/**
 * Assembles search requests from the entity's live state.
 */
public final class NavigationRequestFactory {
    private static final double DEFAULT_SEARCH_RANGE = 16;
    /** Mean extent below which a flyer's start is sampled around it. */
    private static final double SMALL_FLYER_EXTENT = 1;
    private static final int SMALL_FLYER_START_SAMPLES = 10;
    private final Entity entity;
    private final int reachRange;
    private final boolean refreshBuiltinProfile;
    private final RandomGenerator startNodeRandom;

    public NavigationRequestFactory(Entity entity, boolean refreshBuiltinProfile,
                                    RandomGenerator startNodeRandom, int reachRange) {
        this.reachRange = reachRange;
        this.entity = entity;
        this.refreshBuiltinProfile = refreshBuiltinProfile;
        this.startNodeRandom = startNodeRandom;
    }

    /** A request for the entity as it is now, with its built-in profile when {@code custom} is null. */
    public static NavigationRequest.Builder forEntity(Entity entity, Point destination, NavigationProfile custom) {
        if (entity == null || entity.getInstance() == null || destination == null) {
            throw new IllegalArgumentException("an entity in an instance and a target are required");
        }
        Instance instance = entity.getInstance();
        BoundingBox box = entity.getBoundingBox();
        boolean inWater = RouteGeometry.volumeTouchesWater(LoadedBlocks.view(instance), entity.getPosition(), box);
        NavigationProfile profile = BuiltinNavigationProfiles.withLiveTerrainState(
                BuiltinNavigationProfiles.withVehicle(
                        custom == null ? BuiltinNavigationProfiles.forEntity(entity) : custom, entity),
                entity.getEntityType(), entity.isOnFire(), inWater);
        return new NavigationRequestFactory(entity, custom == null, entityRandomOrNull(entity), 0)
                .builder(profile, instance, entity.getPosition(), destination, box, List.of(), 1, inWater);
    }

    public NavigationRequest.Builder builder(NavigationProfile profile, Instance instance,
                                             Point start, Point destination, BoundingBox box,
                                             List<NavigationInfluence> influences,
                                             double searchRangeMultiplier, boolean entityInWater) {
        double searchRange = searchRange(entity, refreshBuiltinProfile) * searchRangeMultiplier;
        return NavigationRequest.builder(instance, start, Footprint.graphPosition(destination, box),
                        box, snapshotRailState(profile, instance, start))
                .maxPathLength(searchRange)
                .reachRange(reachRange)
                .maxVisitedMultiplier(searchRangeMultiplier)
                .influences(influences)
                .entityState(snapshotEntityState(profile, instance, entityInWater))
                .nodeSearchRange(searchRange);
    }

    /** A generator seeded from the entity's identity, or null for no entity. */
    public static RandomGenerator entityRandomOrNull(Entity entity) {
        if (entity == null) return null;
        long seed = entity.getUuid().getMostSignificantBits()
                ^ Long.rotateLeft(entity.getUuid().getLeastSignificantBits(), 29);
        return new SplittableRandom(seed);
    }

    private static NavigationProfile snapshotRailState(
            NavigationProfile profile, Instance instance, Point start) {
        // A replan can start from a route node whose chunk has since unloaded.
        boolean onRail = BlockTraversalData.isRailAt(LoadedBlocks.view(instance), start);
        return profile.currentlyOnRail() == onRail ? profile
                : profile.toBuilder().currentlyOnRail(onRail).build();
    }

    /**
     * How far the entity searches: its live follow range, raised to the
     * baseline navigation's own minimum when it navigates as its built-in type.
     */
    public static double searchRange(Entity entity, boolean builtinProfile) {
        double followRange = entity instanceof LivingEntity living
                ? living.getAttribute(Attribute.FOLLOW_RANGE).getValue()
                : DEFAULT_SEARCH_RANGE;
        return Math.max(followRange,
                builtinProfile ? BuiltinNavigationProfiles.requiredPathLength(entity) : DEFAULT_SEARCH_RANGE);
    }

    private EntityTraversalState snapshotEntityState(
            NavigationProfile profile, Instance instance, boolean entityInWater) {
        return new EntityTraversalState(
                entity.isOnGround(), entityInWater, standableFluids(profile),
                instance.getCachedDimensionType().minY(),
                instance.getCachedDimensionType().maxY() - 1,
                startCandidates(profile));
    }

    /** The fluids the profile treats as ground. */
    public static Set<Block> standableFluids(NavigationProfile profile) {
        return profile.standsOnLava() ? Set.of(Block.LAVA) : Set.of();
    }

    private List<Point> startCandidates(NavigationProfile profile) {
        if (profile.mode() != NavigationMode.FLYING) return List.of();
        BoundingBox box = entity.getBoundingBox();
        if (Footprint.meanExtent(box) >= SMALL_FLYER_EXTENT) return List.of();
        return StartNodeSampler.sampleSmallEntity(
                entity.getPosition(), box, startNodeRandom, SMALL_FLYER_START_SAMPLES);
    }
}

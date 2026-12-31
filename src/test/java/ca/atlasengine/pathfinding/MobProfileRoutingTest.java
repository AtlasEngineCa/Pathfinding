package ca.atlasengine.pathfinding;

import ca.atlasengine.pathfinding.internal.profile.BuiltinMobProfiles;
import ca.atlasengine.pathfinding.profile.NavigationProfile;
import ca.atlasengine.pathfinding.result.PathResult;
import ca.atlasengine.pathfinding.search.SearchControl;
import ca.atlasengine.pathfinding.terrain.TerrainType;
import net.minestom.server.collision.BoundingBox;
import net.minestom.server.coordinate.Pos;
import net.minestom.server.instance.block.Block;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Per-profile terrain maluses observed through a real route rather than
 * through the profile table. The same lane and the same hazard produce
 * different routes purely because the mob prices the hazard differently.
 */
class MobProfileRoutingTest {
    private static final BoundingBox MOB = new BoundingBox(0.6, 1.8, 0.6);

    /** A fire cell is forbidden to an animal and merely expensive to a warden. */
    @Test
    void animalAvoidsFireWhileWardenMayCrossIt() {
        assertEquals(-1, BuiltinMobProfiles.ANIMAL.terrainCost(TerrainType.FIRE));
        assertTrue(BuiltinMobProfiles.WARDEN.terrainCost(TerrainType.FIRE) >= 0);

        PathResult animal = lane(lane().set(2, 1, 0, Block.FIRE),
                BuiltinMobProfiles.ANIMAL);
        PathResult warden = lane(lane().set(2, 1, 0, Block.FIRE),
                BuiltinMobProfiles.WARDEN);

        assertTrue(animal.found(), animal::toString);
        assertTrue(animal.nodes().stream().noneMatch(node ->
                        node.graphX() == 2 && node.graphZ() == 0),
                () -> "animal walked into fire: " + animal.nodes());
        assertTrue(warden.found(), warden::toString);
        assertTrue(warden.nodes().stream().anyMatch(node ->
                        node.graphX() == 2 && node.graphZ() == 0),
                () -> "warden refused a crossable fire cell: "
                        + warden.nodes());
    }

    /**
     * A cactus is DAMAGING. The default profile forbids it; the fox override
     * accepts it and uses the direct lane.
     */
    @Test
    void foxAcceptsDamagingCactusWhileDefaultRoutesAround() {
        assertEquals(-1, NavigationProfile.DEFAULT.terrainCost(TerrainType.DAMAGING));
        assertTrue(BuiltinMobProfiles.FOX.terrainCost(TerrainType.DAMAGING) >= 0);

        PathResult normal = lane(lane().set(2, 1, 0, Block.CACTUS),
                NavigationProfile.DEFAULT);
        PathResult fox = lane(lane().set(2, 1, 0, Block.CACTUS),
                BuiltinMobProfiles.FOX);

        assertTrue(normal.found(), normal::toString);
        assertTrue(normal.nodes().stream().noneMatch(node ->
                        node.graphX() == 2 && node.graphZ() == 0),
                () -> "default profile entered a cactus: " + normal.nodes());
        assertTrue(fox.found(), fox::toString);
        assertTrue(fox.nodes().stream().anyMatch(node ->
                        node.graphX() == 2 && node.graphZ() == 0),
                () -> "fox override did not permit the damaging node: "
                        + fox.nodes());
        assertTrue(fox.nodes().stream().allMatch(node -> node.graphZ() == 0),
                () -> "fox took a detour it had no reason to take: "
                        + fox.nodes());
    }

    /**
     * One flooded lane, three answers: the default profile pays the water
     * malus and prefers a dry detour, a water animal swims straight through,
     * and an enderman refuses every flooded cell.
     */
    @Test
    void waterMalusChangesRouteByEntityProfile() {
        PathResult normal = lane(floodedLane(), NavigationProfile.DEFAULT);
        PathResult fish = lane(floodedLane(), BuiltinMobProfiles.WATER_ANIMAL);
        PathResult enderman = lane(floodedLane(), BuiltinMobProfiles.ENDERMAN);

        assertTrue(normal.found(), normal::toString);
        assertTrue(normal.nodes().stream().anyMatch(node -> node.graphZ() != 0),
                () -> "default water malus should favour a dry detour: "
                        + normal.nodes());
        assertTrue(fish.found(), fish::toString);
        assertTrue(fish.nodes().stream().allMatch(node -> node.graphZ() == 0),
                () -> "water animal should take the direct water route: "
                        + fish.nodes());
        assertTrue(enderman.found(), enderman::toString);
        assertTrue(enderman.nodes().stream().noneMatch(node ->
                        node.graphZ() == 0 && node.graphX() >= 1
                                && node.graphX() <= 4),
                () -> "enderman entered forbidden water: " + enderman.nodes());
    }

    /**
     * A forbidden terrain type is a neighbour filter, not a node filter.
     * A mob standing on ordinary ground may not step into water it prices at
     * -1, while a mob whose own node is already forbidden keeps expanding:
     * the neighbour rule is {@code neighbour >= 0 || current < 0}, so a start
     * inside forbidden terrain is never a dead end.
     */
    @Test
    void forbiddenWaterBlocksEntryFromDryLandButNotFromInsideIt() {
        assertEquals(-1, BuiltinMobProfiles.ENDERMAN.terrainCost(TerrainType.WATER));
        assertTrue(BuiltinMobProfiles.ENDERMAN.canFloat());

        PathResult fromDryLand = GroundSearches.find(floodedLane(), new Pos(0.5, 1, 0.5),
                new Pos(5.5, 1, 0.5), MOB, BuiltinMobProfiles.ENDERMAN, 20, 8,
                NavigationProfile.DEFAULT, SearchControl.NONE);
        PathResult fromInsideWater = GroundSearches.find(floodedLane(), new Pos(1.5, 1, 0.5),
                new Pos(5.5, 1, 0.5), MOB, BuiltinMobProfiles.ENDERMAN, 20, 8,
                NavigationProfile.DEFAULT, SearchControl.NONE);

        assertTrue(fromDryLand.found(), fromDryLand::toString);
        assertTrue(fromDryLand.nodes().stream().noneMatch(node ->
                        node.graphZ() == 0 && node.graphX() >= 1
                                && node.graphX() <= 4),
                () -> "a walkable node expanded into forbidden water: "
                        + fromDryLand.nodes());

        assertFalse(fromInsideWater.nodes().isEmpty(),
                "a start inside forbidden terrain still produces a start node");
        assertEquals(1, fromInsideWater.nodes().getFirst().graphX());
        assertTrue(fromInsideWater.found(), fromInsideWater::toString);
        assertTrue(fromInsideWater.nodes().stream().anyMatch(node ->
                        node.graphZ() == 0 && node.graphX() >= 2
                                && node.graphX() <= 4),
                () -> "a forbidden start node must still expand: "
                        + fromInsideWater.nodes());
    }

    private PathResult lane(TestWorld world, NavigationProfile profile) {
        return GroundSearches.find(world, new Pos(0.5, 1, 0.5), new Pos(5.5, 1, 0.5), MOB, profile,
                20, 8, NavigationProfile.DEFAULT, SearchControl.NONE);
    }

    private static TestWorld lane() {
        return new TestWorld().floor(-2, 8, -3, 3, 0, Block.STONE);
    }

    private static TestWorld floodedLane() {
        TestWorld world = lane();
        for (int x = 1; x <= 4; x++) world.set(x, 1, 0, Block.WATER);
        return world;
    }
}

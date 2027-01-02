package ca.atlasengine.pathfinding;

import ca.atlasengine.pathfinding.influence.InfluenceResult;
import ca.atlasengine.pathfinding.influence.NavigationArea;
import ca.atlasengine.pathfinding.internal.influence.AreaInfluence;
import ca.atlasengine.pathfinding.internal.influence.BlockAvoidanceInfluence;
import ca.atlasengine.pathfinding.internal.influence.EntityFearInfluence;
import ca.atlasengine.pathfinding.internal.influence.EntitySnapshot;
import ca.atlasengine.pathfinding.internal.influence.NavigationZoneInfluence;
import ca.atlasengine.pathfinding.internal.influence.ReturnRadiusInfluence;
import ca.atlasengine.pathfinding.profile.NavigationProfile;
import ca.atlasengine.pathfinding.profile.PlatformJumpCapabilities;
import ca.atlasengine.pathfinding.terrain.TerrainClassification;
import ca.atlasengine.pathfinding.terrain.TerrainType;
import net.minestom.server.collision.BoundingBox;
import net.minestom.server.coordinate.Area;
import net.minestom.server.coordinate.BlockVec;
import net.minestom.server.coordinate.Vec;
import net.minestom.server.entity.EntityType;
import net.minestom.server.instance.block.Block;
import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

/**
 * Edge inputs to the terrain, profile and influence value types: each case
 * here once threw, or split two interchangeable values into separate cache
 * keys.
 */
class ValueTypeEdgeCaseTest {
    private static final BoundingBox BOX = new BoundingBox(0.6, 1.8, 0.6);

    /** {@code Map.of} throws on {@code containsKey(null)}, which the null check used to call. */
    @Test
    void blockClassificationAcceptsTheImmutableMapItsDocumentationShows() {
        TerrainClassification modded = TerrainClassification.ofBlocks(Map.of(
                Block.SLIME_BLOCK, TerrainType.STICKY_HONEY,
                Block.WHEAT, TerrainType.DAMAGING));

        assertEquals(TerrainType.STICKY_HONEY, modded.classify(Block.SLIME_BLOCK));
        assertEquals(TerrainType.DAMAGING, modded.classify(Block.WHEAT.withProperty("age", "3")),
                "a block is named for every state");
        assertNull(modded.classify(Block.STONE));
        assertNull(modded.classify(Block.AIR));
    }

    @Test
    void blockClassificationStillRefusesNullEntries() {
        Map<Block, TerrainType> nullKey = new HashMap<>();
        nullKey.put(null, TerrainType.OPEN);
        Map<Block, TerrainType> nullValue = new HashMap<>();
        nullValue.put(Block.STONE, null);

        assertThrows(IllegalArgumentException.class, () -> TerrainClassification.ofBlocks(null));
        assertThrows(IllegalArgumentException.class, () -> TerrainClassification.ofBlocks(nullKey));
        assertThrows(IllegalArgumentException.class, () -> TerrainClassification.ofBlocks(nullValue));
    }

    /**
     * Lookup ignores block state, so two states of one block named differently
     * used to resolve to whichever the map happened to iterate last.
     */
    @Test
    void blockClassificationRefusesTwoAnswersForOneBlock() {
        Map<Block, TerrainType> conflicting = Map.of(
                Block.WHEAT, TerrainType.OPEN,
                Block.WHEAT.withProperty("age", "3"), TerrainType.DAMAGING);
        Map<Block, TerrainType> agreeing = Map.of(
                Block.WHEAT, TerrainType.DAMAGING,
                Block.WHEAT.withProperty("age", "3"), TerrainType.DAMAGING);

        assertThrows(IllegalArgumentException.class, () -> TerrainClassification.ofBlocks(conflicting));
        assertEquals(TerrainType.DAMAGING,
                TerrainClassification.ofBlocks(agreeing).classify(Block.WHEAT.withProperty("age", "7")));
    }

    /** Several threats at the largest finite penalty summed to infinity, which the result refuses. */
    @Test
    void overlappingFearFieldsSaturateInsteadOfThrowing() {
        List<EntitySnapshot> threats = List.of(
                new EntitySnapshot(new UUID(0, 1), EntityType.IRON_GOLEM, new Vec(0.5, 1, 2.5)),
                new EntitySnapshot(new UUID(0, 2), EntityType.IRON_GOLEM, new Vec(0.5, 1, -2.5)));
        EntityFearInfluence fear = new EntityFearInfluence(threats, 16, 1, Double.MAX_VALUE);

        InfluenceResult result = fear.evaluate(new TestWorld(), new Vec(0.5, 1, 0.5), BOX);

        assertFalse(result.blocked());
        assertEquals(Double.MAX_VALUE, result.costDelta());
    }

    /**
     * {@code -0.0} passes every "not negative" check and evaluates exactly like
     * {@code 0.0}, yet compares unequal to it, so it must not survive into a
     * value used as a route-sharing key.
     */
    @Test
    void negativeZeroDoesNotSeparateOtherwiseEqualValues() {
        assertEquals(PlatformJumpCapabilities.acrossGaps(1),
                PlatformJumpCapabilities.acrossGaps(1).withRise(-0.0).withDrop(-0.0));
        assertEquals(PlatformJumpCapabilities.DISABLED,
                PlatformJumpCapabilities.builder().maxHorizontalDistance(-0.0).apexClearance(-0.0).build());
        assertEquals(NavigationProfile.builder().maxStepHeight(0).maxFallDistance(0).build(),
                NavigationProfile.builder().maxStepHeight(-0.0).maxFallDistance(-0.0).build());
        assertEquals(NavigationProfile.builder().terrainCost(TerrainType.WATER, 0).build(),
                NavigationProfile.builder().terrainCost(TerrainType.WATER, -0.0).build());

        Vec origin = new Vec(0, 0, 0);
        Vec negativeOrigin = new Vec(-0.0, -0.0, -0.0);
        Vec corner = new Vec(4, 4, 4);
        assertEquals(new NavigationZoneInfluence(new NavigationArea(origin, corner), false, 0),
                new NavigationZoneInfluence(new NavigationArea(negativeOrigin, corner), false, -0.0));
        assertEquals(new NavigationArea(origin, corner),
                new NavigationArea(negativeOrigin, corner));
        assertEquals(new ReturnRadiusInfluence(origin, corner, 0),
                new ReturnRadiusInfluence(negativeOrigin, corner, -0.0));
        Area sphere = Area.sphere(new BlockVec(0, 64, 0), 4);
        assertEquals(new AreaInfluence(sphere, false, 0), new AreaInfluence(sphere, false, -0.0));
        assertEquals(new EntityFearInfluence(List.of(), 8, 0, 0),
                new EntityFearInfluence(List.of(), 8, -0.0, -0.0));

        BlockAvoidanceInfluence positiveZeroAvoidance =
                new BlockAvoidanceInfluence(Set.of(Block.FIRE), 1, false, 0.0);
        BlockAvoidanceInfluence negativeZeroAvoidance =
                new BlockAvoidanceInfluence(Set.of(Block.FIRE), 1, false, -0.0);
        assertEquals(positiveZeroAvoidance, negativeZeroAvoidance);
        assertEquals(positiveZeroAvoidance.hashCode(), negativeZeroAvoidance.hashCode());
        TestWorld fireWorld = new TestWorld().set(1, 1, 1, Block.FIRE);
        assertEquals(Double.doubleToRawLongBits(0.0),
                Double.doubleToRawLongBits(negativeZeroAvoidance
                        .evaluate(fireWorld, new Vec(1.5, 1, 1.5), BOX).costDelta()));
    }

    @Test
    void navigationAreaBlocksRejectsNonFiniteCoordinates() {
        Vec valid = new Vec(1, 2, 3);
        List<Vec> invalidPoints = List.of(
                new Vec(Double.NaN, 0, 0),
                new Vec(0, Double.NaN, 0),
                new Vec(0, 0, Double.NaN),
                new Vec(Double.POSITIVE_INFINITY, 0, 0),
                new Vec(0, Double.NEGATIVE_INFINITY, 0),
                new Vec(0, 0, Double.POSITIVE_INFINITY));
        for (Vec bad : invalidPoints) {
            assertThrows(IllegalArgumentException.class, () -> NavigationArea.blocks(bad, valid));
            assertThrows(IllegalArgumentException.class, () -> NavigationArea.blocks(valid, bad));
        }
    }
}

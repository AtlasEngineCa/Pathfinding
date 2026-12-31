package ca.atlasengine.pathfinding;

import ca.atlasengine.pathfinding.influence.NavigationArea;
import ca.atlasengine.pathfinding.internal.influence.NavigationZoneInfluence;
import ca.atlasengine.pathfinding.internal.influence.ReturnRadiusInfluence;
import ca.atlasengine.pathfinding.profile.NavigationProfile;
import ca.atlasengine.pathfinding.result.PathResult;
import ca.atlasengine.pathfinding.result.PathStatus;
import ca.atlasengine.pathfinding.search.EntityPathfinder;
import ca.atlasengine.pathfinding.search.EntityTraversalState;
import ca.atlasengine.pathfinding.search.NavigationRequest;
import ca.atlasengine.pathfinding.search.SearchControl;
import net.minestom.server.collision.BoundingBox;
import net.minestom.server.coordinate.Pos;
import net.minestom.server.entity.EntityType;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class AdversarialConfigurationTest {
    @Test
    void verticalCapabilitiesHaveFiniteWorkBounds() {
        assertThrows(IllegalArgumentException.class,
                () -> NavigationProfile.builder().maxStepHeight(17).build());
        assertThrows(IllegalArgumentException.class,
                () -> NavigationProfile.builder().maxFallDistance(1025).build());
        NavigationProfile.builder()
                .maxStepHeight(NavigationProfile.MAX_STEP_HEIGHT)
                .maxFallDistance(NavigationProfile.MAX_FALL_DISTANCE)
                .build();
    }

    @Test
    void entityFootprintsHaveABoundedPerNodeScan() {
        TestWorld world = new TestWorld();
        var profile = NavigationProfile.of(EntityType.ZOMBIE);
        assertThrows(IllegalArgumentException.class,
                () -> NavigationRequest.builder(world,
                        new Pos(0, 1, 0), new Pos(1, 1, 0),
                        new BoundingBox(64, 64, 64), profile).build());
        NavigationRequest.builder(world,
                new Pos(0, 1, 0), new Pos(1, 1, 0),
                new BoundingBox(16, 8, 16), profile).build();
    }

    @Test
    void nonFiniteAlternateTargetsCannotCollapseOntoTheOrigin() {
        TestWorld world = new TestWorld().floor(-2, 4, -2, 2, 0,
                net.minestom.server.instance.block.Block.STONE);
        NavigationRequest request = NavigationRequest.builder(world,
                        new Pos(0.5, 1, 0.5), new Pos(3.5, 1, 0.5),
                        new BoundingBox(0.6, 1.8, 0.6),
                        NavigationProfile.of(
                                EntityType.ZOMBIE))
                .build();

        PathResult result = new EntityPathfinder().findPathToAny(request,
                List.of(new Pos(Double.NaN, 1, 0)), SearchControl.NONE);

        assertEquals(PathStatus.INVALID_REQUEST, result.status());
    }

    @Test
    void traversalSnapshotsCannotCreateUnboundedHeightScans() {
        assertThrows(IllegalArgumentException.class,
                () -> new EntityTraversalState(true, false, Set.of(),
                        Integer.MIN_VALUE, Integer.MAX_VALUE, List.of()));
        assertThrows(IllegalArgumentException.class,
                () -> new EntityTraversalState(true, false, Set.of(), 0,
                        EntityTraversalState.MAX_BUILD_HEIGHT_SPAN + 1,
                        List.of()));
        assertThrows(IllegalArgumentException.class,
                () -> new EntityTraversalState(true, false, Set.of(), -64,
                        319, List.of(new Pos(Double.NaN, 0, 0))));
    }

    @Test
    void nonFiniteZoneBoundsAreRejectedInsteadOfBecomingInert() {
        assertThrows(IllegalArgumentException.class,
                () -> new NavigationZoneInfluence(new NavigationArea(new Pos(Double.NaN, 0, 0), new Pos(1, 1, 1)), true, 0));
        assertThrows(IllegalArgumentException.class,
                () -> new NavigationArea(new Pos(0, 0, 0), new Pos(Double.POSITIVE_INFINITY, 1, 1)));
        assertThrows(IllegalArgumentException.class,
                () -> new ReturnRadiusInfluence(
                        new Pos(Double.NaN, 0, 0), new Pos(0, 0, 0), 10));
    }
}

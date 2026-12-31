package ca.atlasengine.pathfinding.internal.influence;

import ca.atlasengine.pathfinding.influence.InfluenceResult;
import ca.atlasengine.pathfinding.influence.NavigationArea;
import ca.atlasengine.pathfinding.influence.NavigationInfluence;
import net.minestom.server.collision.BoundingBox;
import net.minestom.server.coordinate.Point;
import net.minestom.server.instance.block.Block;

import java.util.List;
import java.util.Objects;

/**
 * Restricts navigation to the union of explicitly allowed world areas.
 * Overlapping boxes can describe corridors, roads, rooms, and junctions.
 */
public record AllowedNavigationAreas(List<NavigationArea> areas) implements NavigationInfluence {
    public AllowedNavigationAreas {
        if (areas == null || areas.isEmpty() || areas.stream().anyMatch(Objects::isNull)) {
            throw new IllegalArgumentException("areas cannot be empty");
        }
        areas = List.copyOf(areas);
    }

    @Override
    public InfluenceResult evaluate(Block.Getter blocks, Point point, BoundingBox box) {
        for (NavigationArea area : areas) {
            if (area.contains(point, box)) return InfluenceResult.NONE;
        }
        return InfluenceResult.forbidden();
    }
}

package ca.atlasengine.pathfinding.influence;

import ca.atlasengine.pathfinding.internal.influence.AllowedNavigationAreas;
import ca.atlasengine.pathfinding.internal.influence.AreaInfluence;
import ca.atlasengine.pathfinding.internal.influence.BlockAvoidanceInfluence;
import ca.atlasengine.pathfinding.internal.influence.EntityFearInfluence;
import ca.atlasengine.pathfinding.internal.influence.EntitySnapshot;
import ca.atlasengine.pathfinding.internal.influence.KeyedInfluence;
import ca.atlasengine.pathfinding.internal.influence.NavigationZoneInfluence;
import ca.atlasengine.pathfinding.internal.influence.ReturnRadiusInfluence;
import ca.atlasengine.pathfinding.search.SearchControl;
import net.minestom.server.collision.BoundingBox;
import net.minestom.server.coordinate.Area;
import net.minestom.server.coordinate.Point;
import net.minestom.server.entity.Entity;
import net.minestom.server.instance.block.Block;

import java.util.Collection;
import java.util.List;
import java.util.Set;

/**
 * A rule about places, asked about every step a search considers. It may
 * close a position, make it cost more, or make it cost less.
 *
 * <p>The static methods here cover the common rules:</p>
 *
 * <pre>{@code
 * controller.moveTo(target, MoveOptions.of(
 *         NavigationInfluence.forbid(NavigationArea.blocks(cornerA, cornerB)),
 *         NavigationInfluence.forbidBlocks(1, Block.CACTUS),
 *         NavigationInfluence.avoidEntities(enemies, 8, 20)));
 * }</pre>
 *
 * <p>Write your own as a lambda over {@link #evaluate(Block.Getter, Point, BoundingBox)}.
 * It runs on a worker thread, many times per search, so it must be fast and
 * read nothing but its arguments and values captured when it was made.</p>
 *
 * <p>With the shared mesh on, mobs reuse each other's routes only while their
 * influences are equal. The rules made here compare by value. A lambda equals
 * only itself, which is safe but shares nothing; see {@link #keyed}.</p>
 */
@FunctionalInterface
public interface NavigationInfluence {
    /** Closes an area to any part of the mob's body. */
    static NavigationInfluence forbid(NavigationArea area) {
        return new NavigationZoneInfluence(area, true, 0);
    }

    /** Closes the blocks of a Minestom {@link Area}, such as a sphere or a line, to the mob's feet. */
    static NavigationInfluence forbid(Area area) {
        return new AreaInfluence(area, true, 0);
    }

    /** Makes each step in an area cost more, so a mob enters only when the way around costs more still. */
    static NavigationInfluence penalize(NavigationArea area, double cost) {
        return new NavigationZoneInfluence(area, false, cost);
    }

    /** Makes each step in the blocks of a Minestom {@link Area} cost more. */
    static NavigationInfluence penalize(Area area, double cost) {
        return new AreaInfluence(area, false, cost);
    }

    /**
     * Keeps the mob's whole body inside the given areas. Overlapping areas
     * join into roads, rooms and junctions.
     */
    static NavigationInfluence stayInside(NavigationArea... areas) {
        if (areas == null) throw new IllegalArgumentException("areas");
        return new AllowedNavigationAreas(List.of(areas));
    }

    /**
     * Keeps the mob within {@code radius} blocks of its home. One that is
     * already outside may still walk closer.
     *
     * @param position where the mob is now
     */
    static NavigationInfluence stayNear(Point home, double radius, Point position) {
        return new ReturnRadiusInfluence(home, position, radius);
    }

    /**
     * Closes every position within {@code radius} blocks of the given blocks,
     * in any of their states. The radius may be 0 to 8; larger ones read many
     * more blocks per step.
     */
    static NavigationInfluence forbidBlocks(int radius, Block... blocks) {
        return new BlockAvoidanceInfluence(Set.copyOf(List.of(blocks)), radius, true, 0);
    }

    /** Makes every position within {@code radius} blocks of the given blocks cost more. */
    static NavigationInfluence penalizeBlocks(int radius, double cost, Block... blocks) {
        return new BlockAvoidanceInfluence(Set.copyOf(List.of(blocks)), radius, false, cost);
    }

    /**
     * Makes positions near other entities cost more: up to {@code cost} each
     * right beside one, fading to nothing at {@code radius} blocks. Where the
     * entities stand is recorded now, so call this on the tick thread and
     * again when they have moved.
     */
    static NavigationInfluence avoidEntities(Collection<? extends Entity> entities, double radius, double cost) {
        return avoidEntities(entities, radius, cost, 0);
    }

    /** The same, also closing everything within {@code forbiddenRadius} blocks of an entity. */
    static NavigationInfluence avoidEntities(
            Collection<? extends Entity> entities, double radius, double cost, double forbiddenRadius) {
        if (entities == null) throw new IllegalArgumentException("entities");
        return new EntityFearInfluence(
                entities.stream().map(EntitySnapshot::capture).toList(), radius, forbiddenRadius, cost);
    }

    /**
     * Lets a lambda take part in route sharing. Two influences made by the
     * same line of code count as equal while their keys are equal, so the key
     * must hold everything the lambda captured.
     */
    static NavigationInfluence keyed(NavigationInfluence influence, Object key) {
        return new KeyedInfluence(influence, key);
    }

    /**
     * Judges one position.
     *
     * @param blocks      the world as the search sees it
     * @param point       the feet position being considered
     * @param boundingBox the mob's body
     */
    InfluenceResult evaluate(Block.Getter blocks, Point point, BoundingBox boundingBox);

    /**
     * The variant searches call. Override it only for an influence slow
     * enough to be worth stopping halfway when the search is cancelled.
     */
    default InfluenceResult evaluate(
            Block.Getter blocks, Point point, BoundingBox boundingBox, SearchControl control) {
        return evaluate(blocks, point, boundingBox);
    }

    /**
     * What decides whether another instance of this class counts as equal for
     * route sharing. Defaults to the influence itself, that is, its own
     * {@code equals}. See {@link #keyed} for lambdas.
     */
    default Object equalityKey() {
        return this;
    }

    /**
     * A view of this influence for a single search on a single thread, which
     * may cache what it reads. Defaults to the influence itself.
     */
    default NavigationInfluence forSearch() {
        return this;
    }
}

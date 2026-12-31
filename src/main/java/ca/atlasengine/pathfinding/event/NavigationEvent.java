package ca.atlasengine.pathfinding.event;

import net.minestom.server.event.Event;

/**
 * Anything {@link ca.atlasengine.pathfinding.NavigationSystem#eventNode()}
 * announces. Listeners run on the tick thread of the mob concerned, so they
 * may touch it.
 */
public interface NavigationEvent extends Event {
}

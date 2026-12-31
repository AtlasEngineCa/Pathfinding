package ca.atlasengine.pathfinding.event;

import ca.atlasengine.pathfinding.EntityNavigationController;

/** The mob has a path but cannot walk it, and the movement ended. */
public final class NavigationStuckEvent extends EntityNavigationEvent {
    public NavigationStuckEvent(EntityNavigationController controller) {
        super(controller);
    }
}

package ca.atlasengine.pathfinding.event;

import ca.atlasengine.pathfinding.EntityNavigationController;

/** The search for a path went wrong, and the movement ended. */
public final class NavigationFailedEvent extends EntityNavigationEvent {
    public NavigationFailedEvent(EntityNavigationController controller) {
        super(controller);
    }
}

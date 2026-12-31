package ca.atlasengine.pathfinding.event;

import ca.atlasengine.pathfinding.EntityNavigationController;

/** The mob arrived. */
public final class NavigationCompletedEvent extends EntityNavigationEvent {
    public NavigationCompletedEvent(EntityNavigationController controller) {
        super(controller);
    }
}

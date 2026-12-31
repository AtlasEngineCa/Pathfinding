package ca.atlasengine.pathfinding.event;

import ca.atlasengine.pathfinding.EntityNavigationController;

/** A movement was stopped before it ended, or its mob died or was removed. */
public final class NavigationCancelledEvent extends EntityNavigationEvent {
    public NavigationCancelledEvent(EntityNavigationController controller) {
        super(controller);
    }
}

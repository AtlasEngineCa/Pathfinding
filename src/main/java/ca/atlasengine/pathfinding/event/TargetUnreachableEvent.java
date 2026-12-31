package ca.atlasengine.pathfinding.event;

import ca.atlasengine.pathfinding.EntityNavigationController;

/** The controller gave up looking for a way to the target. See {@link EntityNavigationController#targetUnreachable()}. */
public final class TargetUnreachableEvent extends EntityNavigationEvent {
    public TargetUnreachableEvent(EntityNavigationController controller) {
        super(controller);
    }
}

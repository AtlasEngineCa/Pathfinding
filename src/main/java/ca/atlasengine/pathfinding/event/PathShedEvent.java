package ca.atlasengine.pathfinding.event;

import ca.atlasengine.pathfinding.EntityNavigationController;

/**
 * A search was turned away because the queue was full. The mob keeps the path
 * it has and asks again. A steady stream of these means the system needs more
 * {@link ca.atlasengine.pathfinding.NavigationConfig.Builder#parallelism workers}.
 */
public final class PathShedEvent extends EntityNavigationEvent {
    private final int retryTick;

    public PathShedEvent(EntityNavigationController controller, int retryTick) {
        super(controller);
        this.retryTick = retryTick;
    }

    /** The controller's own tick count at which it asks again. */
    public int retryTick() {
        return retryTick;
    }
}

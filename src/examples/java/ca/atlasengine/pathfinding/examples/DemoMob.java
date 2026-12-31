package ca.atlasengine.pathfinding.examples;

import ca.atlasengine.pathfinding.EntityNavigationController;
import ca.atlasengine.pathfinding.NavigationState;
import ca.atlasengine.pathfinding.PathDebugRenderer;
import net.kyori.adventure.text.Component;
import net.minestom.server.component.DataComponents;
import net.minestom.server.coordinate.Point;
import net.minestom.server.entity.Entity;
import net.minestom.server.entity.EntityCreature;
import net.minestom.server.entity.EntityType;

/**
 * A demo mob and the one controller that navigates it.
 *
 * <p>The controller ticks by itself. All this class adds is particles along
 * the path.</p>
 */
public final class DemoMob extends EntityCreature implements AutoCloseable {
    private static final PathDebugRenderer DEBUG_PATH = new PathDebugRenderer();

    private EntityNavigationController controller;

    public DemoMob(EntityType type, String label) {
        super(type);
        set(DataComponents.CUSTOM_NAME, Component.text(label));
        getEntityMeta().setCustomNameVisible(true);
    }

    /** Binds the single controller this mob owns for its whole life. */
    public DemoMob navigateWith(EntityNavigationController controller) {
        this.controller = controller;
        return this;
    }

    public void moveTo(Point target) {
        controller.moveTo(target);
    }

    public void chase(Entity target) {
        controller.chase(target);
    }

    public NavigationState state() {
        return controller.state();
    }

    public EntityNavigationController controller() {
        return controller;
    }

    @Override
    public void update(long time) {
        if (controller != null) DEBUG_PATH.render(controller);
        super.update(time);
    }

    /** Despawns the mob, which closes its controller. */
    @Override
    public void close() {
        remove();
    }
}

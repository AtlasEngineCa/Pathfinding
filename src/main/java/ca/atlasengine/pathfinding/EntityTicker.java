package ca.atlasengine.pathfinding;

import net.minestom.server.MinecraftServer;
import net.minestom.server.entity.Entity;
import net.minestom.server.event.EventListener;
import net.minestom.server.event.entity.EntityDespawnEvent;
import net.minestom.server.timer.ExecutionType;
import net.minestom.server.timer.TaskSchedule;

import java.util.function.BooleanSupplier;

/**
 * Runs a step at the end of every tick of an entity, on its tick thread. It
 * ends when stopped, when the entity despawns, or once the navigation system
 * is closed; the last two run {@code onEnd}.
 */
final class EntityTicker {
    private final Entity entity;
    private final Runnable step;
    private final Runnable onEnd;
    private final BooleanSupplier systemClosed;
    private final EventListener<EntityDespawnEvent> despawn;
    private volatile boolean stopped;
    private boolean scheduled;

    private EntityTicker(Entity entity, BooleanSupplier systemClosed, Runnable step, Runnable onEnd) {
        this.entity = entity;
        this.systemClosed = systemClosed;
        this.step = step;
        this.onEnd = onEnd;
        // A removed entity is not ticked again, so the scheduler cannot tell.
        despawn = EventListener.of(EntityDespawnEvent.class, event -> end());
    }

    static EntityTicker start(Entity entity, BooleanSupplier systemClosed, Runnable step, Runnable onEnd) {
        EntityTicker ticker = new EntityTicker(entity, systemClosed, step, onEnd);
        if (entity.eventNode() != null) entity.eventNode().addListener(ticker.despawn);
        entity.scheduler().submitTask(ticker::run, ExecutionType.TICK_END);
        return ticker;
    }

    void stop() {
        if (stopped) return;
        stopped = true;
        if (entity.eventNode() != null) entity.eventNode().removeListener(despawn);
    }

    private void end() {
        if (stopped) return;
        stop();
        onEnd.run();
    }

    private TaskSchedule run() {
        if (!scheduled) {
            // Submitting a task runs it at once, on the submitting thread.
            scheduled = true;
            return TaskSchedule.nextTick();
        }
        if (!stopped && systemClosed.getAsBoolean()) end();
        if (stopped) return TaskSchedule.stop();
        try {
            step.run();
        } catch (Throwable failure) {
            // Thrown to the scheduler it would end the task and leave the mob standing.
            MinecraftServer.getExceptionManager().handleException(failure);
        }
        return stopped ? TaskSchedule.stop() : TaskSchedule.nextTick();
    }
}

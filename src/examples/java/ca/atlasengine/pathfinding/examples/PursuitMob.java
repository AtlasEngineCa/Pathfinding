package ca.atlasengine.pathfinding.examples;

import ca.atlasengine.pathfinding.SharedMeshPursuit;
import ca.atlasengine.pathfinding.SharedMeshSource;
import net.minestom.server.entity.EntityCreature;
import net.minestom.server.entity.EntityType;

/** A mob that chases through the shared mesh. The pursuit has a controller of its own and ticks by itself. */
public final class PursuitMob extends EntityCreature implements AutoCloseable {
    private SharedMeshPursuit pursuit;

    public PursuitMob(EntityType type) {
        super(type);
    }

    public PursuitMob pursue(SharedMeshPursuit navigation) {
        this.pursuit = navigation;
        return this;
    }

    public SharedMeshSource source() {
        return pursuit.source();
    }

    @Override
    public void close() {
        remove();
    }
}

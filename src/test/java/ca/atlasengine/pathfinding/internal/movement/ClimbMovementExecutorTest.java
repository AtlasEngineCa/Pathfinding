package ca.atlasengine.pathfinding.internal.movement;

import ca.atlasengine.pathfinding.MovementExecutionMode;
import ca.atlasengine.pathfinding.profile.NavigationProfile;
import ca.atlasengine.pathfinding.result.PathNode;
import net.minestom.server.coordinate.Pos;
import net.minestom.server.entity.Entity;
import net.minestom.server.entity.EntityCreature;
import net.minestom.server.entity.EntityType;
import net.minestom.server.instance.Instance;
import net.minestom.testing.Env;
import net.minestom.testing.EnvTest;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

@EnvTest
class ClimbMovementExecutorTest {
    private static final ClimbMovementExecutor CLIMB = new ClimbMovementExecutor();

    @Test
    void moveAndMoveIntoClimbablePreserveYawSetByFace(Env env) {
        Instance instance = env.createFlatInstance();
        instance.loadChunk(0, 0).join();
        EntityCreature mob = new EntityCreature(EntityType.ZOMBIE);
        // Facing south (yaw = 0); moving east (+X) should turn toward yaw = -90.
        mob.setInstance(instance, new Pos(4.5, 40.0, 4.5, 0f, 0f)).join();
        try {
            MovementContext context = contextFor(mob);

            CLIMB.move(context, new Pos(6.5, 41.0, 4.5));
            assertEquals(-90f, mob.getPosition().yaw(), 1.0e-3f,
                    "move() must not revert the yaw written by context.face()");
            assertTrue(mob.getPosition().x() > 4.5);
            assertTrue(mob.getPosition().y() > 40.0);

            // Now face north (-Z, yaw = 180) via moveIntoClimbable; one tick rotates by up to 90 deg from -90 -> -180.
            CLIMB.moveIntoClimbable(context, new Pos(mob.getPosition().x(), mob.getPosition().y(), 2.5));
            float yaw = mob.getPosition().yaw();
            assertEquals(180f, Math.abs(yaw), 1.0e-3f,
                    "moveIntoClimbable() must preserve the yaw written by context.face()");
            assertTrue(mob.getPosition().z() < 4.5);
        } finally {
            mob.remove();
        }
    }

    @Test
    void climbingNearUnloadedChunkDoesNotThrow(Env env) {
        Instance instance = env.createFlatInstance();
        instance.loadChunk(0, 0).join();
        // Chunk (1, 0) is intentionally unloaded; x=15.9 reaches into x=16 (unloaded).
        EntityCreature mob = new EntityCreature(EntityType.ZOMBIE);
        mob.setInstance(instance, new Pos(15.6, 40.0, 8.5)).join();
        try {
            MovementContext context = contextFor(mob);
            assertDoesNotThrow(() -> CLIMB.move(context, new Pos(16.5, 41.0, 8.5)));
            assertDoesNotThrow(() -> CLIMB.moveIntoClimbable(context, new Pos(16.5, 40.0, 8.5)));
        } finally {
            mob.remove();
        }
    }

    private static MovementContext contextFor(Entity entity) {
        NavigationProfile profile = NavigationProfile.of(entity);
        return new MovementContext() {
            @Override
            public Entity entity() {
                return entity;
            }

            @Override
            public double movementPerTick() {
                return 0.25;
            }

            @Override
            public MovementExecutionMode executionMode() {
                return MovementExecutionMode.DIRECT_COLLISION;
            }

            @Override
            public NavigationProfile profile() {
                return profile;
            }

            @Override
            public PathNode currentNode() {
                return null;
            }

            @Override
            public PathNode previousNode() {
                return null;
            }

            @Override
            public boolean wallClimberFallback() {
                return false;
            }

            @Override
            public boolean claimGroundImpulse() {
                return false;
            }

            @Override
            public boolean platformJumpStarted() {
                return false;
            }

            @Override
            public int countPlatformJumpAlignment() {
                return 0;
            }

            @Override
            public void startPlatformJump(double horizontalSpeed) {
            }

            @Override
            public double platformJumpSpeed() {
                return 0;
            }

            @Override
            public void requestRecompute() {
            }
        };
    }
}

package ca.atlasengine.pathfinding.examples;

import ca.atlasengine.pathfinding.ControllerConfig;
import ca.atlasengine.pathfinding.NavigationSystem;
import ca.atlasengine.pathfinding.profile.NavigationModifiers;
import ca.atlasengine.pathfinding.profile.NavigationProfile;
import net.minestom.server.coordinate.Pos;
import net.minestom.server.entity.Entity;
import net.minestom.server.entity.EntityType;
import net.minestom.server.entity.Player;
import net.minestom.server.instance.Instance;

import java.util.ArrayList;
import java.util.List;

/**
 * Everything one player's demos spawned, so {@code /nav stop} can close every
 * controller and despawn every mob without hunting for them.
 */
public final class DemoSession {
    private final NavigationSystem navigation;
    private final Instance instance;
    private final Player player;
    private final List<AutoCloseable> spawned = new ArrayList<>();

    public DemoSession(NavigationSystem navigation, Instance instance,
                       Player player) {
        this.navigation = navigation;
        this.instance = instance;
        this.player = player;
    }

    public Player player() {
        return player;
    }

    public NavigationSystem navigation() {
        return navigation;
    }

    /** Spawns a mob that navigates as its type does. */
    public DemoMob spawn(EntityType type, String label, Pos at) {
        return spawn(type, label, at, navigation.config().controllerDefaults());
    }

    /** Spawns a mob with extra abilities. */
    public DemoMob spawn(EntityType type, String label, Pos at, NavigationModifiers modifiers) {
        return spawn(type, label, at, navigation.config().controllerDefaults().toBuilder()
                .modifiers(modifiers).build());
    }

    /** Spawns a mob with a profile of its own. */
    public DemoMob spawn(EntityType type, String label, Pos at, NavigationProfile profile) {
        return spawn(type, label, at, navigation.config().controllerDefaults().toBuilder()
                .profile(profile).build());
    }

    private DemoMob spawn(EntityType type, String label, Pos at, ControllerConfig config) {
        DemoMob mob = new DemoMob(type, label);
        mob.setInstance(instance, at).join();
        return track(mob.navigateWith(navigation.controller(mob, config)));
    }

    /** Spawns a mob that chases {@code quarry} through the shared mesh. */
    public PursuitMob spawnPursuer(EntityType type, Pos at, Entity quarry) {
        PursuitMob mob = new PursuitMob(type);
        mob.setInstance(instance, at).join();
        return track(mob.pursue(navigation.sharedMesh().pursue(mob, quarry)));
    }

    /** Closes every controller this session created, then despawns its mobs. */
    public int stop() {
        int closed = spawned.size();
        for (AutoCloseable mob : spawned) {
            try {
                mob.close();
            } catch (Exception unreachable) {
                throw new IllegalStateException(unreachable);
            }
        }
        spawned.clear();
        return closed;
    }

    private <T extends AutoCloseable> T track(T mob) {
        spawned.add(mob);
        return mob;
    }
}

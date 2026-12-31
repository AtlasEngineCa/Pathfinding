package ca.atlasengine.pathfinding.examples;

import ca.atlasengine.pathfinding.ControllerConfig;
import ca.atlasengine.pathfinding.NavigationConfig;
import ca.atlasengine.pathfinding.NavigationSystem;
import ca.atlasengine.pathfinding.SharedMeshPolicy;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.minestom.server.Auth;
import net.minestom.server.MinecraftServer;
import net.minestom.server.entity.GameMode;
import net.minestom.server.event.GlobalEventHandler;
import net.minestom.server.event.player.AsyncPlayerConfigurationEvent;
import net.minestom.server.event.player.PlayerDisconnectEvent;
import net.minestom.server.event.player.PlayerSpawnEvent;
import net.minestom.server.instance.InstanceContainer;
import net.minestom.server.instance.LightingChunk;
import net.minestom.server.instance.block.Block;

/**
 * A runnable server that shows each feature.
 *
 * <pre>{@code ./gradlew runExamples}</pre>
 *
 * Join {@code localhost:25565} in offline mode and type {@code /nav}.
 */
public final class NavigationDemoServer {
    private static final int PORT = 25565;

    private NavigationDemoServer() {
    }

    public static void main(String[] args) {
        MinecraftServer.setCompressionThreshold(0);
        MinecraftServer server = MinecraftServer.init(new Auth.Offline());

        InstanceContainer instance = MinecraftServer.getInstanceManager()
                .createInstanceContainer();
        instance.setChunkSupplier(LightingChunk::new);
        instance.setGenerator(unit -> unit.modifier()
                .fillHeight(0, DemoWorld.GROUND, Block.STONE));
        DemoWorld.build(instance);

        // One system per server, closed at shutdown. The shared mesh is only
        // here for /nav crowd; most servers leave it off.
        NavigationSystem navigation = NavigationSystem.create(NavigationConfig.builder()
                .controllerDefaults(ControllerConfig.builder().movementPerTick(0.18).build())
                .sharedMesh(SharedMeshPolicy.DEFAULT)
                .build());
        navigation.watchBlockChanges(instance);
        DemoSessions sessions = new DemoSessions(navigation, instance);

        GlobalEventHandler events = MinecraftServer.getGlobalEventHandler();
        events.addListener(AsyncPlayerConfigurationEvent.class, event -> {
            event.setSpawningInstance(instance);
            event.getPlayer().setRespawnPoint(DemoWorld.SPAWN);
        });
        events.addListener(PlayerSpawnEvent.class, event -> {
            event.getPlayer().setGameMode(GameMode.CREATIVE);
            event.getPlayer().setPermissionLevel(2);
            event.getPlayer().sendMessage(Component.text(
                    "Minestom pathfinding demo. Type /nav for the demo list.",
                    NamedTextColor.AQUA));
        });
        events.addListener(PlayerDisconnectEvent.class,
                event -> sessions.end(event.getPlayer()));

        MinecraftServer.getCommandManager().register(new NavCommand(sessions));
        MinecraftServer.getSchedulerManager()
                .buildShutdownTask(navigation::close);

        server.start("0.0.0.0", PORT);
    }
}

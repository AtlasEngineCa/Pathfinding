package ca.atlasengine.pathfinding.examples;

import ca.atlasengine.pathfinding.MoveOptions;
import ca.atlasengine.pathfinding.NavigationConfig;
import ca.atlasengine.pathfinding.NavigationPlan;
import ca.atlasengine.pathfinding.NavigationSystem;
import ca.atlasengine.pathfinding.SharedMeshStatus;
import ca.atlasengine.pathfinding.influence.NavigationArea;
import ca.atlasengine.pathfinding.influence.NavigationInfluence;
import ca.atlasengine.pathfinding.metrics.NavigationMetricsSnapshot;
import ca.atlasengine.pathfinding.profile.ClimbableCapabilities;
import ca.atlasengine.pathfinding.profile.NavigationModifiers;
import ca.atlasengine.pathfinding.profile.NavigationProfile;
import ca.atlasengine.pathfinding.profile.PlatformJumpCapabilities;
import ca.atlasengine.pathfinding.search.NavigationRequest;
import ca.atlasengine.pathfinding.terrain.BlockManipulationCapabilities;
import ca.atlasengine.pathfinding.terrain.TerrainClassification;
import ca.atlasengine.pathfinding.terrain.TerrainType;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.minestom.server.collision.BoundingBox;
import net.minestom.server.coordinate.Pos;
import net.minestom.server.entity.EntityType;
import net.minestom.server.entity.Player;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.CompletableFuture;

/** One method per {@code /nav} demo. */
public final class Demos {
    private static final double CROWD_RADIUS = 16;
    private static final int SHED_BURST = 64;

    private Demos() {
    }

    /** The minimum case: spawn a mob, send it to a point. */
    public static void walk(DemoSession session) {
        session.player().teleport(DemoWorld.MAZE_VIEW);
        session.spawn(EntityType.ZOMBIE, "walk", DemoWorld.MAZE_START)
                .moveTo(DemoWorld.MAZE_GOAL);
        say(session, "A zombie is routing the maze to the emerald block.");
    }

    /**
     * Chasing an entity. The controller keeps following the route it has
     * until a replacement lands, so the mob never stalls waiting.
     */
    public static void chase(DemoSession session) {
        Player player = session.player();
        player.teleport(DemoWorld.PLAZA);
        session.spawn(EntityType.ZOMBIE, "chase", DemoWorld.CHASE_START)
                .chase(player);
        say(session, "Run. It was told to chase(player) once.");
    }

    /** Jumping gaps, which no built-in mob does until it is allowed to. */
    public static void jump(DemoSession session) {
        session.player().teleport(DemoWorld.JUMP_VIEW);
        NavigationModifiers jumping = NavigationModifiers.builder()
                .platformJump(PlatformJumpCapabilities.acrossGaps(1))
                .build();

        session.spawn(EntityType.ZOMBIE, "jump: enabled", DemoWorld.JUMP_START, jumping)
                .moveTo(DemoWorld.JUMP_GOAL);
        session.spawn(EntityType.ZOMBIE, "jump: default", DemoWorld.JUMP_START_PLAIN)
                .moveTo(DemoWorld.JUMP_GOAL_PLAIN);
        say(session, "The default mob stops at the edge: its path is PARTIAL.");
    }

    /** Opening doors, and closing them again. */
    public static void doors(DemoSession session) {
        session.player().teleport(DemoWorld.DOORS_VIEW);
        NavigationModifiers polite = NavigationModifiers.builder()
                .blockManipulation(BlockManipulationCapabilities.STANDARD.closingBehind())
                .build();

        session.spawn(EntityType.ZOMBIE, "doors: enabled", DemoWorld.DOORS_START, polite)
                .moveTo(DemoWorld.DOORS_GOAL);
        session.spawn(EntityType.ZOMBIE, "doors: default", DemoWorld.DOORS_START_PLAIN)
                .moveTo(DemoWorld.DOORS_GOAL_PLAIN);
        say(session, "A zombie opens no doors unless allowed to. Villagers and piglins do by themselves.");
    }

    /** Climbing ladders, which no built-in mob plans until it is allowed to. */
    public static void climb(DemoSession session) {
        session.player().teleport(DemoWorld.CLIMB_VIEW);
        NavigationModifiers climbing = NavigationModifiers.builder()
                .climbables(ClimbableCapabilities.STANDARD)
                .build();

        session.spawn(EntityType.ZOMBIE, "climb: enabled", DemoWorld.CLIMB_START, climbing)
                .moveTo(DemoWorld.CLIMB_GOAL);
        session.spawn(EntityType.ZOMBIE, "climb: default", DemoWorld.CLIMB_START_PLAIN)
                .moveTo(DemoWorld.CLIMB_GOAL_PLAIN);
        say(session, "The default mob never plans a route up the ladder.");
    }

    /** Swimming. The entity type decides how a mob gets around, so there is nothing to set up. */
    public static void swim(DemoSession session) {
        session.player().teleport(DemoWorld.POND_VIEW);
        session.spawn(EntityType.COD, "swim", DemoWorld.SWIM_START)
                .moveTo(DemoWorld.SWIM_GOAL);
        say(session, "A cod gets the three-dimensional swim graph and rises "
                + "over the submerged wall.");
    }

    /** Flying, likewise. */
    public static void fly(DemoSession session) {
        session.player().teleport(DemoWorld.FLY_VIEW);
        session.spawn(EntityType.BEE, "fly", DemoWorld.FLY_START)
                .moveTo(DemoWorld.FLY_GOAL);
        say(session, "A bee gets the flying graph and clears the wall in "
                + "three dimensions.");
    }

    /** A mob of our own: its costs, its body, a custom block, and a road it may not use. */
    public static void custom(DemoSession session) {
        session.player().teleport(DemoWorld.CUSTOM_VIEW);

        // Magenta wool stands in for a custom block that hurts.
        TerrainClassification hazard = TerrainClassification.ofBlocks(
                Map.of(DemoWorld.HAZARD, TerrainType.DAMAGING));

        NavigationProfile profile = NavigationProfile.builder()
                .terrainCost(TerrainType.DAMAGING, 12)   // walks 12 blocks further to avoid it
                .classification(hazard)
                .platformJump(PlatformJumpCapabilities.acrossGaps(1))
                .build();

        NavigationInfluence closedRoad = NavigationInfluence.forbid(NavigationArea.blocks(
                DemoWorld.CLOSED_ROAD_FIRST, DemoWorld.CLOSED_ROAD_LAST));

        session.spawn(EntityType.HUSK, "custom", DemoWorld.CUSTOM_START, profile)
                .controller()
                .moveTo(DemoWorld.CUSTOM_GOAL, MoveOptions.of(closedRoad));
        say(session, "It walks around the magenta wool, jumps the gap, and stays off the gold road.");
    }

    /** Several ground-navigation edge cases forced into one continuous route. */
    public static void gauntlet(DemoSession session) {
        session.player().teleport(DemoWorld.GAUNTLET_VIEW);
        NavigationModifiers capable = NavigationModifiers.builder()
                .platformJump(PlatformJumpCapabilities.acrossGaps(1))
                .canOpenDoors(true)
                .build();

        session.spawn(EntityType.ZOMBIE, "gauntlet",
                        DemoWorld.GAUNTLET_START, capable)
                .moveTo(DemoWorld.GAUNTLET_GOAL);
        say(session, "One route must hold a one-cell shoreline ledge, climb "
                + "uneven steps, open a door, cross a gap, and settle onto "
                + "partial-height terrain before reaching the goal.");
    }

    /** A long multi-route maze where players can edit topology while it runs. */
    public static void dynamic(DemoSession session) {
        session.player().teleport(DemoWorld.DYNAMIC_VIEW);
        session.spawn(EntityType.ZOMBIE, "dynamic",
                        DemoWorld.DYNAMIC_START)
                .moveTo(DemoWorld.DYNAMIC_GOAL);
        say(session, "Place or break blocks on the green particle route. "
                + "Mobs whose path you change replan at once.");
    }

    /** Many mobs converging on one target, planned through the shared mesh. */
    public static void crowd(DemoSession session, int count) {
        Player player = session.player();
        player.teleport(DemoWorld.PLAZA);
        for (int index = 0; index < count; index++) {
            double angle = 2 * Math.PI * index / count;
            Pos at = new Pos(
                    DemoWorld.PLAZA.x() + Math.cos(angle) * CROWD_RADIUS,
                    DemoWorld.GROUND,
                    DemoWorld.PLAZA.z() + Math.sin(angle) * CROWD_RADIUS);
            session.spawnPursuer(EntityType.ZOMBIE, at, player);
        }
        say(session, count + " pursuers are planning through the shared mesh. "
                + "Walk around, then run /nav metrics: a field is reused when "
                + "you return to a cell some pursuer already planned to.");
    }

    /** What a full queue looks like: the search is shed, and its plan says so. */
    public static void shed(DemoSession session) {
        NavigationRequest request = NavigationRequest.builder(
                        session.player().getInstance(), DemoWorld.MAZE_START,
                        DemoWorld.MAZE_GOAL, new BoundingBox(0.6, 1.95, 0.6),
                        NavigationProfile.of(EntityType.ZOMBIE))
                .build();

        // A second system, because the demo's own queue is not full.
        NavigationConfig tinyQueue = NavigationConfig.builder().parallelism(1).queueCapacity(1).build();
        try (NavigationSystem tiny = NavigationSystem.create(tinyQueue)) {
            List<CompletableFuture<NavigationPlan>> burst = new ArrayList<>();
            for (int index = 0; index < SHED_BURST; index++) {
                burst.add(tiny.plan(request));
            }
            List<NavigationPlan> plans = burst.stream().map(CompletableFuture::join).toList();
            header(session, "full queue");
            say(session, SHED_BURST + " searches against a queue of one: "
                    + plans.stream().filter(NavigationPlan::found).count() + " found a path, "
                    + plans.stream().filter(NavigationPlan::shed).count() + " were shed.");
        }
        say(session, "A shed plan completes normally. Keep the current path and ask again later.");
    }

    /** The counts and timings an operator would watch. */
    public static void metrics(DemoSession session) {
        NavigationSystem navigation = session.navigation();
        NavigationMetricsSnapshot snapshot = navigation.metrics();
        NavigationMetricsSnapshot.SearchCounts searches = snapshot.searches();
        SharedMeshStatus mesh = navigation.sharedMesh().status();

        header(session, "metrics");
        say(session, String.format(Locale.ROOT,
                "searches  submitted=%d completed=%d shed=%d superseded=%d "
                        + "inFlight=%d",
                searches.submitted(), searches.completed(), searches.shed(),
                searches.superseded(), searches.inFlight()));
        say(session, String.format(Locale.ROOT,
                "latency   p50=%dus p90=%dus p99=%dus | queueWait p99=%dus",
                snapshot.latency().p50Micros(), snapshot.latency().p90Micros(),
                snapshot.latency().p99Micros(),
                snapshot.queueWait().p99Micros()));
        say(session, String.format(Locale.ROOT,
                "queue     active=%d queued=%d/%d parallelism=%d",
                snapshot.queue().activeSearches(),
                snapshot.queue().queuedSearches(),
                snapshot.queue().queueCapacity(),
                snapshot.queue().parallelism()));
        say(session, String.format(Locale.ROOT,
                "outcomes  completed=%d stuck=%d unreachable=%d failed=%d "
                        + "travelStallRate=%.3f",
                snapshot.controllerOutcomes().completed(),
                snapshot.controllerOutcomes().stuck(),
                snapshot.controllerOutcomes().unreachableTargets(),
                snapshot.controllerOutcomes().failed(),
                snapshot.controllerOutcomes().travelStallRate()));
        say(session, String.format(Locale.ROOT,
                "mesh      enabled=%b requests=%d sharedHitRate=%.3f "
                        + "regions=%d "
                        + "exhausted=%b stalePlans=%d",
                mesh.enabled(), mesh.meshRequests(), mesh.sharedHitRate(),
                mesh.regions().regions(), mesh.regionsExhausted(),
                snapshot.stalePlans()));
        say(session, "Counters are cumulative. A rate is the difference "
                + "between two snapshots.");
    }

    public static void stop(DemoSession session) {
        say(session, "Closed " + session.stop() + " controllers and despawned "
                + "their mobs.");
    }

    private static void header(DemoSession session, String text) {
        session.player().sendMessage(
                Component.text("[nav] " + text, NamedTextColor.AQUA));
    }

    private static void say(DemoSession session, String text) {
        session.player().sendMessage(
                Component.text(text, NamedTextColor.GRAY));
    }
}

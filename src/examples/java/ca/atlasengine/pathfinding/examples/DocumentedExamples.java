package ca.atlasengine.pathfinding.examples;

import ca.atlasengine.pathfinding.ControllerConfig;
import ca.atlasengine.pathfinding.EntityNavigationController;
import ca.atlasengine.pathfinding.MoveOptions;
import ca.atlasengine.pathfinding.NavigationConfig;
import ca.atlasengine.pathfinding.NavigationPlan;
import ca.atlasengine.pathfinding.NavigationPlanCache;
import ca.atlasengine.pathfinding.NavigationSystem;
import ca.atlasengine.pathfinding.PathDebugRenderer;
import ca.atlasengine.pathfinding.SharedMeshPolicy;
import ca.atlasengine.pathfinding.SharedMeshPursuit;
import ca.atlasengine.pathfinding.event.EntityNavigationEvent;
import ca.atlasengine.pathfinding.event.NavigationCompletedEvent;
import ca.atlasengine.pathfinding.event.NavigationStuckEvent;
import ca.atlasengine.pathfinding.event.PathComputedEvent;
import ca.atlasengine.pathfinding.event.RouteReplanEvent;
import ca.atlasengine.pathfinding.event.TargetUnreachableEvent;
import ca.atlasengine.pathfinding.influence.InfluenceResult;
import ca.atlasengine.pathfinding.influence.NavigationArea;
import ca.atlasengine.pathfinding.influence.NavigationInfluence;
import ca.atlasengine.pathfinding.metrics.NavigationMetricsSnapshot;
import ca.atlasengine.pathfinding.profile.ClimbableCapabilities;
import ca.atlasengine.pathfinding.profile.NavigationModifiers;
import ca.atlasengine.pathfinding.profile.NavigationProfile;
import ca.atlasengine.pathfinding.profile.PlatformJumpCapabilities;
import ca.atlasengine.pathfinding.result.PathNode;
import ca.atlasengine.pathfinding.result.PathResult;
import ca.atlasengine.pathfinding.result.PathStop;
import ca.atlasengine.pathfinding.search.EntityPathfinder;
import ca.atlasengine.pathfinding.search.NavigationRequest;
import ca.atlasengine.pathfinding.search.SearchControl;
import ca.atlasengine.pathfinding.terrain.BlockManipulationCapabilities;
import ca.atlasengine.pathfinding.terrain.OpenableBlockFamily;
import ca.atlasengine.pathfinding.terrain.TerrainClassification;
import ca.atlasengine.pathfinding.terrain.TerrainType;
import net.minestom.server.collision.BoundingBox;
import net.minestom.server.coordinate.Area;
import net.minestom.server.coordinate.BlockVec;
import net.minestom.server.coordinate.Point;
import net.minestom.server.entity.Entity;
import net.minestom.server.entity.EntityCreature;
import net.minestom.server.entity.EntityType;
import net.minestom.server.event.EventFilter;
import net.minestom.server.event.EventNode;
import net.minestom.server.instance.Instance;
import net.minestom.server.instance.block.Block;
import net.minestom.server.particle.Particle;

import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

/**
 * The code in {@code README.md} and on the wiki, compiled with every build so
 * that it cannot fall behind the API. Nothing here runs. When you change a
 * documented snippet, change it here too.
 *
 * @see <a href="https://github.com/AtlasEngineCa/Pathfinding/wiki">the wiki</a>
 */
@SuppressWarnings("unused")
final class DocumentedExamples {
    private DocumentedExamples() {
    }

    /** README, Home and Getting Started. */
    static void moving(Instance instance, Entity mob, Entity player, Point destination) {
        NavigationSystem navigation = NavigationSystem.create();   // once, for the server

        EntityNavigationController controller = navigation.controller(mob);
        controller.moveTo(destination);                            // the mob walks there
        controller.chase(player);
        controller.stop();
        navigation.watchBlockChanges(instance);
        navigation.close();
    }

    /** Getting Started: ticking it yourself. */
    static final class Guard extends EntityCreature {
        private final EntityNavigationController controller;

        Guard(NavigationSystem navigation) {
            super(EntityType.ZOMBIE);
            controller = navigation.controller(this,
                    ControllerConfig.builder().autoTick(false).build());
        }

        @Override
        public void update(long time) {
            controller.tick();
            super.update(time);
        }
    }

    /** Getting Started. */
    static void state(EntityNavigationController controller, Entity mob) {
        switch (controller.state()) {
            case COMPUTING, FOLLOWING -> {}               // on its way
            case COMPLETED -> arrived(mob);
            case PARTIAL -> {                             // the path stops short of the target
                if (controller.targetUnreachable()) chooseAnotherGoal(mob);
            }
            case STUCK -> teleportHome(mob);              // has a path but cannot walk it
            case IDLE, FAILED, CANCELLED -> {}
        }
    }

    /** README and Getting Started. */
    static void configuration(Entity mob) {
        NavigationSystem navigation = NavigationSystem.create(NavigationConfig.builder()
                .parallelism(4)
                .controllerDefaults(ControllerConfig.builder().movementPerTick(0.25).build())
                .build());

        EntityNavigationController runner = navigation.controller(mob,
                ControllerConfig.builder()
                        .movementPerTick(0.35)
                        .reachRange(2)
                        .build());

        ControllerConfig faster = navigation.config().controllerDefaults().toBuilder()
                .movementPerTick(0.35)
                .build();
    }

    /** README. */
    static void moveOptions(EntityNavigationController controller, Point target,
                            Point cornerA, Point cornerB, List<Entity> enemies) {
        controller.moveTo(target, MoveOptions.of(
                NavigationInfluence.forbid(NavigationArea.blocks(cornerA, cornerB)),
                NavigationInfluence.avoidEntities(enemies, 8, 20)));
    }

    /** Reacting to Navigation. */
    static void events(NavigationSystem navigation) {
        navigation.eventNode()
                .addListener(NavigationCompletedEvent.class, event -> arrived(event.getEntity()))
                .addListener(NavigationStuckEvent.class, event -> teleportHome(event.getEntity()))
                .addListener(TargetUnreachableEvent.class, event -> chooseAnotherGoal(event.getEntity()));

        EventNode<EntityNavigationEvent> guards = EventNode.type("guards",
                EventFilter.from(EntityNavigationEvent.class, Entity.class, EntityNavigationEvent::getEntity),
                (event, entity) -> entity instanceof Guard);
        guards.addListener(NavigationCompletedEvent.class, event -> arrived(event.getEntity()));
        navigation.eventNode().addChild(guards);

        navigation.eventNode().addListener(RouteReplanEvent.class,
                event -> log(event.getEntity(), event.reason()));
    }

    /** Seeing the Path. */
    static void debugging(NavigationSystem navigation, EntityNavigationController controller,
                          Instance instance, NavigationPlan plan, UUID watched) {
        PathDebugRenderer renderer = new PathDebugRenderer();
        renderer.render(controller);
        renderer.render(instance, plan);

        PathDebugRenderer custom = new PathDebugRenderer(
                Particle.CRIT,              // behind the mob
                Particle.END_ROD,           // ahead of it
                Particle.SOUL_FIRE_FLAME,   // where it is heading now
                Particle.COMPOSTER,         // reached by a jump or a climb
                2);                         // particles per waypoint

        navigation.eventNode().addListener(PathComputedEvent.class, event -> {
            if (event.getEntity().getUuid().equals(watched)) renderer.render(event.controller());
        });
    }

    /** Zones and Influences. */
    static void influences(EntityNavigationController controller, Entity mob, Entity owner, Point target,
                           Point cornerA, Point cornerB, Point turnA, Point turnB,
                           Point from, Point to, Point home, List<Entity> enemies) {
        controller.moveTo(target, MoveOptions.of(
                NavigationInfluence.avoidEntities(enemies, 8, 20),
                NavigationInfluence.forbidBlocks(1, Block.CACTUS)));

        List<NavigationInfluence> all = List.of(
                NavigationInfluence.forbid(NavigationArea.blocks(cornerA, cornerB)),
                NavigationInfluence.penalize(NavigationArea.blocks(cornerA, cornerB), 6),
                NavigationInfluence.forbid(Area.sphere(new BlockVec(0, 64, 0), 12)),
                NavigationInfluence.penalize(Area.line(from, to), 6),
                NavigationInfluence.stayInside(NavigationArea.blocks(cornerA, cornerB),
                        NavigationArea.blocks(turnA, turnB)),
                NavigationInfluence.stayNear(home, 32, mob.getPosition()),
                NavigationInfluence.forbidBlocks(1, Block.CACTUS),
                NavigationInfluence.penalizeBlocks(2, 6, Block.CAMPFIRE),
                NavigationInfluence.avoidEntities(enemies, 8, 20),
                NavigationInfluence.avoidEntities(enemies, 8, 20, 2));

        NavigationInfluence highGround = (blocks, point, body) ->
                point.y() < 64 ? InfluenceResult.penalty(4) : InfluenceResult.NONE;

        double height = home.y();
        NavigationInfluence shareable = NavigationInfluence.keyed(
                (blocks, point, body) -> point.y() < height
                        ? InfluenceResult.penalty(4) : InfluenceResult.NONE,
                height);

        controller.chase(owner, MoveOptions.builder()
                .influence(NavigationInfluence.avoidEntities(enemies, 8, 20))
                .modifiers(NavigationModifiers.builder()
                        .terrainCost(TerrainType.WATER, 0)      // follow the owner through water
                        .build())
                .build());
    }

    /** Jumping, Climbing and Doors. */
    static void abilities(NavigationSystem navigation, EntityNavigationController controller,
                          Entity mob, Point target) {
        NavigationModifiers agile = NavigationModifiers.builder()
                .canOpenDoors(true)
                .platformJump(PlatformJumpCapabilities.acrossGaps(2))
                .climbables(ClimbableCapabilities.STANDARD)
                .build();

        // For good
        EntityNavigationController burglar = navigation.controller(mob,
                ControllerConfig.builder().modifiers(agile).build());

        // For one trip
        controller.moveTo(target, MoveOptions.of(agile));

        PlatformJumpCapabilities jump = PlatformJumpCapabilities
                .acrossGaps(2)      // blocks of nothing to cross
                .withRise(1)        // may land one block higher
                .withDrop(2);       // or two blocks lower

        ClimbableCapabilities slow = ClimbableCapabilities.bothDirections(2);

        NavigationModifiers butler = NavigationModifiers.builder()
                .blockManipulation(BlockManipulationCapabilities.STANDARD.closingBehind())
                .build();
        BlockManipulationCapabilities gates = BlockManipulationCapabilities.of(
                OpenableBlockFamily.DOOR, OpenableBlockFamily.FENCE_GATE);
    }

    /** Custom Mobs. */
    static void customMob(NavigationSystem navigation, Entity entity) {
        NavigationProfile ashcrawler = NavigationProfile.of(EntityType.STRIDER).toBuilder()
                .terrainCost(TerrainType.DAMAGING, 4)         // hurts, but not enough to stop it
                .classification(TerrainClassification.ofBlocks(Map.of(
                        Block.SCULK, TerrainType.DAMAGING,
                        Block.SLIME_BLOCK, TerrainType.STICKY_HONEY)))
                .maxFallDistance(6)
                .platformJump(PlatformJumpCapabilities.acrossGaps(3))
                .build();

        EntityNavigationController controller = navigation.controller(entity,
                ControllerConfig.builder().profile(ashcrawler).build());
    }

    /** Terrain and World Changes. */
    static void worldChanges(NavigationSystem navigation, Instance instance, Point position) {
        navigation.watchBlockChanges(instance);
        navigation.notifyBlockChanged(instance, position);
    }

    /** Planning Without the Follower. */
    static void planning(NavigationSystem navigation, Entity mob, Point target, List<Point> exits,
                         EntityNavigationController controller) {
        NavigationRequest request = NavigationRequest.forEntity(mob, target).build();
        CompletableFuture<NavigationPlan> search = navigation.plan(request);

        search.thenAccept(plan -> {
            if (!plan.usable()) return;
            for (PathNode node : plan.nodes()) walkTo(node.asVec());
        });

        CompletableFuture<NavigationPlan> nearestExit = navigation.plan(request, exits);
        CompletableFuture<NavigationPlan> newest = navigation.planLatest("escort", request);

        PathResult path = new EntityPathfinder().findPath(
                request, SearchControl.timeout(Duration.ofMillis(5)));
        if (!path.found() && path.stop() == PathStop.FRONTIER_EXHAUSTED) chooseAnotherGoal(mob);

        controller.follow(search.join());
    }

    /** Planning Without the Follower. */
    static void withoutAnEntity(Block.Getter world, Point feet, Point targetBlock) {
        NavigationRequest request = NavigationRequest.builder(
                        world, feet, targetBlock, new BoundingBox(0.6, 1.95, 0.6),
                        NavigationProfile.of(EntityType.ZOMBIE))
                .maxPathLength(128)
                .build();
    }

    /** Planning Without the Follower. */
    static void caching(NavigationPlan plan, long revision, Entity guard, EntityNavigationController controller) {
        NavigationPlanCache<String> routes = new NavigationPlanCache<>(256);
        routes.put("gate to tower", revision, plan);

        routes.get("gate to tower", revision, guard.getPosition(), 0.5)
                .ifPresent(controller::follow);
    }

    /** Running at Scale. */
    static void metrics(NavigationSystem navigation, NavigationMetricsSnapshot before) {
        NavigationMetricsSnapshot after = navigation.metrics();
        double seconds = after.elapsedSecondsSince(before);
        double perSecond = (after.searches().completed() - before.searches().completed()) / seconds;
        long slowest = after.latency().since(before.latency()).p99Micros();
    }

    /** Shared Mesh. */
    static void sharedMesh(Entity mob, Entity player, Instance instance) {
        NavigationSystem navigation = NavigationSystem.create(NavigationConfig.builder()
                .sharedMesh(SharedMeshPolicy.DEFAULT)
                .build());

        SharedMeshPursuit pursuit = navigation.sharedMesh().pursue(mob, player);

        navigation.sharedMesh().worldChanged(instance);

        SharedMeshPolicy policy = SharedMeshPolicy.builder().maximumRegions(256).build();
        boolean tooVaried = navigation.sharedMesh().status().regionsExhausted();
    }

    private static void log(Entity mob, RouteReplanEvent.Reason reason) {
    }

    private static void arrived(Entity mob) {
    }

    private static void chooseAnotherGoal(Entity mob) {
    }

    private static void teleportHome(Entity mob) {
    }

    private static void walkTo(Point position) {
    }
}

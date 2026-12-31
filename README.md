# Pathfinding

Entity navigation for [Minestom](https://github.com/Minestom/Minestom). Give a
mob a destination, or something to chase, and it finds its way there.

- Mobs walk, swim, fly, climb walls or do both land and water, each as suits its entity type.
- Paths follow the real shapes of blocks, and are planned again when the world changes.
- Searches run on worker threads. The tick thread never waits for one.
- Jumping gaps, climbing ladders, opening gates and avoiding places are there when you ask for them.

## Install

```kotlin
repositories {
    maven("https://reposilite.atlasengine.ca/public")
}

dependencies {
    implementation("ca.atlasengine:pathfinding:<version>")
}
```

The latest version is listed
[here](https://reposilite.atlasengine.ca/#/public/ca/atlasengine/pathfinding).
You need Java 25.

## Use

Create one `NavigationSystem` for the server and one controller for each mob:

```java
NavigationSystem navigation = NavigationSystem.create();   // once, for the server

EntityNavigationController controller = navigation.controller(mob);
controller.moveTo(destination);                            // the mob walks there
```

The controller runs with its mob's ticks and ends when the mob is removed, so
there is nothing else to call. What it can do:

```java
controller.chase(player);     // call once; the mob keeps after the player
controller.stop();            // stand still
controller.state();           // COMPLETED, PARTIAL, STUCK, ...
```

Two calls for the server:

```java
navigation.watchBlockChanges(instance);   // plan again when blocks change
navigation.close();                       // at shutdown
```

## Configure

Everything has a default. Set only what you want to change.

```java
NavigationSystem navigation = NavigationSystem.create(NavigationConfig.builder()
        .parallelism(4)
        .controllerDefaults(ControllerConfig.builder().movementPerTick(0.25).build())
        .build());
```

| Object | For | Settings |
| --- | --- | --- |
| `NavigationConfig` | the whole system | worker threads, queue size, defaults for controllers, shared mesh |
| `ControllerConfig` | one mob | speed, abilities, profile, how close is close enough |
| `MoveOptions` | one `moveTo` or `chase` | places to avoid, temporary abilities |

```java
controller.moveTo(target, MoveOptions.of(
        NavigationInfluence.forbid(NavigationArea.blocks(cornerA, cornerB)),
        NavigationInfluence.avoidEntities(enemies, 8, 20)));
```

## Learn more

The [wiki](https://github.com/AtlasEngineCa/Pathfinding/wiki) starts with
[Getting Started](https://github.com/AtlasEngineCa/Pathfinding/wiki/Getting-Started)
and has a page for each feature. Upgrading from version 13? See
[Migrating to 14](https://github.com/AtlasEngineCa/Pathfinding/wiki/Migrating-to-14).

To see it all in the game, start the
[demo server](https://github.com/AtlasEngineCa/Pathfinding/tree/master/src/examples/java/ca/atlasengine/pathfinding/examples),
join `localhost:25565` and type `/nav`:

```
./gradlew runExamples
```

## Contribute

Report bugs and ask for features in the
[issues](https://github.com/AtlasEngineCa/Pathfinding/issues). `./gradlew build`
compiles everything and runs the tests. The code in this README and on the wiki
is compiled too, from
[`DocumentedExamples`](src/examples/java/ca/atlasengine/pathfinding/examples/DocumentedExamples.java),
so change it there as well.

Released under the [MIT License](LICENSE).

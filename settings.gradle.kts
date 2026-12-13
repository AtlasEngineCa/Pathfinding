pluginManagement {
    repositories {
        gradlePluginPortal()
        mavenCentral()
    }
}

rootProject.name = "minestom-pathfinding"

// Builds resolve the published minestomVersion. The adjacent ../Minestom
// checkout is substituted only on request (-PlocalMinestom=true), since it may
// track a different Minecraft version than the one this branch targets.
if (providers.gradleProperty("localMinestom").orNull == "true"
        && file("../Minestom/settings.gradle.kts").exists()) {
    includeBuild("../Minestom")
}

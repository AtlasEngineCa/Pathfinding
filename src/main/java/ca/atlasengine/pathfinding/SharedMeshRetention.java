package ca.atlasengine.pathfinding;

/**
 * What a shared mesh holds in memory. See {@link SharedMeshStatus#regions()}.
 *
 * @param regions         areas being tracked, one for each kind of mob in each
 * @param promotedRegions those that share paths
 * @param actors          mobs taking part
 * @param targets         destination blocks being tracked
 * @param retainedNodes   ends of the path pieces kept
 * @param observedPlans   paths kept while deciding whether an area is worth sharing
 * @param certifiedPlans  paths known to be what a search would find
 * @param publishedPlans  paths ready to be handed out
 */
public record SharedMeshRetention(
        int regions, int promotedRegions, int actors, int targets, int retainedNodes,
        int observedPlans, int certifiedPlans, int publishedPlans) {
}

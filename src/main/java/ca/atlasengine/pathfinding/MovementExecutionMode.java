package ca.atlasengine.pathfinding;

/** How a controller moves its mob. */
public enum MovementExecutionMode {
    /**
     * Moves the mob itself, colliding with blocks but without gravity or
     * momentum. For servers that run their own physics, and for tests.
     */
    DIRECT_COLLISION,

    /**
     * Sets the mob's velocity and lets Minestom's entity tick do the rest:
     * collision, gravity and drag. The default.
     */
    PHYSICS_VELOCITY
}

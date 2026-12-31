package ca.atlasengine.pathfinding;

import net.minestom.server.coordinate.Point;

import java.util.LinkedHashMap;
import java.util.Optional;

/**
 * Remembers paths that are walked again and again, such as a guard's round,
 * and forgets the least recently used ones when it is full. Safe from any
 * thread.
 *
 * <p>Every plan is stored with a world revision: a number of your own that you
 * raise when blocks along the paths change. A plan stored under an older
 * revision is never returned.</p>
 *
 * <pre>{@code
 * routes.put("gate to tower", revision, plan);
 *
 * routes.get("gate to tower", revision, guard.getPosition(), 0.5)
 *         .ifPresent(controller::follow);
 * }</pre>
 *
 * @param <K> names a path; store there and back under different keys, because they are different paths
 */
public final class NavigationPlanCache<K> {
    private final int capacity;
    private final LinkedHashMap<K, Entry> plans;

    /** @param capacity the most plans to keep */
    public NavigationPlanCache(int capacity) {
        if (capacity <= 0) throw new IllegalArgumentException("capacity");
        this.capacity = capacity;
        plans = new LinkedHashMap<>(16, 0.75f, true);
    }

    /** Stores a {@linkplain NavigationPlan#usable() usable} plan, unless a newer revision has one already. */
    public synchronized void put(K key, long worldRevision, NavigationPlan plan) {
        if (key == null || plan == null || !plan.usable()) {
            throw new IllegalArgumentException("key and usable plan required");
        }
        Entry existing = plans.get(key);
        if (existing != null && existing.worldRevision > worldRevision) return;
        plans.put(key, new Entry(worldRevision, plan));
        if (plans.size() > capacity) plans.pollFirstEntry();
    }

    /** The plan stored under this key and revision. */
    public synchronized Optional<NavigationPlan> get(K key, long worldRevision) {
        if (key == null) return Optional.empty();
        Entry entry = plans.get(key);
        if (entry == null || entry.worldRevision > worldRevision) return Optional.empty();
        if (entry.worldRevision != worldRevision) {
            plans.remove(key);
            return Optional.empty();
        }
        return Optional.of(entry.plan);
    }

    /** The same, only if the plan starts within a distance of where the mob is now. */
    public synchronized Optional<NavigationPlan> get(
            K key, long worldRevision, Point currentStart, double maximumStartDistance) {
        if (currentStart == null || !Double.isFinite(maximumStartDistance) || maximumStartDistance < 0) {
            return Optional.empty();
        }
        return get(key, worldRevision)
                .filter(plan -> plan.start().distance(currentStart) <= maximumStartDistance);
    }

    public synchronized void invalidate(K key) {
        plans.remove(key);
    }

    public synchronized void clear() {
        plans.clear();
    }

    public synchronized int size() {
        return plans.size();
    }

    public int capacity() {
        return capacity;
    }

    private record Entry(long worldRevision, NavigationPlan plan) {
    }
}

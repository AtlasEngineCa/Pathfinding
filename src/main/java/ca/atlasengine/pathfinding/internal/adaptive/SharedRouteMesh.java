package ca.atlasengine.pathfinding.internal.adaptive;

import ca.atlasengine.pathfinding.NavigationPlan;
import ca.atlasengine.pathfinding.profile.NavigationProfile;
import net.minestom.server.collision.BoundingBox;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.PriorityQueue;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Immutable directed mesh of collision-validated route segments.
 *
 * <p>A target field performs reverse Dijkstra once. Afterwards every source
 * query follows stored next edges without searching the world again.</p>
 */
public final class SharedRouteMesh<K> {
    private final long worldRevision;
    private final Map<K, List<Edge<K>>> incoming;

    private SharedRouteMesh(Builder<K> builder) {
        worldRevision = builder.worldRevision;
        Map<K, List<Edge<K>>> copy = HashMap.newHashMap(builder.incoming.size());
        builder.incoming.forEach((key, edges) -> copy.put(key, List.copyOf(edges)));
        incoming = Map.copyOf(copy);
    }

    public static <K> Builder<K> builder(long worldRevision) {
        return new Builder<>(worldRevision);
    }

    public long worldRevision() {
        return worldRevision;
    }

    public int nodeCount() {
        return incoming.size();
    }

    public TargetField<K> routesTo(K target, long currentWorldRevision) {
        if (target == null || currentWorldRevision != worldRevision) {
            throw new IllegalArgumentException("target or world revision");
        }
        if (!incoming.containsKey(target)) {
            throw new IllegalArgumentException("target is not in mesh");
        }
        return new TargetField<>(this, target);
    }

    public static final class Builder<K> {
        private final long worldRevision;
        private final Map<K, List<Edge<K>>> incoming = new HashMap<>();
        private BoundingBox boundingBox;
        private NavigationProfile profile;

        private Builder(long worldRevision) {
            this.worldRevision = worldRevision;
        }

        public Builder<K> node(K key) {
            if (key == null) throw new IllegalArgumentException("key");
            incoming.computeIfAbsent(key, ignored -> new ArrayList<>());
            return this;
        }

        /** Adds one directed, physically validated segment and its total cost. */
        public Builder<K> route(K from, K to, NavigationPlan plan, double cost) {
            if (from == null || to == null || from.equals(to) || plan == null || !plan.usable()
                    || !Double.isFinite(cost) || cost < 0) {
                throw new IllegalArgumentException("invalid directed route");
            }
            if (profile == null) {
                profile = plan.profile();
                boundingBox = plan.boundingBox();
            } else if (!profile.equals(plan.profile()) || !boundingBox.equals(plan.boundingBox())) {
                throw new IllegalArgumentException(
                        "mesh routes require one navigation profile and bounding box");
            }
            node(from);
            incoming.computeIfAbsent(to, ignored -> new ArrayList<>()).add(new Edge<>(from, to, plan, cost));
            return this;
        }

        public SharedRouteMesh<K> build() {
            if (incoming.isEmpty()) throw new IllegalStateException("empty mesh");
            return new SharedRouteMesh<>(this);
        }
    }

    public static final class TargetField<K> {
        private final K target;
        private final Map<K, Edge<K>> next;
        private final Map<K, Double> distances;
        private final ConcurrentHashMap<K, Optional<SharedNavigationRoute<K>>> routes =
                new ConcurrentHashMap<>();

        /** Reverse Dijkstra from the target over incoming edges. */
        private TargetField(SharedRouteMesh<K> mesh, K target) {
            this.target = target;
            Map<K, Edge<K>> nextEdges = new HashMap<>();
            Map<K, Double> settled = new HashMap<>();
            PriorityQueue<Distance<K>> open = new PriorityQueue<>();
            settled.put(target, 0.0);
            open.add(new Distance<>(target, 0));
            while (!open.isEmpty()) {
                Distance<K> current = open.poll();
                if (current.cost > settled.get(current.key)) continue;
                for (Edge<K> edge : mesh.incoming.get(current.key)) {
                    double candidate = current.cost + edge.cost;
                    if (candidate >= settled.getOrDefault(edge.from, Double.POSITIVE_INFINITY)) continue;
                    settled.put(edge.from, candidate);
                    nextEdges.put(edge.from, edge);
                    open.add(new Distance<>(edge.from, candidate));
                }
            }
            next = Map.copyOf(nextEdges);
            distances = Map.copyOf(settled);
        }

        public K target() {
            return target;
        }

        public boolean canReach(K source) {
            return source != null && distances.containsKey(source);
        }

        public Optional<SharedNavigationRoute<K>> routeFrom(K source) {
            if (source == null || source.equals(target) || !distances.containsKey(source)) {
                return Optional.empty();
            }
            Optional<SharedNavigationRoute<K>> cached = routes.get(source);
            if (cached != null) return cached;
            // Keep atomic first construction for concurrent callers, but do not
            // create the capturing mapping function on every cache hit.
            return routes.computeIfAbsent(source, key -> Optional.of(buildRoute(key)));
        }

        public double costFrom(K source) {
            if (source == null) return Double.POSITIVE_INFINITY;
            return distances.getOrDefault(source, Double.POSITIVE_INFINITY);
        }

        private SharedNavigationRoute<K> buildRoute(K source) {
            List<NavigationPlan> segments = new ArrayList<>();
            K cursor = source;
            int maximumSegments = next.size() + 1;
            while (!cursor.equals(target) && segments.size() < maximumSegments) {
                Edge<K> edge = next.get(cursor);
                if (edge == null) throw new IllegalStateException("broken target field");
                segments.add(edge.plan);
                cursor = edge.to;
            }
            if (!cursor.equals(target)) throw new IllegalStateException("route cycle");
            return new SharedNavigationRoute<>(source, target, segments, distances.get(source));
        }
    }

    private record Edge<K>(K from, K to, NavigationPlan plan, double cost) {
    }

    private record Distance<K>(K key, double cost) implements Comparable<Distance<K>> {
        @Override
        public int compareTo(Distance<K> other) {
            return Double.compare(cost, other.cost);
        }
    }
}

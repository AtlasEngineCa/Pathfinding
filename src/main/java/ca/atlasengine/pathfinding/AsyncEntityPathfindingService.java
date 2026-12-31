package ca.atlasengine.pathfinding;

import ca.atlasengine.pathfinding.internal.metrics.NavigationMetrics;
import ca.atlasengine.pathfinding.result.PathResult;
import ca.atlasengine.pathfinding.search.EntityPathfinder;
import ca.atlasengine.pathfinding.search.NavigationRequest;
import ca.atlasengine.pathfinding.search.SearchControl;
import net.minestom.server.coordinate.Point;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.BooleanSupplier;

/**
 * Bounded asynchronous execution for all baseline navigation modes.
 *
 * <p>World reads happen on the configured worker threads. Callers must only
 * supply a {@link net.minestom.server.instance.block.Block.Getter} that is safe
 * to read concurrently. The queue is bounded rather than growing
 * memory without limit; a submission beyond the bound is shed, completing its
 * future normally with {@link PathResult#SHED}. Backpressure is routine, so it
 * is a value to branch on rather than an exception to catch.</p>
 *
 * <p>{@link #submitLatest(Object, NavigationRequest)} coalesces
 * replans for one entity: its previous running search is cooperatively
 * cancelled and its previous queued search is removed before the replacement
 * is submitted. A cancelled stale future can never publish a path result.</p>
 *
 * <p>Every search lifecycle transition is recorded into {@link #metrics()},
 * which an operator reads with {@link NavigationMetrics#snapshot()}. A search
 * increments its one terminal counter before it publishes its terminal future
 * state, so a caller that has observed the future has already observed the
 * counter.</p>
 */
final class AsyncEntityPathfindingService implements AutoCloseable {
    private final EntityPathfinder pathfinding = new EntityPathfinder();
    private final ThreadPoolExecutor executor;
    private final NavigationMetrics metrics;
    private final int queueCapacity;
    private final Set<PathTask> tasks = ConcurrentHashMap.newKeySet();
    private final ConcurrentHashMap<Object, PathTask> latest = new ConcurrentHashMap<>();

    public AsyncEntityPathfindingService(int parallelism, int queueCapacity) {
        this(parallelism, queueCapacity, new NavigationMetrics());
    }

    /** Records into a recorder shared with other services or coordinators. */
    public AsyncEntityPathfindingService(int parallelism, int queueCapacity, NavigationMetrics metrics) {
        if (metrics == null) throw new IllegalArgumentException("metrics cannot be null");
        if (parallelism <= 0 || queueCapacity <= 0) {
            throw new IllegalArgumentException("parallelism and queueCapacity must be positive");
        }
        this.metrics = metrics;
        this.queueCapacity = queueCapacity;
        this.executor = new ThreadPoolExecutor(parallelism, parallelism, 0L, TimeUnit.MILLISECONDS,
                new ArrayBlockingQueue<>(queueCapacity),
                Thread.ofPlatform().daemon(true).name("minestom-entity-pathfinding-", 1).factory(),
                new ThreadPoolExecutor.AbortPolicy());
        metrics.bindQueueGauges(new NavigationMetrics.QueueGauges() {
            @Override
            public int activeSearches() {
                return activeCount();
            }

            @Override
            public int queuedSearches() {
                return queuedCount();
            }

            @Override
            public int parallelism() {
                return AsyncEntityPathfindingService.this.parallelism();
            }

            @Override
            public int queueCapacity() {
                return queueCapacity;
            }
        });
    }

    /** Cumulative search, adaptive, and controller telemetry. */
    public NavigationMetrics metrics() {
        return metrics;
    }

    public CompletableFuture<PathResult> submit(NavigationRequest request) {
        return submit(null, request, null, null);
    }

    /**
     * Submits the newest replan for {@code key}, cancelling and evicting any
     * unfinished older replan for that key.
     */
    public CompletableFuture<PathResult> submitLatest(Object key, NavigationRequest request) {
        if (key == null) throw new IllegalArgumentException("key cannot be null");
        return submit(key, request, null, null);
    }

    /** Searches a snapshot of the supplied destinations with one shared work budget. */
    public CompletableFuture<PathResult> submitToAny(
            NavigationRequest request, List<? extends Point> destinations) {
        return submit(null, request, snapshot(destinations), null);
    }

    /** Replaces the pending search for the key with a multi-destination search. */
    public CompletableFuture<PathResult> submitLatestToAny(
            Object key, NavigationRequest request, List<? extends Point> destinations) {
        if (key == null) throw new IllegalArgumentException("key cannot be null");
        return submit(key, request, snapshot(destinations), null);
    }

    private static List<? extends Point> snapshot(List<? extends Point> destinations) {
        return destinations == null ? List.of() : new ArrayList<>(destinations);
    }

    /**
     * {@link #submitLatest} that publishes only while {@code current} still
     * holds; a search that lost its claim is returned already cancelled.
     */
    CompletableFuture<PathResult> submitIfCurrent(
            Object key, NavigationRequest request, BooleanSupplier current) {
        return submit(key, request, null, current);
    }

    private CompletableFuture<PathResult> submit(
            Object key, NavigationRequest request, List<? extends Point> destinations,
            BooleanSupplier current) {
        if (request == null) throw new IllegalArgumentException("request cannot be null");
        PathTask task = new PathTask(key, request,
                destinations == null ? List.of(request.target()) : destinations);
        metrics.searchSubmitted();
        tasks.add(task);

        if (key == null) {
            execute(task);
            return task;
        }
        // Publish and enqueue atomically with respect to other same-key
        // submissions. Otherwise a newer call can cancel this task after
        // publication but before it exists in the queue.
        PathTask previous;
        boolean superseded;
        synchronized (latest) {
            // A newer controller intent may have dispatched first, including
            // from a synchronous cancellation callback. Check at publication.
            if (current != null && !current.getAsBoolean()) {
                finish(task);
                task.cancel(false);
                return task;
            }
            previous = latest.put(key, task);
            superseded = previous != null && previous.claimCancellation(true);
            execute(task);
        }
        // CompletableFuture may run arbitrary caller code inline on publication.
        if (superseded) previous.publishCancellation();
        return task;
    }

    private void execute(PathTask task) {
        try {
            executor.execute(task);
        } catch (RejectedExecutionException rejected) {
            finish(task);
            if (task.settle()) {
                metrics.searchRejected();
                task.complete(PathResult.SHED);
            }
        }
    }

    /** Forgets a task that has run or never will, so a future the caller retains pins no world. */
    private void finish(PathTask task) {
        task.request = null;
        task.targets = null;
        tasks.remove(task);
        if (task.key != null) latest.remove(task.key, task);
    }

    public int activeCount() {
        return executor.getActiveCount();
    }

    public int queuedCount() {
        return executor.getQueue().size();
    }

    public int parallelism() {
        return executor.getCorePoolSize();
    }

    /** The configured bound on {@link #queuedCount()}. */
    public int queueCapacity() {
        return queueCapacity;
    }

    @Override
    public void close() {
        // A cancellation callback may submit more work synchronously.
        executor.shutdown();
        tasks.forEach(task -> task.cancel(true));
        latest.clear();
        executor.shutdownNow();
        try {
            if (!executor.awaitTermination(5, TimeUnit.SECONDS)) {
                throw new IllegalStateException("Pathfinding workers did not terminate");
            }
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
        } finally {
            tasks.clear();
        }
    }

    private final class PathTask extends CompletableFuture<PathResult> implements Runnable {
        private final Object key;
        private final long submittedNanos = System.nanoTime();
        /**
         * Set by whichever outcome claims the single terminal metric this
         * search may report and the right to publish its terminal future
         * state, in that order. The winner records before it publishes, so a
         * caller that has seen the future has already seen the counter. Only
         * cancellation can claim it while the search runs, which makes it the
         * search's cancellation token as well.
         */
        private final AtomicBoolean settled = new AtomicBoolean();
        private NavigationRequest request;
        private List<? extends Point> targets;

        private PathTask(Object key, NavigationRequest request, List<? extends Point> targets) {
            this.key = key;
            this.request = request;
            this.targets = targets;
        }

        private boolean settle() {
            return settled.compareAndSet(false, true);
        }

        @Override
        public void run() {
            if (settled.get()) {
                finish(this);
                return;
            }
            metrics.searchStarted(System.nanoTime() - submittedNanos);
            try {
                PathResult result = pathfinding.findPathToAny(
                        request, targets, new SearchControl(settled::get, Long.MAX_VALUE));
                if (settle()) {
                    metrics.searchCompleted(System.nanoTime() - submittedNanos);
                    complete(result);
                }
            } catch (Throwable throwable) {
                if (settle()) {
                    metrics.searchFailed();
                    completeExceptionally(throwable);
                }
            } finally {
                finish(this);
            }
        }

        @Override
        public boolean cancel(boolean mayInterruptIfRunning) {
            return claimCancellation(false) && publishCancellation();
        }

        private boolean claimCancellation(boolean superseded) {
            if (!settle()) return false;
            if (superseded) metrics.searchSuperseded();
            else metrics.searchCancelled();
            // Still queued: evict it now rather than leave a dead entry holding a queue slot.
            if (executor.remove(this)) finish(this);
            return true;
        }

        private boolean publishCancellation() {
            return super.cancel(false);
        }
    }
}

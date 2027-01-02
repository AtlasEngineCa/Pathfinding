package ca.atlasengine.pathfinding;

import ca.atlasengine.pathfinding.result.PathResult;
import ca.atlasengine.pathfinding.search.NavigationRequest;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeSet;
import java.util.concurrent.CompletableFuture;

/**
 * Bounded, latest-per-actor admission layer for controller-owned searches.
 * Direct one-shot service submissions bypass it.
 */
final class ControllerPathScheduler implements AutoCloseable {
    private final AsyncEntityPathfindingService service;
    private final ControllerSchedulingOptions options;
    /** Intents not yet admitted, best first. Each is also its key's entry in {@link #latest}. */
    private final TreeSet<Task> waiting = new TreeSet<>();
    /** The newest unfinished intent per key, whether waiting or admitted. */
    private final Map<Object, Task> latest = new HashMap<>();
    /** Present while this thread is inside {@link #dispatch}. */
    private final ThreadLocal<ArrayDeque<Task>> dispatchQueue = new ThreadLocal<>();
    private long sequence;
    private int running;
    private boolean closed;

    ControllerPathScheduler(AsyncEntityPathfindingService service, ControllerSchedulingOptions options) {
        this.service = service;
        this.options = options;
    }

    CompletableFuture<PathResult> submitLatest(Object key, NavigationRequest request, int priority) {
        if (key == null || request == null) {
            throw new IllegalArgumentException("key and request are required");
        }
        Task task;
        Task previous;
        Task shed = null;
        List<Task> ready;
        synchronized (this) {
            if (closed) return CompletableFuture.completedFuture(PathResult.SHED);
            previous = latest.remove(key);
            if (previous != null) waiting.remove(previous);

            task = new Task(key, request, priority, sequence++);
            if (waiting.size() >= options.maximumDeferredRequests()) {
                // Full: the worst intent sheds, which is the new one unless it outranks a waiting one.
                shed = task.compareTo(waiting.last()) < 0 ? waiting.pollLast() : task;
                latest.remove(shed.key, shed);
            }
            if (shed != task) {
                latest.put(key, task);
                waiting.add(task);
            }
            ready = admit();
        }
        if (previous != null) cancelDetached(previous);
        if (shed != null) {
            shed.request = null;
            shed.complete(PathResult.SHED);
        }
        dispatch(ready);
        return task;
    }

    /** Moves waiting intents into free search slots, for the caller to dispatch outside the lock. */
    private List<Task> admit() {
        if (closed || waiting.isEmpty() || running >= options.maximumConcurrentSearches()) {
            return List.of();
        }
        List<Task> ready = new ArrayList<>();
        while (running < options.maximumConcurrentSearches() && !waiting.isEmpty()) {
            ready.add(waiting.pollFirst());
            running++;
        }
        return ready;
    }

    /**
     * Hands admitted intents to the service. A search that is shed or
     * cancelled completes inline and admits its successor from inside this
     * call, so a nested call only queues for the outermost one instead of
     * recursing once per waiting intent.
     */
    private void dispatch(List<Task> ready) {
        if (ready.isEmpty()) return;
        ArrayDeque<Task> queue = dispatchQueue.get();
        if (queue != null) {
            queue.addAll(ready);
            return;
        }
        queue = new ArrayDeque<>(ready);
        dispatchQueue.set(queue);
        try {
            while (!queue.isEmpty()) {
                start(queue.pollFirst());
            }
        } finally {
            dispatchQueue.remove();
        }
    }

    private void start(Task task) {
        NavigationRequest request = task.request;
        task.request = null;
        if (request == null || task.isCancelled()) {
            task.publishCancellation();
            finished(task, null, null);
            return;
        }
        CompletableFuture<PathResult> delegate =
                service.submitIfCurrent(task.key, request, () -> isCurrent(task));
        task.delegate = delegate;
        delegate.whenComplete((result, failure) -> finished(task, result, failure));
        // A cancellation that raced the assignment above found no delegate to cancel.
        if (task.isCancelled()) delegate.cancel(true);
    }

    private synchronized boolean isCurrent(Task task) {
        return latest.get(task.key) == task;
    }

    private void finished(Task task, PathResult result, Throwable failure) {
        task.request = null;
        task.delegate = null;
        List<Task> ready;
        synchronized (this) {
            running--;
            latest.remove(task.key, task);
            ready = admit();
        }
        if (failure == null) task.complete(result);
        else task.completeExceptionally(failure);
        dispatch(ready);
    }

    private static void cancelDetached(Task task) {
        task.request = null;
        task.publishCancellation();
        CompletableFuture<PathResult> delegate = task.delegate;
        if (delegate != null) delegate.cancel(true);
    }

    synchronized int deferredCount() {
        return waiting.size();
    }

    synchronized int runningCount() {
        return running;
    }

    @Override
    public void close() {
        List<Task> tasks;
        synchronized (this) {
            if (closed) return;
            closed = true;
            tasks = new ArrayList<>(latest.values());
            waiting.clear();
            latest.clear();
        }
        tasks.forEach(ControllerPathScheduler::cancelDetached);
    }

    private final class Task extends CompletableFuture<PathResult> implements Comparable<Task> {
        private final Object key;
        private volatile NavigationRequest request;
        private final int priority;
        private final long sequence;
        private volatile CompletableFuture<PathResult> delegate;

        private Task(Object key, NavigationRequest request, int priority, long sequence) {
            this.key = key;
            this.request = request;
            this.priority = priority;
            this.sequence = sequence;
        }

        /** Higher priority first, then first come, first served. */
        @Override
        public int compareTo(Task other) {
            int byPriority = Integer.compare(other.priority, priority);
            return byPriority != 0 ? byPriority : Long.compare(sequence, other.sequence);
        }

        @Override
        public boolean cancel(boolean mayInterruptIfRunning) {
            synchronized (ControllerPathScheduler.this) {
                waiting.remove(this);
                latest.remove(key, this);
            }
            cancelDetached(this);
            return isCancelled();
        }

        private void publishCancellation() {
            super.cancel(true);
        }
    }
}

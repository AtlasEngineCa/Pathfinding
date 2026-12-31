package ca.atlasengine.pathfinding.search;

import java.time.Duration;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;

/**
 * Lets a search be stopped early, by a flag or by a deadline.
 *
 * @param cancelledWhen asked now and then during the search, from its thread; the search stops once it is true
 * @param deadlineNanos the {@link System#nanoTime()} at which the search stops, or {@link Long#MAX_VALUE} for never
 */
public record SearchControl(BooleanSupplier cancelledWhen, long deadlineNanos) {
    private static final BooleanSupplier NEVER = () -> false;

    /** Lets a search run until its own limits end it. */
    public static final SearchControl NONE = new SearchControl(NEVER, Long.MAX_VALUE);

    public SearchControl {
        if (cancelledWhen == null) throw new IllegalArgumentException("cancelledWhen");
    }

    /** Stops the search once the flag reads true. */
    public static SearchControl cancelledWhen(BooleanSupplier flag) {
        return new SearchControl(flag, Long.MAX_VALUE);
    }

    /** Stops the search this long from now. */
    public static SearchControl timeout(Duration timeout) {
        if (timeout == null || timeout.isNegative() || timeout.isZero()) {
            throw new IllegalArgumentException("timeout must be positive");
        }
        long now = System.nanoTime();
        long duration = TimeUnit.NANOSECONDS.convert(timeout);
        long deadline = now >= Long.MAX_VALUE - duration ? Long.MAX_VALUE : now + duration;
        return new SearchControl(NEVER, deadline);
    }

    public boolean cancelled() {
        return cancelledWhen.getAsBoolean();
    }

    public boolean timedOut() {
        return deadlineNanos != Long.MAX_VALUE && System.nanoTime() >= deadlineNanos;
    }

    /** Whether the search must stop now. */
    public boolean interrupted() {
        return cancelled() || timedOut();
    }

    /** Whether this can stop a search at all. When false, {@link #interrupted()} need not be asked. */
    public boolean interruptible() {
        return cancelledWhen != NEVER || deadlineNanos != Long.MAX_VALUE;
    }
}

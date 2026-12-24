package so.alaz.provouchers.limit;

import org.jetbrains.annotations.Nullable;

import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.LongSupplier;

/**
 * Per-player attempt budgets, each kept as one {@link System#nanoTime} instant (a generic cell rate algorithm).
 * With a burst of b and an interval of i, a player can make b attempts at once, then one more each time i passes.
 * Every call first caps a stored instant at now + b * i for the b and i it is given. A take or a charge moves the
 * player's instant one interval later, starting from now once the instant has passed, and never past the cap. The
 * budget is empty while the instant lies more than (b - 1) * i ahead. Instants are compared by difference only, so
 * a clock that passes {@link Long#MAX_VALUE} keeps working.
 *
 * <p>An entry keeps the interval its instant is expressed in. {@link #rescale} and every call with another interval
 * first scale the time left on the entry by the new interval over the old one, so the player keeps the number of
 * attempts they had used when a reload changes the limits; the cap then applies to the scaled instant, and the call
 * stores the scaled and capped entry.
 *
 * <p>A run starts with a player's first charge, and again with the first charge after their instant has passed.
 * {@link Charge#firstInRun()} marks the first charge of a run that empties the budget.
 *
 * <p>Thread-safe: each call is one {@link ConcurrentHashMap} operation on the player's entry. An entry whose
 * instant has passed holds a full budget, so {@link #purge()} changes no behaviour.
 */
final class RateBudget {

    /**
     * @param until the instant the player's next attempt is charged from
     * @param reported whether a charge in the current run already emptied the budget
     * @param intervalNanos the interval {@code until} is expressed in
     */
    private record Entry(long until, boolean reported, long intervalNanos) {
    }

    /**
     * The outcome of {@link #charge}.
     *
     * @param waitNanos how long until the budget holds an attempt again, 0 when it still holds one
     * @param firstInRun whether this charge is the first in its run that emptied the budget
     */
    record Charge(long waitNanos, boolean firstInRun) {
    }

    private final Map<UUID, Entry> entries = new ConcurrentHashMap<>();
    private final LongSupplier nanoClock;

    /** @param nanoClock a monotonic clock in nanoseconds, such as {@code System::nanoTime} */
    RateBudget(LongSupplier nanoClock) {
        this.nanoClock = nanoClock;
    }

    /**
     * Charges one attempt to {@code player} and returns {@code true} when the budget holds one, or returns
     * {@code false} when it is empty. A refused take stores only the scaled and capped instant.
     *
     * @param burst the attempts a player can make at once, at least 1
     * @param intervalNanos the time after which one more attempt is allowed, at least 1
     */
    boolean tryTake(UUID player, int burst, long intervalNanos) {
        long now = nanoClock.getAsLong();
        boolean[] admitted = {false};
        entries.compute(player, (key, stored) -> {
            Entry entry = scaled(stored, now, intervalNanos);
            long from = chargeFrom(entry, now, burst, intervalNanos);
            if (from - now > (burst - 1) * intervalNanos) {
                // Stores the scaled entry, lowered only when the cap lowered it, so a wait shortened by lowered values
                // runs from this call.
                return capped(entry, from);
            }
            admitted[0] = true;
            return new Entry(from + intervalNanos, inRun(entry, now) && entry.reported(), intervalNanos);
        });
        return admitted[0];
    }

    /**
     * How long until {@code player}'s budget holds an attempt, or 0 while it holds one. Charges nothing and creates
     * no entry; it stores only the scaled and capped instant.
     *
     * @param burst the attempts a player can make at once, at least 1
     * @param intervalNanos the time after which one more attempt is allowed, at least 1
     */
    long waitNanos(UUID player, int burst, long intervalNanos) {
        long now = nanoClock.getAsLong();
        long[] wait = {0L};
        entries.computeIfPresent(player, (key, stored) -> {
            Entry entry = scaled(stored, now, intervalNanos);
            if (!inRun(entry, now)) {
                return entry;
            }
            long from = chargeFrom(entry, now, burst, intervalNanos);
            wait[0] = waitFrom(from, now, burst, intervalNanos);
            return capped(entry, from);
        });
        return wait[0];
    }

    /**
     * Charges one attempt to {@code player} whatever the budget holds. On an empty budget the instant stays at the
     * cap, so the wait it leaves is one interval.
     *
     * @param burst the attempts a player can make at once, at least 1
     * @param intervalNanos the time after which one more attempt is allowed, at least 1
     */
    Charge charge(UUID player, int burst, long intervalNanos) {
        long now = nanoClock.getAsLong();
        Charge[] charged = new Charge[1];
        entries.compute(player, (key, stored) -> {
            Entry entry = scaled(stored, now, intervalNanos);
            long until = chargeFrom(entry, now, burst, intervalNanos) + intervalNanos;
            long cap = burst * intervalNanos;
            if (until - now > cap) {
                until = now + cap;
            }
            long wait = waitFrom(until, now, burst, intervalNanos);
            boolean reported = inRun(entry, now) && entry.reported();
            boolean first = wait > 0 && !reported;
            charged[0] = new Charge(wait, first);
            return new Entry(until, reported || first, intervalNanos);
        });
        return charged[0];
    }

    /**
     * Scales every entry that has not passed to {@code intervalNanos} and caps it at now + {@code burst} times that
     * interval, so the attempts each player has used count against the new limits from now on, and no player waits
     * longer than they allow. A later call with the same burst and interval then changes nothing.
     *
     * @param burst the attempts a player can make at once, at least 1
     * @param intervalNanos the time after which one more attempt is allowed, at least 1
     */
    void rescale(int burst, long intervalNanos) {
        long now = nanoClock.getAsLong();
        long cap = burst * intervalNanos;
        entries.replaceAll((key, stored) -> {
            Entry entry = scaled(stored, now, intervalNanos);
            return inRun(entry, now) && entry.until() - now > cap
                ? new Entry(now + cap, entry.reported(), intervalNanos)
                : entry;
        });
    }

    /**
     * Removes the entries whose instant has passed and returns how many it removed. An entry that a take or charge
     * replaced after it was read is kept.
     */
    int purge() {
        int removed = 0;
        for (Map.Entry<UUID, Entry> entry : entries.entrySet()) {
            if (entry.getValue().until() - nanoClock.getAsLong() <= 0
                && entries.remove(entry.getKey(), entry.getValue())) {
                removed++;
            }
        }
        return removed;
    }

    /** The instant a charge starts from: now when there is no entry or it has passed, else its capped instant. */
    private static long chargeFrom(@Nullable Entry entry, long now, int burst, long intervalNanos) {
        if (!inRun(entry, now)) {
            return now;
        }
        long cap = burst * intervalNanos;
        return entry.until() - now > cap ? now + cap : entry.until();
    }

    /** Whether {@code entry} exists and its instant has not passed, so a charge continues its run. */
    private static boolean inRun(@Nullable Entry entry, long now) {
        return entry != null && entry.until() - now > 0;
    }

    /**
     * {@code entry}, which has not passed, with its instant lowered to {@code from}, or {@code entry} itself when
     * the cap left it.
     */
    private static Entry capped(Entry entry, long from) {
        return entry.until() == from ? entry : new Entry(from, entry.reported(), entry.intervalNanos());
    }

    /**
     * {@code entry} with the time left on it scaled from the interval it was charged with to {@code intervalNanos},
     * or {@code entry} itself when there is none, it has passed, or the interval is the same.
     */
    private static @Nullable Entry scaled(@Nullable Entry entry, long now, long intervalNanos) {
        if (!inRun(entry, now) || entry.intervalNanos() == intervalNanos) {
            return entry;
        }
        // In double: the product of two spans in nanoseconds can overflow a long.
        long left = Math.round((double) (entry.until() - now) * intervalNanos / entry.intervalNanos());
        return new Entry(now + left, entry.reported(), intervalNanos);
    }

    /** How long until an instant at {@code until} leaves an attempt in the budget, 0 when it leaves one now. */
    private static long waitFrom(long until, long now, int burst, long intervalNanos) {
        long wait = until - now - (burst - 1) * intervalNanos;
        return wait > 0 ? wait : 0L;
    }
}

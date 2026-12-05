package so.alaz.provouchers.limit;

import org.jetbrains.annotations.Nullable;

import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.LongSupplier;

/**
 * Per-player attempt budgets, each kept as one {@link System#nanoTime} instant (a generic cell rate algorithm).
 * With a burst of b and an interval of i, a player can make b attempts at once, then one more each time i passes.
 * Every call first caps a stored instant at now + b * i for the b and i it is given. A take moves the player's
 * instant one interval later, starting from now once the instant has passed. The budget is empty while the instant
 * lies more than (b - 1) * i ahead. Instants are compared by difference only, so a clock that passes
 * {@link Long#MAX_VALUE} keeps working.
 *
 * <p>Thread-safe: each call is one {@link ConcurrentHashMap} operation on the player's entry. An entry whose
 * instant has passed holds a full budget, so {@link #purge()} changes no behaviour.
 */
final class RateBudget {

    /** The instant the player's next attempt is charged from. */
    private record Entry(long until) {
    }

    private final Map<UUID, Entry> entries = new ConcurrentHashMap<>();
    private final LongSupplier nanoClock;

    /** @param nanoClock a monotonic clock in nanoseconds, such as {@code System::nanoTime} */
    RateBudget(LongSupplier nanoClock) {
        this.nanoClock = nanoClock;
    }

    /**
     * Charges one attempt to {@code player} and returns {@code true} when the budget holds one, or returns
     * {@code false} when it is empty. A refused take changes nothing but the cap.
     *
     * @param burst the attempts a player can make at once, at least 1
     * @param intervalNanos the time after which one more attempt is allowed, at least 1
     */
    boolean tryTake(UUID player, int burst, long intervalNanos) {
        long now = nanoClock.getAsLong();
        boolean[] admitted = {false};
        entries.compute(player, (key, entry) -> {
            long from = chargeFrom(entry, now, burst, intervalNanos);
            if (from - now > (burst - 1) * intervalNanos) {
                // Stores the instant only when the cap lowered it, so a wait shortened by lowered values runs from
                // this call.
                return entry != null && entry.until() == from ? entry : new Entry(from);
            }
            admitted[0] = true;
            return new Entry(from + intervalNanos);
        });
        return admitted[0];
    }

    /**
     * Removes the entries whose instant has passed and returns how many it removed. An entry that a take replaced
     * after it was read is kept.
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
        if (entry == null || entry.until() - now <= 0) {
            return now;
        }
        long cap = burst * intervalNanos;
        return entry.until() - now > cap ? now + cap : entry.until();
    }
}

package so.alaz.provouchers.redeem;

import java.util.Map;
import java.util.OptionalLong;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.LongSupplier;

/**
 * Tracks pending two-step confirmations. A voucher flagged {@code two-step-authentication} redeems only
 * on a second click on the same voucher within the window, or on the Redeem button of the confirm menu
 * that asked for it. A player has at most one pending confirmation, identified by a token, and each one
 * confirms at most one redeem. Voucher ids match ignoring case, as in the voucher registry.
 */
public final class ConfirmationTracker {

    private record Pending(String voucherId, long expiresAt, long token) {
    }

    private final Map<UUID, Pending> pending = new ConcurrentHashMap<>();
    private final AtomicLong tokens = new AtomicLong();
    /** Read on every use, so a changed window applies without a restart. */
    private final LongSupplier windowSeconds;
    private final LongSupplier clock;

    public ConfirmationTracker(LongSupplier windowSeconds) {
        this(windowSeconds, System::currentTimeMillis);
    }

    ConfirmationTracker(LongSupplier windowSeconds, LongSupplier clock) {
        this.windowSeconds = windowSeconds;
        this.clock = clock;
    }

    /**
     * Handles a redeem click on {@code voucherId}. When the player has a pending confirmation for the same
     * voucher within its window, clears it and returns empty: this click confirms. Otherwise records a new
     * pending confirmation, replacing any earlier one, and returns its token.
     */
    public OptionalLong click(UUID player, String voucherId) {
        long now = clock.getAsLong();
        Pending current = pending.get(player);
        if (current != null && current.voucherId().equalsIgnoreCase(voucherId) && now <= current.expiresAt()
                && pending.remove(player, current)) {
            return OptionalLong.empty();
        }
        long token = tokens.incrementAndGet();
        pending.put(player, new Pending(voucherId, now + windowMillis(), token));
        return OptionalLong.of(token);
    }

    /**
     * Starts the window of the pending confirmation {@code token} again from now and returns {@code true}, if
     * it is still the player's pending confirmation, even one whose window has passed. Returns {@code false},
     * changing nothing, once it was used, cancelled or replaced.
     */
    public boolean restart(UUID player, long token) {
        Pending restarted = pending.computeIfPresent(player, (id, current) -> current.token() == token
            ? new Pending(current.voucherId(), clock.getAsLong() + windowMillis(), token)
            : current);
        return restarted != null && restarted.token() == token;
    }

    /**
     * Uses up the pending confirmation {@code token}. Returns {@code true} only when it is still the player's
     * pending confirmation and is for {@code voucherId}, even once its window has passed; it is cleared either
     * way. A newer pending confirmation stays in place.
     */
    public boolean confirm(UUID player, String voucherId, long token) {
        Pending current = pending.get(player);
        return current != null && current.token() == token && pending.remove(player, current)
            && current.voucherId().equalsIgnoreCase(voucherId);
    }

    /** Clears the pending confirmation {@code token}, leaving a newer one in place. */
    public void cancel(UUID player, long token) {
        pending.computeIfPresent(player, (id, current) -> current.token() == token ? null : current);
    }

    public long windowSeconds() {
        return Math.max(1, windowSeconds.getAsLong());
    }

    private long windowMillis() {
        return windowSeconds() * 1000L;
    }
}

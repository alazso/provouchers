package so.alaz.provouchers.limit;

import so.alaz.provouchers.config.RedeemLimits;

import java.util.UUID;
import java.util.function.LongSupplier;

/**
 * Decides whether a player may start a redeem now. Right-clicks on a voucher and the player's own
 * {@code /voucher redeem} share one budget per player: {@link RedeemLimits#burst()} redeems at once, then
 * {@link RedeemLimits#perSecond()} more each second. The limits are passed on every call, so a reload applies at
 * the next attempt.
 *
 * <p>State is kept in memory per player UUID until {@link #purge()} drops the entries that hold a full budget again.
 * A call with the limit off or bypassed admits and creates no state. Thread-safe.
 */
public final class RedeemLimiter {

    /** The answer to a {@code /voucher redeem} attempt. */
    public enum Gate {
        /** The attempt may go on. */
        OPEN,
        /** The player is starting redeems faster than the rate limit allows. */
        TOO_FAST
    }

    private static final long SECOND_NANOS = 1_000_000_000L;

    private final RateBudget rate;

    /** A limiter on {@link System#nanoTime}. */
    public RedeemLimiter() {
        this(System::nanoTime);
    }

    RedeemLimiter(LongSupplier nanoClock) {
        this.rate = new RateBudget(nanoClock);
    }

    /**
     * Whether a right-click on a voucher may start a redeem, charging it to the player's budget when it may.
     *
     * @param bypass whether the player holds the bypass permission
     */
    public boolean admitClick(UUID player, RedeemLimits limits, boolean bypass) {
        return bypass || !limits.rateLimit()
            || rate.tryTake(player, limits.burst(), SECOND_NANOS / limits.perSecond());
    }

    /**
     * Whether a {@code /voucher redeem} the player sent may go on, charging it to the same budget as clicks when it
     * may.
     *
     * @param bypassRate whether the player holds the rate-limit bypass permission
     */
    public Gate beforeCode(UUID player, RedeemLimits limits, boolean bypassRate) {
        return admitClick(player, limits, bypassRate) ? Gate.OPEN : Gate.TOO_FAST;
    }

    /** Drops the players whose budget is full again and returns how many it dropped. */
    public int purge() {
        return rate.purge();
    }
}

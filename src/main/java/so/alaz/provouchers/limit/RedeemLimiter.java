package so.alaz.provouchers.limit;

import so.alaz.provouchers.config.RedeemLimits;

import java.time.Duration;
import java.util.UUID;
import java.util.function.LongSupplier;

/**
 * Decides whether a player may start a redeem now. Right-clicks on a voucher and the player's own
 * {@code /voucher redeem} share one budget per player: {@link RedeemLimits#burst()} redeems at once, then
 * {@link RedeemLimits#perSecond()} more each second. A second budget counts the unknown codes a player tries:
 * {@link RedeemLimits#unknownCodes()} at once, then one more each time {@link RedeemLimits#per()} divided by that
 * number passes, and {@code /voucher redeem} waits while it is empty. The limits are passed on every call, and
 * {@link #rescale} counts what each player has used against new limits from the moment a reload puts them in
 * effect.
 *
 * <p>State is kept in memory per player UUID until {@link #purge()} drops the entries that hold a full budget again.
 * A call with a limit off or bypassed admits and creates no state for that limit. Thread-safe.
 */
public final class RedeemLimiter {

    /** The answer to a {@code /voucher redeem} attempt. */
    public enum Gate {
        /** The attempt may go on. */
        OPEN,
        /** The player tried too many unknown codes and must wait before trying any code. */
        WAIT,
        /** The player is starting redeems faster than the rate limit allows. */
        TOO_FAST
    }

    /**
     * The answer to a {@code /voucher redeem} attempt.
     *
     * @param gate whether the attempt may go on
     * @param timeLeft the time left before the player may try a code, zero unless {@code gate} is {@link Gate#WAIT}
     */
    public record CodeCheck(Gate gate, Duration timeLeft) {
    }

    /**
     * The outcome of recording an unknown code.
     *
     * @param timeLeft the time left before the player may try a code, zero while the budget still holds one
     * @param limitReached whether this code is the first in its run that emptied the budget
     */
    public record UnknownCode(Duration timeLeft, boolean limitReached) {
    }

    private static final long SECOND_NANOS = 1_000_000_000L;

    private static final CodeCheck OPEN = new CodeCheck(Gate.OPEN, Duration.ZERO);

    private static final CodeCheck TOO_FAST = new CodeCheck(Gate.TOO_FAST, Duration.ZERO);

    private static final UnknownCode NOT_COUNTED = new UnknownCode(Duration.ZERO, false);

    private final RateBudget rate;
    private final RateBudget unknown;

    /** A limiter on {@link System#nanoTime}. */
    public RedeemLimiter() {
        this(System::nanoTime);
    }

    RedeemLimiter(LongSupplier nanoClock) {
        this.rate = new RateBudget(nanoClock);
        this.unknown = new RateBudget(nanoClock);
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
     * Whether a {@code /voucher redeem} the player sent may go on. A player out of unknown codes gets
     * {@link Gate#WAIT} with the time left, and that attempt is not charged to the rate limit. Otherwise the attempt
     * is charged to the same budget as clicks when it may go on.
     *
     * @param bypassRate whether the player holds the rate-limit bypass permission
     * @param bypassGuessing whether the player is exempt from the unknown-code limit
     */
    public CodeCheck beforeCode(UUID player, RedeemLimits limits, boolean bypassRate, boolean bypassGuessing) {
        if (!bypassGuessing && limits.codeGuessing()) {
            long wait = unknown.waitNanos(player, limits.unknownCodes(), codeInterval(limits));
            if (wait > 0) {
                return new CodeCheck(Gate.WAIT, Duration.ofNanos(wait));
            }
        }
        return admitClick(player, limits, bypassRate) ? OPEN : TOO_FAST;
    }

    /**
     * Charges an unknown code to the player's budget while the unknown-code limit is on; with it off, records
     * nothing. A player exempt from the limit must not be passed here.
     */
    public UnknownCode unknownCode(UUID player, RedeemLimits limits) {
        if (!limits.codeGuessing()) {
            return NOT_COUNTED;
        }
        RateBudget.Charge charge = unknown.charge(player, limits.unknownCodes(), codeInterval(limits));
        return new UnknownCode(Duration.ofNanos(charge.waitNanos()), charge.firstInRun());
    }

    /**
     * Scales each player's state for each limit that is on in {@code limits} to its intervals, keeping the redeems
     * and unknown codes they have used up to what {@code limits} allow, so the time from now on counts at the new
     * rate. The state of a limit that is off in {@code limits} keeps the interval it was charged with until a call
     * with that limit on scales it. Call it when new limits take effect.
     */
    public void rescale(RedeemLimits limits) {
        if (limits.rateLimit()) {
            rate.rescale(limits.burst(), SECOND_NANOS / limits.perSecond());
        }
        if (limits.codeGuessing()) {
            unknown.rescale(limits.unknownCodes(), codeInterval(limits));
        }
    }

    /** Drops the players whose budgets are full again and returns how many entries it dropped. */
    public int purge() {
        return rate.purge() + unknown.purge();
    }

    /** The time after which one more unknown code is allowed. */
    private static long codeInterval(RedeemLimits limits) {
        return limits.per().toNanos() / limits.unknownCodes();
    }
}

package so.alaz.provouchers.limit;

import org.junit.jupiter.api.Test;
import so.alaz.provouchers.config.RedeemLimits;

import java.time.Duration;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicLong;

import static org.assertj.core.api.Assertions.assertThat;

class RedeemLimiterTest {

    private static final long SECOND = 1_000_000_000L;
    private static final RedeemLimits OFF = rate(false, 10, 10);
    private static final RedeemLimits GUESSING_OFF = guessing(false, 5, Duration.ofMinutes(10));

    private final AtomicLong clock = new AtomicLong();
    private final RedeemLimiter limiter = new RedeemLimiter(clock::get);
    private final UUID player = UUID.randomUUID();

    /** Rate-limit values with the unknown-code limit off. */
    private static RedeemLimits rate(boolean enabled, int burst, int perSecond) {
        return new RedeemLimits(enabled, burst, perSecond, false, 5, Duration.ofMinutes(10), true);
    }

    /** Unknown-code values with the default rate limit. */
    private static RedeemLimits guessing(boolean enabled, int unknownCodes, Duration per) {
        return new RedeemLimits(true, 10, 10, enabled, unknownCodes, per, true);
    }

    private RedeemLimiter.Gate gate(RedeemLimits limits) {
        return limiter.beforeCode(player, limits, false, false).gate();
    }

    @Test
    void admitsTheBurstThenTheRatePerSecond() {
        RedeemLimits limits = rate(true, 3, 4);
        for (int i = 0; i < 3; i++) {
            assertThat(limiter.admitClick(player, limits, false)).isTrue();
        }
        assertThat(limiter.admitClick(player, limits, false)).isFalse();

        clock.addAndGet(SECOND / 4);
        assertThat(limiter.admitClick(player, limits, false)).isTrue();
        assertThat(limiter.admitClick(player, limits, false)).isFalse();
    }

    @Test
    void chargesClicksAndCommandsToOneBudget() {
        RedeemLimits limits = rate(true, 2, 1);

        assertThat(limiter.admitClick(player, limits, false)).isTrue();
        assertThat(gate(limits)).isEqualTo(RedeemLimiter.Gate.OPEN);
        assertThat(gate(limits)).isEqualTo(RedeemLimiter.Gate.TOO_FAST);
        assertThat(limiter.admitClick(player, limits, false)).isFalse();

        clock.addAndGet(SECOND);
        assertThat(gate(limits)).isEqualTo(RedeemLimiter.Gate.OPEN);
    }

    @Test
    void admitsWithTheLimitOffAndKeepsNoState() {
        for (int i = 0; i < 1_000; i++) {
            assertThat(limiter.admitClick(player, OFF, false)).isTrue();
            assertThat(gate(OFF)).isEqualTo(RedeemLimiter.Gate.OPEN);
        }
        clock.addAndGet(SECOND);
        assertThat(limiter.purge()).isZero();
    }

    @Test
    void admitsABypassingPlayerAndKeepsNoState() {
        RedeemLimits strict = rate(true, 1, 1);
        for (int i = 0; i < 1_000; i++) {
            assertThat(limiter.admitClick(player, strict, true)).isTrue();
            assertThat(limiter.beforeCode(player, strict, true, false).gate()).isEqualTo(RedeemLimiter.Gate.OPEN);
        }
        clock.addAndGet(SECOND);
        assertThat(limiter.purge()).isZero();
    }

    @Test
    void purgesAPlayerOnceTheirBudgetIsFullAgain() {
        limiter.admitClick(player, RedeemLimits.DEFAULTS, false);
        assertThat(limiter.purge()).isZero();

        clock.addAndGet(SECOND / RedeemLimits.DEFAULTS.perSecond());
        assertThat(limiter.purge()).isEqualTo(1);
    }

    @Test
    void appliesWhatIsLeftWhenTheLimitIsTurnedBackOn() {
        RedeemLimits on = rate(true, 1, 1);
        assertThat(limiter.admitClick(player, on, false)).isTrue();
        assertThat(limiter.admitClick(player, OFF, false)).isTrue();

        clock.addAndGet(SECOND / 2);
        assertThat(limiter.admitClick(player, on, false)).isFalse();
        clock.addAndGet(SECOND / 2);
        assertThat(limiter.admitClick(player, on, false)).isTrue();
    }

    @Test
    void usesTheDefaultClockFromThePublicConstructor() {
        RedeemLimiter system = new RedeemLimiter();
        RedeemLimits oneASecond = rate(true, 1, 1);

        assertThat(system.admitClick(player, oneASecond, false)).isTrue();
        assertThat(system.beforeCode(player, oneASecond, false, false).gate())
            .isEqualTo(RedeemLimiter.Gate.TOO_FAST);
    }

    @Test
    void waitsAfterTheUnknownCodesThenAllowsOneMoreEachInterval() {
        RedeemLimits limits = RedeemLimits.DEFAULTS;
        Duration twoMinutes = Duration.ofMinutes(2);
        for (int i = 0; i < 4; i++) {
            assertThat(gate(limits)).isEqualTo(RedeemLimiter.Gate.OPEN);
            assertThat(limiter.unknownCode(player, limits)).as("miss %d", i)
                .isEqualTo(new RedeemLimiter.UnknownCode(Duration.ZERO, false));
        }
        assertThat(gate(limits)).isEqualTo(RedeemLimiter.Gate.OPEN);
        assertThat(limiter.unknownCode(player, limits)).isEqualTo(new RedeemLimiter.UnknownCode(twoMinutes, true));

        clock.addAndGet(Duration.ofSeconds(12).toNanos());
        assertThat(limiter.beforeCode(player, limits, false, false))
            .isEqualTo(new RedeemLimiter.CodeCheck(RedeemLimiter.Gate.WAIT, Duration.ofSeconds(108)));

        clock.addAndGet(Duration.ofSeconds(108).toNanos());
        assertThat(limiter.beforeCode(player, limits, false, false))
            .isEqualTo(new RedeemLimiter.CodeCheck(RedeemLimiter.Gate.OPEN, Duration.ZERO));
        assertThat(limiter.unknownCode(player, limits)).as("a 6th miss")
            .isEqualTo(new RedeemLimiter.UnknownCode(twoMinutes, false));
        assertThat(gate(limits)).isEqualTo(RedeemLimiter.Gate.WAIT);

        clock.addAndGet(Duration.ofMinutes(10).toNanos());
        for (int i = 0; i < 4; i++) {
            assertThat(gate(limits)).isEqualTo(RedeemLimiter.Gate.OPEN);
            assertThat(limiter.unknownCode(player, limits).timeLeft()).isZero();
        }
        assertThat(limiter.unknownCode(player, limits)).as("a new run")
            .isEqualTo(new RedeemLimiter.UnknownCode(twoMinutes, true));
    }

    @Test
    void spendsNoRateAllowanceWhileWaiting() {
        RedeemLimits limits = new RedeemLimits(true, 3, 1, true, 1, Duration.ofMinutes(1), true);
        assertThat(gate(limits)).isEqualTo(RedeemLimiter.Gate.OPEN);
        assertThat(limiter.unknownCode(player, limits).limitReached()).isTrue();

        for (int i = 0; i < 100; i++) {
            assertThat(gate(limits)).isEqualTo(RedeemLimiter.Gate.WAIT);
        }

        for (int i = 0; i < 2; i++) {
            assertThat(limiter.beforeCode(player, limits, false, true).gate()).isEqualTo(RedeemLimiter.Gate.OPEN);
        }
        assertThat(limiter.beforeCode(player, limits, false, true).gate()).isEqualTo(RedeemLimiter.Gate.TOO_FAST);
    }

    @Test
    void answersWaitBeforeTooFast() {
        RedeemLimits limits = new RedeemLimits(true, 1, 1, true, 1, Duration.ofMinutes(1), true);
        assertThat(gate(limits)).isEqualTo(RedeemLimiter.Gate.OPEN);
        limiter.unknownCode(player, limits);

        assertThat(limiter.admitClick(player, limits, false)).as("an empty rate budget").isFalse();
        assertThat(gate(limits)).isEqualTo(RedeemLimiter.Gate.WAIT);

        clock.addAndGet(Duration.ofMinutes(1).toNanos());
        assertThat(gate(limits)).isEqualTo(RedeemLimiter.Gate.OPEN);
        assertThat(gate(limits)).isEqualTo(RedeemLimiter.Gate.TOO_FAST);
    }

    @Test
    void neverWaitsWithGuessingOffOrBypassed() {
        RedeemLimits strict = new RedeemLimits(true, 100, 100, true, 1, Duration.ofDays(1), true);
        limiter.unknownCode(player, strict);
        assertThat(gate(strict)).isEqualTo(RedeemLimiter.Gate.WAIT);

        assertThat(limiter.beforeCode(player, strict, false, true).gate()).isEqualTo(RedeemLimiter.Gate.OPEN);
        RedeemLimits off = new RedeemLimits(true, 100, 100, false, 1, Duration.ofDays(1), true);
        assertThat(gate(off)).isEqualTo(RedeemLimiter.Gate.OPEN);
    }

    @Test
    void neverAnswersTooFastWithTheRateLimitBypassed() {
        RedeemLimits limits = new RedeemLimits(true, 1, 1, true, 50, Duration.ofDays(1), true);
        for (int i = 0; i < 1_000; i++) {
            assertThat(limiter.beforeCode(player, limits, true, false).gate()).isEqualTo(RedeemLimiter.Gate.OPEN);
        }
    }

    @Test
    void recordsNothingWithGuessingOff() {
        for (int i = 0; i < 100; i++) {
            assertThat(limiter.unknownCode(player, GUESSING_OFF))
                .isEqualTo(new RedeemLimiter.UnknownCode(Duration.ZERO, false));
        }
        assertThat(limiter.beforeCode(player, guessing(true, 1, Duration.ofMinutes(10)), true, false).gate())
            .isEqualTo(RedeemLimiter.Gate.OPEN);
        clock.addAndGet(SECOND);
        assertThat(limiter.purge()).isZero();
    }

    @Test
    void appliesWhatIsLeftOfAWaitWhenGuessingIsTurnedBackOn() {
        RedeemLimits on = guessing(true, 1, Duration.ofMinutes(4));
        limiter.unknownCode(player, on);
        assertThat(gate(on)).isEqualTo(RedeemLimiter.Gate.WAIT);

        clock.addAndGet(Duration.ofMinutes(1).toNanos());
        assertThat(gate(GUESSING_OFF)).isEqualTo(RedeemLimiter.Gate.OPEN);
        assertThat(limiter.unknownCode(player, GUESSING_OFF).timeLeft()).isZero();

        assertThat(limiter.beforeCode(player, on, false, false))
            .isEqualTo(new RedeemLimiter.CodeCheck(RedeemLimiter.Gate.WAIT, Duration.ofMinutes(3)));
        clock.addAndGet(Duration.ofMinutes(3).toNanos());
        assertThat(gate(on)).isEqualTo(RedeemLimiter.Gate.OPEN);
    }

    @Test
    void keepsTheUnknownCodesUsedWhenAReloadTightensPer() {
        for (int i = 0; i < 5; i++) {
            limiter.unknownCode(player, RedeemLimits.DEFAULTS);
        }
        assertThat(limiter.beforeCode(player, RedeemLimits.DEFAULTS, false, false))
            .isEqualTo(new RedeemLimiter.CodeCheck(RedeemLimiter.Gate.WAIT, Duration.ofMinutes(2)));

        RedeemLimits perDay = guessing(true, 5, Duration.ofDays(1));
        assertThat(limiter.beforeCode(player, perDay, false, false))
            .isEqualTo(new RedeemLimiter.CodeCheck(RedeemLimiter.Gate.WAIT, Duration.ofMinutes(288)));
    }

    @Test
    void countsTheUnknownCodesUsedAtTheReloadAgainstTheNewPerFromThen() {
        for (int i = 0; i < 5; i++) {
            limiter.unknownCode(player, RedeemLimits.DEFAULTS);
        }
        clock.addAndGet(Duration.ofSeconds(30).toNanos());

        RedeemLimits perDay = guessing(true, 5, Duration.ofDays(1));
        limiter.rescale(perDay);
        clock.addAndGet(Duration.ofSeconds(90).toNanos());

        // 4.75 of 5 codes were used at the reload, and each takes 288 minutes to come back.
        assertThat(limiter.beforeCode(player, perDay, false, false)).isEqualTo(
            new RedeemLimiter.CodeCheck(RedeemLimiter.Gate.WAIT, Duration.ofMinutes(216).minusSeconds(90)));
    }

    @Test
    void holdsAPlayerNoLongerThanTheNewLimitAllowsAfterAReloadLowersTheCount() {
        for (int i = 0; i < 5; i++) {
            limiter.unknownCode(player, RedeemLimits.DEFAULTS);
        }
        clock.addAndGet(Duration.ofMinutes(1).toNanos());

        RedeemLimits one = guessing(true, 1, Duration.ofMinutes(10));
        limiter.rescale(one);
        assertThat(limiter.beforeCode(player, one, false, false))
            .isEqualTo(new RedeemLimiter.CodeCheck(RedeemLimiter.Gate.WAIT, Duration.ofMinutes(10)));
        clock.addAndGet(Duration.ofMinutes(10).toNanos());

        assertThat(gate(one)).isEqualTo(RedeemLimiter.Gate.OPEN);
    }

    @Test
    void leavesTheRedeemsUsedAsTheyAreWhileAReloadTurnsTheRateLimitOff() {
        RedeemLimits oneASecond = rate(true, 1, 1);
        assertThat(limiter.admitClick(player, oneASecond, false)).isTrue();

        limiter.rescale(OFF);
        clock.addAndGet(SECOND / 10);
        limiter.rescale(oneASecond);

        assertThat(limiter.admitClick(player, oneASecond, false)).isFalse();
    }

    @Test
    void leavesTheUnknownCodesUsedAsTheyAreWhileAReloadTurnsGuessingOff() {
        RedeemLimits fiftyADay = guessing(true, 50, Duration.ofDays(1));
        for (int i = 0; i < 50; i++) {
            limiter.unknownCode(player, fiftyADay);
        }

        limiter.rescale(GUESSING_OFF);
        clock.addAndGet(Duration.ofMinutes(1).toNanos());
        limiter.rescale(fiftyADay);

        assertThat(limiter.beforeCode(player, fiftyADay, false, false)).isEqualTo(new RedeemLimiter.CodeCheck(
            RedeemLimiter.Gate.WAIT, Duration.ofSeconds(1728).minusMinutes(1)));
    }

    @Test
    void keepsTheUnknownCodesUsedWhenAReloadRaisesTheCount() {
        for (int i = 0; i < 5; i++) {
            limiter.unknownCode(player, RedeemLimits.DEFAULTS);
        }
        assertThat(gate(RedeemLimits.DEFAULTS)).isEqualTo(RedeemLimiter.Gate.WAIT);

        RedeemLimits ten = guessing(true, 10, Duration.ofMinutes(10));
        for (int i = 0; i < 5; i++) {
            assertThat(gate(ten)).as("code %d of the 5 left", i).isEqualTo(RedeemLimiter.Gate.OPEN);
            limiter.unknownCode(player, ten);
        }
        assertThat(limiter.beforeCode(player, ten, false, false))
            .isEqualTo(new RedeemLimiter.CodeCheck(RedeemLimiter.Gate.WAIT, Duration.ofMinutes(1)));
    }

    @Test
    void purgesTheUnknownCodesOnceTheBudgetIsFullAgain() {
        RedeemLimits limits = RedeemLimits.DEFAULTS;
        limiter.unknownCode(player, limits);
        clock.addAndGet(SECOND);
        assertThat(limiter.purge()).isZero();

        clock.addAndGet(Duration.ofMinutes(2).toNanos() - SECOND);
        assertThat(limiter.purge()).isEqualTo(1);
        assertThat(gate(limits)).isEqualTo(RedeemLimiter.Gate.OPEN);
    }
}

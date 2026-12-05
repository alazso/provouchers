package so.alaz.provouchers.limit;

import org.junit.jupiter.api.Test;
import so.alaz.provouchers.config.RedeemLimits;

import java.util.UUID;
import java.util.concurrent.atomic.AtomicLong;

import static org.assertj.core.api.Assertions.assertThat;

class RedeemLimiterTest {

    private static final long SECOND = 1_000_000_000L;
    private static final RedeemLimits OFF = new RedeemLimits(false, 10, 10);

    private final AtomicLong clock = new AtomicLong();
    private final RedeemLimiter limiter = new RedeemLimiter(clock::get);
    private final UUID player = UUID.randomUUID();

    @Test
    void admitsTheBurstThenTheRatePerSecond() {
        RedeemLimits limits = new RedeemLimits(true, 3, 4);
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
        RedeemLimits limits = new RedeemLimits(true, 2, 1);

        assertThat(limiter.admitClick(player, limits, false)).isTrue();
        assertThat(limiter.beforeCode(player, limits, false)).isEqualTo(RedeemLimiter.Gate.OPEN);
        assertThat(limiter.beforeCode(player, limits, false)).isEqualTo(RedeemLimiter.Gate.TOO_FAST);
        assertThat(limiter.admitClick(player, limits, false)).isFalse();

        clock.addAndGet(SECOND);
        assertThat(limiter.beforeCode(player, limits, false)).isEqualTo(RedeemLimiter.Gate.OPEN);
    }

    @Test
    void admitsWithTheLimitOffAndKeepsNoState() {
        for (int i = 0; i < 1_000; i++) {
            assertThat(limiter.admitClick(player, OFF, false)).isTrue();
            assertThat(limiter.beforeCode(player, OFF, false)).isEqualTo(RedeemLimiter.Gate.OPEN);
        }
        clock.addAndGet(SECOND);
        assertThat(limiter.purge()).isZero();
    }

    @Test
    void admitsABypassingPlayerAndKeepsNoState() {
        RedeemLimits strict = new RedeemLimits(true, 1, 1);
        for (int i = 0; i < 1_000; i++) {
            assertThat(limiter.admitClick(player, strict, true)).isTrue();
            assertThat(limiter.beforeCode(player, strict, true)).isEqualTo(RedeemLimiter.Gate.OPEN);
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
        RedeemLimits on = new RedeemLimits(true, 1, 1);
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
        RedeemLimits oneASecond = new RedeemLimits(true, 1, 1);

        assertThat(system.admitClick(player, oneASecond, false)).isTrue();
        assertThat(system.beforeCode(player, oneASecond, false)).isEqualTo(RedeemLimiter.Gate.TOO_FAST);
    }
}

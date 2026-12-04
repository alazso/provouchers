package so.alaz.provouchers.platform;

import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.concurrent.atomic.AtomicLong;

import static org.assertj.core.api.Assertions.assertThat;

class CooldownManagerTest {

    private static final Duration HOUR = Duration.ofHours(1);

    private final AtomicLong now = new AtomicLong(1_000_000L);
    private final CooldownManager manager = new CooldownManager(now::get);

    @Test
    void aCooldownLastsItsLengthOnTheClock() {
        manager.set("daily", Duration.ofMillis(1_000));
        now.addAndGet(999);
        assertThat(manager.remaining("daily")).isEqualTo(Duration.ofMillis(1));
        now.addAndGet(1);
        assertThat(manager.isOnCooldown("daily")).isFalse();
        assertThat(manager.remaining("daily")).isEqualTo(Duration.ZERO);
    }

    @Test
    void setRestartsAndANonPositiveLengthClears() {
        manager.set("daily", HOUR.multipliedBy(2));
        manager.set("daily", HOUR);
        assertThat(manager.remaining("daily")).isEqualTo(HOUR);
        manager.set("daily", Duration.ZERO);
        assertThat(manager.isOnCooldown("daily")).isFalse();
    }

    @Test
    void extendKeepsTheLaterExpiry() {
        manager.set("daily", HOUR.multipliedBy(2));
        manager.extend("daily", HOUR);
        assertThat(manager.remaining("daily")).isEqualTo(HOUR.multipliedBy(2));
        manager.extend("daily", HOUR.multipliedBy(4));
        assertThat(manager.remaining("daily")).isEqualTo(HOUR.multipliedBy(4));
    }

    @Test
    void extendStartsACooldownWhenNoneIsRunning() {
        manager.extend("daily", HOUR);
        assertThat(manager.isOnCooldown("daily")).isTrue();
    }

    @Test
    void extendIgnoresANonPositiveLength() {
        manager.set("daily", HOUR);
        manager.extend("daily", HOUR.negated());
        manager.extend("weekly", Duration.ZERO);
        manager.extend("monthly", HOUR.negated());
        assertThat(manager.remaining("daily")).isEqualTo(HOUR);
        assertThat(manager.isOnCooldown("weekly")).isFalse();
        assertThat(manager.isOnCooldown("monthly")).isFalse();
    }

    @Test
    void aLengthBelowOneMillisecondCountsAsZero() {
        manager.set("daily", Duration.ofNanos(999_999));
        manager.extend("weekly", Duration.ofNanos(999_999));
        assertThat(manager.isOnCooldown("daily")).isFalse();
        assertThat(manager.isOnCooldown("weekly")).isFalse();
    }

    @Test
    void aLengthPastTheEndOfTheClockLastsUntilThatEnd() {
        manager.set("forever", Duration.ofSeconds(Long.MAX_VALUE));
        assertThat(manager.remaining("forever")).isEqualTo(Duration.ofMillis(Long.MAX_VALUE - now.get()));

        now.set(Long.MAX_VALUE - 10);
        manager.set("late", HOUR);
        manager.extend("later", HOUR);
        assertThat(manager.remaining("late")).isEqualTo(Duration.ofMillis(10));
        assertThat(manager.remaining("later")).isEqualTo(Duration.ofMillis(10));

        manager.set("forever", Duration.ofSeconds(Long.MIN_VALUE));
        assertThat(manager.isOnCooldown("forever")).isFalse();
    }
}

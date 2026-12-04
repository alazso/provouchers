package so.alaz.provouchers.util;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.time.Duration;

import static org.assertj.core.api.Assertions.assertThat;

class DurationsTest {

    @ParameterizedTest
    @CsvSource({
        "0, 0s",
        "1, 1s",
        "59, 59s",
        "60, 1m",
        "61, 1m 1s",
        "3600, 1h",
        "3660, 1h 1m",
        "3661, 1h 1m",
        "8045, 2h 14m",
        "86400, 1d",
        "90000, 1d 1h",
        "172859, 2d",
        "864000, 10d"
    })
    void countdownShowsTheTwoLargestUnitsAndLeavesOutAZeroSecondOne(long seconds, String text) {
        assertThat(Durations.countdown(Duration.ofSeconds(seconds))).isEqualTo(text);
    }

    @Test
    void countdownCountsPartOfASecondAsAWholeOne() {
        assertThat(Durations.countdown(Duration.ofMillis(400))).isEqualTo("1s");
        assertThat(Durations.countdown(Duration.ofMillis(59_001))).isEqualTo("1m");
        assertThat(Durations.countdown(Duration.ofMillis(-5))).isEqualTo("0s");
    }

    @Test
    void ceilSecondsRoundsPartOfASecondUpAndGivesZeroForZeroOrLess() {
        assertThat(Durations.ceilSeconds(Duration.ZERO)).isZero();
        assertThat(Durations.ceilSeconds(Duration.ofSeconds(-3))).isZero();
        assertThat(Durations.ceilSeconds(Duration.ofNanos(1))).isEqualTo(1);
        assertThat(Durations.ceilSeconds(Duration.ofSeconds(5))).isEqualTo(5);
        assertThat(Durations.ceilSeconds(Duration.ofMillis(5_001))).isEqualTo(6);
        assertThat(Durations.ceilSeconds(Duration.ofSeconds(Long.MAX_VALUE, 999_999_999))).isEqualTo(Long.MAX_VALUE);
    }
}

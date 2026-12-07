package so.alaz.provouchers.config;

import org.bukkit.configuration.file.YamlConfiguration;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.StringReader;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class RedeemLimitsTest {

    private static final Duration TEN_MINUTES = Duration.ofMinutes(10);

    private final List<String> problems = new ArrayList<>();

    private RedeemLimits read(String rateLimit) {
        String yaml = "redeem:\n  rate-limit:\n" + rateLimit.indent(4);
        return RedeemLimits.from(YamlConfiguration.loadConfiguration(new StringReader(yaml)), problems::add);
    }

    private RedeemLimits readGuessing(String codeGuessing) {
        String yaml = "redeem:\n  code-guessing:\n" + codeGuessing.indent(4);
        return RedeemLimits.from(YamlConfiguration.loadConfiguration(new StringReader(yaml)), problems::add);
    }

    /** Rate-limit values with the default unknown-code limit. */
    private static RedeemLimits rate(boolean enabled, int burst, int perSecond) {
        return new RedeemLimits(enabled, burst, perSecond, true, 5, TEN_MINUTES, true);
    }

    /** Unknown-code values with the default rate limit. */
    private static RedeemLimits guessing(boolean enabled, int unknownCodes, Duration per, boolean notifyStaff) {
        return new RedeemLimits(true, 10, 10, enabled, unknownCodes, per, notifyStaff);
    }

    @Test
    void readsTheShippedDefaultsWithoutProblems() throws Exception {
        try (InputStream in = RedeemLimitsTest.class.getResourceAsStream("/config.yml")) {
            assertThat(in).isNotNull();
            YamlConfiguration shipped = YamlConfiguration.loadConfiguration(
                new InputStreamReader(in, StandardCharsets.UTF_8));
            assertThat(RedeemLimits.from(shipped, problems::add)).isEqualTo(RedeemLimits.DEFAULTS);
        }
        assertThat(problems).isEmpty();
    }

    @Test
    void usesTheDefaultsForMissingKeys() {
        assertThat(RedeemLimits.from(new YamlConfiguration(), problems::add)).isEqualTo(RedeemLimits.DEFAULTS);
        assertThat(read("enabled: false")).isEqualTo(rate(false, 10, 10));
        assertThat(readGuessing("enabled: false")).isEqualTo(guessing(false, 5, TEN_MINUTES, true));
        assertThat(problems).isEmpty();
    }

    @Test
    void readsEditedValues() {
        assertThat(read("enabled: true\nburst: 1\nper-second: 100")).isEqualTo(rate(true, 1, 100));
        assertThat(read("burst: 25.0\nper-second: 5")).isEqualTo(rate(true, 25, 5));
        assertThat(readGuessing("enabled: true\nunknown-codes: 50\nper: 1h\nnotify-staff: false"))
            .isEqualTo(guessing(true, 50, Duration.ofHours(1), false));
        assertThat(readGuessing("unknown-codes: 1.0")).isEqualTo(guessing(true, 1, TEN_MINUTES, true));
        assertThat(problems).isEmpty();
    }

    @Test
    void clampsWholeNumbersOutOfRange() {
        assertThat(read("burst: 0").burst()).isEqualTo(1);
        assertThat(read("burst: 1000").burst()).isEqualTo(100);
        assertThat(read("per-second: 0").perSecond()).isEqualTo(1);
        assertThat(read("per-second: -5").perSecond()).isEqualTo(1);
        assertThat(read("burst: 99999999999999999999999").burst()).isEqualTo(100);
        assertThat(read("per-second: -5000000000").perSecond()).isEqualTo(1);
        assertThat(read("burst: 1000.0").burst()).isEqualTo(100);
        assertThat(readGuessing("unknown-codes: 99").unknownCodes()).isEqualTo(50);
        assertThat(readGuessing("unknown-codes: 0").unknownCodes()).isEqualTo(1);
        assertThat(problems).containsExactly(
            "config.yml redeem.rate-limit.burst: 0 is not between 1 and 100; using 1.",
            "config.yml redeem.rate-limit.burst: 1000 is not between 1 and 100; using 100.",
            "config.yml redeem.rate-limit.per-second: 0 is not between 1 and 100; using 1.",
            "config.yml redeem.rate-limit.per-second: -5 is not between 1 and 100; using 1.",
            "config.yml redeem.rate-limit.burst: 99999999999999999999999 is not between 1 and 100; using 100.",
            "config.yml redeem.rate-limit.per-second: -5000000000 is not between 1 and 100; using 1.",
            "config.yml redeem.rate-limit.burst: 1000.0 is not between 1 and 100; using 100.",
            "config.yml redeem.code-guessing.unknown-codes: 99 is not between 1 and 50; using 50.",
            "config.yml redeem.code-guessing.unknown-codes: 0 is not between 1 and 50; using 1.");
    }

    @Test
    void usesTheDefaultForAValueThatIsNotAWholeNumber() {
        assertThat(read("burst: abc").burst()).isEqualTo(10);
        assertThat(read("per-second: 2.5").perSecond()).isEqualTo(10);
        assertThat(read("burst: [1, 2]").burst()).isEqualTo(10);
        assertThat(read("per-second:\n  nested: 1").perSecond()).isEqualTo(10);
        assertThat(read("burst: .inf").burst()).isEqualTo(10);
        assertThat(readGuessing("unknown-codes: five").unknownCodes()).isEqualTo(5);
        assertThat(problems).containsExactly(
            "config.yml redeem.rate-limit.burst: \"abc\" is not a whole number; using 10.",
            "config.yml redeem.rate-limit.per-second: 2.5 is not a whole number; using 10.",
            "config.yml redeem.rate-limit.burst: a list is not a whole number; using 10.",
            "config.yml redeem.rate-limit.per-second: a section is not a whole number; using 10.",
            "config.yml redeem.rate-limit.burst: Infinity is not a whole number; using 10.",
            "config.yml redeem.code-guessing.unknown-codes: \"five\" is not a whole number; using 5.");
    }

    @Test
    void usesTheDefaultForASwitchThatIsNotTrueOrFalse() {
        assertThat(read("enabled: maybe").rateLimit()).isTrue();
        assertThat(readGuessing("enabled: 1").codeGuessing()).isTrue();
        assertThat(readGuessing("notify-staff: never").notifyStaff()).isTrue();
        assertThat(problems).containsExactly(
            "config.yml redeem.rate-limit.enabled: \"maybe\" is not true or false; using true.",
            "config.yml redeem.code-guessing.enabled: 1 is not true or false; using true.",
            "config.yml redeem.code-guessing.notify-staff: \"never\" is not true or false; using true.");
    }

    @Test
    void readsARateLimitThatIsNotASectionAsTheSwitch() {
        assertThat(readScalar("rate-limit", "false")).isEqualTo(rate(false, 10, 10));
        assertThat(readScalar("rate-limit", "true")).isEqualTo(RedeemLimits.DEFAULTS);
        assertThat(readScalar("rate-limit", "off")).isEqualTo(rate(false, 10, 10));
        assertThat(readScalar("rate-limit", "20")).isEqualTo(RedeemLimits.DEFAULTS);
        assertThat(problems).containsExactly(
            "config.yml redeem.rate-limit: false is not a section; using enabled: false with the default burst and"
                + " per-second.",
            "config.yml redeem.rate-limit: true is not a section; using enabled: true with the default burst and"
                + " per-second.",
            "config.yml redeem.rate-limit: false is not a section; using enabled: false with the default burst and"
                + " per-second.",
            "config.yml redeem.rate-limit: 20 is not a section; using enabled: true with the default burst and"
                + " per-second.");
    }

    @Test
    void readsACodeGuessingThatIsNotASectionAsTheSwitch() {
        assertThat(readScalar("code-guessing", "false")).isEqualTo(guessing(false, 5, TEN_MINUTES, true));
        assertThat(readScalar("code-guessing", "true")).isEqualTo(RedeemLimits.DEFAULTS);
        assertThat(readScalar("code-guessing", "10m")).isEqualTo(RedeemLimits.DEFAULTS);
        assertThat(problems).containsExactly(
            "config.yml redeem.code-guessing: false is not a section; using enabled: false with the default"
                + " unknown-codes, per and notify-staff.",
            "config.yml redeem.code-guessing: true is not a section; using enabled: true with the default"
                + " unknown-codes, per and notify-staff.",
            "config.yml redeem.code-guessing: \"10m\" is not a section; using enabled: true with the default"
                + " unknown-codes, per and notify-staff.");
    }

    private RedeemLimits readScalar(String key, String value) {
        String yaml = "redeem:\n  " + key + ": " + value + "\n";
        return RedeemLimits.from(YamlConfiguration.loadConfiguration(new StringReader(yaml)), problems::add);
    }

    @Test
    void readsEachSwitchOnItsOwn() {
        String yaml = """
            redeem:
              rate-limit:
                enabled: false
              code-guessing:
                enabled: true
            """;
        RedeemLimits limits = RedeemLimits.from(YamlConfiguration.loadConfiguration(new StringReader(yaml)),
            problems::add);
        assertThat(limits.rateLimit()).isFalse();
        assertThat(limits.codeGuessing()).isTrue();
        assertThat(problems).isEmpty();
    }

    @ParameterizedTest
    @ValueSource(strings = {"10m", "10M", "90s", "1d", "24h", "86400s"})
    void acceptsAPerInTheForm(String per) {
        assertThat(readGuessing("per: " + per).per()).isEqualTo(RedeemLimits.parsePer(per)).isNotNull();
        assertThat(problems).isEmpty();
    }

    @Test
    void readsThePerUnits() {
        assertThat(RedeemLimits.parsePer("90s")).isEqualTo(Duration.ofSeconds(90));
        assertThat(RedeemLimits.parsePer("10M")).isEqualTo(TEN_MINUTES);
        assertThat(RedeemLimits.parsePer("3h")).isEqualTo(Duration.ofHours(3));
        assertThat(RedeemLimits.parsePer("1D")).isEqualTo(Duration.ofDays(1));
        assertThat(RedeemLimits.parsePer("2d")).as("not clamped").isEqualTo(Duration.ofDays(2));
        assertThat(RedeemLimits.parsePer("999999999d")).isEqualTo(Duration.ofDays(999_999_999L));
        assertThat(RedeemLimits.parsePer(null)).isNull();
        assertThat(RedeemLimits.parsePer("")).isNull();
        assertThat(RedeemLimits.parsePer("1000000000d")).isNull();
        assertThat(RedeemLimits.parsePer("10ms")).isNull();
        assertThat(RedeemLimits.parsePer(" 10m")).isNull();
    }

    @ParameterizedTest
    @ValueSource(strings = {"abc", "\"+10m\"", "0s", "05m", "\"-5m\"", "\"10\"", "10", "10w"})
    void usesTenMinutesForAPerNotInTheForm(String per) {
        assertThat(readGuessing("per: " + per).per()).isEqualTo(TEN_MINUTES);
        assertThat(problems).singleElement().asString()
            .startsWith("config.yml redeem.code-guessing.per: ")
            .endsWith(" is not a number followed by s, m, h or d; using 10m.");
    }

    @ParameterizedTest
    @ValueSource(strings = {"\"\"", "\"   \"", "''"})
    void readsABlankPerAsMissing(String per) {
        assertThat(readGuessing("per: " + per).per()).isEqualTo(TEN_MINUTES);
        assertThat(problems).isEmpty();
    }

    @Test
    void namesTheValueOfAPerNotInTheForm() {
        readGuessing("per: \"10\"");
        readGuessing("per: 10");
        readGuessing("per: [10m]");
        assertThat(problems).containsExactly(
            "config.yml redeem.code-guessing.per: \"10\" is not a number followed by s, m, h or d; using 10m.",
            "config.yml redeem.code-guessing.per: 10 is not a number followed by s, m, h or d; using 10m.",
            "config.yml redeem.code-guessing.per: a list is not a number followed by s, m, h or d; using 10m.");
    }

    @Test
    void usesOneDayForALongerPer() {
        assertThat(readGuessing("per: 2d").per()).isEqualTo(RedeemLimits.MAX_PER);
        assertThat(readGuessing("per: 999999999d").per()).isEqualTo(RedeemLimits.MAX_PER);
        assertThat(readGuessing("per: 86401s").per()).isEqualTo(RedeemLimits.MAX_PER);
        assertThat(problems).containsExactly(
            "config.yml redeem.code-guessing.per: \"2d\" is longer than 1d; using 1d.",
            "config.yml redeem.code-guessing.per: \"999999999d\" is longer than 1d; using 1d.",
            "config.yml redeem.code-guessing.per: \"86401s\" is longer than 1d; using 1d.");
    }

    @Test
    void refusesValuesOutOfRange() {
        assertThatThrownBy(() -> rate(true, 0, 10)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> rate(true, 101, 10)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> rate(true, 10, 0)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> rate(true, 10, 101)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> guessing(true, 0, TEN_MINUTES, true)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> guessing(true, 51, TEN_MINUTES, true)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> guessing(true, 5, Duration.ZERO, true)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> guessing(true, 5, Duration.ofMinutes(-1), true))
            .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> guessing(true, 5, Duration.ofDays(1).plusNanos(1), true))
            .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> guessing(true, 5, null, true)).isInstanceOf(NullPointerException.class);
        assertThat(guessing(true, 50, RedeemLimits.MAX_PER, true).per()).isEqualTo(Duration.ofDays(1));
    }
}

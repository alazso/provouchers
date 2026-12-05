package so.alaz.provouchers.config;

import org.bukkit.configuration.file.YamlConfiguration;
import org.junit.jupiter.api.Test;

import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.StringReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class RedeemLimitsTest {

    private final List<String> problems = new ArrayList<>();

    private RedeemLimits read(String rateLimit) {
        String yaml = "redeem:\n  rate-limit:\n" + rateLimit.indent(4);
        return RedeemLimits.from(YamlConfiguration.loadConfiguration(new StringReader(yaml)), problems::add);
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
        assertThat(read("enabled: false")).isEqualTo(new RedeemLimits(false, 10, 10));
        assertThat(problems).isEmpty();
    }

    @Test
    void readsEditedValues() {
        assertThat(read("enabled: true\nburst: 1\nper-second: 100")).isEqualTo(new RedeemLimits(true, 1, 100));
        assertThat(read("burst: 25.0\nper-second: 5")).isEqualTo(new RedeemLimits(true, 25, 5));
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
        assertThat(problems).containsExactly(
            "config.yml redeem.rate-limit.burst: 0 is not between 1 and 100; using 1.",
            "config.yml redeem.rate-limit.burst: 1000 is not between 1 and 100; using 100.",
            "config.yml redeem.rate-limit.per-second: 0 is not between 1 and 100; using 1.",
            "config.yml redeem.rate-limit.per-second: -5 is not between 1 and 100; using 1.",
            "config.yml redeem.rate-limit.burst: 99999999999999999999999 is not between 1 and 100; using 100.",
            "config.yml redeem.rate-limit.per-second: -5000000000 is not between 1 and 100; using 1.",
            "config.yml redeem.rate-limit.burst: 1000.0 is not between 1 and 100; using 100.");
    }

    @Test
    void usesTheDefaultForAValueThatIsNotAWholeNumber() {
        assertThat(read("burst: abc").burst()).isEqualTo(10);
        assertThat(read("per-second: 2.5").perSecond()).isEqualTo(10);
        assertThat(read("burst: [1, 2]").burst()).isEqualTo(10);
        assertThat(read("per-second:\n  nested: 1").perSecond()).isEqualTo(10);
        assertThat(read("burst: .inf").burst()).isEqualTo(10);
        assertThat(problems).containsExactly(
            "config.yml redeem.rate-limit.burst: \"abc\" is not a whole number; using 10.",
            "config.yml redeem.rate-limit.per-second: 2.5 is not a whole number; using 10.",
            "config.yml redeem.rate-limit.burst: a list is not a whole number; using 10.",
            "config.yml redeem.rate-limit.per-second: a section is not a whole number; using 10.",
            "config.yml redeem.rate-limit.burst: Infinity is not a whole number; using 10.");
    }

    @Test
    void usesTheDefaultForASwitchThatIsNotTrueOrFalse() {
        assertThat(read("enabled: maybe").rateLimit()).isTrue();
        assertThat(problems).containsExactly(
            "config.yml redeem.rate-limit.enabled: \"maybe\" is not true or false; using true.");
    }

    @Test
    void readsARateLimitThatIsNotASectionAsTheSwitch() {
        assertThat(readScalar("false")).isEqualTo(new RedeemLimits(false, 10, 10));
        assertThat(readScalar("true")).isEqualTo(RedeemLimits.DEFAULTS);
        assertThat(readScalar("off")).isEqualTo(new RedeemLimits(false, 10, 10));
        assertThat(readScalar("20")).isEqualTo(RedeemLimits.DEFAULTS);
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

    private RedeemLimits readScalar(String value) {
        String yaml = "redeem:\n  rate-limit: " + value + "\n";
        return RedeemLimits.from(YamlConfiguration.loadConfiguration(new StringReader(yaml)), problems::add);
    }

    @Test
    void refusesValuesOutOfRange() {
        assertThatThrownBy(() -> new RedeemLimits(true, 0, 10)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new RedeemLimits(true, 101, 10)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new RedeemLimits(true, 10, 0)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new RedeemLimits(true, 10, 101)).isInstanceOf(IllegalArgumentException.class);
    }
}

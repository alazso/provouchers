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

class StashExpiryTest {

    private static final String NOT_IN_FORM =
        " is not a number followed by s, m, h or d, such as 30d; new Stash entries will not expire.";
    private static final String OUT_OF_RANGE = " is not between 1s and 999999999d; new Stash entries will not expire.";

    private final List<String> problems = new ArrayList<>();

    private long read(String expireAfter) {
        String yaml = "stash:\n  expire-after: " + expireAfter + "\n";
        return StashExpiry.millis(YamlConfiguration.loadConfiguration(new StringReader(yaml)), problems::add);
    }

    @Test
    void readsTheShippedFileAsNeverWithoutProblems() throws Exception {
        try (InputStream in = StashExpiryTest.class.getResourceAsStream("/config.yml")) {
            assertThat(in).isNotNull();
            YamlConfiguration shipped = YamlConfiguration.loadConfiguration(
                new InputStreamReader(in, StandardCharsets.UTF_8));
            assertThat(StashExpiry.millis(shipped, problems::add)).isZero();
        }
        assertThat(problems).isEmpty();
    }

    @Test
    void readsAMissingKeyAsNeverWithoutProblems() {
        assertThat(StashExpiry.millis(new YamlConfiguration(), problems::add)).isZero();
        assertThat(problems).isEmpty();
    }

    @ParameterizedTest
    @ValueSource(strings = {"\"\"", "\"   \"", "''"})
    void readsABlankValueAsNeverWithoutProblems(String expireAfter) {
        assertThat(read(expireAfter)).isZero();
        assertThat(problems).isEmpty();
    }

    @Test
    void readsEachUnit() {
        assertThat(read("45s")).isEqualTo(Duration.ofSeconds(45).toMillis());
        assertThat(read("90m")).isEqualTo(Duration.ofMinutes(90).toMillis());
        assertThat(read("12H")).isEqualTo(Duration.ofHours(12).toMillis());
        assertThat(read("30d")).isEqualTo(Duration.ofDays(30).toMillis());
        assertThat(read("999999999d")).isEqualTo(StashExpiry.MAX.toMillis());
        assertThat(problems).isEmpty();
    }

    @ParameterizedTest
    @ValueSource(strings = {"1w", "\"30 days\"", "\"30d \"", "abc", "d", "10ms"})
    void reportsAValueNotInTheFormAndNeverExpires(String expireAfter) {
        assertThat(read(expireAfter)).isZero();
        assertThat(problems).singleElement().asString()
            .startsWith("config.yml stash.expire-after: \"")
            .endsWith("\" is not a number followed by s, m, h or d, such as 30d; new Stash entries will not expire.");
    }

    @Test
    void namesAValueThatIsNotText() {
        read("30");
        read("true");
        read("[30d]");
        assertThat(problems).containsExactly(
            "config.yml stash.expire-after: 30" + NOT_IN_FORM,
            "config.yml stash.expire-after: true" + NOT_IN_FORM,
            "config.yml stash.expire-after: a list" + NOT_IN_FORM);
    }

    @Test
    void reportsALifetimeThatIsNotAboveZeroOrIsTooLongAndNeverExpires() {
        assertThat(read("0d")).isZero();
        assertThat(read("\"-5d\"")).isZero();
        assertThat(read("1000000000d")).isZero();
        assertThat(read("9999999999999999d")).isZero();
        assertThat(problems).containsExactly(
            "config.yml stash.expire-after: \"0d\"" + OUT_OF_RANGE,
            "config.yml stash.expire-after: \"-5d\"" + OUT_OF_RANGE,
            "config.yml stash.expire-after: \"1000000000d\"" + OUT_OF_RANGE,
            "config.yml stash.expire-after: \"9999999999999999d\"" + OUT_OF_RANGE);
    }

    @Test
    void aReloadSaysTheValueTakesEffectAfterARestart() {
        YamlConfiguration reloaded = new YamlConfiguration();
        reloaded.set(StashExpiry.PATH, "0d");
        StashExpiry.checkReloaded(reloaded, problems::add);
        StashExpiry.checkReloaded(new YamlConfiguration(), problems::add);

        assertThat(problems).containsExactly("config.yml stash.expire-after: \"0d\" is not between 1s and 999999999d; "
            + "after a restart, new Stash entries will not expire.");
    }

    @Test
    void thePatternAcceptsEveryLifetimeTheSettingReads() {
        for (String value : new String[] {"1s", "30d", "12H", "07d", "0d", "999999999d"}) {
            assertThat(value).as(value).matches(StashExpiry.PATTERN);
        }
        for (String value : new String[] {"1w", "30", "1000000000d", "-5d", " 30d"}) {
            assertThat(value).as(value).doesNotMatch(StashExpiry.PATTERN);
        }
    }
}

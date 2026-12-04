package so.alaz.provouchers.placeholder;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import so.alaz.provouchers.placeholder.PlaceholderSet.Viewer;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class PlaceholderSetTest {

    private static final UUID ID = UUID.fromString("00000000-0000-0000-0000-000000000001");
    private static final Viewer ONLINE = new Viewer(ID, Locale.GERMAN);

    private final LogRecords log = new LogRecords();

    @Test
    void keepsTheIdentifierInLowerCase() {
        assertThat(PlaceholderSet.builder("ProVouchers").build(log.logger).identifier()).isEqualTo("provouchers");
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "pro_vouchers", "pro vouchers", "pröv"})
    void rejectsAnIdentifierPlaceholderAPICannotRead(String identifier) {
        assertThatThrownBy(() -> PlaceholderSet.builder(identifier)).isInstanceOf(IllegalArgumentException.class);
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "Uses", "uses left", "uses:left"})
    void rejectsANameAMiniMessageTagCannotHold(String name) {
        PlaceholderSet.Builder builder = PlaceholderSet.builder("pv");
        assertThatThrownBy(() -> builder.global(name, () -> "x")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> builder.playerPrefix(name, (viewer, rest) -> "x"))
            .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void rejectsAPrefixEndingInAnUnderscore() {
        assertThatThrownBy(() -> PlaceholderSet.builder("pv").globalPrefix("uses_", rest -> rest))
            .isInstanceOf(IllegalArgumentException.class)
            .hasMessageContaining("no '_' at the end");
    }

    @Test
    void papiAsksTheGlobalThenTheOfflineThenThePlayerPlaceholderOfAName() {
        PlaceholderSet both = PlaceholderSet.builder("pv")
            .global("a", () -> "global").offline("a", viewer -> "offline").player("a", viewer -> "player")
            .offline("b", viewer -> "offline").player("b", viewer -> "player")
            .player("c", viewer -> "player " + viewer.locale())
            .build(log.logger);

        assertThat(both.papi(ID, () -> ONLINE, "a")).isEqualTo("global");
        assertThat(both.papi(ID, () -> ONLINE, "b")).isEqualTo("offline");
        assertThat(both.papi(ID, () -> ONLINE, "c")).isEqualTo("player de");
        assertThat(both.papi(ID, () -> null, "c")).isNull();
        assertThat(both.papi(null, () -> ONLINE, "b")).isNull();
        assertThat(both.papi(ID, () -> ONLINE, "d")).isNull();
    }

    @Test
    void anOfflineHandlerSeesNoLocaleWhileThePlayerIsOffline() {
        PlaceholderSet set = PlaceholderSet.builder("pv")
            .offline("who", viewer -> viewer.id() + " " + viewer.locale()).build(log.logger);

        assertThat(set.papi(ID, () -> null, "who")).isEqualTo(ID + " null");
        assertThat(set.papi(ID, () -> ONLINE, "who")).isEqualTo(ID + " de");
    }

    @Test
    void papiTakesTheLongestPrefixAndPassesTheRestAsTyped() {
        List<String> asked = new ArrayList<>();
        PlaceholderSet set = PlaceholderSet.builder("pv")
            .globalPrefix("uses", rest -> {
                asked.add("uses:" + rest);
                return "uses " + rest;
            })
            .globalPrefix("uses_left", rest -> {
                asked.add("uses_left:" + rest);
                return null;
            })
            .build(log.logger);

        assertThat(set.papi(null, () -> null, "uses_Starter")).isEqualTo("uses Starter");
        assertThat(set.papi(null, () -> null, "uses_left_starter")).isNull();
        assertThat(set.papi(null, () -> null, "uses_")).isEqualTo("uses ");
        assertThat(set.papi(null, () -> null, "uses")).isNull();
        assertThat(set.papi(null, () -> null, "usesx_a")).isNull();
        assertThat(asked).containsExactly("uses:Starter", "uses_left:starter", "uses:");
    }

    @Test
    void papiAsksTheKindsOfOnePrefixInOrderAndAPlayerPrefixNeedsTheOnlinePlayer() {
        PlaceholderSet set = PlaceholderSet.builder("pv")
            .offlinePrefix("uses", (viewer, rest) -> "offline " + rest)
            .playerPrefix("uses", (viewer, rest) -> "player " + rest)
            .playerPrefix("cooldown", (viewer, rest) -> "cooldown " + rest + " " + viewer.locale())
            .build(log.logger);

        assertThat(set.papi(ID, () -> null, "uses_a")).isEqualTo("offline a");
        assertThat(set.papi(null, () -> ONLINE, "uses_a")).isNull();
        assertThat(set.papi(ID, () -> ONLINE, "cooldown_a")).isEqualTo("cooldown a de");
        assertThat(set.papi(ID, () -> null, "cooldown_a")).isNull();
    }

    @Test
    void miniPlaceholdersTagsAreTheNamesAndPrefixesOfEachKind() {
        PlaceholderSet set = PlaceholderSet.builder("pv")
            .global("count", () -> "7").globalPrefix("total", rest -> "total " + rest)
            .offline("stash", viewer -> "offline").player("stash", viewer -> "3")
            .playerPrefix("cooldown", (viewer, rest) -> "cooldown " + rest)
            .offlinePrefix("uses", (viewer, rest) -> "uses " + rest)
            .build(log.logger);

        assertThat(set.globalTags()).containsExactlyInAnyOrder("count", "total");
        assertThat(set.playerTags()).containsExactlyInAnyOrder("stash", "cooldown");
        assertThat(set.global("total", "a:b")).isEqualTo("total a:b");
        assertThat(set.global("total", null)).isNull();
        assertThat(set.global("count", null)).isEqualTo("7");
        assertThat(set.player(ONLINE, "cooldown", "daily")).isEqualTo("cooldown daily");
        assertThat(set.player(ONLINE, "cooldown", null)).isNull();
        assertThat(set.player(ONLINE, "stash", null)).isEqualTo("3");
    }

    @Test
    void aThrowingHandlerGivesNoValueAndIsLoggedOnceAMinute() {
        PlaceholderSet set = PlaceholderSet.builder("pv")
            .global("broken", () -> {
                throw new IllegalStateException("boom");
            })
            .globalPrefix("bad", rest -> {
                throw new IllegalStateException("bad " + rest);
            })
            .build(log.logger);

        assertThat(set.papi(null, () -> null, "broken")).isNull();
        assertThat(set.papi(null, () -> null, "broken")).isNull();
        assertThat(set.global("bad", "x")).isNull();

        assertThat(log.records).extracting(record -> record.getMessage()).containsExactly(
            "The placeholder pv_broken failed, so it gives no value (java.lang.IllegalStateException: boom).",
            "The placeholder pv_bad_* failed, so it gives no value (java.lang.IllegalStateException: bad x).");
    }
}

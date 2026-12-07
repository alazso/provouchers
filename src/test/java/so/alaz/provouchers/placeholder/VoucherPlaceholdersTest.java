package so.alaz.provouchers.placeholder;

import org.bukkit.configuration.file.YamlConfiguration;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import so.alaz.provouchers.config.VoucherParser;
import so.alaz.provouchers.placeholder.PlaceholderSet.Viewer;
import so.alaz.provouchers.voucher.VoucherRegistry;

import java.sql.SQLException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.Executor;

import static org.assertj.core.api.Assertions.assertThat;

class VoucherPlaceholdersTest {

    private static final UUID STEVE = UUID.fromString("00000000-0000-0000-0000-000000000001");
    private static final Viewer ONLINE = new Viewer(STEVE, Locale.GERMAN);

    private final VoucherRegistry registry = new VoucherRegistry();
    private final Set<UUID> loaded = new HashSet<>();
    private final Map<String, Duration> remaining = new HashMap<>();
    private final Map<String, Long> uses = new HashMap<>();
    private final Map<String, Long> totals = new HashMap<>();
    private final List<Runnable> queued = new ArrayList<>();
    private final List<String> requested = new ArrayList<>();
    private final LogRecords log = new LogRecords();
    private boolean storageReady = true;
    private boolean runAtOnce = true;
    private int stashCards = 4;
    private int reads;

    private final VoucherPlaceholders.Cooldowns cooldowns = new VoucherPlaceholders.Cooldowns() {
        @Override
        public boolean isLoaded(UUID player) {
            return loaded.contains(player);
        }

        @Override
        public Duration remaining(UUID player, String voucherId) {
            return remaining.getOrDefault(player + ":" + voucherId, Duration.ZERO);
        }
    };

    private final VoucherPlaceholders.Counts counts = new VoucherPlaceholders.Counts() {
        @Override
        public boolean ready() {
            return storageReady;
        }

        @Override
        public long uses(String useKey, UUID player) {
            reads++;
            return uses.getOrDefault(useKey + "@" + player, 0L);
        }

        @Override
        public long total(String useKey) throws SQLException {
            reads++;
            Long total = totals.get(useKey);
            if (total == null) {
                throw new SQLException("no total for " + useKey);
            }
            return total;
        }

        @Override
        public int stash(UUID player) {
            reads++;
            return stashCards;
        }
    };

    private final Executor async = task -> {
        if (runAtOnce) {
            task.run();
        } else {
            queued.add(task);
        }
    };

    private VoucherPlaceholders values;
    private PlaceholderSet set;

    @BeforeEach
    void setUp() throws Exception {
        register("daily", "cooldown: 3600");
        register("starter", "uses-per-player: 3");
        register("founders", "max-uses: 100");
        register("free", "");
        values = placeholders(true);
        set = values.placeholders(log.logger);
    }

    private VoucherPlaceholders placeholders(boolean stashEnabled) {
        return new VoucherPlaceholders(registry::getVoucher, cooldowns, counts, async,
            (locale, key) -> key + "@" + locale, requested::add, stashEnabled, log.logger);
    }

    private void register(String id, String limits) throws Exception {
        YamlConfiguration yaml = new YamlConfiguration();
        yaml.loadFromString("item:\n  material: PAPER\n" + limits + "\n");
        registry.register(VoucherParser.parseVoucher(yaml, id));
    }

    private String papi(String params) {
        return set.papi(STEVE, () -> ONLINE, params);
    }

    @Test
    void anUnknownVoucherGivesNoValue() {
        for (String prefix : List.of("cooldown_", "cooldown_seconds_", "uses_", "uses_left_", "total_",
            "total_left_")) {
            assertThat(papi(prefix + "nope")).as(prefix).isNull();
        }
        assertThat(reads).isZero();
    }

    @Test
    void aCooldownIsEmptyUntilLoadedThenReadyOrACountdown() {
        assertThat(papi("cooldown_daily")).isEmpty();
        assertThat(papi("cooldown_seconds_daily")).isEmpty();

        loaded.add(STEVE);
        assertThat(papi("cooldown_DAILY")).isEqualTo("placeholder.ready@de");
        assertThat(papi("cooldown_seconds_daily")).isEqualTo("0");

        remaining.put(STEVE + ":daily", Duration.ofSeconds(2 * 3600 + 14 * 60 + 5));
        assertThat(papi("cooldown_daily")).isEqualTo("2h 14m");
        remaining.put(STEVE + ":daily", Duration.ofMillis(61_200));
        assertThat(papi("cooldown_seconds_daily")).isEqualTo("62");
        remaining.put(STEVE + ":daily", Duration.ofMillis(400));
        assertThat(papi("cooldown_daily")).isEqualTo("1s");
    }

    @Test
    void aCooldownIsForOnlinePlayersOnly() {
        loaded.add(STEVE);
        assertThat(set.papi(STEVE, () -> null, "cooldown_daily")).isNull();
    }

    @Test
    void usesCountOnlyForAVoucherWithAUseLimit() {
        uses.put("voucher:starter@" + STEVE, 1L);
        uses.put("voucher:founders@" + STEVE, 2L);

        assertThat(papi("uses_starter")).isEqualTo("1");
        assertThat(papi("uses_founders")).isEqualTo("2");
        assertThat(papi("uses_free")).isNull();
        assertThat(set.papi(STEVE, () -> null, "uses_Starter")).isEqualTo("1");
    }

    @Test
    void usesLeftIsThePerPlayerLimitLessTheUsesOrUnlimited() {
        uses.put("voucher:starter@" + STEVE, 1L);
        assertThat(papi("uses_left_starter")).isEqualTo("2");
        assertThat(papi("uses_left_founders")).isEqualTo("placeholder.unlimited@de");
        assertThat(set.papi(STEVE, () -> null, "uses_left_free")).isEqualTo("placeholder.unlimited@null");

        values.clear();
        uses.put("voucher:starter@" + STEVE, 9L);
        assertThat(papi("uses_left_starter")).isEqualTo("0");
    }

    @Test
    void totalsCountOnlyForAVoucherWithAUseLimit() {
        totals.put("voucher:founders", 40L);
        totals.put("voucher:starter", 7L);

        assertThat(papi("total_founders")).isEqualTo("40");
        assertThat(papi("total_left_founders")).isEqualTo("60");
        assertThat(papi("total_starter")).isEqualTo("7");
        assertThat(papi("total_left_starter")).isEqualTo("placeholder.unlimited@null");
        assertThat(papi("total_free")).isNull();
        assertThat(set.global("total_left", "founders")).isEqualTo("60");
    }

    @Test
    void anIdThatStartsWithLeftOrSecondsIsReadByTheShorterPrefixWhenTheLongerNamesNoVoucher() throws Exception {
        register("left_hand_kit", "uses-per-player: 3");
        register("left_pool", "max-uses: 10");
        register("seconds_rush", "cooldown: 120");
        loaded.add(STEVE);
        uses.put("voucher:left_hand_kit@" + STEVE, 2L);
        totals.put("voucher:left_pool", 4L);
        remaining.put(STEVE + ":seconds_rush", Duration.ofSeconds(90));

        assertThat(papi("uses_left_hand_kit")).isEqualTo("2");
        assertThat(papi("uses_left_left_hand_kit")).isEqualTo("1");
        assertThat(set.papi(STEVE, () -> null, "uses_left_hand_kit")).isEqualTo("2");
        assertThat(papi("total_left_pool")).isEqualTo("4");
        assertThat(papi("total_left_left_pool")).isEqualTo("6");
        assertThat(papi("cooldown_seconds_rush")).isEqualTo("1m 30s");
        assertThat(papi("cooldown_seconds_seconds_rush")).isEqualTo("90");
        assertThat(papi("uses_left_nope")).isNull();
    }

    @Test
    void whenBothReadingsNameAVoucherTheLongerPrefixWins() throws Exception {
        register("left_starter", "uses-per-player: 5");
        register("left_founders", "max-uses: 10");
        register("seconds_daily", "cooldown: 60");
        loaded.add(STEVE);
        uses.put("voucher:starter@" + STEVE, 1L);
        uses.put("voucher:left_starter@" + STEVE, 4L);
        totals.put("voucher:founders", 40L);
        totals.put("voucher:left_founders", 7L);
        remaining.put(STEVE + ":daily", Duration.ofSeconds(30));
        remaining.put(STEVE + ":seconds_daily", Duration.ofSeconds(45));

        assertThat(papi("uses_left_starter")).isEqualTo("2");
        assertThat(papi("total_left_founders")).isEqualTo("60");
        assertThat(papi("cooldown_seconds_daily")).isEqualTo("30");
    }

    @Test
    void aCountIsEmptyWhileItLoadsOrStorageIsNotReady() {
        runAtOnce = false;
        assertThat(papi("uses_starter")).isEmpty();
        assertThat(papi("stash")).isEmpty();
        queued.forEach(Runnable::run);
        assertThat(papi("uses_starter")).isEqualTo("0");
        assertThat(papi("stash")).isEqualTo("4");

        storageReady = false;
        int before = reads;
        assertThat(papi("total_founders")).isEmpty();
        assertThat(reads).isEqualTo(before);
    }

    @Test
    void aFailedReadGivesAnEmptyTextAndIsLogged() {
        assertThat(papi("total_founders")).isEmpty();
        assertThat(log.records).hasSize(1);
    }

    @Test
    void aCountIsCachedAndTheStashCountIsForgottenOnQuit() {
        assertThat(papi("stash")).isEqualTo("4");
        stashCards = 6;
        assertThat(papi("stash")).isEqualTo("4");

        values.forget(STEVE);
        assertThat(papi("stash")).isEqualTo("6");
    }

    @Test
    void theStashPlaceholderExistsOnlyWhileTheStashIsEnabled() {
        PlaceholderSet withoutStash = placeholders(false).placeholders(log.logger);

        assertThat(withoutStash.papi(STEVE, () -> ONLINE, "stash")).isNull();
        assertThat(withoutStash.playerTags()).doesNotContain("stash");
        assertThat(set.playerTags()).containsExactlyInAnyOrder("cooldown", "cooldown_seconds", "uses", "uses_left",
            "stash");
        assertThat(set.globalTags()).containsExactlyInAnyOrder("total", "total_left");
    }

    @Test
    void miniPlaceholdersAnswerTheSameValues() {
        loaded.add(STEVE);
        uses.put("voucher:starter@" + STEVE, 1L);

        assertThat(set.player(ONLINE, "cooldown", "daily")).isEqualTo("placeholder.ready@de");
        assertThat(set.player(ONLINE, "uses_left", "starter")).isEqualTo("2");
        assertThat(set.player(ONLINE, "stash", null)).isEqualTo("4");
        assertThat(set.player(ONLINE, "cooldown", null)).isNull();
    }

    @Test
    void reportsEachNameAskedFor() {
        papi("cooldown_daily");
        papi("uses_left_nope");
        papi("stash");
        set.global("total", "founders");

        assertThat(requested).containsExactly("cooldown", "uses", "stash", "total");
        assertThat(VoucherPlaceholders.NAMES).containsAll(requested);
    }

    @Test
    void eachRequestIsReportedOnceUnderTheNameThatReadIt() throws Exception {
        register("left_hand_kit", "uses-per-player: 3");
        register("seconds_rush", "cooldown: 120");
        loaded.add(STEVE);
        totals.put("voucher:founders", 40L);

        papi("uses_left_starter");
        papi("uses_left_hand_kit");
        papi("cooldown_seconds_daily");
        papi("cooldown_seconds_rush");
        papi("cooldown_seconds_nope");
        papi("total_left_founders");
        papi("total_left_nope");
        set.player(ONLINE, "uses_left", "nope");

        assertThat(requested).containsExactly("uses_left", "uses", "cooldown_seconds", "cooldown",
            "cooldown", "total_left", "total");
    }
}

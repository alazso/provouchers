package so.alaz.provouchers.metrics;

import org.bukkit.configuration.file.YamlConfiguration;
import org.junit.jupiter.api.Test;
import so.alaz.provouchers.config.VoucherParser;
import so.alaz.provouchers.migrate.MigrationReport;
import so.alaz.provouchers.reward.RewardLine;
import so.alaz.provouchers.reward.RewardSet;
import so.alaz.provouchers.reward.RewardType;
import so.alaz.provouchers.voucher.Voucher;
import so.alaz.provouchers.voucher.VoucherCode;
import so.alaz.provouchers.voucher.VoucherRegistry;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The chart ids and types ProVouchers reports. An id or type that changes splits the history of that chart on the
 * bStats and FastStats dashboards.
 */
class VoucherMetricsTest {

    /** The ids FastStats writes into every report itself; it skips a custom chart that reuses one. */
    private static final Set<String> FASTSTATS_RESERVED = Set.of("client", "core_count", "java_vendor",
        "java_version", "os_arch", "os_name", "os_version", "game_version", "online_mode", "player_count",
        "plugin_version", "server_type", "platform_version");

    private final List<MetricChart> charts = VoucherMetrics.charts(new VoucherRegistry(), new MetricCounters(),
        () -> "sqlite", () -> "none", YamlConfiguration::new, false);

    @Test
    void reportsEveryChartUnderItsIdAndType() {
        assertThat(charts).extracting(chart -> chart.id + ":" + chart.type).containsExactly(
            "storage_backend:STRING",
            "storage_ssl_mode:STRING",
            "active_integrations:STRING_LIST",
            "loaded_vouchers:NUMBER",
            "loaded_codes:NUMBER",
            "voucher_count_bucket:STRING",
            "code_count_bucket:STRING",
            "most_common_reward:STRING",
            "reward_types_used:STRING_LIST",
            "condition_types_used:STRING_LIST",
            "item_providers_used:STRING_LIST",
            "uses_random_rewards:BOOL",
            "uses_reward_chance:BOOL",
            "uses_reward_lore:BOOL",
            "uses_cooldowns:BOOL",
            "uses_expiry:BOOL",
            "uses_conditions:BOOL",
            "uses_soulbound:BOOL",
            "uses_two_step:BOOL",
            "uses_batch_open:BOOL",
            "uses_code_batches:BOOL",
            "stash_overflow:STRING",
            "uses_stash_expiry:BOOL",
            "redemptions:COUNTER",
            "voucher_redemptions:COUNTER",
            "code_redemptions:COUNTER",
            "dupes_blocked:COUNTER",
            "condition_denials:COUNTER",
            "top_reward_granted:STRING",
            "chance_rolls:COUNTER",
            "stashed:COUNTER",
            "stash_claims:COUNTER",
            "stash_expired:COUNTER",
            "codes_generated:COUNTER",
            "placeholder_backends:STRING_LIST",
            "placeholder_requests:COUNTER",
            "placeholders_requested:STRING_LIST",
            "loaded_bundles:NUMBER",
            "bundle_gives:COUNTER",
            "uses_rate_limit:BOOL",
            "uses_code_guessing_limit:BOOL",
            "rate_limited:COUNTER",
            "code_limits_reached:COUNTER",
            "shop_listings:NUMBER",
            "shop_purchases:COUNTER",
            "imports_run:COUNTER",
            "definitions_imported:COUNTER",
            "definitions_held:COUNTER");
    }

    @Test
    void everyIdIsAValidUnreservedFastStatsSourceUsedOnce() {
        assertThat(charts).extracting(chart -> chart.id)
            .allMatch(id -> id.matches("^[a-z0-9_]+$"))
            .doesNotContainAnyElementsOf(FASTSTATS_RESERVED)
            .doesNotHaveDuplicates();
    }

    @Test
    void readsTheStashSettingsFromTheConfigurationInEffectAtEachPoll() {
        YamlConfiguration[] current = {new YamlConfiguration()};
        List<MetricChart> configured = VoucherMetrics.charts(new VoucherRegistry(), new MetricCounters(),
            () -> "sqlite", () -> "none", () -> current[0], false);
        assertThat(chart(configured, "stash_overflow").stringSupplier.get()).isEqualTo("drop");
        assertThat(chart(configured, "uses_stash_expiry").boolSupplier.get()).isFalse();

        YamlConfiguration reloaded = new YamlConfiguration();
        reloaded.set("stash.overflow", "STASH");
        reloaded.set("stash.expire-after", "7d");
        current[0] = reloaded;

        assertThat(chart(configured, "stash_overflow").stringSupplier.get()).isEqualTo("stash");
        assertThat(chart(configured, "uses_stash_expiry").boolSupplier.get()).isTrue();

        reloaded.set("stash.expire-after", "1w");

        assertThat(chart(configured, "uses_stash_expiry").boolSupplier.get()).isFalse();
    }

    @Test
    void readsTheRateLimitSwitchFromTheConfigurationInEffectAtEachPoll() {
        YamlConfiguration[] current = {new YamlConfiguration()};
        List<MetricChart> configured = VoucherMetrics.charts(new VoucherRegistry(), new MetricCounters(),
            () -> "sqlite", () -> "none", () -> current[0], false);
        assertThat(chart(configured, "uses_rate_limit").boolSupplier.get()).isTrue();

        YamlConfiguration reloaded = new YamlConfiguration();
        reloaded.set("redeem.rate-limit.enabled", false);
        current[0] = reloaded;

        assertThat(chart(configured, "uses_rate_limit").boolSupplier.get()).isFalse();

        YamlConfiguration scalar = new YamlConfiguration();
        scalar.set("redeem.rate-limit", false);
        current[0] = scalar;

        assertThat(chart(configured, "uses_rate_limit").boolSupplier.get()).isFalse();
    }

    @Test
    void readsTheUnknownCodeSwitchFromTheConfigurationInEffectAtEachPoll() {
        YamlConfiguration[] current = {new YamlConfiguration()};
        List<MetricChart> configured = VoucherMetrics.charts(new VoucherRegistry(), new MetricCounters(),
            () -> "sqlite", () -> "none", () -> current[0], false);
        assertThat(chart(configured, "uses_code_guessing_limit").boolSupplier.get()).isTrue();

        YamlConfiguration reloaded = new YamlConfiguration();
        reloaded.set("redeem.code-guessing.enabled", false);
        reloaded.set("redeem.rate-limit.enabled", true);
        current[0] = reloaded;

        assertThat(chart(configured, "uses_code_guessing_limit").boolSupplier.get()).isFalse();
        assertThat(chart(configured, "uses_rate_limit").boolSupplier.get()).isTrue();

        YamlConfiguration scalar = new YamlConfiguration();
        scalar.set("redeem.code-guessing", false);
        current[0] = scalar;

        assertThat(chart(configured, "uses_code_guessing_limit").boolSupplier.get()).isFalse();
    }

    @Test
    void chartsTheRedeemLimitCounters() {
        MetricCounters counters = new MetricCounters();
        List<MetricChart> configured = VoucherMetrics.charts(new VoucherRegistry(), counters, () -> "sqlite",
            () -> "none", YamlConfiguration::new, false);
        counters.recordRateLimited();
        counters.recordCodeLimitReached();
        counters.recordCodeLimitReached();

        assertThat(chart(configured, "rate_limited").counterSupplier.getAsLong()).isEqualTo(1);
        assertThat(chart(configured, "code_limits_reached").counterSupplier.getAsLong()).isEqualTo(2);
    }

    @Test
    void countsACodeFileThatListsManyCodesOnce() {
        VoucherRegistry registry = new VoucherRegistry();
        List<MetricChart> configured = VoucherMetrics.charts(registry, new MetricCounters(), () -> "sqlite",
            () -> "none", YamlConfiguration::new, false);
        registry.register(code("WELCOME"));
        assertThat(chart(configured, "uses_code_batches").boolSupplier.get()).isFalse();

        registry.replaceFileCodes("spring", "spring.yml",
            List.of(code("SPRING-A"), code("SPRING-B"), code("SPRING-C")), true);

        assertThat(registry.codeCount()).isEqualTo(4);
        assertThat(chart(configured, "loaded_codes").intSupplier.get()).isEqualTo(2);
        assertThat(chart(configured, "code_count_bucket").stringSupplier.get()).isEqualTo("1-5");
        assertThat(chart(configured, "uses_code_batches").boolSupplier.get()).isTrue();
    }

    @Test
    void countsTheValidShopListingsOnlyWhileTheShopRanFromStartup() throws Exception {
        YamlConfiguration config = new YamlConfiguration();
        config.loadFromString("""
            shop:
              enabled: true
              listings:
                crate:
                  price: 100
                crate_x10:
                  voucher: crate
                  amount: 10
                  price: 900.5
                unpriced:
                  price: set-me
            """);

        List<MetricChart> off = VoucherMetrics.charts(new VoucherRegistry(), new MetricCounters(), () -> "sqlite",
            () -> "none", () -> config, false);
        List<MetricChart> on = VoucherMetrics.charts(new VoucherRegistry(), new MetricCounters(), () -> "sqlite",
            () -> "none", () -> config, true);

        assertThat(chart(off, "shop_listings").intSupplier.get()).isZero();
        assertThat(chart(on, "shop_listings").intSupplier.get()).isEqualTo(2);
    }

    @Test
    void countsCompletedShopPurchases() {
        MetricCounters counters = new MetricCounters();
        List<MetricChart> configured = VoucherMetrics.charts(new VoucherRegistry(), counters, () -> "sqlite",
            () -> "none", YamlConfiguration::new, true);
        counters.recordShopPurchase();
        counters.recordShopPurchase();

        assertThat(chart(configured, "shop_purchases").counterSupplier.getAsLong()).isEqualTo(2);
        assertThat(chart(configured, "shop_listings").intSupplier.get()).isZero();
    }

    @Test
    void reportsEachImportRunAndItsWrittenAndHeldDefinitionsOnceToEachProvider() {
        MetricCounters counters = new MetricCounters();
        List<MetricChart> configured = VoucherMetrics.charts(new VoucherRegistry(), counters, () -> "sqlite",
            () -> "none", YamlConfiguration::new, false);
        List<CounterMark> bStats = importMarks(configured);
        List<CounterMark> fastStats = importMarks(configured);

        counters.recordImport(new MigrationReport(List.of("voucher daily-kit", "code welcome", "code retired"),
            List.of("code retired"), List.of(), List.of()));

        assertThat(bStats).extracting(CounterMark::takeDelta).containsExactly(1L, 3L, 1L);
        assertThat(fastStats).extracting(CounterMark::peekDelta).containsExactly(1L, 3L, 1L);
        fastStats.forEach(CounterMark::commit);

        counters.recordImport(new MigrationReport(List.of(), List.of(), List.of(), List.of()));

        assertThat(bStats).extracting(CounterMark::takeDelta).containsExactly(1L, 0L, 0L);
        assertThat(fastStats).extracting(CounterMark::peekDelta).containsExactly(1L, 0L, 0L);
    }

    @Test
    void chartsRewardChanceAdoptionAndRolls() {
        MetricCounters counters = new MetricCounters();
        VoucherRegistry registry = new VoucherRegistry();
        List<MetricChart> configured = VoucherMetrics.charts(registry, counters, () -> "sqlite", () -> "none",
            YamlConfiguration::new, false);
        registry.register(code("PLAIN"));
        assertThat(chart(configured, "uses_reward_chance").boolSupplier.get()).isFalse();

        registry.register(new VoucherCode("LUCKY", false, -1, 1, null, null, List.<Map<String, Object>>of(),
            List.of(), List.of(new RewardSet(1, List.of(new RewardLine(RewardType.ITEM, "DIAMOND", 5)))),
            Map.of(), false, true, null, Map.of(), Map.of()));
        counters.recordChanceRolls(2);
        counters.recordChanceRolls(1);

        assertThat(chart(configured, "uses_reward_chance").boolSupplier.get()).isTrue();
        assertThat(chart(configured, "chance_rolls").counterSupplier.getAsLong()).isEqualTo(3);
    }

    @Test
    void chartsRewardListsInTheLore() throws Exception {
        VoucherRegistry registry = new VoucherRegistry();
        List<MetricChart> configured = VoucherMetrics.charts(registry, new MetricCounters(), () -> "sqlite",
            () -> "none", YamlConfiguration::new, false);
        registry.register(voucher("plain", "lore:\n  - \"<gray>Right-click.\"\n"));
        assertThat(chart(configured, "uses_reward_lore").boolSupplier.get()).isFalse();

        registry.register(voucher("crate", "lore:\n  - \"<white>» %random-rewards%\"\n"));

        assertThat(chart(configured, "uses_reward_lore").boolSupplier.get()).isTrue();
    }

    private static Voucher voucher(String id, String lore) throws Exception {
        YamlConfiguration yaml = new YamlConfiguration();
        yaml.loadFromString(lore + "item:\n  material: PAPER\nrewards:\n  - \"item: DIAMOND\"\n");
        return VoucherParser.parseVoucher(yaml, id);
    }

    private static VoucherCode code(String value) {
        return new VoucherCode(value, false, -1, 1, null, null, List.<Map<String, Object>>of(), List.of(), List.of(),
            Map.of(), false, true, null, Map.of(), Map.of());
    }

    /** A provider's marks on the imports_run, definitions_imported and definitions_held charts, in that order. */
    private static List<CounterMark> importMarks(List<MetricChart> charts) {
        return Stream.of("imports_run", "definitions_imported", "definitions_held")
            .map(id -> new CounterMark(chart(charts, id).counterSupplier))
            .toList();
    }

    private static MetricChart chart(List<MetricChart> charts, String id) {
        return charts.stream().filter(chart -> chart.id.equals(id)).findFirst().orElseThrow();
    }
}

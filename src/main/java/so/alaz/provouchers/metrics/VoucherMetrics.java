package so.alaz.provouchers.metrics;

import org.bukkit.Bukkit;
import org.bukkit.configuration.Configuration;
import org.bukkit.plugin.java.JavaPlugin;
import org.jetbrains.annotations.Nullable;
import so.alaz.provouchers.config.RedeemLimits;
import so.alaz.provouchers.config.StashExpiry;
import so.alaz.provouchers.reward.RewardLine;
import so.alaz.provouchers.reward.RewardSet;
import so.alaz.provouchers.reward.RewardType;
import so.alaz.provouchers.shop.ShopSettings;
import so.alaz.provouchers.voucher.RewardLore;
import so.alaz.provouchers.voucher.Voucher;
import so.alaz.provouchers.voucher.VoucherCode;
import so.alaz.provouchers.voucher.VoucherItem;
import so.alaz.provouchers.voucher.VoucherRegistry;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.Supplier;

/**
 * Wires ProVouchers usage metrics through the bundled bStats and FastStats providers
 * (shaded and relocated into the plugin jar).
 *
 * <p>The bStats id and FastStats token identify ProVouchers itself, not the server. A
 * provider is enabled only when its credential is set, and nothing starts when
 * {@code metrics.enabled} is false in {@code config.yml}.
 *
 * <p>Charts cover config shape, read from the registry on each poll, and runtime activity,
 * read from {@link MetricCounters}.
 */
public final class VoucherMetrics {

    private static final int BSTATS_ID = 31826;

    private static final String FASTSTATS_TOKEN = "48a6198b8f241382cb9989b18d039776";

    /** Optional integrations reported in {@code active_integrations} when enabled on the server. */
    private static final List<String> INTEGRATIONS = List.of(
        "Vault", "PlaceholderAPI", "MiniPlaceholders", "WorldGuard", "LuckPerms",
        "Oraxen", "ItemsAdder", "Nexo", "HeadDatabase");

    private VoucherMetrics() {
    }

    /**
     * Starts metrics submission, or returns {@code null} when metrics are disabled
     * in config or no provider credential is configured. The caller keeps the handle
     * and calls {@link Metrics#shutdown(java.time.Duration)} on plugin disable. {@code shopEnabled} is the value
     * {@code shop.enabled} had at startup.
     */
    @Nullable
    public static Metrics start(JavaPlugin plugin, VoucherRegistry registry, MetricCounters counters,
                                Supplier<String> backend, Supplier<String> sslMode, boolean shopEnabled) {
        if (!plugin.getConfig().getBoolean("metrics.enabled", true)) {
            return null;
        }
        MetricsBuilder builder = new MetricsBuilder(plugin);
        boolean anyProvider = false;
        if (BSTATS_ID > 0) {
            builder.enable(MetricProvider.BSTATS, Integer.toString(BSTATS_ID));
            anyProvider = true;
        }
        if (!FASTSTATS_TOKEN.isEmpty()) {
            builder.enable(MetricProvider.FASTSTATS, FASTSTATS_TOKEN);
            builder.errorTracking(true);
            anyProvider = true;
        }
        if (!anyProvider) {
            return null;
        }
        charts(registry, counters, backend, sslMode, plugin::getConfig, shopEnabled).forEach(builder::addChart);
        return builder.start();
    }

    /**
     * Every chart ProVouchers reports, in the order it registers them. {@code backend} and {@code sslMode} give the
     * storage the server started with, {@code sslMode} reading {@code none} for SQLite. {@code config} supplies the
     * configuration in effect when a chart is polled. {@code shopEnabled} is the value {@code shop.enabled} had at
     * startup, which decides whether the shop runs until a restart.
     */
    static List<MetricChart> charts(VoucherRegistry registry, MetricCounters counters, Supplier<String> backend,
                                    Supplier<String> sslMode, Supplier<? extends Configuration> config,
                                    boolean shopEnabled) {
        return List.of(
            // Environment
            MetricChart.string("storage_backend", backend),
            MetricChart.string("storage_ssl_mode", sslMode),
            MetricChart.stringList("active_integrations", VoucherMetrics::activeIntegrations),
            // Configuration shape
            MetricChart.number("loaded_vouchers", registry::voucherCount),
            MetricChart.number("loaded_codes", () -> registry.codeDefinitions().size()),
            MetricChart.string("voucher_count_bucket", () -> bucket(registry.voucherCount())),
            MetricChart.string("code_count_bucket", () -> bucket(registry.codeDefinitions().size())),
            MetricChart.string("most_common_reward", () -> mostCommonReward(registry)),
            MetricChart.stringList("reward_types_used", () -> rewardTypes(registry)),
            MetricChart.stringList("condition_types_used", () -> conditionTypes(registry)),
            MetricChart.stringList("item_providers_used", () -> itemProviders(registry)),
            MetricChart.bool("uses_random_rewards", () -> anyRandomRewards(registry)),
            MetricChart.bool("uses_reward_chance", () -> anyRewardChance(registry)),
            MetricChart.bool("uses_reward_lore", () -> anyRewardLore(registry)),
            MetricChart.bool("uses_cooldowns", () -> anyCooldowns(registry)),
            MetricChart.bool("uses_expiry", () -> anyExpiry(registry)),
            MetricChart.bool("uses_conditions", () -> anyConditions(registry)),
            MetricChart.bool("uses_soulbound", () -> anySoulbound(registry)),
            MetricChart.bool("uses_two_step", () -> anyTwoStep(registry)),
            MetricChart.bool("uses_batch_open", () -> anyBatchOpen(registry)),
            MetricChart.bool("uses_code_batches", registry::anyCodePool),
            // Stash configuration shape
            MetricChart.string("stash_overflow", () -> stashOverflow(config.get())),
            MetricChart.bool("uses_stash_expiry", () -> usesStashExpiry(config.get())),
            // Runtime activity (counts per reporting interval)
            MetricChart.counter("redemptions", counters::totalRedemptions),
            MetricChart.counter("voucher_redemptions", counters::voucherRedemptions),
            MetricChart.counter("code_redemptions", counters::codeRedemptions),
            MetricChart.counter("dupes_blocked", counters::duplicatesBlocked),
            MetricChart.counter("condition_denials", counters::conditionDenials),
            MetricChart.string("top_reward_granted", counters::topRewardGranted),
            MetricChart.counter("chance_rolls", counters::chanceRolls),
            MetricChart.counter("stashed", counters::stashed),
            MetricChart.counter("stash_claims", counters::stashClaims),
            MetricChart.counter("stash_expired", counters::stashExpired),
            MetricChart.counter("codes_generated", counters::codesGenerated),
            // Placeholders
            MetricChart.stringList("placeholder_backends", counters::placeholderBackends),
            MetricChart.counter("placeholder_requests", counters::placeholderRequests),
            MetricChart.stringList("placeholders_requested", counters::placeholdersRequested),
            // Bundles
            MetricChart.number("loaded_bundles", registry::bundleCount),
            MetricChart.counter("bundle_gives", counters::bundleGives),
            // Redeem limits
            MetricChart.bool("uses_rate_limit", () -> RedeemLimits.from(config.get(), ignored -> { }).rateLimit()),
            MetricChart.bool("uses_code_guessing_limit",
                () -> RedeemLimits.from(config.get(), ignored -> { }).codeGuessing()),
            MetricChart.counter("rate_limited", counters::rateLimited),
            MetricChart.counter("code_limits_reached", counters::codeLimitsReached),
            // Shop
            MetricChart.number("shop_listings", () -> shopEnabled ? shopListings(config.get()) : 0),
            MetricChart.counter("shop_purchases", counters::shopPurchases),
            // Imports
            MetricChart.counter("imports_run", counters::importsRun),
            MetricChart.counter("definitions_imported", counters::definitionsImported),
            MetricChart.counter("definitions_held", counters::definitionsHeld));
    }

    private static List<String> activeIntegrations() {
        List<String> active = new ArrayList<>();
        for (String name : INTEGRATIONS) {
            if (Bukkit.getPluginManager().isPluginEnabled(name)) {
                active.add(name);
            }
        }
        return active;
    }

    private static String bucket(int count) {
        if (count <= 0) {
            return "0";
        }
        if (count <= 5) {
            return "1-5";
        }
        if (count <= 20) {
            return "6-20";
        }
        if (count <= 50) {
            return "21-50";
        }
        if (count <= 100) {
            return "51-100";
        }
        return "100+";
    }

    private static String mostCommonReward(VoucherRegistry registry) {
        Map<String, Integer> counts = new HashMap<>();
        for (String type : rewardTypes(registry)) {
            counts.merge(type, 1, Integer::sum);
        }
        return counts.entrySet().stream()
            .max(Map.Entry.comparingByValue())
            .map(Map.Entry::getKey)
            .orElse("none");
    }

    private static List<String> rewardTypes(VoucherRegistry registry) {
        List<String> types = new ArrayList<>();
        for (Voucher voucher : registry.vouchers()) {
            collectRewardTypes(voucher.rewards(), voucher.randomRewards(), types);
        }
        for (VoucherCode code : registry.codeDefinitions()) {
            collectRewardTypes(code.rewards(), code.randomRewards(), types);
        }
        return types;
    }

    private static void collectRewardTypes(List<RewardLine> always, List<RewardSet> random,
                                           List<String> out) {
        for (RewardLine line : always) {
            out.add(label(line.type()));
        }
        for (RewardSet set : random) {
            for (RewardLine line : set.rewards()) {
                out.add(label(line.type()));
            }
        }
    }

    private static List<String> conditionTypes(VoucherRegistry registry) {
        List<String> types = new ArrayList<>();
        for (Voucher voucher : registry.vouchers()) {
            collectConditionTypes(voucher.conditionMaps(), types);
        }
        for (VoucherCode code : registry.codeDefinitions()) {
            collectConditionTypes(code.conditionMaps(), types);
        }
        return types;
    }

    private static void collectConditionTypes(List<Map<String, Object>> maps, List<String> out) {
        for (Map<String, Object> map : maps) {
            Object type = map.get("type");
            if (type != null) {
                out.add(type.toString().toLowerCase(Locale.ROOT));
            }
        }
    }

    private static List<String> itemProviders(VoucherRegistry registry) {
        List<String> providers = new ArrayList<>();
        for (Voucher voucher : registry.vouchers()) {
            providers.add(providerLabel(voucher.item()));
        }
        return providers;
    }

    private static String providerLabel(VoucherItem item) {
        if (item.skull() != null) {
            return "player-head";
        }
        String custom = item.customItem();
        if (custom != null && custom.contains(":")) {
            return custom.substring(0, custom.indexOf(':')).toLowerCase(Locale.ROOT);
        }
        if (custom != null && !custom.isBlank()) {
            return "custom";
        }
        return "vanilla";
    }

    private static boolean anyRewardLore(VoucherRegistry registry) {
        for (Voucher voucher : registry.vouchers()) {
            if (RewardLore.uses(voucher.lore())) {
                return true;
            }
        }
        return false;
    }

    private static boolean anyRandomRewards(VoucherRegistry registry) {
        for (Voucher voucher : registry.vouchers()) {
            if (!voucher.randomRewards().isEmpty()) {
                return true;
            }
        }
        for (VoucherCode code : registry.codeDefinitions()) {
            if (!code.randomRewards().isEmpty()) {
                return true;
            }
        }
        return false;
    }

    private static boolean anyCooldowns(VoucherRegistry registry) {
        for (Voucher voucher : registry.vouchers()) {
            if (voucher.cooldownSeconds() > 0) {
                return true;
            }
        }
        return false;
    }

    private static boolean anyExpiry(VoucherRegistry registry) {
        for (Voucher voucher : registry.vouchers()) {
            if (voucher.expiry() != null) {
                return true;
            }
        }
        for (VoucherCode code : registry.codeDefinitions()) {
            if (code.expiry() != null) {
                return true;
            }
        }
        return false;
    }

    private static boolean anyConditions(VoucherRegistry registry) {
        for (Voucher voucher : registry.vouchers()) {
            if (!voucher.conditionMaps().isEmpty()) {
                return true;
            }
        }
        for (VoucherCode code : registry.codeDefinitions()) {
            if (!code.conditionMaps().isEmpty()) {
                return true;
            }
        }
        return false;
    }

    private static boolean anySoulbound(VoucherRegistry registry) {
        for (Voucher voucher : registry.vouchers()) {
            if (voucher.soulbound() != null) {
                return true;
            }
        }
        return false;
    }

    private static boolean anyRewardChance(VoucherRegistry registry) {
        for (Voucher voucher : registry.vouchers()) {
            if (hasChance(voucher.rewards(), voucher.randomRewards())) {
                return true;
            }
        }
        for (VoucherCode code : registry.codeDefinitions()) {
            if (hasChance(code.rewards(), code.randomRewards())) {
                return true;
            }
        }
        return false;
    }

    private static boolean hasChance(List<RewardLine> always, List<RewardSet> random) {
        return always.stream().anyMatch(RewardLine::hasChance)
            || random.stream().anyMatch(set -> set.rewards().stream().anyMatch(RewardLine::hasChance));
    }

    private static boolean anyTwoStep(VoucherRegistry registry) {
        for (Voucher voucher : registry.vouchers()) {
            if (voucher.twoStep()) {
                return true;
            }
        }
        return false;
    }

    private static boolean anyBatchOpen(VoucherRegistry registry) {
        for (Voucher voucher : registry.vouchers()) {
            if (voucher.batchOpen()) {
                return true;
            }
        }
        return false;
    }

    /** The configured Stash overflow policy, clamped to the two known values. */
    private static String stashOverflow(Configuration config) {
        return "stash".equalsIgnoreCase(config.getString("stash.overflow", "drop")) ? "stash" : "drop";
    }

    /** The number of valid shop listings in the configuration. */
    private static int shopListings(Configuration config) {
        return ShopSettings.from(config).listings().size();
    }

    private static boolean usesStashExpiry(Configuration config) {
        return StashExpiry.millis(config, problem -> { }) > 0;
    }

    private static String label(RewardType type) {
        return type.name().toLowerCase(Locale.ROOT);
    }
}

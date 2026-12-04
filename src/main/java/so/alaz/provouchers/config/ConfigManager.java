package so.alaz.provouchers.config;

import org.bukkit.configuration.InvalidConfigurationException;
import org.bukkit.configuration.file.YamlConfiguration;
import org.jetbrains.annotations.Nullable;
import so.alaz.provouchers.condition.ConditionRegistry;
import so.alaz.provouchers.reward.PotionEffectHints;
import so.alaz.provouchers.reward.PotionEffectRewardPayload;
import so.alaz.provouchers.reward.RewardLine;
import so.alaz.provouchers.reward.RewardSet;
import so.alaz.provouchers.reward.RewardType;
import so.alaz.provouchers.voucher.CustomItemRef;
import so.alaz.provouchers.voucher.ItemResolver;
import so.alaz.provouchers.voucher.Voucher;
import so.alaz.provouchers.voucher.VoucherCode;
import so.alaz.provouchers.voucher.VoucherRegistry;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.Predicate;

/**
 * Loads voucher and code definitions from the plugin data folder into a
 * {@link VoucherRegistry}. Each {@code vouchers/*.yml} file is one voucher and
 * each {@code codes/*.yml} file is one code. A file that fails validation is
 * reported and skipped; the other files still load. Files load sorted by name in character-code
 * order (every uppercase letter before every lowercase one), so when two files define the same
 * voucher id or code, the one whose name sorts last is kept.
 */
public final class ConfigManager {

    private final File dataFolder;
    private final VoucherRegistry registry;
    private final ConditionRegistry conditions;
    private final ItemResolver items;
    private final Predicate<String> knownEffect;
    /** Held by {@link #reload()} and {@link #reloadOne(String)}, so one never overwrites what the other loaded. */
    private final Object loading = new Object();

    /**
     * @param knownEffect whether a potion effect key names an effect; an {@code effect} reward whose key it
     *     rejects fails its file at load
     */
    public ConfigManager(File dataFolder, VoucherRegistry registry, ConditionRegistry conditions,
                         ItemResolver items, Predicate<String> knownEffect) {
        this.dataFolder = dataFolder;
        this.registry = registry;
        this.conditions = conditions;
        this.items = items;
        this.knownEffect = knownEffect;
    }

    /**
     * Reloads every voucher and code from disk, then puts them in the registry in one step, so a lookup during
     * the reload still sees the previous set.
     *
     * @return the per-file errors encountered; empty when every file loaded cleanly
     */
    public List<String> reload() {
        synchronized (loading) {
            VoucherRegistry loaded = new VoucherRegistry();
            List<String> errors = new ArrayList<>();
            loadVouchers(errors, loaded);
            loadCodes(errors, loaded);
            registry.replaceWith(loaded);
            return errors;
        }
    }

    /**
     * Reloads a single voucher and/or code file by its id (the file name without extension),
     * leaving every other loaded entry in place. An id that starts with a dot names no file, as
     * {@link #reload()} skips such files. A file that fails to parse is reported, and
     * its previously loaded entry stays registered.
     *
     * @return the per-file errors, or {@code null} when no voucher or code file by that id exists
     */
    @Nullable
    public List<String> reloadOne(String id) {
        if (id.startsWith(".")) {
            return null;
        }
        File voucherFile = new File(new File(dataFolder, "vouchers"), id + ".yml");
        File codeFile = new File(new File(dataFolder, "codes"), id + ".yml");
        if (!voucherFile.isFile() && !codeFile.isFile()) {
            return null;
        }
        synchronized (loading) {
            List<String> errors = new ArrayList<>();
            if (voucherFile.isFile()) {
                loadVoucherFile(voucherFile, errors, registry);
            }
            if (codeFile.isFile()) {
                loadCodeFile(codeFile, errors, registry);
            }
            return errors;
        }
    }

    private void loadVouchers(List<String> errors, VoucherRegistry into) {
        for (File file : ConfigFile.yamlFiles(new File(dataFolder, "vouchers"))) {
            loadVoucherFile(file, errors, into);
        }
    }

    private void loadVoucherFile(File file, List<String> errors, VoucherRegistry into) {
        String id = stripExtension(file.getName());
        YamlConfiguration yaml = read(file, errors);
        if (yaml == null) {
            return;
        }
        try {
            Voucher voucher = VoucherParser.parseVoucher(yaml, id);
            requireKnownConditions(voucher.conditionMaps());
            requireKnownEffects(voucher.rewards(), voucher.randomRewards());
            into.register(voucher);
            warnUnavailableProvider(file.getName(), voucher.item().customItem(), errors);
            warnVoucherPlaceholders(file.getName(), voucher, errors);
        } catch (VoucherParseException ex) {
            errors.add(file.getName() + ": " + ex.getMessage());
        } catch (RuntimeException ex) {
            errors.add(file.getName() + ": " + ex.getClass().getSimpleName() + " "
                + ex.getMessage());
        }
    }

    private void loadCodes(List<String> errors, VoucherRegistry into) {
        for (File file : ConfigFile.yamlFiles(new File(dataFolder, "codes"))) {
            loadCodeFile(file, errors, into);
        }
    }

    private void loadCodeFile(File file, List<String> errors, VoucherRegistry into) {
        String id = stripExtension(file.getName());
        YamlConfiguration yaml = read(file, errors);
        if (yaml == null) {
            return;
        }
        try {
            VoucherCode code = VoucherParser.parseCode(yaml, id);
            requireKnownConditions(code.conditionMaps());
            requireKnownEffects(code.rewards(), code.randomRewards());
            into.register(code);
            warnCodePlaceholders(file.getName(), code, errors);
        } catch (VoucherParseException ex) {
            errors.add(file.getName() + ": " + ex.getMessage());
        } catch (RuntimeException ex) {
            errors.add(file.getName() + ": " + ex.getClass().getSimpleName() + " "
                + ex.getMessage());
        }
    }

    /**
     * Parses {@code file}, or adds one line saying why it cannot be loaded and returns {@code null}.
     */
    private static @Nullable YamlConfiguration read(File file, List<String> errors) {
        YamlConfiguration yaml = new YamlConfiguration();
        try {
            yaml.load(file);
            return yaml;
        } catch (IOException | InvalidConfigurationException | RuntimeException | StackOverflowError ex) {
            errors.add(ConfigFile.describe(file, ex));
            return null;
        }
    }
    /**
     * Throws {@link VoucherParseException} for a condition whose {@code type} is not registered, so
     * an unknown type fails the load and never leaves a gate unenforced.
     */
    private void requireKnownConditions(List<Map<String, Object>> conditionMaps) {
        for (Map<String, Object> condition : conditionMaps) {
            if (condition.get("type") instanceof String type && !conditions.isRegistered(type)) {
                throw new VoucherParseException("unknown condition type '" + type + "'");
            }
        }
    }

    /**
     * Throws {@link VoucherParseException} for an {@code effect} reward whose key names no effect, so a
     * mistyped effect fails the load. A key holding a placeholder is checked when the reward runs.
     */
    private void requireKnownEffects(List<RewardLine> rewards, List<RewardSet> random) {
        List<RewardLine> all = new ArrayList<>(rewards);
        for (RewardSet set : random) {
            all.addAll(set.rewards());
        }
        for (RewardLine reward : all) {
            if (reward.type() != RewardType.POTION_EFFECT) {
                continue;
            }
            String key = PotionEffectRewardPayload.parse(reward.payload()).key();
            if (!PotionEffectRewardPayload.isDeferred(key) && !knownEffect.test(key)) {
                throw new VoucherParseException("unknown potion effect '" + key + "' in effect reward '"
                    + reward.payload() + "'" + PotionEffectHints.didYouMean(key, knownEffect));
            }
        }
    }

    /** Notes, without blocking the load, when a voucher's custom item names an uninstalled provider. */
    private void warnUnavailableProvider(String fileName, @Nullable String customRef, List<String> errors) {
        if (customRef == null) {
            return;
        }
        CustomItemRef ref = CustomItemRef.parse(customRef);
        if (ref.providerHint() != null && !items.providerAvailable(ref.providerHint())) {
            errors.add(fileName + ": item provider '" + ref.providerHint()
                + "' is not installed; the item falls back to its material");
        }
    }

    /** Notes, without blocking the load, when a voucher uses deprecated curly-brace placeholders. */
    private static void warnVoucherPlaceholders(String fileName, Voucher voucher, List<String> errors) {
        List<String> texts = new ArrayList<>(voucher.lore());
        addIfPresent(texts, voucher.displayName());
        addIfPresent(texts, voucher.confirmMessage());
        addRewardAndConditionText(texts, voucher.rewards(), voucher.randomRewards(), voucher.conditionMaps());
        if (texts.stream().anyMatch(ConfigManager::usesDeprecatedPlaceholder)) {
            errors.add(deprecationNotice(fileName));
        }
    }

    /** Notes, without blocking the load, when a code uses deprecated curly-brace placeholders. */
    private static void warnCodePlaceholders(String fileName, VoucherCode code, List<String> errors) {
        List<String> texts = new ArrayList<>();
        addRewardAndConditionText(texts, code.rewards(), code.randomRewards(), code.conditionMaps());
        if (texts.stream().anyMatch(ConfigManager::usesDeprecatedPlaceholder)) {
            errors.add(deprecationNotice(fileName));
        }
    }

    private static void addRewardAndConditionText(List<String> out, List<RewardLine> rewards,
                                                  List<RewardSet> random, List<Map<String, Object>> conditions) {
        for (RewardLine reward : rewards) {
            out.add(reward.payload());
        }
        for (RewardSet set : random) {
            for (RewardLine reward : set.rewards()) {
                out.add(reward.payload());
            }
        }
        for (Map<String, Object> condition : conditions) {
            for (Object value : condition.values()) {
                if (value instanceof String text) {
                    out.add(text);
                }
            }
        }
    }

    private static void addIfPresent(List<String> out, @Nullable String value) {
        if (value != null) {
            out.add(value);
        }
    }

    private static boolean usesDeprecatedPlaceholder(String text) {
        return text.contains("{player}") || text.contains("{arg}") || text.contains("{random:");
    }

    private static String deprecationNotice(String fileName) {
        return fileName + ": uses deprecated curly-brace placeholders ({player}, {arg}, {random:..}); switch to "
            + "%player%, %arg%, and %random:..% (the curly-brace form still works for now)";
    }

    private static String stripExtension(String name) {
        int dot = name.lastIndexOf('.');
        return dot < 0 ? name : name.substring(0, dot);
    }
}

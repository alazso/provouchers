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
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;
import java.util.function.Predicate;

/**
 * Loads voucher and code definitions from the plugin data folder into a
 * {@link VoucherRegistry}. Each {@code vouchers/*.yml} file is one voucher and
 * each {@code codes/*.yml} file is one code, or with a {@code codes:} list a pool of codes. A file that fails
 * validation is reported and skipped; the other files still load. Files load sorted by name in character-code
 * order (every uppercase letter before every lowercase one), so when two files define the same voucher id or code,
 * the one whose name sorts last is kept, and a code defined twice is reported.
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
     * leaving every other loaded entry in place. The id matches a file name exactly, or else ignoring case. An id
     * that starts with a dot names no file, as {@link #reload()} skips such files. A file that fails to parse is
     * reported, and its previously loaded entry stays registered. A code file that loads drops the codes it no
     * longer lists, and a loaded code file that no longer exists drops all of its codes.
     *
     * @return the per-file errors, or {@code null} when no voucher or code file by that id exists or is loaded
     */
    @Nullable
    public List<String> reloadOne(String id) {
        return reload(id, true);
    }

    /**
     * {@link #reloadOne} for the code file {@code codes/<id>.yml} alone.
     *
     * @return the file's errors, or {@code null} when no code file by that id exists or is loaded
     */
    @Nullable
    public List<String> reloadCodeFile(String id) {
        return reload(id, false);
    }

    private @Nullable List<String> reload(String id, boolean vouchers) {
        if (id.startsWith(".")) {
            return null;
        }
        synchronized (loading) {
            File voucherFile = vouchers ? find(new File(dataFolder, "vouchers"), id) : null;
            File codeFile = find(new File(dataFolder, "codes"), id);
            String loadedCodeFile = codeFile != null ? null : loadedCodeFile(id);
            if (voucherFile == null && codeFile == null && loadedCodeFile == null) {
                return null;
            }
            List<String> errors = new ArrayList<>();
            if (voucherFile != null) {
                loadVoucherFile(voucherFile, errors, registry);
            }
            if (codeFile != null) {
                loadCodeFile(codeFile, errors, registry);
            } else if (loadedCodeFile != null) {
                registry.removeCodeFile(loadedCodeFile);
            }
            return errors;
        }
    }

    /** The file in {@code folder} named {@code id} exactly, or else ignoring case, or {@code null}. */
    private static @Nullable File find(File folder, String id) {
        File other = null;
        for (File file : ConfigFile.yamlFiles(folder)) {
            if (!file.isFile()) {
                continue;
            }
            String name = stripExtension(file.getName());
            if (name.equals(id)) {
                return file;
            }
            if (other == null && name.equalsIgnoreCase(id)) {
                other = file;
            }
        }
        return other;
    }

    /** The id of the loaded code file named {@code id} exactly, or else ignoring case, or {@code null}. */
    private @Nullable String loadedCodeFile(String id) {
        if (registry.hasCodeFile(id)) {
            return id;
        }
        return registry.codeFileIds().stream().filter(id::equalsIgnoreCase).findFirst().orElse(null);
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
            CodeFile codes = VoucherParser.parseCodes(yaml, id, yaml.isSet("codes") ? "" : text(file));
            VoucherCode settings = codes.settings();
            requireKnownConditions(settings.conditionMaps());
            requireKnownEffects(settings.rewards(), settings.randomRewards());
            warnSharedCodes(file.getName(), id, codes.codes(), into, errors);
            into.replaceFileCodes(id, codes.codes(), codes.pool());
            warnCodePlaceholders(file.getName(), settings, errors);
        } catch (VoucherParseException ex) {
            errors.add(file.getName() + ": " + ex.getMessage());
        } catch (RuntimeException ex) {
            errors.add(file.getName() + ": " + ex.getClass().getSimpleName() + " "
                + ex.getMessage());
        }
    }

    /** The text of {@code file} as UTF-8, or an empty text when it cannot be read. */
    private static String text(File file) {
        try {
            return new String(Files.readAllBytes(file.toPath()), StandardCharsets.UTF_8);
        } catch (IOException | RuntimeException ex) {
            return "";
        }
    }

    /**
     * Notes, without blocking the load, each other loaded code file that defines a code a player could type to
     * reach one of {@code codes}, and which of the two answers once this file is loaded: this file's when both
     * have the same key, or else the one that ignores case.
     */
    private static void warnSharedCodes(String fileName, String id, List<VoucherCode> codes, VoucherRegistry into,
                                        List<String> errors) {
        Map<String, VoucherCode> caseSensitive = null;
        Map<List<String>, List<String>> shared = new TreeMap<>(Comparator.comparing(List::toString));
        for (VoucherCode code : codes) {
            VoucherCode other = into.findCode(code.code());
            if (other == null && !code.caseSensitive()) {
                if (caseSensitive == null) {
                    caseSensitive = new HashMap<>();
                    for (VoucherCode loaded : into.codes()) {
                        if (loaded.caseSensitive()) {
                            caseSensitive.putIfAbsent(loaded.code().toLowerCase(Locale.ROOT), loaded);
                        }
                    }
                }
                other = caseSensitive.get(code.key());
            }
            String owner = other == null ? null : into.codeFile(other.key());
            if (owner == null || owner.equals(id)) {
                continue;
            }
            String used = other.key().equals(code.key()) || !code.caseSensitive() ? fileName : owner + ".yml";
            shared.computeIfAbsent(List.of(owner + ".yml", used), pair -> new ArrayList<>()).add(code.code());
        }
        shared.forEach((pair, list) -> errors.add(fileName + ": " + (list.size() == 1
            ? "code '" + list.getFirst() + "' is"
            : list.size() + " codes, such as '" + list.getFirst() + "', are")
            + " also in " + pair.get(0) + "; the one in " + pair.get(1) + " is used"));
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

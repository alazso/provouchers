package so.alaz.provouchers.config;

import org.bukkit.Material;
import org.bukkit.configuration.InvalidConfigurationException;
import org.bukkit.configuration.file.YamlConfiguration;
import org.jetbrains.annotations.Nullable;
import so.alaz.provouchers.condition.ConditionRegistry;
import so.alaz.provouchers.reward.PotionEffectHints;
import so.alaz.provouchers.reward.PotionEffectRewardPayload;
import so.alaz.provouchers.reward.RewardDescriber;
import so.alaz.provouchers.reward.RewardLine;
import so.alaz.provouchers.reward.RewardSet;
import so.alaz.provouchers.reward.RewardType;
import so.alaz.provouchers.reward.WebhookPayload;
import so.alaz.provouchers.util.Placeholders;
import so.alaz.provouchers.voucher.CustomItemRef;
import so.alaz.provouchers.voucher.DefinedItem;
import so.alaz.provouchers.voucher.ItemResolver;
import so.alaz.provouchers.voucher.Materials;
import so.alaz.provouchers.voucher.RewardLore;
import so.alaz.provouchers.voucher.Voucher;
import so.alaz.provouchers.voucher.VoucherBundle;
import so.alaz.provouchers.voucher.VoucherCode;
import so.alaz.provouchers.voucher.VoucherItem;
import so.alaz.provouchers.voucher.VoucherRegistry;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.function.Predicate;

/**
 * Loads voucher, code and bundle definitions from the plugin data folder into a
 * {@link VoucherRegistry}. Each {@code vouchers/*.yml} file is one voucher,
 * each {@code codes/*.yml} file is one code, or with a {@code codes:} list a pool of codes, and each
 * {@code bundles/*.yml} file is one bundle. A file that fails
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
    private final Predicate<Material> obtainable;
    /** Held by {@link #reload()} and {@link #reloadOne(String)}, so one never overwrites what the other loaded. */
    private final Object loading = new Object();

    /**
     * @param knownEffect whether a potion effect key names an effect; an {@code effect} reward whose key it
     *     rejects fails its file at load
     * @param obtainable whether a material is an item, such as {@link Material#isItem()}; a voucher file whose
     *     item, or an entry of whose {@code items:} map, has a material it rejects fails at load
     */
    public ConfigManager(File dataFolder, VoucherRegistry registry, ConditionRegistry conditions,
                         ItemResolver items, Predicate<String> knownEffect, Predicate<Material> obtainable) {
        this.dataFolder = dataFolder;
        this.registry = registry;
        this.conditions = conditions;
        this.items = items;
        this.knownEffect = knownEffect;
        this.obtainable = obtainable;
    }

    /**
     * Reloads every voucher, code and bundle from disk, then puts them in the registry in one step, so a lookup
     * during the reload still sees the previous set.
     *
     * @return the per-file errors encountered; empty when every file loaded cleanly
     */
    public List<String> reload() {
        synchronized (loading) {
            VoucherRegistry loaded = new VoucherRegistry();
            List<String> errors = new ArrayList<>();
            loadVouchers(errors, loaded);
            loadCodes(errors, loaded);
            loadBundles(errors, loaded);
            registry.replaceWith(loaded);
            return errors;
        }
    }

    /**
     * Reloads a single voucher, code and/or bundle file by its id (the file name without extension),
     * leaving every other loaded entry in place. The id matches a file name exactly, or else ignoring case. Of
     * several files with that id, the one whose name sorts last is read, and for a code file that fails to load, the
     * one before it, as {@link #reload()} keeps them. An id that starts with a dot names no file, as
     * {@link #reload()} skips such files. A file that fails to parse is
     * reported, and its previously loaded entry stays registered. A code file that loads drops the codes it no
     * longer lists, and a loaded code file whose id matches {@code id} ignoring case but names no file any more
     * drops all of its codes.
     *
     * @return the per-file errors, or {@code null} when no voucher, code or bundle file by that id exists and no
     *     code file by that id is loaded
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
            List<File> voucherFiles = vouchers ? sameId(files(new File(dataFolder, "vouchers")), id) : List.of();
            List<File> codeFiles = files(new File(dataFolder, "codes"));
            List<File> sameIdCodeFiles = sameId(codeFiles, id);
            List<String> gone = goneCodeFiles(codeFiles, id);
            List<File> bundleFiles = vouchers ? sameId(files(new File(dataFolder, "bundles")), id) : List.of();
            if (voucherFiles.isEmpty() && sameIdCodeFiles.isEmpty() && gone.isEmpty() && bundleFiles.isEmpty()) {
                return null;
            }
            List<String> errors = new ArrayList<>();
            if (!voucherFiles.isEmpty()) {
                loadVoucherFile(voucherFiles.getLast(), errors, registry);
            }
            gone.forEach(registry::removeCodeFile);
            Map.Entry<File, CodeFile> pick = sameIdCodeFiles.isEmpty() ? null : pickCodeFile(sameIdCodeFiles, errors);
            if (pick != null) {
                registerCodeFile(pick.getKey(), pick.getValue(), errors, registry, CodeIndex.of(registry));
            }
            if (!bundleFiles.isEmpty()) {
                loadBundleFile(bundleFiles.getLast(), errors, registry);
            }
            return errors;
        }
    }

    /** The YAML files in {@code folder} that are regular files, sorted as {@link ConfigFile#yamlFiles} sorts them. */
    private static List<File> files(File folder) {
        return Arrays.stream(ConfigFile.yamlFiles(folder)).filter(File::isFile).toList();
    }

    /**
     * The files of {@code files} whose id is {@code id}, or else whose id is that of the first file matching
     * {@code id} ignoring case; in the order of {@code files}.
     */
    private static List<File> sameId(List<File> files, String id) {
        String match = null;
        for (File file : files) {
            String name = stripExtension(file.getName());
            if (name.equals(id)) {
                match = id;
                break;
            }
            if (match == null && name.equalsIgnoreCase(id)) {
                match = name;
            }
        }
        String settled = match;
        return settled == null ? List.of()
            : files.stream().filter(file -> stripExtension(file.getName()).equals(settled)).toList();
    }

    /** The loaded code files whose id matches {@code id} ignoring case and is the id of none of {@code files}. */
    private List<String> goneCodeFiles(List<File> files, String id) {
        Set<String> present = new HashSet<>();
        for (File file : files) {
            present.add(stripExtension(file.getName()));
        }
        return registry.codeFileIds().stream()
            .filter(loaded -> loaded.equalsIgnoreCase(id) && !present.contains(loaded))
            .toList();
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
            requireObtainable(voucher.item(), "item.material");
            for (Map.Entry<String, DefinedItem> defined : voucher.definedItems().entrySet()) {
                requireObtainable(defined.getValue().item(), "items." + defined.getKey() + ".material");
            }
            into.register(voucher);
            warnUnavailableProvider(file.getName(), voucher.item().customItem(), errors);
            warnVoucherPlaceholders(file.getName(), voucher, errors);
            warnRewardLore(file.getName(), voucher, errors);
        } catch (VoucherParseException ex) {
            errors.add(file.getName() + ": " + ex.getMessage());
        } catch (RuntimeException ex) {
            errors.add(file.getName() + ": " + ex.getClass().getSimpleName() + " "
                + ex.getMessage());
        }
    }

    private void loadCodes(List<String> errors, VoucherRegistry into) {
        File[] files = ConfigFile.yamlFiles(new File(dataFolder, "codes"));
        Map<String, List<File>> byId = new HashMap<>();
        for (File file : files) {
            byId.computeIfAbsent(stripExtension(file.getName()), id -> new ArrayList<>()).add(file);
        }
        // java.io.File equality ignores case on Windows, where a case-sensitive folder can hold x.yml and x.YML.
        Map<File, CodeFile> chosen = new IdentityHashMap<>();
        CodeIndex index = new CodeIndex(null);
        for (File file : files) {
            List<File> sameId = byId.get(stripExtension(file.getName()));
            if (file == sameId.getFirst()) {
                Map.Entry<File, CodeFile> pick = pickCodeFile(sameId, errors);
                if (pick != null) {
                    chosen.put(pick.getKey(), pick.getValue());
                }
            }
            CodeFile codes = chosen.remove(file);
            if (codes != null) {
                registerCodeFile(file, codes, errors, into, index);
            }
        }
    }

    private void loadBundles(List<String> errors, VoucherRegistry into) {
        for (File file : ConfigFile.yamlFiles(new File(dataFolder, "bundles"))) {
            loadBundleFile(file, errors, into);
        }
    }

    /**
     * Loads one bundle file into {@code into}, and reports the vouchers it lists that {@code into} has not loaded;
     * call it after the vouchers are loaded.
     */
    private static void loadBundleFile(File file, List<String> errors, VoucherRegistry into) {
        YamlConfiguration yaml = read(file, errors);
        if (yaml == null) {
            return;
        }
        try {
            VoucherBundle bundle = VoucherParser.parseBundle(yaml, stripExtension(file.getName()));
            into.register(bundle);
            List<String> unknown = bundle.entries().stream()
                .map(VoucherBundle.Entry::voucherId)
                .filter(voucherId -> into.getVoucher(voucherId).isEmpty())
                .toList();
            if (!unknown.isEmpty()) {
                errors.add(file.getName() + ": bundle '" + bundle.id() + "' lists vouchers that are not loaded: "
                    + String.join(", ", unknown) + "; /voucher bundle refuses to give it until they load");
            }
        } catch (VoucherParseException ex) {
            errors.add(file.getName() + ": " + ex.getMessage());
        } catch (RuntimeException ex) {
            errors.add(file.getName() + ": " + ex.getClass().getSimpleName() + " " + ex.getMessage());
        }
    }

    /**
     * Parses the last of {@code sameId}, the code files with one id in name order, or else the last of them that
     * parses, and reports the files before it as not loaded. Returns that file with its codes, or {@code null}
     * when none parses.
     */
    private Map.@Nullable Entry<File, CodeFile> pickCodeFile(List<File> sameId, List<String> errors) {
        for (int i = sameId.size() - 1; i >= 0; i--) {
            File file = sameId.get(i);
            CodeFile codes = parseCodeFile(file, errors);
            if (codes != null) {
                for (File earlier : sameId.subList(0, i)) {
                    errors.add(earlier.getName() + ": not loaded, as " + file.getName() + " has the same id");
                }
                return Map.entry(file, codes);
            }
        }
        return null;
    }

    /** Parses one code file, or reports why it cannot be loaded and returns {@code null}. */
    private @Nullable CodeFile parseCodeFile(File file, List<String> errors) {
        YamlConfiguration yaml = read(file, errors);
        if (yaml == null) {
            return null;
        }
        try {
            CodeFile codes = VoucherParser.parseCodes(yaml, stripExtension(file.getName()),
                yaml.isSet("codes") ? "" : text(file));
            VoucherCode settings = codes.settings();
            requireKnownConditions(settings.conditionMaps());
            requireKnownEffects(settings.rewards(), settings.randomRewards());
            return codes;
        } catch (VoucherParseException ex) {
            errors.add(file.getName() + ": " + ex.getMessage());
        } catch (RuntimeException ex) {
            errors.add(file.getName() + ": " + ex.getClass().getSimpleName() + " "
                + ex.getMessage());
        }
        return null;
    }

    /** Registers the parsed {@code codes} of {@code file} in {@code into} and {@code index}, with their warnings. */
    private static void registerCodeFile(File file, CodeFile codes, List<String> errors, VoucherRegistry into,
                                         CodeIndex index) {
        String id = stripExtension(file.getName());
        try {
            into.replaceFileCodes(id, file.getName(), codes.codes(), codes.pool());
            warnSharedCodes(file.getName(), id, codes.codes(), into, index, errors);
            index.add(id, file.getName(), codes.codes());
            warnCodePlaceholders(file.getName(), codes.settings(), errors);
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
     * Notes, without blocking the load, the other code files in {@code index} that list a code a player could type
     * to reach one of {@code codes}, which were just registered as the codes of {@code id}, and the file whose code
     * such a player gets.
     */
    private static void warnSharedCodes(String fileName, String id, List<VoucherCode> codes, VoucherRegistry into,
                                        CodeIndex index, List<String> errors) {
        Map<List<String>, List<String>> shared = new TreeMap<>(Comparator.comparing(List::toString));
        for (VoucherCode code : codes) {
            Map<String, Set<String>> filesByUsed = new TreeMap<>();
            for (CodeIndex.Listed other : index.reachable(code)) {
                if (other.fileId().equals(id)) {
                    continue;
                }
                VoucherCode otherCode = other.code();
                String input = isAscii(code.code()) || !isAscii(otherCode.code()) || !code.matches(otherCode.code())
                    ? code.code() : otherCode.code();
                VoucherCode answer = into.findCode(input);
                String owner = answer == null ? null : into.codeFile(answer.key());
                if (owner != null) {
                    String used = owner.equals(id) ? fileName : into.codeFileName(owner);
                    filesByUsed.computeIfAbsent(used, name -> new TreeSet<>()).add(other.fileName());
                }
            }
            filesByUsed.forEach((used, files) -> shared.computeIfAbsent(List.of(names(files), used),
                pair -> new ArrayList<>()).add(code.code()));
        }
        shared.forEach((pair, list) -> errors.add(fileName + ": " + (list.size() == 1
            ? "code '" + list.getFirst() + "' is"
            : list.size() + " codes, such as '" + list.getFirst() + "', are")
            + " also in " + pair.get(0) + "; the one in " + pair.get(1) + " is used"));
    }

    /** {@code names} joined as {@code a.yml, b.yml and c.yml}. */
    private static String names(Set<String> names) {
        List<String> list = List.copyOf(names);
        return list.size() == 1 ? list.getFirst()
            : String.join(", ", list.subList(0, list.size() - 1)) + " and " + list.getLast();
    }

    /**
     * {@code text} with each code point mapped to the lower case of its upper case, so two texts are equal ignoring
     * case, as {@link String#equalsIgnoreCase} compares them, exactly when their folds are equal.
     */
    private static String fold(String text) {
        if (isAscii(text)) {
            return text.toLowerCase(Locale.ROOT);
        }
        StringBuilder folded = new StringBuilder(text.length());
        text.codePoints().forEach(point -> folded.appendCodePoint(Character.toLowerCase(Character.toUpperCase(point))));
        return folded.toString();
    }

    private static boolean isAscii(String text) {
        return text.chars().allMatch(c -> c < 0x80);
    }

    /**
     * The codes that loaded code files list, by their {@linkplain ConfigManager#fold folded} text, to find the codes
     * a player could type to reach a given code. Built from a registry on first use, or filled file by file during a
     * full reload.
     */
    private static final class CodeIndex {

        /** A code that the file {@code fileId}, named {@code fileName}, lists. */
        record Listed(String fileId, String fileName, VoucherCode code) {
        }

        private final Map<String, List<Listed>> byFold = new HashMap<>();
        private @Nullable VoucherRegistry source;

        private CodeIndex(@Nullable VoucherRegistry source) {
            this.source = source;
        }

        /** An index of the code files {@code registry} holds, built when it is first read. */
        static CodeIndex of(VoucherRegistry registry) {
            return new CodeIndex(registry);
        }

        void add(String fileId, String fileName, Collection<VoucherCode> codes) {
            for (VoucherCode code : codes) {
                byFold.computeIfAbsent(fold(code.code()), text -> new ArrayList<>())
                    .add(new Listed(fileId, fileName, code));
            }
        }

        /** The listed codes that some input matches together with {@code code}. */
        List<Listed> reachable(VoucherCode code) {
            if (source != null) {
                VoucherRegistry registry = source;
                source = null;
                for (String fileId : registry.codeFileIds()) {
                    add(fileId, registry.codeFileName(fileId), registry.listedCodes(fileId));
                }
            }
            List<Listed> reachable = new ArrayList<>();
            for (Listed other : byFold.getOrDefault(fold(code.code()), List.of())) {
                if (code.matches(other.code().code()) || other.code().matches(code.code())) {
                    reachable.add(other);
                }
            }
            return reachable;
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

    /**
     * Throws {@link VoucherParseException} when {@code item} is built from a material that is not an item, such
     * as a crop block, which can never be given or shown. A skull does not use its material, so it is not checked.
     */
    private void requireObtainable(VoucherItem item, String key) {
        if (item.skull() == null && item.customItem() == null
                && !obtainable.test(Materials.resolve(item.material()))) {
            throw new VoucherParseException(key + " '" + item.material() + "' is not an obtainable item");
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

    /**
     * Notes, without blocking the load, when a voucher uses deprecated curly-brace placeholders, and when any of its
     * text, its {@code items:} map included, holds the CrazyVouchers random amount {@code {random}:}.
     */
    private static void warnVoucherPlaceholders(String fileName, Voucher voucher, List<String> errors) {
        List<String> texts = new ArrayList<>(voucher.lore());
        addIfPresent(texts, voucher.displayName());
        addIfPresent(texts, voucher.confirmMessage());
        addRewardAndConditionText(texts, voucher.rewards(), voucher.randomRewards(), voucher.conditionMaps());
        if (texts.stream().anyMatch(ConfigManager::usesDeprecatedPlaceholder)) {
            errors.add(deprecationNotice(fileName));
        }
        for (DefinedItem defined : voucher.definedItems().values()) {
            addIfPresent(texts, defined.displayName());
            texts.addAll(defined.lore());
        }
        warnCrazyVouchersRandom(fileName, texts, errors);
    }

    /**
     * Notes, without blocking the load, when any of {@code texts} holds {@code {random}:}, the CrazyVouchers random
     * amount, which no placeholder of ProVouchers matches.
     */
    private static void warnCrazyVouchersRandom(String fileName, List<String> texts, List<String> errors) {
        if (texts.stream().anyMatch(text -> text.contains("{random}:"))) {
            errors.add(fileName + ": holds {random}:, the CrazyVouchers random amount, which ProVouchers never"
                + " expands, so it stays as written; write %random:min-max% for a whole number from min to max");
        }
    }

    /**
     * Notes, without blocking the load, a reward list placeholder outside the lore, where it shows as written, a lore
     * line that lists nothing and is left out, and a lore line holding both placeholders, which lists only the first.
     */
    private static void warnRewardLore(String fileName, Voucher voucher, List<String> errors) {
        List<String> elsewhere = new ArrayList<>();
        addIfPresent(elsewhere, voucher.displayName());
        for (DefinedItem defined : voucher.definedItems().values()) {
            addIfPresent(elsewhere, defined.displayName());
            elsewhere.addAll(defined.lore());
        }
        if (RewardLore.uses(elsewhere)) {
            errors.add(fileName + ": %rewards% and %random-rewards% work only in a voucher's lore; the display name"
                + " and the items: map show them as written");
        }
        if (RewardLore.lists(voucher.lore(), RewardLore.REWARDS)
                && voucher.rewards().stream().noneMatch(RewardDescriber::describes)) {
            errors.add(fileName + ": the lore uses %rewards%, but no line of rewards: is an item, currency given, XP,"
                + " a rank added, an effect, a voucher or a bundle, so that lore line is left out");
        }
        if (RewardLore.lists(voucher.lore(), RewardLore.RANDOM_REWARDS) && voucher.randomRewards().isEmpty()) {
            errors.add(fileName + ": the lore uses %random-rewards%, but the voucher has no random-rewards, so that"
                + " lore line is left out");
        }
        if (RewardLore.holdsBoth(voucher.lore())) {
            errors.add(fileName + ": a lore line holds both %rewards% and %random-rewards%; it lists only the one"
                + " written first and leaves the other out, so put them on separate lines");
        }
    }

    /**
     * Notes, without blocking the load, when a code uses deprecated curly-brace placeholders, when its text holds the
     * CrazyVouchers random amount {@code {random}:}, and when its rewards or its webhook payload templates use the
     * argument without {@code has-argument: true}.
     */
    private static void warnCodePlaceholders(String fileName, VoucherCode code, List<String> errors) {
        List<String> texts = new ArrayList<>();
        addRewardAndConditionText(texts, code.rewards(), code.randomRewards(), code.conditionMaps());
        if (texts.stream().anyMatch(ConfigManager::usesDeprecatedPlaceholder)) {
            errors.add(deprecationNotice(fileName));
        }
        for (DefinedItem defined : code.definedItems().values()) {
            addIfPresent(texts, defined.displayName());
            texts.addAll(defined.lore());
        }
        warnCrazyVouchersRandom(fileName, texts, errors);
        if (!code.hasArgument() && usesArgument(code)) {
            errors.add(fileName + ": uses %arg% without has-argument: true, so /voucher redeem refuses an argument"
                + " for it and %arg% is always empty; add has-argument: true to take one");
        }
    }

    private static boolean usesArgument(VoucherCode code) {
        List<String> rewardTexts = new ArrayList<>();
        addRewardAndConditionText(rewardTexts, code.rewards(), code.randomRewards(), List.of());
        return rewardTexts.stream().anyMatch(Placeholders::mentionsArg)
            || code.discordWebhooks().values().stream().anyMatch(webhook -> webhook.payload() != null
                && WebhookPayload.anyString(webhook.payload(), Placeholders::mentionsArg));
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

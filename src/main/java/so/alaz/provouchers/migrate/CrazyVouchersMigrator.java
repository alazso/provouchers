package so.alaz.provouchers.migrate;

import org.bukkit.NamespacedKey;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.InvalidConfigurationException;
import org.bukkit.configuration.file.YamlConfiguration;
import org.jetbrains.annotations.Nullable;
import so.alaz.provouchers.util.Colors;
import so.alaz.provouchers.util.LegacyText;
import so.alaz.provouchers.voucher.VoucherRegistry;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.OptionalDouble;
import java.util.OptionalInt;
import java.util.SequencedMap;
import java.util.Set;
import java.util.TreeSet;
import java.util.function.Predicate;
import java.util.function.Supplier;
import java.util.function.UnaryOperator;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/**
 * Imports CrazyVouchers configs into ProVouchers files. {@code CrazyVouchers/config.yml} is read once per run, and
 * only the layout its {@code settings.file-system} selects is imported, as CrazyVouchers loads only that one: for
 * {@code MULTIPLE}, the default, vouchers come from {@code CrazyVouchers/vouchers/*.yml} (a root {@code voucher:}
 * section) and codes from {@code CrazyVouchers/codes/*.yml} ({@code voucher-code:}); for {@code SINGLE}, from the
 * {@code vouchers:} section of {@code vouchers.yml} and the {@code voucher-codes:} section of {@code codes.yml}. The
 * entries of the other layout are reported as skipped and inactive.
 * Existing ProVouchers ids are never overwritten. Text converts from legacy color codes
 * and curly tokens, except that a command keeps its color codes as written, and every key with no ProVouchers
 * equivalent is reported as a warning.
 * A definition whose access, limits or rewards ProVouchers cannot reproduce exactly is held
 * for review: the first key of its file is {@code enabled: false}, and the report has one warning
 * starting with {@code held for review:} for each reason. The warnings end with {@link #CLOSING_LINES}.
 */
public final class CrazyVouchersMigrator implements Migrator {

    /** The start of every report line that names why a definition was held for review. */
    static final String HELD = "held for review: ";

    /** The last warnings of every run, about what an import does not reproduce on any definition. */
    static final List<String> CLOSING_LINES = List.of(
        "CrazyVouchers use counts, offline deliveries and the voucher items it gave out are not carried over, so a"
            + " code already used up in CrazyVouchers can be redeemed again until you disable it or lower its"
            + " max-uses",
        "crazyvouchers.redeem, which /crazyvouchers redeem needs, is for operators only by default, while"
            + " provouchers.redeem, which /voucher redeem needs, is given to every player by default",
        "CrazyVouchers let operators skip the permission and world checks of vouchers and codes, and let players"
            + " with crazyvouchers.bypass skip those of codes, while ProVouchers checks conditions for every player,"
            + " so test the imported vouchers and codes as a player who is not an operator");

    /** The most {@code random-rewards} sets the import writes for the pairs of one {@code random-commands} section. */
    static final int MAX_PAIRINGS = 100;

    /** A CrazyVouchers random amount as CrazyVouchers finds one in a command: {@code {random}:min-max}. */
    private static final Pattern RANDOM_AMOUNT = Pattern.compile("\\{random\\}:(\\d+)-(\\d+)");

    /**
     * A random amount ProVouchers draws a number for and CrazyVouchers leaves as written: {@code %random:min-max%} or
     * {@code {random:min-max}}, with an optional name. It matches what the ProVouchers placeholder matches.
     */
    private static final Pattern PROVOUCHERS_RANDOM = Pattern.compile("[%{]random:-?\\d+--?\\d+(?::\\w+)?[%}]");

    /**
     * The path separator of a read that keeps each key whole, so a key with a dot, such as {@code tier.gold}, reads as
     * one key, as CrazyVouchers reads it. A YAML key holds this character, NUL, only when written as an escape.
     */
    private static final char WHOLE_KEYS = '\u0000';

    /** A number and the whitespace after it at the start of a command, the form of the older inline weight. */
    private static final Pattern LEADING_NUMBER = Pattern.compile("^\\d+(\\.\\d+)?\\s+");

    /** The CrazyVouchers argument token, which a code's command and message lines get the code for. */
    private static final Pattern ARGUMENT = Pattern.compile("{arg}", Pattern.LITERAL);

    /** The CrazyVouchers tokens that the import does not convert and ProVouchers does not fill. */
    private static final List<String> UNFILLED_TOKENS =
        List.of("{world}", "{x}", "{y}", "{z}", "{prefix}", "{permission}");

    /** Where one kind of definition lives in each CrazyVouchers layout. */
    private record Layout(String kind, String folder, String folderRoot, String file, String fileRoot) {
    }

    private static final Layout VOUCHERS = new Layout("voucher", "vouchers", "voucher", "vouchers.yml", "vouchers");
    private static final Layout CODES = new Layout("code", "codes", "voucher-code", "codes.yml", "voucher-codes");

    /**
     * What one run reads once: the CrazyVouchers settings that change how definitions convert, and the names of the
     * worlds loaded on the server.
     */
    private record Context(boolean singleFile, boolean dupeProtection, boolean keyedItems, List<String> worlds) {
    }

    /**
     * One CrazyVouchers definition: its ProVouchers id, where it was read, its section, and the same section read with
     * each key kept whole, which is {@code section} itself when that read finds no such section.
     */
    private record Definition(String id, String source, ConfigurationSection section,
                              ConfigurationSection keysWhole) {
    }

    private final File sourceDir;
    private final File vouchersDir;
    private final File codesDir;
    private final VoucherRegistry registry;
    private final Supplier<? extends Collection<String>> worlds;

    /**
     * @param dataFolder the ProVouchers data folder, whose sibling {@code CrazyVouchers} folder is the source
     * @param registry   the loaded definitions, whose ids and codes are never overwritten
     * @param worlds     the names of the worlds loaded on the server, read once at the start of each run
     */
    public CrazyVouchersMigrator(File dataFolder, VoucherRegistry registry,
                                 Supplier<? extends Collection<String>> worlds) {
        this.sourceDir = new File(dataFolder.getParentFile(), "CrazyVouchers");
        this.vouchersDir = new File(dataFolder, "vouchers");
        this.codesDir = new File(dataFolder, "codes");
        this.registry = registry;
        this.worlds = worlds;
    }

    @Override
    public String id() {
        return "crazyvouchers";
    }

    @Override
    public String displayName() {
        return "CrazyVouchers";
    }

    @Override
    public boolean isPresent() {
        return sourceDir.isDirectory();
    }

    @Override
    public MigrationReport migrate() {
        List<String> imported = new ArrayList<>();
        List<String> held = new ArrayList<>();
        List<String> skipped = new ArrayList<>();
        List<String> warnings = new ArrayList<>();
        Context context = readContext(warnings);

        Map<String, String> sources = new HashMap<>();
        for (Definition entry : readActive(VOUCHERS, context.singleFile(), skipped)) {
            if (firstWithId(VOUCHERS, entry, sources, skipped)) {
                importVoucher(entry, context, imported, held, skipped, warnings);
            }
        }
        for (Definition entry : readActive(CODES, context.singleFile(), skipped)) {
            if (firstWithId(CODES, entry, sources, skipped)) {
                importCode(entry, context, imported, held, skipped, warnings);
            }
        }
        listInactive(VOUCHERS, context.singleFile(), skipped);
        listInactive(CODES, context.singleFile(), skipped);

        warnings.addAll(CLOSING_LINES);
        return new MigrationReport(imported, held, skipped, warnings);
    }

    /**
     * Reads {@code CrazyVouchers/config.yml} as CrazyVouchers does, with its defaults when the file is missing or
     * cannot be read, and the loaded worlds. An unreadable file, and a {@code settings.file-system} other than
     * {@code SINGLE} or {@code MULTIPLE}, add a line to {@code warnings}.
     */
    private Context readContext(List<String> warnings) {
        YamlConfiguration config = new YamlConfiguration();
        File file = new File(sourceDir, "config.yml");
        if (file.isFile()) {
            try {
                config = load(file);
            } catch (IOException | InvalidConfigurationException ex) {
                warnings.add("CrazyVouchers/config.yml could not be read as YAML (" + firstLine(ex) + "), so the"
                    + " import used its defaults: settings.file-system MULTIPLE, and settings.dupe-protection.enabled"
                    + " and root.use-different-items-layout off");
            }
        }
        String fileSystem = config.getString("settings.file-system", "MULTIPLE").strip();
        boolean singleFile = fileSystem.equalsIgnoreCase("SINGLE");
        if (!singleFile && !fileSystem.equalsIgnoreCase("MULTIPLE")) {
            warnings.add("CrazyVouchers/config.yml sets settings.file-system to '" + fileSystem + "', which is neither"
                + " SINGLE nor MULTIPLE, so the import read the vouchers and codes folders, as for MULTIPLE");
        }
        return new Context(singleFile, isOn(config, "settings.dupe-protection.enabled"),
            isOn(config, "root.use-different-items-layout"), List.copyOf(worlds.get()));
    }

    /**
     * The definitions of the layout CrazyVouchers loads. Each file that cannot be read, is empty or has no root
     * section, each file of a folder whose name ends in {@code .yml} in another case, and each entry of a single file
     * that is not a section, adds a line to {@code skipped}.
     */
    private List<Definition> readActive(Layout layout, boolean singleFile, List<String> skipped) {
        List<Definition> entries = new ArrayList<>();
        if (singleFile) {
            File file = new File(sourceDir, layout.file());
            ConfigurationSection root = file.isFile() ? root(file, layout.file(), layout.fileRoot(), skipped) : null;
            if (root != null) {
                ConfigurationSection wholeRoot = keysWhole(file, layout.fileRoot());
                for (String name : root.getKeys(false)) {
                    String source = layout.file() + " entry '" + name + "'";
                    ConfigurationSection section = root.getConfigurationSection(name);
                    if (section == null) {
                        skipped.add(source + ": not imported, since it is not a section");
                    } else {
                        ConfigurationSection whole = wholeRoot == null ? null : wholeRoot.getConfigurationSection(name);
                        entries.add(new Definition(sanitizeId(name), source, section,
                            whole == null ? section : whole));
                    }
                }
            }
        } else {
            File folder = new File(sourceDir, layout.folder());
            for (File file : yamlFiles(folder)) {
                String source = layout.folder() + "/" + file.getName();
                ConfigurationSection section = root(file, source, layout.folderRoot(), skipped);
                if (section != null) {
                    ConfigurationSection whole = keysWhole(file, layout.folderRoot());
                    entries.add(new Definition(sanitizeId(baseName(file)), source, section,
                        whole == null ? section : whole));
                }
            }
            for (File file : otherCaseYamlFiles(folder)) {
                skipped.add(layout.folder() + "/" + file.getName() + ": not imported, since CrazyVouchers loads only"
                    + " files whose names end in .yml in lowercase");
            }
        }
        return entries;
    }

    /** Adds a line to {@code skipped} for each definition of the layout CrazyVouchers does not load. */
    private void listInactive(Layout layout, boolean singleFile, List<String> skipped) {
        String reason = singleFile
            ? " is inactive, since settings.file-system in CrazyVouchers/config.yml is SINGLE, so CrazyVouchers loads"
                + " only " + layout.file()
            : " is inactive, since settings.file-system in CrazyVouchers/config.yml is MULTIPLE, so CrazyVouchers"
                + " loads only the " + layout.folder() + " folder";
        if (singleFile) {
            for (File file : yamlFiles(new File(sourceDir, layout.folder()))) {
                skipped.add(layout.kind() + " " + sanitizeId(baseName(file)) + ": " + layout.folder() + "/"
                    + file.getName() + reason);
            }
            return;
        }
        File file = new File(sourceDir, layout.file());
        if (!file.isFile()) {
            return;
        }
        ConfigurationSection root;
        try {
            root = load(file).getConfigurationSection(layout.fileRoot());
        } catch (IOException | InvalidConfigurationException ex) {
            root = null;
        }
        if (root == null) {
            skipped.add(layout.file() + reason);
            return;
        }
        for (String name : root.getKeys(false)) {
            skipped.add(layout.kind() + " " + sanitizeId(name) + ": " + layout.file() + reason);
        }
    }

    /**
     * The {@code key} section of {@code file}, or {@code null} after adding a line to {@code skipped} that names
     * {@code source} and says why it has none.
     */
    @Nullable
    private static ConfigurationSection root(File file, String source, String key, List<String> skipped) {
        YamlConfiguration yaml;
        try {
            yaml = load(file);
        } catch (IOException | InvalidConfigurationException ex) {
            skipped.add(source + ": not imported, since it could not be read as YAML (" + firstLine(ex) + ")");
            return null;
        }
        if (yaml.getKeys(false).isEmpty()) {
            skipped.add(source + ": not imported, since it is empty");
            return null;
        }
        ConfigurationSection section = yaml.getConfigurationSection(key);
        if (section == null) {
            skipped.add(source + ": not imported, since it has no " + key + ": section");
        }
        return section;
    }

    /** {@code file} as a YAML configuration, which splits a key at each dot into nested sections. */
    private static YamlConfiguration load(File file) throws IOException, InvalidConfigurationException {
        YamlConfiguration yaml = new YamlConfiguration();
        yaml.load(file);
        return yaml;
    }

    /**
     * The {@code key} section of {@code file} read with each key kept whole, as CrazyVouchers reads a key with a dot,
     * such as {@code tier.gold}, or {@code null} when the file cannot be read or has no such section.
     */
    @Nullable
    private static ConfigurationSection keysWhole(File file, String key) {
        YamlConfiguration yaml = new YamlConfiguration();
        yaml.options().pathSeparator(WHOLE_KEYS);
        try {
            yaml.load(file);
        } catch (IOException | InvalidConfigurationException ex) {
            return null;
        }
        return yaml.getConfigurationSection(key);
    }

    private static String firstLine(Exception ex) {
        Throwable cause = ex.getCause() != null ? ex.getCause() : ex;
        String message = cause.getMessage();
        return message == null ? cause.getClass().getSimpleName() : message.lines().findFirst().orElse("").strip();
    }

    /** The files directly in {@code dir} whose names end in {@code .yml}, compared case-sensitively, in name order. */
    private static List<File> yamlFiles(File dir) {
        return filesNamed(dir, name -> name.endsWith(".yml"));
    }

    /** The files directly in {@code dir} whose names end in {@code .yml} in any case but lowercase, in name order. */
    private static List<File> otherCaseYamlFiles(File dir) {
        return filesNamed(dir, name -> !name.endsWith(".yml") && name.toLowerCase(Locale.ROOT).endsWith(".yml"));
    }

    private static List<File> filesNamed(File dir, Predicate<String> name) {
        File[] files = dir.listFiles((parent, fileName) -> name.test(fileName));
        if (files == null) {
            return List.of();
        }
        Arrays.sort(files, Comparator.comparing(File::getName));
        return List.of(files);
    }

    private static String baseName(File file) {
        return file.getName().substring(0, file.getName().length() - 4);
    }

    /**
     * Whether {@code entry} is the first of its kind this run with its id. A later one adds a line to {@code skipped}
     * that names both sources.
     */
    private static boolean firstWithId(Layout layout, Definition entry, Map<String, String> sources,
                                       List<String> skipped) {
        String first = sources.putIfAbsent(layout.kind() + " " + entry.id(), entry.source());
        if (first == null) {
            return true;
        }
        skipped.add(layout.kind() + " " + entry.id() + ": " + entry.source() + " is not imported, since " + first
            + ", read first, also becomes this id (names are lowercased, and each character other than a-z, 0-9, _"
            + " and - becomes _)");
        return false;
    }

    private void importVoucher(Definition entry, Context context, List<String> imported, List<String> held,
                               List<String> skipped, List<String> warnings) {
        String id = entry.id();
        File target = new File(vouchersDir, id + ".yml");
        if (target.isFile() || registry.getVoucher(id).isPresent()) {
            skipped.add("voucher " + id + ": a ProVouchers voucher with this id already exists");
            return;
        }
        List<String> holds = new ArrayList<>();
        SequencedMap<String, Object> data = convertVoucher(entry.section(), entry.keysWhole(), context, warnings, holds,
            id);
        hold(data, holds, warnings, "voucher " + id);
        if (write(target, data, id, imported, skipped, "voucher") && !holds.isEmpty()) {
            held.add("voucher " + id);
        }
    }

    /**
     * Holds a converted definition for review when {@code reasons} is not empty: {@code enabled: false} becomes the
     * first key of {@code data}, and {@code warnings} gets one line for each reason, starting with {@link #HELD} and
     * {@code label}. A converter writes {@code enabled: false} only for a definition that is disabled in
     * CrazyVouchers, so when {@code data} already has it, one more such line says the definition stays disabled.
     */
    private static void hold(SequencedMap<String, Object> data, List<String> reasons, List<String> warnings,
                             String label) {
        if (reasons.isEmpty()) {
            return;
        }
        boolean disabledInSource = Boolean.FALSE.equals(data.get("enabled"));
        data.putFirst("enabled", false);
        for (String reason : reasons) {
            warnings.add(HELD + label + ": " + reason);
        }
        if (disabledInSource) {
            warnings.add(HELD + label + ": it is disabled in CrazyVouchers too, so keep enabled: false after the"
                + " review");
        }
    }

    /**
     * Whether the value at {@code path} is on as CrazyVouchers reads a toggle through Configurate: a boolean as it is,
     * a number other than the integer 0, or the text true, t, yes, y or 1 in any case. Anything else is off.
     */
    private static boolean isOn(ConfigurationSection section, String path) {
        return switch (section.get(path)) {
            case Boolean on -> on;
            case Number number -> !number.equals(0);
            case String text -> switch (text.toLowerCase(Locale.ROOT)) {
                case "true", "t", "yes", "y", "1" -> true;
                default -> false;
            };
            case null, default -> false;
        };
    }

    /**
     * The strings at {@code path} as CrazyVouchers reads a list through Configurate: the items of a list, or a single
     * text, number or boolean as a list of one. Anything else, such as a section, reads as an empty list.
     */
    private static List<String> stringList(ConfigurationSection section, String path) {
        return switch (section.get(path)) {
            case List<?> _ -> section.getStringList(path);
            case String text -> List.of(text);
            case Number number -> List.of(number.toString());
            case Boolean on -> List.of(on.toString());
            case null, default -> List.of();
        };
    }

    private static List<String> nonBlank(List<String> values) {
        return values.stream().filter(value -> !value.isBlank()).toList();
    }

    private SequencedMap<String, Object> convertVoucher(ConfigurationSection v, ConfigurationSection whole,
                                                        Context context, List<String> warnings, List<String> holds,
                                                        String id) {
        SequencedMap<String, Object> out = new LinkedHashMap<>();
        convertAppearance(v, out, warnings, id);
        if (isOn(v, "has-argument")) {
            out.put("has-argument", true);
        }
        convertTwoStep(v, out);

        RewardText text = new RewardText(null, false, v, whole);
        List<String> rewards = convertRewards(v, text);
        holdUnloadableItems(v, context, holds, "voucher");
        Map<String, Object> definedItems = convertDefinedItems(v, context, warnings, id, rewards);
        List<Map<String, Object>> random = convertRandomRewards(v, whole, rewards, text, warnings, holds, id, false);
        holds.addAll(text.holds());
        text.notes().forEach(note -> warnings.add(id + ": " + note));
        if (!definedItems.isEmpty()) {
            out.put("items", definedItems);
        }
        if (!rewards.isEmpty()) {
            out.put("rewards", rewards);
        }
        if (!random.isEmpty()) {
            out.put("random-rewards", random);
        }

        boolean limiterOn = isOn(v, "options.limiter.toggle");
        if (isOn(v, "cooldown.toggle")) {
            int seconds = wholeNumber(v.get("cooldown.interval")).orElse(5);
            out.put("cooldown", seconds);
            if (!limiterOn) {
                warnings.add(id + ": CrazyVouchers checks the cooldown only while options.limiter is on, which it is"
                    + " not here, so the cooldown of " + seconds + " seconds never applied there, while ProVouchers"
                    + " applies it to every redeem");
            }
        }
        if (context.dupeProtection() && !isOn(v, "override-anti-dupe")) {
            out.put("stackable", false);
        }
        convertEffects(v, out, warnings, id);
        boolean unrecorded = limiterOn && context.dupeProtection();
        applyLimiter(v, out, holds, warnings, id, false, unrecorded);
        if (unrecorded) {
            warnings.add(unrecordedLimiterLine(id, out));
        }
        List<Map<String, Object>> conditions = buildConditions(v, context, warnings, holds, id, false);
        if (!conditions.isEmpty()) {
            out.put("conditions", conditions);
        }

        reportUnmapped(v, warnings, id, VOUCHER_HANDLED);
        warnUnfilledTokens(out, warnings, id, text.filledInCommands());
        if (out.containsKey("has-argument")) {
            holds.add("has-argument is true, and a voucher given with /voucher give has no argument, so %arg%"
                + " is empty when it is redeemed");
        } else {
            holdArgumentLines(out, holds);
        }
        holdWithoutRewards(out, holds);
        return out;
    }

    /**
     * The confirmation CrazyVouchers asks for: on as {@code options.two-step-authentication} reads when it is set, and
     * otherwise as {@code options.two-factor.toggle} reads. While it is on, the lines of
     * {@code options.two-factor.message} become one prompt, which keeps {@code {prefix}}, since ProVouchers fills it
     * in that prompt.
     */
    private static void convertTwoStep(ConfigurationSection v, Map<String, Object> out) {
        boolean on = v.isSet("options.two-step-authentication")
            ? isOn(v, "options.two-step-authentication")
            : isOn(v, "options.two-factor.toggle");
        if (!on) {
            return;
        }
        out.put("two-step-authentication", true);
        String prompt = stringList(v, "options.two-factor.message").stream()
            .map(LegacyText::toMiniMessage)
            .collect(Collectors.joining("<newline>"));
        if (!prompt.isBlank()) {
            out.put("two-step-authentication-message", prompt);
        }
    }

    /**
     * Adds a reason to {@code holds} when the converted name or lore uses {@code {arg}}, which CrazyVouchers fills when
     * it builds the item, and another when any other converted line uses {@code {arg}}, which CrazyVouchers fills at
     * redeem only on a voucher with has-argument, or {@code %arg%}, which CrazyVouchers never fills.
     */
    private static void holdArgumentLines(Map<String, Object> out, List<String> holds) {
        boolean inNameOrLore = false;
        boolean elsewhere = false;
        for (Map.Entry<String, Object> entry : out.entrySet()) {
            if (mentionsArgument(entry.getValue())) {
                if (entry.getKey().equals("display-name") || entry.getKey().equals("lore")) {
                    inNameOrLore = true;
                } else {
                    elsewhere = true;
                }
            }
        }
        if (inNameOrLore) {
            holds.add("the name or lore uses {arg}, which CrazyVouchers fills with the argument of /crazyvouchers"
                + " give, or with nothing when none is given, while /voucher give takes no argument, so %arg% there"
                + " is always empty");
        }
        if (elsewhere) {
            holds.add("a converted line other than the name and lore uses {arg} or %arg%, which CrazyVouchers leaves"
                + " as written on a voucher without has-argument, while ProVouchers writes {arg} as %arg%, which a"
                + " reward fills with nothing");
        }
    }

    /**
     * Whether any text in {@code value}, a converted value or a collection or map of them, holds {@code %arg%}, which
     * is what {@link LegacyText} turns {@code {arg}} into.
     */
    private static boolean mentionsArgument(@Nullable Object value) {
        return texts(value).stream().anyMatch(text -> text.contains("%arg%"));
    }

    private static void holdWithoutRewards(Map<String, Object> out, List<String> holds) {
        if (!out.containsKey("rewards") && !out.containsKey("random-rewards")) {
            holds.add("no reward was converted, so a redeem would give nothing");
        }
    }

    /** Name, lore, and every item-appearance key, including the alternate {@code settings.} block. */
    private void convertAppearance(ConfigurationSection v, Map<String, Object> out,
                                   List<String> warnings, String id) {
        String name = v.getString("name");
        if (name != null) {
            out.put("display-name", LegacyText.toMiniMessage(name));
        }
        List<String> lore = stringList(v, "lore");
        if (!lore.isEmpty()) {
            out.put("lore", lore.stream().map(LegacyText::toMiniMessage).toList());
        }
        // A present but blank key reads as "", not the default.
        String material = v.getString("item", "PAPER");
        out.put("item.material",
            (material.isBlank() ? "PAPER" : material).toUpperCase(Locale.ROOT));
        // CrazyVouchers glowing is an enum string (add_glow, remove_glow, none), not a boolean,
        // and a head voucher can set it under settings.glowing.
        if ("add_glow".equalsIgnoreCase(v.getString("glowing", v.getString("settings.glowing", "none")))) {
            out.put("item.glow", true);
        }
        // CrazyVouchers uses -1 for "no model data".
        if (v.getInt("custom-model-data", -1) > 0) {
            out.put("item.custom-model-data", v.getInt("custom-model-data"));
        }
        String texture = firstNonBlank(v, "player", "settings.player");
        if (texture != null) {
            out.put("item.skull.source", "url");
            out.put("item.skull.value", textureUrl(texture));
        }
        String hdb = firstNonBlank(v, "skull", "settings.skull");
        if (hdb != null) {
            out.put("item.custom", "hdb:" + hdb);
        }
        // Durability and trim are display-damage and display-trim, or settings.damage and
        // settings.trim in the head-item layout.
        int damage = v.getInt("display-damage", v.getInt("settings.damage", -1));
        if (damage > 0) {
            out.put("item.damage", damage);
        }
        String trimMaterial = firstNonBlank(v, "display-trim.material", "settings.trim.material");
        String trimPattern = firstNonBlank(v, "display-trim.pattern", "settings.trim.pattern");
        if (trimMaterial != null && trimPattern != null) {
            // Trim material and pattern are namespaced keys, which are lowercase.
            out.put("item.trim.material", trimMaterial.toLowerCase(Locale.ROOT));
            out.put("item.trim.pattern", trimPattern.toLowerCase(Locale.ROOT));
        }
        String namespace = v.getString("components.item-model.namespace", "");
        String key = v.getString("components.item-model.key", "");
        if (!namespace.isBlank() && !key.isBlank()) {
            String model = namespace + ":" + key;
            if (NamespacedKey.fromString(model) != null) {
                out.put("item.item-model", model);
            } else {
                warnings.add(id + ": item-model '" + model
                    + "' is not a valid namespaced key (lowercase namespace:key); not imported");
            }
        }
        if (isOn(v, "components.hide-tooltip")) {
            out.put("item.hide-tooltip", true);
        }
        // Dye is a named settings.color or an r,g,b settings.rgb. CrazyVouchers accepts color names
        // ProVouchers does not, so the value is validated before it is written.
        String color = firstNonBlank(v, "settings.color", "settings.rgb");
        if (color != null) {
            if (isParseableColor(color)) {
                out.put("item.color", color);
            } else {
                warnings.add(id + ": item color '" + color
                    + "' is not a named color ProVouchers supports, #RRGGBB, or r,g,b; not imported");
            }
        }
    }

    private static boolean isParseableColor(String value) {
        try {
            Colors.parse(value);
            return true;
        } catch (IllegalArgumentException ex) {
            return false;
        }
    }

    private void importCode(Definition entry, Context context, List<String> imported, List<String> held,
                            List<String> skipped, List<String> warnings) {
        String id = entry.id();
        ConfigurationSection code = entry.section();
        File target = new File(codesDir, id + ".yml");
        // The code value defaults to the id when unset, as in VoucherParser.parseCode.
        String value = firstNonBlank(code, "code");
        String effective = value != null ? value : id;
        if (target.isFile() || registry.findCode(effective) != null) {
            skipped.add("code " + id + ": a ProVouchers code with this id or input already exists");
            return;
        }
        List<String> holds = new ArrayList<>();
        SequencedMap<String, Object> data = convertCode(code, entry.keysWhole(), context, warnings, holds, id);
        hold(data, holds, warnings, "code " + id);
        if (write(target, data, id, imported, skipped, "code") && !holds.isEmpty()) {
            held.add("code " + id);
        }
    }

    private SequencedMap<String, Object> convertCode(ConfigurationSection c, ConfigurationSection whole,
                                                     Context context, List<String> warnings, List<String> holds,
                                                     String id) {
        SequencedMap<String, Object> out = new LinkedHashMap<>();
        String code = c.getString("code");
        boolean hasCode = code != null && !code.isBlank();
        if (hasCode) {
            out.put("code", code);
        } else {
            holds.add("the code value is missing or blank, so CrazyVouchers never redeems it, while ProVouchers"
                + " would take '" + id + "' as the code");
        }
        if (isOn(c, "options.case-sensitive")) {
            out.put("case-sensitive", true);
        }
        if (!isOn(c, "options.enabled")) {
            out.put("enabled", false);
        }

        RewardText text = new RewardText(hasCode ? code : null, true, c, whole);
        List<String> rewards = convertRewards(c, text);
        holdUnloadableItems(c, context, holds, "code");
        Map<String, Object> definedItems = convertDefinedItems(c, context, warnings, id, rewards);
        List<Map<String, Object>> random = convertRandomRewards(c, whole, rewards, text, warnings, holds, id, true);
        holds.addAll(text.holds());
        text.notes().forEach(note -> warnings.add(id + ": " + note));
        if (!definedItems.isEmpty()) {
            out.put("items", definedItems);
        }
        if (!rewards.isEmpty()) {
            out.put("rewards", rewards);
        }
        if (!random.isEmpty()) {
            out.put("random-rewards", random);
        }
        applyLimiter(c, out, holds, warnings, id, true, false);
        convertEffects(c, out, warnings, id);
        List<Map<String, Object>> conditions = buildConditions(c, context, warnings, holds, id, true);
        if (!conditions.isEmpty()) {
            out.put("conditions", conditions);
        }

        reportUnmapped(c, warnings, id, CODE_HANDLED);
        warnUnfilledTokens(out, warnings, id, text.filledInCommands());
        holdWithoutRewards(out, holds);
        return out;
    }

    /** Guaranteed rewards: {@code commands} as console commands plus the right-click {@code message}. */
    private static List<String> convertRewards(ConfigurationSection v, RewardText text) {
        List<String> rewards = new ArrayList<>();
        for (String command : nonBlank(stringList(v, "commands"))) {
            rewards.add("command: " + text.command(command));
        }
        String message = message(v, "options.message");
        if (message != null) {
            rewards.add("message: " + text.message(message));
        }
        return rewards;
    }

    /**
     * The message at {@code path} as CrazyVouchers reads one: a single text, or the lines of a list joined into one
     * text with {@code <newline>}, each line without {@code {prefix}}. {@code null} when there is none, or when every
     * line is blank.
     */
    @Nullable
    private static String message(ConfigurationSection section, String path) {
        List<String> lines = stringList(section, path).stream().map(CrazyVouchersMigrator::stripPrefix).toList();
        return lines.stream().allMatch(String::isBlank) ? null : String.join("<newline>", lines);
    }

    /**
     * Weighted reward sets from {@code chance-commands} and {@code random-commands}. On every redeem, CrazyVouchers
     * runs one {@code random-commands} entry without a weight, picked evenly, and then one weighted entry, picked by
     * weight. An entry is weighted when its weight is above 0. On a voucher an entry is without a weight when its
     * weight is 0 or below, and on a {@code code} when its weight is -1. A weight that is missing, or does not parse as
     * a number, reads as -1. CrazyVouchers never draws an entry whose weight is NaN, nor one of a {@code code} whose
     * weight is 0 or below other than -1, so such an entry is not written and adds a reason to {@code holds}. When the
     * weights add up to infinity, CrazyVouchers draws the last weighted entry on every redeem, so it is the only
     * weighted entry kept, with weight 1, and a line is added to {@code warnings}.
     * <ul>
     *   <li>With two or more entries without a weight that have commands, and at least one weighted entry, each set
     *   pairs one entry without a weight with one weighted entry, takes the weighted entry's weight and lists the
     *   commands of the entry without a weight first. A weighted entry with no commands is paired too, so its sets
     *   hold only the commands of the entry without a weight. Pairs that would take more than {@link #MAX_PAIRINGS}
     *   sets add a reason to {@code holds} and are not written.</li>
     *   <li>A single entry without a weight that has commands always runs, so it is appended to the guaranteed
     *   {@code rewards}, and the weighted entries that have commands become sets of their own weight.</li>
     *   <li>With no weighted entry, several entries without a weight become sets of weight 1.</li>
     * </ul>
     * An entry with no commands is not written. It adds a reason to {@code holds} when another entry of its pool has
     * commands, since those then run more often than in CrazyVouchers, unless it is a weighted entry and the weighted
     * entries are paired or add up to infinity.
     * {@code random-commands} is read from {@code whole}, the definition read with each key kept whole, so an entry
     * whose key holds a dot, such as {@code tier.gold}, is one entry, as in CrazyVouchers, which reads only
     * {@code weight} and {@code commands} from an entry.
     * Converted {@code chance-commands} add a reason to {@code holds}. A {@code random-commands} list, which
     * CrazyVouchers never runs, and a command of a written entry that starts with a number, which CrazyVouchers runs
     * as part of the command, each add a line to {@code warnings}. Each set's command lines are converted after the
     * guaranteed commands and before the later lines of the same set, the order CrazyVouchers runs them in.
     */
    private static List<Map<String, Object>> convertRandomRewards(ConfigurationSection v, ConfigurationSection whole,
                                                                  List<String> rewards, RewardText text,
                                                                  List<String> warnings, List<String> holds,
                                                                  String id, boolean code) {
        List<Map<String, Object>> sets = new ArrayList<>();
        Map<String, String> guaranteed = text.mark();
        // The legacy list form: each line is "<chance> <command>".
        for (String line : stringList(v, "chance-commands")) {
            String[] parts = line.trim().split("\\s+", 2);
            OptionalInt chance = parts.length == 2 ? tryInt(parts[0]) : OptionalInt.empty();
            text.resume(guaranteed);
            if (chance.isPresent()) {
                sets.add(rewardSet(chance.getAsInt(), List.of("command: " + text.command(parts[1]))));
            } else if (!line.isBlank()) {
                sets.add(rewardSet(1.0, List.of("command: " + text.command(line.trim()))));
            }
        }
        if (!sets.isEmpty()) {
            holds.add("chance-commands are converted to random-rewards, but CrazyVouchers 6.0.2 never runs them,"
                + " though earlier versions did");
        }
        if (whole.isList("random-commands")) {
            warnings.add(id + ": random-commands is a list, the older form that CrazyVouchers 6.0.2 warns about and"
                + " never runs, so it is not imported");
            return sets;
        }
        ConfigurationSection rc = whole.getConfigurationSection("random-commands");
        if (rc == null) {
            return sets;
        }
        List<RandomEntry> read = new ArrayList<>();
        for (String key : rc.getKeys(false)) {
            ConfigurationSection entry = rc.getConfigurationSection(key);
            Object weightValue = entry == null ? null : entry.get("weight");
            double weight = number(weightValue).orElse(-1);
            if (Double.isNaN(weight)) {
                holds.add("random-commands entry '" + key + "' has weight " + weightValue + ", which is neither above"
                    + " 0 nor 0 or below, so CrazyVouchers never draws it, and it is not written");
                continue;
            }
            if (code && weight <= 0 && weight != -1) {
                holds.add("random-commands entry '" + key + "' has weight " + weightValue + ", which"
                    + " CrazyVouchers never draws on a code (only -1 marks an entry without a weight), so it is not"
                    + " written");
                continue;
            }
            List<String> commands = entry == null ? List.of() : nonBlank(stringList(entry, "commands"));
            read.add(new RandomEntry(key, weight, weightValue, commands));
        }
        List<RandomEntry> weighted = read.stream().filter(RandomEntry::weighted).toList();
        boolean endless = Double.isInfinite(weighted.stream().mapToDouble(RandomEntry::weight).sum());
        if (endless) {
            RandomEntry last = weighted.getLast();
            warnings.add(id + ": the random-commands weights add up to infinity, with which CrazyVouchers draws the"
                + " last weighted entry, '" + last.key() + "', on every redeem and never another weighted entry, "
                + (last.commands().isEmpty()
                    ? "and that entry has no commands, so no command of a weighted entry is imported"
                    : "so only that entry is imported as a weighted entry, with weight 1"));
            weighted = List.of(new RandomEntry(last.key(), 1.0, last.weightValue(), last.commands()));
        }
        List<RandomEntry> unweighted = read.stream()
            .filter(entry -> !entry.weighted() && !entry.commands().isEmpty())
            .toList();
        boolean paired = unweighted.size() > 1 && !weighted.isEmpty();
        boolean weightedRuns = weighted.stream().anyMatch(entry -> !entry.commands().isEmpty());
        for (RandomEntry entry : read) {
            boolean poolRuns = entry.weighted() ? weightedRuns && !paired && !endless : !unweighted.isEmpty();
            if (entry.commands().isEmpty() && poolRuns) {
                holds.add(emptyEntryReason(entry.key(), entry.weightValue(), entry.weighted()));
            }
        }
        long pairings = paired ? (long) unweighted.size() * weighted.size() : 0;
        if (pairings > MAX_PAIRINGS) {
            holds.add("random-commands has " + unweighted.size() + " entries without a weight and "
                + weighted.size() + " with one, and CrazyVouchers runs one of each on every redeem, which takes "
                + pairings + " random-rewards sets, one for each pair, while the import writes at most "
                + MAX_PAIRINGS + ", so random-commands is not written");
            return sets;
        }
        Set<String> written = new HashSet<>();
        unweighted.forEach(entry -> written.add(entry.key()));
        weighted.forEach(entry -> written.add(entry.key()));
        for (RandomEntry entry : read) {
            for (String command : written.contains(entry.key()) ? entry.commands() : List.<String>of()) {
                if (LEADING_NUMBER.matcher(command).find()) {
                    warnings.add(id + ": random-commands entry '" + entry.key() + "' runs '" + command + "', which"
                        + " starts with a number, as the older inline weight did; CrazyVouchers 6.0.2 runs the number"
                        + " as part of the command, so it is imported as written");
                }
            }
        }
        if (paired) {
            List<List<String>> firstLines = new ArrayList<>(unweighted.size());
            List<Map<String, String>> afterFirst = new ArrayList<>(unweighted.size());
            for (RandomEntry first : unweighted) {
                text.resume(guaranteed);
                firstLines.add(commandRewards(first, text));
                afterFirst.add(text.mark());
            }
            for (RandomEntry drawn : weighted) {
                for (int i = 0; i < unweighted.size(); i++) {
                    text.resume(afterFirst.get(i));
                    List<String> lines = new ArrayList<>(firstLines.get(i));
                    lines.addAll(commandRewards(drawn, text));
                    sets.add(rewardSet(drawn.weight(), lines));
                }
            }
            return sets;
        }
        if (unweighted.size() > 1) {
            for (RandomEntry first : unweighted) {
                text.resume(guaranteed);
                sets.add(rewardSet(1.0, commandRewards(first, text)));
            }
            return sets;
        }
        text.resume(guaranteed);
        if (unweighted.size() == 1) {
            rewards.addAll(commandRewards(unweighted.getFirst(), text));
        }
        Map<String, String> beforeDraw = text.mark();
        for (RandomEntry drawn : weighted) {
            if (!drawn.commands().isEmpty()) {
                text.resume(beforeDraw);
                sets.add(rewardSet(drawn.weight(), commandRewards(drawn, text)));
            }
        }
        return sets;
    }

    /**
     * A {@code random-commands} entry: its key, its weight as CrazyVouchers reads it, the {@code weight} value as
     * written, or {@code null} when it has none, and its commands.
     */
    private record RandomEntry(String key, double weight, @Nullable Object weightValue, List<String> commands) {

        /** Whether CrazyVouchers draws the entry by its weight, which it does for a weight above 0. */
        boolean weighted() {
            return weight > 0;
        }
    }

    /**
     * Why a {@code random-commands} entry with no commands holds its definition. {@code weighted} is whether
     * CrazyVouchers draws the entry by its weight, which it does for a weight above 0.
     */
    private static String emptyEntryReason(String key, @Nullable Object weightValue, boolean weighted) {
        String entry = "random-commands entry '" + key + "' ("
            + (weightValue == null ? "no weight" : "weight " + weightValue)
            + ") has no commands and is not written, so";
        return weighted
            ? entry + " the other weighted sets are picked more often than in CrazyVouchers until a set with weight "
                + weightValue + " is added"
            : entry + " the other entries without a weight run more often than in CrazyVouchers";
    }

    /**
     * A number, or a text that {@link Double#parseDouble(String)} reads as one, as CrazyVouchers reads a weight; NaN
     * and the infinities included. Empty for any other value.
     */
    private static OptionalDouble number(@Nullable Object value) {
        return switch (value) {
            case Number number -> OptionalDouble.of(number.doubleValue());
            case String text -> {
                try {
                    yield OptionalDouble.of(Double.parseDouble(text));
                } catch (NumberFormatException ex) {
                    yield OptionalDouble.empty();
                }
            }
            case null, default -> OptionalDouble.empty();
        };
    }

    private static List<String> commandRewards(RandomEntry entry, RewardText text) {
        List<String> rewards = new ArrayList<>(entry.commands().size());
        for (String command : entry.commands()) {
            rewards.add("command: " + text.command(command));
        }
        return rewards;
    }

    private void convertEffects(ConfigurationSection v, Map<String, Object> out, List<String> warnings, String id) {
        if (isOn(v, "options.sound.toggle")) {
            List<String> sounds = stringList(v, "options.sound.sounds");
            String sound = sounds.stream().filter(s -> !s.isBlank()).findFirst().orElse(null);
            if (sound != null) {
                out.put("effects.sound", sound.toLowerCase(Locale.ROOT)
                    + " " + v.getDouble("options.sound.volume", 1.0)
                    + " " + v.getDouble("options.sound.pitch", 1.0));
                if (sounds.size() > 1) {
                    warnings.add(id + ": only the first of " + sounds.size() + " sounds was imported");
                }
            }
        }
        if (isOn(v, "options.firework.toggle")) {
            // Some configs spell the key "fireworks".
            String colors = v.getString("options.firework.colors", v.getString("options.fireworks.colors", ""));
            if (!colors.isBlank()) {
                out.put("effects.firework.colors",
                    List.of(colors.toUpperCase(Locale.ROOT).split("\\s*,\\s*")));
            }
        }
    }

    /**
     * Writes the limit of a CrazyVouchers limiter. The positive {@code amount} of a limiter that is on becomes
     * {@code uses-per-player} with no {@code max-uses}. A code whose limiter is off is redeemed once on the whole
     * server, which maps to {@code max-uses: 1} beside the default {@code uses-per-player: 1}. A limiter that is on
     * with the older {@code limit} key and no {@code amount}, or with an amount of 0 or below, adds a reason to
     * {@code holds}. {@code unrecorded} is whether CrazyVouchers never applied the limiter, as for a voucher while its
     * dupe protection is on: the amount then adds no line, and no reason other than the one for the older key, and a
     * positive amount is still written.
     */
    private static void applyLimiter(ConfigurationSection v, Map<String, Object> out, List<String> holds,
                                     List<String> warnings, String id, boolean code, boolean unrecorded) {
        if (!isOn(v, "options.limiter.toggle")) {
            if (code) {
                out.put("max-uses", 1);
            }
            return;
        }
        boolean olderKeyOnly = v.isSet("options.limiter.limit") && !v.isSet("options.limiter.amount");
        if (olderKeyOnly) {
            holds.add("options.limiter has only the older limit key and no amount, and CrazyVouchers 6.0.2"
                + " reads only amount");
        }
        Object written = v.get("options.limiter.amount");
        OptionalInt parsed = wholeNumber(written);
        int amount = parsed.orElse(0);
        if (amount > 0) {
            out.put("uses-per-player", amount);
            if (!unrecorded) {
                warnings.add(id + ": options.limiter.amount " + amount + " is imported as uses-per-player: " + amount
                    + " with no max-uses, the limit for each player that the setting describes; CrazyVouchers 6.0.2"
                    + " counted the redeems of only the first player who redeemed it, so it set no limit for anyone"
                    + " else");
            }
        } else if (!olderKeyOnly && !unrecorded) {
            String read = written == null ? "no amount, read as 0"
                : parsed.isEmpty() ? "amount '" + written + "', read as 0"
                : "amount " + amount;
            holds.add("options.limiter is on with " + read + ", " + nonPositiveLimit(amount < 0, code));
        }
    }

    /**
     * How CrazyVouchers applied an enabled limiter whose amount is below 0 ({@code negative}) or is 0. It compares each
     * player's redeem count with the amount, and records a count only for the first player who redeems the definition,
     * so every other player counts as -1.
     */
    private static String nonPositiveLimit(boolean negative, boolean code) {
        if (negative) {
            return code
                ? "so CrazyVouchers refused the code to every player, operators included, while ProVouchers would let"
                    + " each player redeem it once"
                : "so CrazyVouchers let the voucher be redeemed once on the whole server and refused every later"
                    + " redeem by a player without crazyvouchers.bypass, while ProVouchers would set no limit";
        }
        return "so CrazyVouchers let the first player who redeemed the " + (code ? "code" : "voucher") + " do so once"
            + " and set no limit for any other player, which no ProVouchers limit matches, so "
            + (code ? "it is written with the default uses-per-player: 1" : "no limit is written");
    }

    /**
     * The line for a voucher whose limiter is on while CrazyVouchers' dupe protection is on: CrazyVouchers then records
     * no redeem of it, so neither the limiter nor the cooldown, which it checks only for a recorded voucher, applied.
     * The line names the {@code uses-per-player} and {@code cooldown} written to {@code out}.
     */
    private static String unrecordedLimiterLine(String id, Map<String, Object> out) {
        List<String> applied = new ArrayList<>();
        for (String key : List.of("uses-per-player", "cooldown")) {
            if (out.containsKey(key)) {
                applied.add(key + ": " + out.get(key));
            }
        }
        return id + ": CrazyVouchers records no redeem of a voucher whose options.limiter is on while"
            + " settings.dupe-protection.enabled is on in its config.yml, so neither the limiter nor the cooldown of"
            + " this voucher applied there" + (applied.isEmpty()
                ? ", and none is imported"
                : ", while ProVouchers applies " + String.join(" and ", applied));
    }

    /** A whole number, or a text that parses as one, as CrazyVouchers reads an integer; otherwise empty. */
    private static OptionalInt wholeNumber(@Nullable Object value) {
        return switch (value) {
            case Number number -> OptionalInt.of(number.intValue());
            case String text -> tryInt(text);
            case null, default -> OptionalInt.empty();
        };
    }

    /**
     * Adds a reason to {@code holds} when the {@code gate} section lists commands, which CrazyVouchers runs each time
     * the gate is checked and acts as {@code when} says.
     */
    private static void holdGateCommands(ConfigurationSection v, String gate, String when, List<String> holds) {
        List<String> commands = nonBlank(stringList(v, gate + ".commands"));
        if (!commands.isEmpty()) {
            holds.add(gate + " runs " + commands.size() + (commands.size() == 1 ? " command" : " commands")
                + " each time it " + when + ", which ProVouchers conditions cannot run");
        }
    }

    /**
     * The permissions of {@code options.permission.whitelist-permission} that are not blank: each entry of its
     * {@code permissions}, then its {@code node}.
     */
    private static List<String> whitelistNodes(ConfigurationSection v) {
        String whitelist = "options.permission.whitelist-permission";
        List<String> nodes = new ArrayList<>(nonBlank(stringList(v, whitelist + ".permissions")));
        String single = v.getString(whitelist + ".node");
        if (single != null && !single.isBlank()) {
            nodes.add(single);
        }
        return nodes;
    }

    /**
     * World and permission whitelists become {@code world} and {@code permission} conditions, and
     * required placeholders on a voucher become {@code papi} equality conditions. Each gate the conditions
     * cannot express as CrazyVouchers checks it adds a reason to {@code holds}: a blacklist
     * permission that is on, a world whitelist on a {@code code}, which writes no condition, a
     * whitelist that is on with nothing read from it, on a code, a permission whitelist that lists a blank
     * permission, and on a voucher, a permission whitelist with two or more nodes or both permission lists on. A world condition names each world as it is loaded on the
     * server, since CrazyVouchers compares world names ignoring case and the condition compares them exactly.
     */
    private static List<Map<String, Object>> buildConditions(ConfigurationSection v, Context context,
                                                             List<String> warnings, List<String> holds, String id,
                                                             boolean code) {
        List<Map<String, Object>> conditions = new ArrayList<>();
        if (isOn(v, "options.whitelist-worlds.toggle")) {
            List<String> worlds = nonBlank(stringList(v, "options.whitelist-worlds.worlds"));
            if (worlds.isEmpty()) {
                holds.add("options.whitelist-worlds is on, but no world was read from it");
            } else if (code) {
                holds.add("options.whitelist-worlds is on, and CrazyVouchers refuses a code to players inside "
                    + String.join(", ", worlds) + ", which ProVouchers conditions cannot express, so no world"
                    + " condition is written");
            } else {
                conditions.add(condition("world", "worlds", loadedNames(worlds, context.worlds(), warnings, id),
                    message(v, "options.whitelist-worlds.message")));
            }
            holdGateCommands(v, "options.whitelist-worlds", "refuses a player", holds);
        }
        String whitelist = "options.permission.whitelist-permission";
        boolean wlOn = isOn(v, whitelist + ".toggle");
        boolean blOn = isOn(v, "options.permission.blacklist-permission.toggle");
        boolean bothOnVoucher = wlOn && blOn && !code;
        if (wlOn) {
            List<String> listed = stringList(v, whitelist + ".permissions");
            List<String> nodes = whitelistNodes(v);
            String single = v.getString(whitelist + ".node");
            // CrazyVouchers keeps a blank permissions entry, and a node that is blank but not empty.
            boolean blankListed = listed.stream().anyMatch(String::isBlank)
                || (single != null && !single.isEmpty() && single.isBlank());
            for (String node : nodes) {
                conditions.add(condition("permission", "permission", node, null));
            }
            if (bothOnVoucher) {
                holds.add("options.permission.whitelist-permission and blacklist-permission are both on, so"
                    + " CrazyVouchers checks the blacklist permissions as the whitelist and refuses every player"
                    + " who is not an operator");
            } else if (nodes.isEmpty()) {
                holds.add("options.permission.whitelist-permission is on, but no permission was read from it");
            } else if (code && blankListed) {
                holds.add("options.permission.whitelist-permission lists a blank permission, and CrazyVouchers"
                    + " requires every listed permission on a code, so it refused every player who is not an"
                    + " operator and has no crazyvouchers.bypass, while the import writes no condition for it");
            } else if (nodes.size() > 1 && !code) {
                holds.add("options.permission.whitelist-permission lists " + nodes.size() + " permissions, and"
                    + " CrazyVouchers lets a player redeem a voucher with any one of them, while ProVouchers"
                    + " conditions require all of them");
            }
            holdGateCommands(v, whitelist, code ? "refuses a player" : "lets a player through", holds);
            if (message(v, whitelist + ".message") != null) {
                warnings.add(id + ": " + whitelist + ".message is not imported, since " + (code
                    ? "CrazyVouchers refuses a code with its own no-permission message and never shows this one"
                    : "CrazyVouchers shows it to a player who has the permission each time that check passes,"
                        + " while a condition shows its text only to a player it refuses"));
            }
        }
        if (blOn) {
            if (!bothOnVoucher) {
                holds.add("options.permission.blacklist-permission is on, and ProVouchers conditions cannot refuse a"
                    + " player for holding a permission");
            }
            if (!nonBlank(stringList(v, "options.permission.blacklist-permission.commands")).isEmpty()) {
                warnings.add(id + ": no equivalent for 'options.permission.blacklist-permission.commands', not"
                    + " imported");
            }
        }
        if (code) {
            if (v.isSet("options.required-placeholders") || v.isSet("options.required-placeholders-message")) {
                warnings.add(id + ": options.required-placeholders is not imported, since CrazyVouchers never"
                    + " checks it on a code");
            }
            return conditions;
        }
        ConfigurationSection required = v.getConfigurationSection("options.required-placeholders");
        if (required != null) {
            String message = message(v, "options.required-placeholders-message");
            for (String key : required.getKeys(false)) {
                ConfigurationSection entry = required.getConfigurationSection(key);
                if (entry == null) {
                    continue;
                }
                String placeholder = entry.getString("placeholder", "");
                String value = entry.getString("value", "");
                if (placeholder.isBlank() || value.isBlank()) {
                    continue;
                }
                Map<String, Object> condition = condition("papi", "placeholder", placeholder, message);
                condition.put("operator", "equals");
                condition.put("value", value);
                conditions.add(condition);
            }
        }
        return conditions;
    }

    private static Map<String, Object> condition(String type, String key, Object value, @Nullable String message) {
        Map<String, Object> condition = new LinkedHashMap<>();
        condition.put("type", type);
        condition.put(key, value);
        if (message != null && !message.isBlank()) {
            condition.put("deny", LegacyText.toMiniMessage(stripPrefix(message)));
        }
        return condition;
    }

    /**
     * Each of {@code worlds} as the loaded world whose name it matches ignoring case. A name that matches no loaded
     * world is kept as written, and adds a line to {@code warnings}.
     */
    private static List<String> loadedNames(List<String> worlds, Collection<String> loaded, List<String> warnings,
                                            String id) {
        Set<String> names = new LinkedHashSet<>();
        for (String world : worlds) {
            String match = loaded.stream().filter(name -> name.equalsIgnoreCase(world)).findFirst().orElse(null);
            if (match == null) {
                warnings.add(id + ": world '" + world + "' in options.whitelist-worlds matches no world loaded on this"
                    + " server, and the world condition admits only a world named exactly '" + world + "', while"
                    + " CrazyVouchers ignored case, so check its spelling");
                names.add(world);
            } else {
                names.add(match);
            }
        }
        return List.copyOf(names);
    }

    /**
     * The {@code items} reward items, read as CrazyVouchers reads them: while {@code root.use-different-items-layout}
     * is on, an {@code items} value that is not a list is the keyed layout, which is not converted and adds a line to
     * {@code warnings} when it is a section. While that setting is off, a section reads as no items.
     */
    private Map<String, Object> convertDefinedItems(ConfigurationSection v, Context context, List<String> warnings,
                                                    String id, List<String> rewards) {
        Map<String, Object> definedItems = new LinkedHashMap<>();
        if (v.isConfigurationSection("items")) {
            if (context.keyedItems()) {
                warnings.add(id + ": items is a keyed map, which this import does not convert; not imported");
            }
            return definedItems;
        }
        List<String> lines = context.keyedItems() && !v.isList("items") ? List.of() : stringList(v, "items");
        int index = 0;
        for (String dsl : lines) {
            index++;
            String key = "imported_" + index;
            Map<String, Object> defined = convertItemDsl(dsl, warnings, id);
            Object amount = defined.remove("__amount");
            definedItems.put(key, defined);
            rewards.add("item: @" + key + (amount != null ? " " + amount : ""));
        }
        return definedItems;
    }

    /**
     * Adds a reason to {@code holds} when {@code items} is a section while {@code root.use-different-items-layout} is
     * off. CrazyVouchers then reads {@code items} as a list of text, which fails for a section, so it does not load
     * the {@code kind}.
     */
    private static void holdUnloadableItems(ConfigurationSection v, Context context, List<String> holds,
                                            String kind) {
        if (!context.keyedItems() && v.isConfigurationSection("items")) {
            holds.add("items is a keyed map while root.use-different-items-layout is off in CrazyVouchers/config.yml,"
                + " so CrazyVouchers fails to load this " + kind + " and no player could redeem it there");
        }
    }

    /**
     * Parses one entry of the give-items DSL
     * ({@code 'Item:x, Name:y, Lore:a,b, Amount:3, Damage:50, Trim:pattern!material, sharpness:5'}).
     * Recognised keys map directly; {@code damage} and {@code trim} map to the item appearance;
     * any other {@code name:level} token is treated as an enchantment. Values may contain commas
     * (lore, names), so a token with no key merges into the previous value.
     */
    private Map<String, Object> convertItemDsl(String dsl, List<String> warnings, String id) {
        Map<String, String> pairs = new LinkedHashMap<>();
        Map<String, Integer> enchantments = new LinkedHashMap<>();
        String currentKey = null;
        for (String token : dsl.split(",")) {
            String trimmed = token.trim();
            if (trimmed.isEmpty()) {
                continue;
            }
            int colon = trimmed.indexOf(':');
            String maybeKey = colon > 0 ? trimmed.substring(0, colon).toLowerCase(Locale.ROOT) : "";
            String value = colon > 0 ? trimmed.substring(colon + 1).trim() : "";
            if (isDslKey(maybeKey)) {
                currentKey = maybeKey;
                pairs.put(currentKey, value);
            } else if (colon > 0 && !maybeKey.isEmpty()) {
                currentKey = null;
                try {
                    enchantments.put(maybeKey, Integer.parseInt(value));
                } catch (NumberFormatException ex) {
                    warnings.add(id + ": item option '" + trimmed + "' has no equivalent, not imported");
                }
            } else if (currentKey != null) {
                pairs.merge(currentKey, ", " + trimmed, String::concat);
            }
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("material", pairs.getOrDefault("item", "PAPER").toUpperCase(Locale.ROOT));
        if (pairs.containsKey("name")) {
            out.put("name", LegacyText.toMiniMessage(pairs.get("name")));
        }
        if (pairs.containsKey("lore")) {
            out.put("lore", List.of(pairs.get("lore").split(",")).stream()
                .map(String::trim).map(LegacyText::toMiniMessage).toList());
        }
        if (Boolean.parseBoolean(pairs.getOrDefault("glowing", "false"))) {
            out.put("glow", true);
        }
        if (pairs.containsKey("player")) {
            out.put("skull", Map.of("source", "url", "value", textureUrl(pairs.get("player"))));
        }
        if (pairs.containsKey("skull")) {
            out.put("custom", "hdb:" + pairs.get("skull"));
        }
        if (pairs.containsKey("damage")) {
            tryInt(pairs.get("damage")).ifPresent(damage -> out.put("damage", damage));
        }
        if (pairs.containsKey("trim")) {
            String[] parts = pairs.get("trim").split("!", 2);
            if (parts.length == 2) {
                out.put("trim", Map.of("pattern", parts[0].trim(), "material", parts[1].trim()));
            }
        }
        if (!enchantments.isEmpty()) {
            out.put("enchantments", enchantments);
        }
        if (pairs.containsKey("amount")) {
            out.put("__amount", pairs.get("amount"));
        }
        return out;
    }

    private static boolean isDslKey(String key) {
        return switch (key) {
            case "item", "amount", "name", "lore", "player", "skull", "glowing", "damage", "trim" -> true;
            default -> false;
        };
    }

    private static OptionalInt tryInt(String value) {
        try {
            return OptionalInt.of(Integer.parseInt(value.trim()));
        } catch (NumberFormatException ex) {
            return OptionalInt.empty();
        }
    }

    private static Map<String, Object> rewardSet(double weight, List<String> rewards) {
        Map<String, Object> set = new LinkedHashMap<>();
        set.put("weight", weight);
        set.put("rewards", rewards);
        return set;
    }

    @Nullable
    private static String firstNonBlank(ConfigurationSection section, String... paths) {
        for (String path : paths) {
            String value = section.getString(path);
            if (value != null && !value.isBlank()) {
                return value;
            }
        }
        return null;
    }

    /** Voucher keys this importer converts; every other leaf key is reported as unmapped. */
    private static final List<String> VOUCHER_HANDLED = List.of(
        "name", "lore", "item", "glowing", "custom-model-data", "player", "skull",
        "has-argument", "commands", "random-commands", "chance-commands", "items", "cooldown", "override-anti-dupe",
        "display-damage", "display-trim",
        "settings.glowing", "settings.player", "settings.skull", "settings.damage", "settings.trim",
        "settings.color", "settings.rgb",
        "components.item-model", "components.hide-tooltip",
        "options.message", "options.sound", "options.firework", "options.fireworks", "options.limiter",
        "options.two-step-authentication", "options.two-factor", "options.whitelist-worlds",
        "options.required-placeholders", "options.required-placeholders-message",
        "options.permission.whitelist-permission", "options.permission.blacklist-permission");

    /** Code keys this importer converts. */
    private static final List<String> CODE_HANDLED = List.of(
        "code", "commands", "random-commands", "chance-commands", "items",
        "options.message", "options.case-sensitive", "options.enabled", "options.limiter", "options.sound",
        "options.firework", "options.fireworks", "options.whitelist-worlds",
        "options.required-placeholders", "options.required-placeholders-message",
        "options.permission.whitelist-permission", "options.permission.blacklist-permission");

    private void reportUnmapped(ConfigurationSection v, List<String> warnings, String id, List<String> handled) {
        for (String key : v.getKeys(true)) {
            if (v.isConfigurationSection(key)) {
                continue;
            }
            boolean isHandled = false;
            for (String prefix : handled) {
                if (key.equals(prefix) || key.startsWith(prefix + ".")) {
                    isHandled = true;
                    break;
                }
            }
            if (!isHandled) {
                warnings.add(id + ": no equivalent for '" + key + "', not imported");
            }
        }
    }

    /**
     * Adds a line to {@code warnings} for each distinct text written to {@code out} that holds {@code {random}:}, and
     * one for each that holds any of {@link #UNFILLED_TOKENS}, naming the text and the tokens. The confirmation
     * prompt is not checked for {@code {prefix}}, which ProVouchers fills there, and a reward command is not checked
     * for {@code heldInCommands}, the tokens {@link RewardText} holds a command for.
     */
    private static void warnUnfilledTokens(Map<String, Object> out, List<String> warnings, String id,
                                           List<String> heldInCommands) {
        Set<String> seen = new LinkedHashSet<>();
        for (Map.Entry<String, Object> entry : out.entrySet()) {
            boolean prompt = entry.getKey().equals("two-step-authentication-message");
            boolean rewards = entry.getKey().equals("rewards") || entry.getKey().equals("random-rewards");
            for (String text : texts(entry.getValue())) {
                if (!seen.add(text)) {
                    continue;
                }
                if (text.contains("{random}:")) {
                    warnings.add(id + ": '" + text + "' holds {random}:, which ProVouchers never fills, so it stays"
                        + " as written, as CrazyVouchers left it");
                }
                boolean command = rewards && text.startsWith("command: ");
                List<String> tokens = UNFILLED_TOKENS.stream()
                    .filter(token -> text.contains(token) && !(prompt && token.equals("{prefix}"))
                        && !(command && heldInCommands.contains(token)))
                    .toList();
                if (!tokens.isEmpty()) {
                    warnings.add(id + ": '" + text + "' holds " + listed(tokens) + ", which ProVouchers does not"
                        + " fill, so " + (tokens.size() == 1 ? "it stays" : "they stay") + " as written");
                }
            }
        }
    }

    /** Every text in {@code value}, a converted value or a collection or map of them, in order. */
    private static List<String> texts(@Nullable Object value) {
        return switch (value) {
            case String text -> List.of(text);
            case Collection<?> values -> values.stream().flatMap(item -> texts(item).stream()).toList();
            case Map<?, ?> map -> texts(map.values());
            case null, default -> List.of();
        };
    }

    /** {@code items} as English text: {@code a}, {@code a and b}, or {@code a, b and c}. */
    private static String listed(List<String> items) {
        return items.size() == 1 ? items.getFirst()
            : String.join(", ", items.subList(0, items.size() - 1)) + " and " + items.getLast();
    }

    /**
     * The PlaceholderAPI placeholders with parameters in {@code text}, such as {@code %player_name%}, found as
     * PlaceholderAPI scans it from left to right. A percent sign that is not the last character starts a span, which
     * ends at the next percent sign, at a space before any underscore, or at the end of the text, and the scan goes on
     * after the span, whatever it holds. A span closed by a percent sign is a placeholder with parameters when it has
     * an underscore with at least one character before it.
     */
    private static List<String> placeholderApiPlaceholders(String text) {
        List<String> found = new ArrayList<>();
        int i = 0;
        while (i < text.length()) {
            if (text.charAt(i) != '%' || i + 1 >= text.length()) {
                i++;
                continue;
            }
            int start = i;
            int underscore = -1;
            boolean closed = false;
            while (++i < text.length()) {
                char c = text.charAt(i);
                if (c == ' ' && underscore < 0) {
                    break;
                }
                if (c == '%') {
                    closed = true;
                    break;
                }
                if (c == '_' && underscore < 0) {
                    underscore = i;
                }
            }
            if (closed && underscore > start + 1) {
                found.add(text.substring(start, i + 1));
            }
            i++;
        }
        return found;
    }

    /**
     * The random amounts of one command line as CrazyVouchers reads them. {@code filled} maps each token the line
     * draws itself, in the order it reads them, to its ProVouchers range {@code min-(max-1)}. {@code carried} holds
     * the tokens the line would draw but reads after a token whose min equals its max, so they get the number an
     * earlier line of the same redeem drew for them, if any.
     */
    private record LineDraws(SequencedMap<String, String> filled, Set<String> carried) {
    }

    /**
     * How CrazyVouchers reads the {@code {random}:min-max} tokens of {@code line}, from the left. It reads a number too
     * large for an int as 1 for min and 10 for max, draws a token whose min is above 0 and below its max from min up
     * to but not including max, skips any other token, and stops drawing at a token whose min equals its max.
     */
    private static LineDraws draws(String line) {
        SequencedMap<String, String> filled = new LinkedHashMap<>();
        Set<String> carried = new LinkedHashSet<>();
        boolean stopped = false;
        Matcher found = RANDOM_AMOUNT.matcher(line);
        while (found.find()) {
            String token = found.group();
            int min = tryInt(found.group(1)).orElse(1);
            int max = tryInt(found.group(2)).orElse(10);
            if (min <= 0 || max <= 0 || min > max || filled.containsKey(token)) {
                continue;
            }
            if (min == max) {
                stopped = true;
            } else if (stopped) {
                carried.add(token);
            } else {
                filled.put(token, min + "-" + (max - 1));
            }
        }
        return new LineDraws(filled, carried);
    }

    /**
     * Every command line of {@code definition} the import converts: its {@code commands}, {@code chance-commands} and
     * the commands of each {@code random-commands} entry of {@code whole}, the definition read with each key kept
     * whole.
     */
    private static List<String> commandLines(ConfigurationSection definition, ConfigurationSection whole) {
        List<String> lines = new ArrayList<>(stringList(definition, "commands"));
        lines.addAll(stringList(definition, "chance-commands"));
        ConfigurationSection entries = whole.getConfigurationSection("random-commands");
        if (entries != null) {
            for (String key : entries.getKeys(false)) {
                ConfigurationSection entry = entries.getConfigurationSection(key);
                if (entry != null) {
                    lines.addAll(stringList(entry, "commands"));
                }
            }
        }
        return lines;
    }

    /**
     * Converts the command and message lines of one definition as CrazyVouchers fills them when it runs them. A
     * command line gets its random amounts, and {@code {player}} and {@code {arg}} become placeholders, while the rest
     * of it, color codes included, stays as written, since CrazyVouchers runs the command as written.
     * {@link LegacyText} converts a message line. On a {@code code}, {@code {arg}} in either line gets the code as
     * written instead.
     * CrazyVouchers keeps the numbers it draws during one redeem in one map that every command it runs after them
     * reads, so this instance keeps the tokens drawn by the command lines it has converted, in the order a redeem runs
     * them. {@link #mark()} and {@link #resume(Map)} return to an earlier point of that order, for each set a redeem
     * can draw. Named random amounts are numbered across every line the instance converts, so use one instance for
     * each definition.
     */
    private static final class RewardText {

        /** What CrazyVouchers fills {@code {arg}} with, or {@code null} to write {@code {arg}} as {@code %arg%}. */
        @Nullable
        private final String argument;
        private final boolean code;
        /** Whether CrazyVouchers fills {@code {permission}} in a command of the definition. */
        private final boolean permissionFilled;
        /** The tokens a command line of the definition carries, whose draws are named for a later line to reuse. */
        private final Set<String> carried;
        private final Set<String> holds = new LinkedHashSet<>();
        private final Set<String> notes = new LinkedHashSet<>();
        /** Each token drawn so far, mapped to the placeholder its latest draw was written as. */
        private Map<String, String> drawn = new HashMap<>();
        private int names;

        /** {@code whole} is {@code definition} read with each key kept whole, which random-commands is read from. */
        RewardText(@Nullable String argument, boolean code, ConfigurationSection definition,
                   ConfigurationSection whole) {
            this.argument = argument;
            this.code = code;
            this.permissionFilled = !code && isOn(definition, "options.permission.whitelist-permission.toggle")
                && !isOn(definition, "options.permission.blacklist-permission.toggle")
                && !whitelistNodes(definition).isEmpty();
            this.carried = commandLines(definition, whole).stream()
                .flatMap(line -> draws(line).carried().stream())
                .collect(Collectors.toSet());
        }

        /**
         * The tokens of {@link #UNFILLED_TOKENS} that CrazyVouchers fills in a command of the definition: every one
         * but {@code {permission}}, which it fills only on a voucher whose
         * {@code options.permission.whitelist-permission} is on and lists a permission that is not blank, with the
         * permission that let a player who is not an operator through. With
         * {@code options.permission.blacklist-permission} on as well, or with no such permission listed,
         * CrazyVouchers lets no such player through, so it never fills {@code {permission}} in a reward command.
         */
        List<String> filledInCommands() {
            return UNFILLED_TOKENS.stream().filter(token -> permissionFilled || !token.equals("{permission}")).toList();
        }

        /** The tokens drawn so far, for {@link #resume(Map)}. */
        Map<String, String> mark() {
            return new HashMap<>(drawn);
        }

        /** Returns to the tokens drawn at {@code mark}. */
        void resume(Map<String, String> mark) {
            drawn = new HashMap<>(mark);
        }

        /**
         * A hold reason for each converted command line that holds a token which starts with another token drawn
         * before or in it, such as {@code {random}:1-100} after {@code {random}:1-10}, since CrazyVouchers fills each
         * token it holds with {@code String.replace} in an order the import does not reproduce, so it can write the
         * shorter token's number over the start of the longer one. Also, for each converted command line, one for
         * each kind of token of {@link #filledByProVouchers} that it holds, one when it holds a PlaceholderAPI
         * placeholder with parameters, such as {@code %player_name%}, one when it holds tokens of
         * {@link #filledInCommands()} other than {@code {permission}}, and one when it holds {@code {permission}} and
         * CrazyVouchers fills that. CrazyVouchers runs PlaceholderAPI on a command, when that is installed, which fills
         * neither {@code %player%} nor {@code %arg%}, and then fills its own tokens, while ProVouchers runs a command
         * without PlaceholderAPI and fills none of the tokens of {@link #filledInCommands()}.
         */
        List<String> holds() {
            return List.copyOf(holds);
        }

        /**
         * A line for each kind of token in {@link #filledByProVouchers} that a converted message line holds, which
         * CrazyVouchers shows as written, while ProVouchers fills it.
         */
        List<String> notes() {
            return List.copyOf(notes);
        }

        String command(String raw) {
            String subject = "the command '" + raw + "'";
            holds.addAll(filledByProVouchers(subject, raw, "leaves as written"));
            Set<String> placeholders = new LinkedHashSet<>();
            for (String placeholder : placeholderApiPlaceholders(raw)) {
                if (!PROVOUCHERS_RANDOM.matcher(placeholder).matches()) {
                    placeholders.add(placeholder);
                }
            }
            if (!placeholders.isEmpty()) {
                holds.add(subject + " holds " + listed(List.copyOf(placeholders)) + ", which CrazyVouchers fills"
                    + " through PlaceholderAPI when that is installed, while ProVouchers runs a command without"
                    + " PlaceholderAPI, so " + (placeholders.size() == 1 ? "it stays" : "they stay") + " as written");
            }
            List<String> filled = filledInCommands().stream()
                .filter(token -> !token.equals("{permission}") && raw.contains(token))
                .toList();
            if (!filled.isEmpty()) {
                holds.add(subject + " holds " + listed(filled) + ", which CrazyVouchers fills when it runs the"
                    + " command, while ProVouchers does not fill " + (filled.size() == 1 ? "it" : "them"));
            }
            if (permissionFilled && raw.contains("{permission}")) {
                holds.add(subject + " holds {permission}, which CrazyVouchers fills with the permission that let a"
                    + " player who is not an operator through options.permission.whitelist-permission, while"
                    + " ProVouchers does not fill it");
            }
            return withArgument(randomAmounts(raw), CrazyVouchersMigrator::commandTokens);
        }

        String message(String raw) {
            notes.addAll(filledByProVouchers("the message '" + raw + "'", raw, "shows as written"));
            return withArgument(raw, LegacyText::toMiniMessage);
        }

        /**
         * A line naming {@code subject} for each kind of token that {@code raw}, with {@code {arg}} written as
         * {@link #argument} when it is set, holds and ProVouchers fills, while CrazyVouchers does with it what
         * {@code cv} says: a random amount ProVouchers draws, such as {@code {random:1-10}}, {@code %player%}, and on a
         * {@code code} {@code %arg%}. A token that only the written argument forms is named as one, after the tokens
         * {@code raw} holds as written.
         */
        private List<String> filledByProVouchers(String subject, String raw, String cv) {
            String seen = argument == null ? raw : raw.replace("{arg}", argument);
            List<String> lines = new ArrayList<>(3);
            Set<String> drawnHere = new LinkedHashSet<>();
            Matcher found = PROVOUCHERS_RANDOM.matcher(seen);
            while (found.find()) {
                drawnHere.add(found.group());
            }
            if (!drawnHere.isEmpty()) {
                lines.add(subject + " holds " + named(raw, drawnHere) + ", which CrazyVouchers " + cv
                    + ", while ProVouchers draws a number for " + (drawnHere.size() == 1 ? "it" : "each"));
            }
            if (seen.contains("%player%")) {
                lines.add(subject + " holds " + named(raw, Set.of("%player%")) + ", which CrazyVouchers " + cv
                    + ", while ProVouchers fills it with the player's name");
            }
            if (code && seen.contains("%arg%")) {
                lines.add(subject + " holds " + named(raw, Set.of("%arg%")) + ", which CrazyVouchers " + cv
                    + ", while ProVouchers fills it with nothing, since an imported code takes no argument");
            }
            return lines;
        }

        /**
         * {@code tokens} listed, the ones {@code raw} holds as written first, then the others, which only the written
         * argument forms, followed by {@code " once {arg} is written as the code"}.
         */
        private static String named(String raw, Collection<String> tokens) {
            List<String> asWritten = tokens.stream().filter(raw::contains).toList();
            List<String> formed = tokens.stream().filter(token -> !raw.contains(token)).toList();
            if (formed.isEmpty()) {
                return listed(asWritten);
            }
            String once = listed(formed) + " once {arg} is written as the code";
            return asWritten.isEmpty() ? once : listed(asWritten) + ", and " + once;
        }

        /** {@code raw} converted by {@code convert}, with {@code {arg}} written as {@link #argument} when it is set. */
        private String withArgument(String raw, UnaryOperator<String> convert) {
            if (argument == null) {
                return convert.apply(raw);
            }
            return Arrays.stream(ARGUMENT.split(raw, -1))
                .map(convert)
                .collect(Collectors.joining(argument));
        }

        /**
         * {@code line} with each token CrazyVouchers draws, as {@link #draws(String)} reads them, written as
         * {@code %random:min-(max-1)%}, since CrazyVouchers draws from min up to but not including max, while the
         * ProVouchers range includes both ends. Every copy of a drawn token in the line gets the same number, so a
         * token written more than once becomes a named random amount, and so does a token some line carries. A
         * carried token gets the placeholder of its latest draw, and any other token stays as written.
         */
        private String randomAmounts(String line) {
            Map<String, Integer> copies = new HashMap<>();
            Matcher found = RANDOM_AMOUNT.matcher(line);
            while (found.find()) {
                copies.merge(found.group(), 1, Integer::sum);
            }
            Map<String, String> written = new HashMap<>();
            for (Map.Entry<String, String> draw : draws(line).filled().entrySet()) {
                String token = draw.getKey();
                String name = copies.get(token) > 1 || carried.contains(token) ? ":cv" + ++names : "";
                written.put(token, "%random:" + draw.getValue() + name + "%");
            }
            Set<String> held = new TreeSet<>(drawn.keySet());
            held.addAll(written.keySet());
            for (String token : copies.keySet().stream().sorted().toList()) {
                for (String shorter : held) {
                    if (token.length() > shorter.length() && token.startsWith(shorter)) {
                        holds.add("the command '" + line + "' holds " + token + ", and CrazyVouchers can fill the"
                            + " start of it with the number it drew for " + shorter + ", so the amount can differ"
                            + " from CrazyVouchers");
                    }
                }
            }
            String result = RANDOM_AMOUNT.matcher(line).replaceAll(token -> Matcher.quoteReplacement(
                written.getOrDefault(token.group(), drawn.getOrDefault(token.group(), token.group()))));
            drawn.putAll(written);
            return result;
        }
    }

    /**
     * Saves {@code data} to {@code target} and adds the definition to {@code imported}, or to {@code skipped} when the
     * file cannot be written. Returns whether it was saved.
     */
    private boolean write(File target, Map<String, Object> data, String id,
                          List<String> imported, List<String> skipped, String kind) {
        YamlConfiguration out = new YamlConfiguration();
        out.options().setHeader(List.of(
            "Imported from CrazyVouchers by /voucher import.",
            "Review the result, then apply edits with /voucher reload."));
        for (Map.Entry<String, Object> entry : data.entrySet()) {
            out.set(entry.getKey(), entry.getValue());
        }
        try {
            target.getParentFile().mkdirs();
            out.save(target);
            imported.add(kind + " " + id);
            return true;
        } catch (IOException ex) {
            skipped.add(kind + " " + id + ": could not write file (" + ex.getMessage() + ")");
            return false;
        }
    }

    /**
     * {@code text} with {@code {player}} written as {@code %player%} and {@code {arg}} as {@code %arg%}, and the rest,
     * color codes included, as written.
     */
    private static String commandTokens(String text) {
        return text.replace("{player}", "%player%").replace("{arg}", "%arg%");
    }

    /**
     * Removes the CrazyVouchers {@code {prefix}} locale token, which a reward message and a condition's deny text show
     * as written.
     */
    private static String stripPrefix(String value) {
        return value.replace("{prefix}", "").trim();
    }

    private static String textureUrl(String value) {
        return value.startsWith("http") ? value : "http://textures.minecraft.net/texture/" + value;
    }

    private static String sanitizeId(String name) {
        return name.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9_-]", "_");
    }
}

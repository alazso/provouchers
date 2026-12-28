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
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.OptionalDouble;
import java.util.OptionalInt;
import java.util.SequencedMap;
import java.util.Set;
import java.util.function.Predicate;
import java.util.function.Supplier;
import java.util.stream.Collectors;

/**
 * Imports CrazyVouchers configs into ProVouchers files. {@code CrazyVouchers/config.yml} is read once per run, and
 * only the layout its {@code settings.file-system} selects is imported, as CrazyVouchers loads only that one: for
 * {@code MULTIPLE}, the default, vouchers come from {@code CrazyVouchers/vouchers/*.yml} (a root {@code voucher:}
 * section) and codes from {@code CrazyVouchers/codes/*.yml} ({@code voucher-code:}); for {@code SINGLE}, from the
 * {@code vouchers:} section of {@code vouchers.yml} and the {@code voucher-codes:} section of {@code codes.yml}. The
 * entries of the other layout are reported as skipped and inactive.
 * Existing ProVouchers ids are never overwritten. Text converts from legacy color codes
 * and curly tokens, and every key with no ProVouchers equivalent is reported as a warning.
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

    /** One CrazyVouchers definition: its ProVouchers id, where it was read, and its section. */
    private record Definition(String id, String source, ConfigurationSection section) {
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
                for (String name : root.getKeys(false)) {
                    String source = layout.file() + " entry '" + name + "'";
                    ConfigurationSection section = root.getConfigurationSection(name);
                    if (section == null) {
                        skipped.add(source + ": not imported, since it is not a section");
                    } else {
                        entries.add(new Definition(sanitizeId(name), source, section));
                    }
                }
            }
        } else {
            File folder = new File(sourceDir, layout.folder());
            for (File file : yamlFiles(folder)) {
                String source = layout.folder() + "/" + file.getName();
                ConfigurationSection section = root(file, source, layout.folderRoot(), skipped);
                if (section != null) {
                    entries.add(new Definition(sanitizeId(baseName(file)), source, section));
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

    private static YamlConfiguration load(File file) throws IOException, InvalidConfigurationException {
        YamlConfiguration yaml = new YamlConfiguration();
        yaml.load(file);
        return yaml;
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
        SequencedMap<String, Object> data = convertVoucher(entry.section(), context, warnings, holds, id);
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

    private SequencedMap<String, Object> convertVoucher(ConfigurationSection v, Context context, List<String> warnings,
                                                        List<String> holds, String id) {
        SequencedMap<String, Object> out = new LinkedHashMap<>();
        convertAppearance(v, out, warnings, id);
        if (isOn(v, "has-argument")) {
            out.put("has-argument", true);
        }
        convertTwoStep(v, out);

        List<String> rewards = convertRewards(v, warnings, id);
        holdUnloadableItems(v, context, holds, "voucher");
        Map<String, Object> definedItems = convertDefinedItems(v, context, warnings, id, rewards);
        List<Map<String, Object>> random = convertRandomRewards(v, rewards, warnings, holds, id, false);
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
     * it builds the item, and another when any other converted line does, which CrazyVouchers fills at redeem only on
     * a voucher with has-argument.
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
            holds.add("a converted line other than the name and lore uses {arg}, which CrazyVouchers leaves as"
                + " written on a voucher without has-argument, while ProVouchers writes %arg%, which a reward fills"
                + " with nothing");
        }
    }

    /**
     * Whether any text in {@code value}, a converted value or a collection or map of them, holds {@code %arg%}, which
     * is what {@link LegacyText} turns {@code {arg}} into.
     */
    private static boolean mentionsArgument(@Nullable Object value) {
        return switch (value) {
            case String text -> text.contains("%arg%");
            case Collection<?> values -> values.stream().anyMatch(CrazyVouchersMigrator::mentionsArgument);
            case Map<?, ?> map -> mentionsArgument(map.values());
            case null, default -> false;
        };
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
        SequencedMap<String, Object> data = convertCode(code, context, warnings, holds, id);
        hold(data, holds, warnings, "code " + id);
        if (write(target, data, id, imported, skipped, "code") && !holds.isEmpty()) {
            held.add("code " + id);
        }
    }

    private SequencedMap<String, Object> convertCode(ConfigurationSection c, Context context, List<String> warnings,
                                                     List<String> holds, String id) {
        SequencedMap<String, Object> out = new LinkedHashMap<>();
        String code = c.getString("code");
        if (code != null && !code.isBlank()) {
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

        List<String> rewards = convertRewards(c, warnings, id);
        List<Map<String, Object>> random = convertRandomRewards(c, rewards, warnings, holds, id, true);
        if (!rewards.isEmpty()) {
            out.put("rewards", rewards);
        }
        if (!random.isEmpty()) {
            out.put("random-rewards", random);
        }
        holdUnloadableItems(c, context, holds, "code");
        applyLimiter(c, out, holds, warnings, id, true, false);
        convertEffects(c, out, warnings, id);
        List<Map<String, Object>> conditions = buildConditions(c, context, warnings, holds, id, true);
        if (!conditions.isEmpty()) {
            out.put("conditions", conditions);
        }

        reportUnmapped(c, warnings, id, CODE_HANDLED);
        holdWithoutRewards(out, holds);
        return out;
    }

    /** Guaranteed rewards: {@code commands} as console commands plus the right-click {@code message}. */
    private List<String> convertRewards(ConfigurationSection v, List<String> warnings, String id) {
        List<String> rewards = new ArrayList<>();
        for (String command : nonBlank(stringList(v, "commands"))) {
            rewards.add("command: " + LegacyText.toMiniMessage(command));
        }
        String message = v.getString("options.message");
        if (message != null && !message.isBlank()) {
            rewards.add("message: " + LegacyText.toMiniMessage(stripPrefix(message)));
        }
        return rewards;
    }

    /**
     * Weighted reward sets from {@code chance-commands} and {@code random-commands}. CrazyVouchers
     * picks from its weighted and unweighted entries independently, while ProVouchers rolls one set
     * per redeem. Weighted entries become {@code random-rewards}. A single unweighted entry always
     * runs, so it is appended to the guaranteed {@code rewards}. Several unweighted entries become
     * equal-weight sets, and combining them with weighted entries is reported as a warning.
     * Converted {@code chance-commands} add a reason to {@code holds}, and so does each
     * {@code random-commands} entry with no commands or, on a {@code code}, with a weight of 0 or
     * below other than -1; such an entry is not written.
     */
    private List<Map<String, Object>> convertRandomRewards(ConfigurationSection v, List<String> rewards,
                                                           List<String> warnings, List<String> holds, String id,
                                                           boolean code) {
        List<Map<String, Object>> sets = new ArrayList<>();
        boolean weighted = false;
        // The legacy list form: each line is "<chance> <command>".
        for (String line : stringList(v, "chance-commands")) {
            String[] parts = line.trim().split("\\s+", 2);
            OptionalInt chance = parts.length == 2 ? tryInt(parts[0]) : OptionalInt.empty();
            if (chance.isPresent()) {
                sets.add(rewardSet(chance.getAsInt(), parts[1]));
                weighted = true;
            } else if (!line.isBlank()) {
                sets.add(rewardSet(1.0, line));
            }
        }
        if (!sets.isEmpty()) {
            holds.add("chance-commands are converted to random-rewards, but CrazyVouchers 6.0.2 never runs them,"
                + " though earlier versions did");
        }
        ConfigurationSection rc = v.getConfigurationSection("random-commands");
        if (rc == null) {
            return sets;
        }
        List<List<String>> unweighted = new ArrayList<>();
        for (String key : rc.getKeys(false)) {
            ConfigurationSection entry = rc.getConfigurationSection(key);
            Object weightValue = entry == null ? null : entry.get("weight");
            OptionalDouble weight = number(weightValue);
            if (code && weight.isPresent() && weight.getAsDouble() <= 0 && weight.getAsDouble() != -1) {
                holds.add("random-commands entry '" + key + "' has weight " + weightValue + ", which CrazyVouchers"
                    + " never draws on a code (only -1 marks an entry without a weight), so it is not written");
                continue;
            }
            List<String> commands = entry == null ? List.of() : nonBlank(stringList(entry, "commands"));
            if (commands.isEmpty()) {
                holds.add(emptyEntryReason(key, weightValue, weight.isPresent() && weight.getAsDouble() > 0));
                continue;
            }
            if (entry.isSet("weight")) {
                weighted = true;
                Map<String, Object> set = new LinkedHashMap<>();
                set.put("weight", entry.getDouble("weight"));
                set.put("rewards", commandRewards(commands, true));
                sets.add(set);
            } else {
                unweighted.add(commands);
            }
        }
        if (unweighted.size() == 1) {
            rewards.addAll(commandRewards(unweighted.get(0), false));
        } else {
            for (List<String> commands : unweighted) {
                Map<String, Object> set = new LinkedHashMap<>();
                set.put("weight", 1.0);
                set.put("rewards", commandRewards(commands, false));
                sets.add(set);
            }
            if (!unweighted.isEmpty() && weighted) {
                warnings.add(id + ": random-commands has a weighted pool and an unweighted one; "
                    + "ProVouchers rolls a single set per redeem, so they were merged");
            }
        }
        return sets;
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

    /** A number, or a string that parses as one, as CrazyVouchers reads a weight; otherwise empty. */
    private static OptionalDouble number(@Nullable Object value) {
        if (value instanceof Number n) {
            return OptionalDouble.of(n.doubleValue());
        }
        if (value instanceof String text) {
            try {
                return OptionalDouble.of(Double.parseDouble(text.trim()));
            } catch (NumberFormatException ex) {
                return OptionalDouble.empty();
            }
        }
        return OptionalDouble.empty();
    }

    private static List<String> commandRewards(List<String> commands, boolean stripWeight) {
        List<String> rewards = new ArrayList<>(commands.size());
        for (String command : commands) {
            rewards.add("command: " + LegacyText.toMiniMessage(stripLegacyWeight(command, stripWeight)));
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
                    v.getString("options.whitelist-worlds.message")));
            }
            holdGateCommands(v, "options.whitelist-worlds", "refuses a player", holds);
        }
        String whitelist = "options.permission.whitelist-permission";
        boolean wlOn = isOn(v, whitelist + ".toggle");
        boolean blOn = isOn(v, "options.permission.blacklist-permission.toggle");
        boolean bothOnVoucher = wlOn && blOn && !code;
        if (wlOn) {
            List<String> listed = stringList(v, whitelist + ".permissions");
            List<String> nodes = new ArrayList<>(nonBlank(listed));
            // Some configs use a single "node" instead of the permissions list.
            String single = v.getString(whitelist + ".node");
            if (single != null && !single.isBlank()) {
                nodes.add(single);
            }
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
            String message = v.getString(whitelist + ".message");
            if (message != null && !message.isBlank()) {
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
            String message = v.getString("options.required-placeholders-message");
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

    private static Map<String, Object> rewardSet(double weight, String command) {
        Map<String, Object> set = new LinkedHashMap<>();
        set.put("weight", weight);
        set.put("rewards", List.of("command: " + LegacyText.toMiniMessage(command.trim())));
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
        "code", "commands", "random-commands", "chance-commands",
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

    /** Drops a leading legacy inline weight ({@code "45 eco ..."}) when an explicit weight exists. */
    private static String stripLegacyWeight(String command, boolean hasWeightField) {
        return hasWeightField ? command.replaceFirst("^\\d+(\\.\\d+)?\\s+", "") : command;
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

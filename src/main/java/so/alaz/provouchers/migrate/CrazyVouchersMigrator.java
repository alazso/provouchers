package so.alaz.provouchers.migrate;

import org.bukkit.NamespacedKey;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import org.jetbrains.annotations.Nullable;
import so.alaz.provouchers.util.Colors;
import so.alaz.provouchers.util.LegacyText;
import so.alaz.provouchers.voucher.VoucherRegistry;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.OptionalDouble;
import java.util.SequencedMap;

/**
 * Imports CrazyVouchers configs into ProVouchers files. Vouchers come from the per-file
 * layout ({@code CrazyVouchers/vouchers/*.yml}, a root {@code voucher:} section) and the
 * legacy {@code vouchers.yml} ({@code vouchers:}); codes from {@code CrazyVouchers/codes/*.yml}
 * ({@code voucher-code:}) and the legacy {@code codes.yml} ({@code voucher-codes:}).
 * Existing ProVouchers ids are never overwritten. Text converts from legacy color codes
 * and curly tokens, and every key with no ProVouchers equivalent is reported as a warning.
 * A definition whose access, limits or rewards ProVouchers cannot reproduce exactly is held
 * for review: the first key of its file is {@code enabled: false}, and the report has one warning
 * starting with {@code held for review:} for each reason.
 */
public final class CrazyVouchersMigrator implements Migrator {

    /** The start of every report line that names why a definition was held for review. */
    static final String HELD = "held for review: ";

    private final File sourceDir;
    private final File vouchersDir;
    private final File codesDir;
    private final VoucherRegistry registry;

    public CrazyVouchersMigrator(File dataFolder, VoucherRegistry registry) {
        this.sourceDir = new File(dataFolder.getParentFile(), "CrazyVouchers");
        this.vouchersDir = new File(dataFolder, "vouchers");
        this.codesDir = new File(dataFolder, "codes");
        this.registry = registry;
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

        forEachSection(new File(sourceDir, "vouchers"), "voucher",
            new File(sourceDir, "vouchers.yml"), "vouchers",
            (name, section) -> importVoucher(name, section, imported, held, skipped, warnings));
        forEachSection(new File(sourceDir, "codes"), "voucher-code",
            new File(sourceDir, "codes.yml"), "voucher-codes",
            (name, section) -> importCode(name, section, imported, held, skipped, warnings));

        return new MigrationReport(imported, held, skipped, warnings);
    }

    @FunctionalInterface
    private interface SectionConsumer {
        void accept(String name, ConfigurationSection section);
    }

    /**
     * Visits every voucher/code: the per-file entries under {@code perFileDir} (each a
     * {@code rootKey} section) and the named sections under {@code legacyChild} of
     * {@code legacyFile}.
     */
    private void forEachSection(File perFileDir, String rootKey, File legacyFile, String legacyChild,
                                SectionConsumer consumer) {
        File[] files = perFileDir.isDirectory()
            ? perFileDir.listFiles((dir, name) -> name.toLowerCase(Locale.ROOT).endsWith(".yml"))
            : null;
        if (files != null) {
            for (File file : files) {
                String name = file.getName().substring(0, file.getName().length() - 4);
                ConfigurationSection section =
                    YamlConfiguration.loadConfiguration(file).getConfigurationSection(rootKey);
                if (section != null) {
                    consumer.accept(name, section);
                }
            }
        }
        if (legacyFile.isFile()) {
            ConfigurationSection root =
                YamlConfiguration.loadConfiguration(legacyFile).getConfigurationSection(legacyChild);
            if (root != null) {
                for (String name : root.getKeys(false)) {
                    ConfigurationSection section = root.getConfigurationSection(name);
                    if (section != null) {
                        consumer.accept(name, section);
                    }
                }
            }
        }
    }

    private void importVoucher(String name, ConfigurationSection voucher, List<String> imported, List<String> held,
                               List<String> skipped, List<String> warnings) {
        String id = sanitizeId(name);
        File target = new File(vouchersDir, id + ".yml");
        if (target.isFile() || registry.getVoucher(id).isPresent()) {
            skipped.add("voucher " + id + ": a ProVouchers voucher with this id already exists");
            return;
        }
        List<String> holds = new ArrayList<>();
        SequencedMap<String, Object> data = convertVoucher(voucher, warnings, holds, id);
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

    private SequencedMap<String, Object> convertVoucher(ConfigurationSection v, List<String> warnings,
                                                        List<String> holds, String id) {
        SequencedMap<String, Object> out = new LinkedHashMap<>();
        convertAppearance(v, out, warnings, id);
        if (isOn(v, "has-argument")) {
            out.put("has-argument", true);
        }
        if (v.getBoolean("options.two-step-authentication", false)) {
            out.put("two-step-authentication", true);
        }

        List<String> rewards = convertRewards(v, warnings, id);
        Map<String, Object> definedItems = convertDefinedItems(v, warnings, id, rewards);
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

        if (v.getBoolean("cooldown.toggle", false)) {
            out.put("cooldown", v.getInt("cooldown.interval", 5));
        }
        convertEffects(v, out, warnings, id);
        applyLimiter(v, out, holds, warnings, id);
        List<Map<String, Object>> conditions = buildConditions(v, holds, false);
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
        List<String> lore = v.getStringList("lore");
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
        if (v.getBoolean("components.hide-tooltip", false)) {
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

    private void importCode(String name, ConfigurationSection code, List<String> imported, List<String> held,
                            List<String> skipped, List<String> warnings) {
        String id = sanitizeId(name);
        File target = new File(codesDir, id + ".yml");
        // The code value defaults to the id when unset, as in VoucherParser.parseCode.
        String value = firstNonBlank(code, "code");
        String effective = value != null ? value : id;
        if (target.isFile() || registry.findCode(effective) != null) {
            skipped.add("code " + id + ": a ProVouchers code with this id or input already exists");
            return;
        }
        List<String> holds = new ArrayList<>();
        SequencedMap<String, Object> data = convertCode(code, warnings, holds, id);
        hold(data, holds, warnings, "code " + id);
        if (write(target, data, id, imported, skipped, "code") && !holds.isEmpty()) {
            held.add("code " + id);
        }
    }

    private SequencedMap<String, Object> convertCode(ConfigurationSection c, List<String> warnings,
                                                     List<String> holds, String id) {
        SequencedMap<String, Object> out = new LinkedHashMap<>();
        String code = c.getString("code");
        if (code != null && !code.isBlank()) {
            out.put("code", code);
        } else {
            holds.add("the code value is missing or blank, so CrazyVouchers never redeems it, while ProVouchers"
                + " would take '" + id + "' as the code");
        }
        if (c.isBoolean("options.case-sensitive")) {
            out.put("case-sensitive", c.getBoolean("options.case-sensitive"));
        }
        if (c.isBoolean("options.enabled") && !c.getBoolean("options.enabled")) {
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
        applyLimiter(c, out, holds, warnings, id);
        convertEffects(c, out, warnings, id);
        List<Map<String, Object>> conditions = buildConditions(c, holds, true);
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
        for (String command : v.getStringList("commands")) {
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
        for (String line : v.getStringList("chance-commands")) {
            String[] parts = line.trim().split("\\s+", 2);
            java.util.OptionalInt chance = parts.length == 2 ? tryInt(parts[0]) : java.util.OptionalInt.empty();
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
            if (entry == null || entry.getStringList("commands").isEmpty()) {
                holds.add(emptyEntryReason(key, weightValue, weight.isPresent() && weight.getAsDouble() > 0));
                continue;
            }
            List<String> commands = entry.getStringList("commands");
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
        if (v.getBoolean("options.sound.toggle", false)) {
            List<String> sounds = v.getStringList("options.sound.sounds");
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
        if (v.getBoolean("options.firework.toggle", false)) {
            // Some configs spell the key "fireworks".
            String colors = v.getString("options.firework.colors", v.getString("options.fireworks.colors", ""));
            if (!colors.isBlank()) {
                out.put("effects.firework.colors",
                    List.of(colors.toUpperCase(Locale.ROOT).split("\\s*,\\s*")));
            }
        }
    }

    /**
     * A CrazyVouchers limiter caps total redemptions, which maps to {@code max-uses}. An enabled limiter with the
     * older {@code limit} key and no {@code amount} adds a reason to {@code holds}.
     */
    private void applyLimiter(ConfigurationSection v, Map<String, Object> out, List<String> holds,
                              List<String> warnings, String id) {
        if (isOn(v, "options.limiter.toggle")) {
            if (v.isSet("options.limiter.limit") && !v.isSet("options.limiter.amount")) {
                holds.add("options.limiter has only the older limit key and no amount, and CrazyVouchers 6.0.2"
                    + " reads only amount");
            }
            // "limit" is the v4 key; earlier versions use "amount".
            int limit = v.getInt("options.limiter.limit", v.getInt("options.limiter.amount", -1));
            if (limit > 0) {
                out.put("max-uses", limit);
            } else {
                warnings.add(id + ": limiter is enabled but has no positive limit; cap not imported");
            }
        }
    }

    /**
     * World and permission whitelists become {@code world} and {@code permission} conditions, and
     * required placeholders become {@code papi} equality conditions. Each gate the conditions
     * cannot express as CrazyVouchers checks it adds a reason to {@code holds}: a blacklist
     * permission that is on, a world whitelist on a {@code code}, which writes no condition, a
     * whitelist that is on with nothing read from it, and on a voucher, a permission whitelist
     * with two or more nodes or both permission lists on.
     */
    private static void holdGateCommands(ConfigurationSection v, String gate, String when, List<String> holds) {
        Object raw = v.get(gate + ".commands");
        List<String> commands = raw instanceof List<?> list
            ? list.stream().map(String::valueOf).filter(s -> !s.isBlank()).toList()
            : raw instanceof String s && !s.isBlank() ? List.of(s) : List.of();
        if (!commands.isEmpty()) {
            holds.add(gate + " runs " + commands.size() + (commands.size() == 1 ? " command" : " commands")
                + " each time it " + when + ", which ProVouchers conditions cannot run");
        }
    }

    private List<Map<String, Object>> buildConditions(ConfigurationSection v, List<String> holds, boolean code) {
        List<Map<String, Object>> conditions = new ArrayList<>();
        if (isOn(v, "options.whitelist-worlds.toggle")) {
            List<String> worlds = v.getStringList("options.whitelist-worlds.worlds");
            if (worlds.isEmpty()) {
                holds.add("options.whitelist-worlds is on, but no world was read from it");
            } else if (code) {
                holds.add("options.whitelist-worlds is on, and CrazyVouchers refuses a code to players inside "
                    + String.join(", ", worlds) + ", which ProVouchers conditions cannot express, so no world"
                    + " condition is written");
            } else {
                conditions.add(condition("world", "worlds", worlds,
                    v.getString("options.whitelist-worlds.message")));
            }
            holdGateCommands(v, "options.whitelist-worlds", "refuses a player", holds);
        }
        boolean wlOn = isOn(v, "options.permission.whitelist-permission.toggle");
        boolean blOn = isOn(v, "options.permission.blacklist-permission.toggle");
        boolean bothOnVoucher = wlOn && blOn && !code;
        if (wlOn) {
            String message = v.getString("options.permission.whitelist-permission.message");
            int nodes = 0;
            for (String node : v.getStringList("options.permission.whitelist-permission.permissions")) {
                conditions.add(condition("permission", "permission", node, message));
                nodes++;
            }
            // Some configs use a single "node" instead of the permissions list.
            String single = v.getString("options.permission.whitelist-permission.node");
            if (single != null && !single.isBlank()) {
                conditions.add(condition("permission", "permission", single, message));
                nodes++;
            }
            if (bothOnVoucher) {
                holds.add("options.permission.whitelist-permission and blacklist-permission are both on, so"
                    + " CrazyVouchers checks the blacklist permissions as the whitelist and refuses every player"
                    + " who is not an operator");
            } else if (nodes == 0) {
                holds.add("options.permission.whitelist-permission is on, but no permission was read from it");
            } else if (nodes > 1 && !code) {
                holds.add("options.permission.whitelist-permission lists " + nodes + " permissions, and"
                    + " CrazyVouchers lets a player redeem a voucher with any one of them, while ProVouchers"
                    + " conditions require all of them");
            }
        }
        if (wlOn) {
            holdGateCommands(v, "options.permission.whitelist-permission",
                code ? "refuses a player" : "lets a player through", holds);
        }
        if (blOn && !bothOnVoucher) {
            holds.add("options.permission.blacklist-permission is on, and ProVouchers conditions cannot refuse a"
                + " player for holding a permission");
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

    private Map<String, Object> convertDefinedItems(ConfigurationSection v, List<String> warnings, String id,
                                                    List<String> rewards) {
        Map<String, Object> definedItems = new LinkedHashMap<>();
        int index = 0;
        for (String dsl : v.getStringList("items")) {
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

    private static java.util.OptionalInt tryInt(String value) {
        try {
            return java.util.OptionalInt.of(Integer.parseInt(value.trim()));
        } catch (NumberFormatException ex) {
            return java.util.OptionalInt.empty();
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
        "has-argument", "commands", "random-commands", "chance-commands", "items", "cooldown",
        "display-damage", "display-trim",
        "settings.glowing", "settings.player", "settings.skull", "settings.damage", "settings.trim",
        "settings.color", "settings.rgb",
        "components.item-model", "components.hide-tooltip",
        "options.message", "options.sound", "options.firework", "options.fireworks", "options.limiter",
        "options.two-step-authentication", "options.whitelist-worlds",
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

    /** Removes the CrazyVouchers {@code {prefix}} locale token, which has no ProVouchers equivalent. */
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

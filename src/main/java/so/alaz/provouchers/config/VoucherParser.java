package so.alaz.provouchers.config;

import org.bukkit.NamespacedKey;
import org.bukkit.configuration.ConfigurationSection;
import org.jetbrains.annotations.Nullable;
import so.alaz.provouchers.reward.RewardLine;
import so.alaz.provouchers.reward.RewardLineParser;
import so.alaz.provouchers.reward.RewardSet;
import so.alaz.provouchers.platform.ItemBuilder;
import so.alaz.provouchers.platform.Sounds;
import so.alaz.provouchers.util.Colors;
import so.alaz.provouchers.util.Expiry;
import so.alaz.provouchers.reward.LocationSpec;
import so.alaz.provouchers.reward.RewardItemPayload;
import so.alaz.provouchers.reward.RewardType;
import so.alaz.provouchers.reward.DiscordRewardPayload;
import so.alaz.provouchers.reward.TeleportRewardPayload;
import so.alaz.provouchers.reward.WebhookSpec;
import so.alaz.provouchers.voucher.CustomItemRef;
import so.alaz.provouchers.voucher.DefinedItem;
import so.alaz.provouchers.voucher.FireworkSpec;
import so.alaz.provouchers.voucher.ItemTrim;
import so.alaz.provouchers.voucher.Materials;
import so.alaz.provouchers.voucher.SkullSpec;
import so.alaz.provouchers.voucher.SoulboundSpec;
import so.alaz.provouchers.voucher.Voucher;
import so.alaz.provouchers.voucher.VoucherBundle;
import so.alaz.provouchers.voucher.VoucherCode;
import so.alaz.provouchers.voucher.VoucherEffects;
import so.alaz.provouchers.voucher.VoucherItem;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Turns a parsed YAML section into a {@link Voucher} or {@link VoucherCode}, validating
 * eagerly. Every failure throws a {@link VoucherParseException} naming the key at fault.
 */
public final class VoucherParser {

    private VoucherParser() {
    }

    /** Parses a voucher whose id defaults to {@code id} when no {@code id} key is present. */
    public static Voucher parseVoucher(ConfigurationSection section, String id) {
        String voucherId = section.getString("id", id);
        if (voucherId == null || voucherId.isBlank()) {
            throw new VoucherParseException("voucher '" + id + "': id must not be blank");
        }
        ConfigurationSection itemSection = section.getConfigurationSection("item");
        if (itemSection == null) {
            throw new VoucherParseException("voucher '" + voucherId + "': missing required 'item' section");
        }
        VoucherItem item = parseItem(itemSection, voucherId);

        long cooldown = section.getLong("cooldown", 0L);
        boolean stackable = section.getBoolean("stackable", true);
        boolean batchOpen = section.getBoolean("batch-open", false);
        if (batchOpen && cooldown > 0) {
            throw new VoucherParseException(
                "voucher '" + voucherId + "': batch-open cannot be combined with a cooldown");
        }
        if (batchOpen && !stackable) {
            throw new VoucherParseException(
                "voucher '" + voucherId + "': batch-open requires a stackable voucher");
        }

        Map<String, DefinedItem> definedItems = parseDefinedItems(section, voucherId);
        Map<String, WebhookSpec> discordWebhooks = parseWebhooks(section, voucherId);
        List<RewardLine> rewards = parseRewards(section, voucherId);
        List<RewardSet> randomRewards = parseRandomRewards(section, voucherId);
        validateItemRefs(rewards, randomRewards, definedItems, voucherId);
        validateWebhookRefs(rewards, randomRewards, discordWebhooks, voucherId);
        Map<String, LocationSpec> locations = parseLocations(section, voucherId);
        validateLocationRefs(rewards, randomRewards, locations, voucherId);
        validateOneTeleport(rewards, randomRewards, voucherId);
        int maxUses = parseLimit(section, "max-uses", voucherId);
        int usesPerPlayer = parseLimit(section, "uses-per-player", voucherId);
        // The use-counter column holds 64 characters, so "voucher:" + id must fit in it.
        if ((maxUses > 0 || usesPerPlayer > 0) && Voucher.voucherUseKey(voucherId).length() > 64) {
            throw new VoucherParseException("voucher '" + voucherId
                + "': ids longer than 56 characters cannot use max-uses or uses-per-player");
        }

        return new Voucher(
            voucherId,
            section.getString("display-name"),
            section.getStringList("lore"),
            item,
            parseConditions(section, voucherId),
            rewards,
            randomRewards,
            definedItems,
            section.getBoolean("unredeemable", false),
            section.getBoolean("owner-only", false),
            cooldown,
            maxUses,
            usesPerPlayer,
            parseExpiry(section, voucherId),
            parseActiveFrom(section, voucherId),
            section.getBoolean("has-argument", false),
            stackable,
            batchOpen,
            section.getBoolean("two-step-authentication", false),
            emptyToNull(section.getString("two-step-authentication-message", "")),
            parseEffects(section, voucherId),
            parseSoulbound(section),
            section.getBoolean("enabled", true),
            discordWebhooks,
            locations
        );
    }

    /**
     * The optional {@code soulbound} key: {@code true} enables every restriction, a section
     * toggles them individually (each defaulting to on), and absence or {@code false} yields
     * {@code null}.
     */
    @Nullable
    private static SoulboundSpec parseSoulbound(ConfigurationSection section) {
        if (section.isBoolean("soulbound")) {
            return section.getBoolean("soulbound") ? SoulboundSpec.all() : null;
        }
        ConfigurationSection soulbound = section.getConfigurationSection("soulbound");
        if (soulbound == null) {
            return null;
        }
        return new SoulboundSpec(
            soulbound.getBoolean("block-drop", true),
            soulbound.getBoolean("block-containers", true),
            soulbound.getBoolean("bind-on-pickup", true));
    }

    /**
     * Parses the optional {@code effects} block (sound, firework), or {@code null} when absent or empty.
     * An invalid sound key or firework is rejected.
     */
    @Nullable
    private static VoucherEffects parseEffects(ConfigurationSection section, String id) {
        ConfigurationSection effects = section.getConfigurationSection("effects");
        if (effects == null) {
            return null;
        }
        String sound = emptyToNull(effects.getString("sound", ""));
        if (sound != null && !Sounds.isValid(sound)) {
            throw new VoucherParseException(
                "voucher '" + id + "': effects.sound '" + sound + "' is not a valid sound key");
        }
        FireworkSpec firework = null;
        ConfigurationSection fireworkSection = effects.getConfigurationSection("firework");
        if (fireworkSection != null) {
            try {
                firework = FireworkSpec.of(
                    fireworkSection.getStringList("colors"),
                    fireworkSection.getStringList("fade"),
                    fireworkSection.getString("type", "BALL"),
                    fireworkSection.getInt("power", 0));
            } catch (IllegalArgumentException ex) {
                throw new VoucherParseException("voucher '" + id + "': " + ex.getMessage(), ex);
            }
        }
        return sound == null && firework == null ? null : new VoucherEffects(sound, firework);
    }

    /** Parses a code whose code value defaults to {@code id} when no {@code code} key is present. */
    public static VoucherCode parseCode(ConfigurationSection section, String id) {
        String code = section.getString("code", id);
        if (code == null || code.isBlank()) {
            throw new VoucherParseException("code '" + id + "': code must not be blank");
        }
        // The use-counter column holds 64 characters, and every code counts its uses under the code itself.
        if (code.codePointCount(0, code.length()) > CodeGeneration.MAX_CODE_LENGTH) {
            throw new VoucherParseException("code '" + id + "': a code can be at most 64 characters long");
        }
        return parseCodeSettings(section, code);
    }

    /**
     * Parses the bundle file {@code bundles/<id>.yml}. Its {@code vouchers:} list holds entries of the form
     * {@code <voucher id> [amount]} written as text, with an amount from 1 to {@link VoucherBundle#MAX_AMOUNT} that
     * defaults to 1. Entries naming one voucher, ignoring case, are summed into the first of them. The voucher ids
     * are not resolved here.
     */
    public static VoucherBundle parseBundle(ConfigurationSection section, String id) {
        if (!section.isSet("vouchers")) {
            throw new VoucherParseException("bundle '" + id + "': missing required 'vouchers' list");
        }
        if (!section.isList("vouchers")) {
            throw new VoucherParseException("bundle '" + id + "': vouchers must be a list, such as"
                + " vouchers: [welcome_crate, crate_key 3]");
        }
        List<?> listed = section.getList("vouchers", List.of());
        if (listed.isEmpty()) {
            throw new VoucherParseException("bundle '" + id + "': vouchers lists no voucher");
        }
        Map<String, VoucherBundle.Entry> entries = new LinkedHashMap<>();
        for (int i = 0; i < listed.size(); i++) {
            VoucherBundle.Entry entry = parseBundleEntry(listed.get(i), i + 1, id);
            String key = entry.voucherId().toLowerCase(Locale.ROOT);
            VoucherBundle.Entry earlier = entries.get(key);
            if (earlier != null) {
                int sum = earlier.amount() + entry.amount();
                if (sum > VoucherBundle.MAX_AMOUNT) {
                    throw new VoucherParseException("bundle '" + id + "': the entries for '" + earlier.voucherId()
                        + "' add up to " + sum + ", more than " + VoucherBundle.MAX_AMOUNT);
                }
                entry = new VoucherBundle.Entry(earlier.voucherId(), sum);
            }
            entries.put(key, entry);
        }
        String displayName = section.getString("display-name");
        return new VoucherBundle(id, displayName == null || displayName.isBlank() ? null : displayName,
            section.getBoolean("enabled", true), List.copyOf(entries.values()));
    }

    private static VoucherBundle.Entry parseBundleEntry(@Nullable Object value, int position, String id) {
        String where = "bundle '" + id + "': vouchers entry " + position;
        if (value == null) {
            throw new VoucherParseException(where + " is empty");
        }
        if (value instanceof Map<?, ?>) {
            throw new VoucherParseException(
                where + " is a mapping; write it as text with no colon, such as crate_key 3");
        }
        if (value instanceof List<?>) {
            throw new VoucherParseException(where + " is a list; write it as text, such as crate_key 3");
        }
        // YAML reads an unquoted 010 as 8 and yes as true, so an entry that is not text keeps no voucher id.
        if (!(value instanceof String raw)) {
            throw new VoucherParseException(where + " is not text; write it in quotes");
        }
        String text = raw.strip();
        if (text.isEmpty()) {
            throw new VoucherParseException(where + " is blank");
        }
        String[] parts = text.split("\\s+");
        if (parts.length > 2) {
            throw new VoucherParseException(where + ", '" + text + "', must be a voucher id, or an id and an"
                + " amount such as crate_key 3");
        }
        int amount = 1;
        if (parts.length == 2) {
            amount = parseBundleAmount(parts[1]);
            if (amount < 1) {
                throw new VoucherParseException(where + ", '" + text + "': the amount must be a whole number from 1"
                    + " to " + VoucherBundle.MAX_AMOUNT);
            }
        }
        return new VoucherBundle.Entry(parts[0], amount);
    }

    /** {@code text} as a whole number from 1 to {@link VoucherBundle#MAX_AMOUNT}, or {@code -1}. */
    private static int parseBundleAmount(String text) {
        if (text.isEmpty() || text.length() > 4) {
            return -1;
        }
        for (int i = 0; i < text.length(); i++) {
            if (text.charAt(i) < '0' || text.charAt(i) > '9') {
                return -1;
            }
        }
        int amount = Integer.parseInt(text);
        return amount >= 1 && amount <= VoucherBundle.MAX_AMOUNT ? amount : -1;
    }

    /** {@link #parseCodes(ConfigurationSection, String, String)} for a file whose text is not at hand. */
    public static CodeFile parseCodes(ConfigurationSection section, String id) {
        return parseCodes(section, id, "");
    }

    /**
     * Parses a code file with id {@code id}. Without a {@code codes:} key the file defines one code, as
     * {@link #parseCode} reads it. With a {@code codes:} list it is a pool: every entry is a code with the file's
     * other settings, and the file id names no code. An empty list defines no code, and so does a {@code codes:}
     * key with no value, which YAML loads as absent and only {@code fileText} still shows. The {@code generate:}
     * block is checked in both forms.
     *
     * @param fileText the file's text, read for a top-level {@code codes:} key with no value
     */
    public static CodeFile parseCodes(ConfigurationSection section, String id, String fileText) {
        CodeGeneration generation = parseGeneration(section, id);
        if (!section.isSet("codes") && Yaml.rootKeyComments(fileText, "codes") == null) {
            VoucherCode code = parseCode(section, id);
            return new CodeFile(code, List.of(code), false, generation);
        }
        if (section.isSet("code")) {
            throw new VoucherParseException("code '" + id + "': set code or codes, not both");
        }
        if (section.isSet("codes") && !section.isList("codes")) {
            throw new VoucherParseException("code '" + id + "': codes must be a list, such as"
                + " codes: [SPRING-7KQ2M9XAPF], or codes: [] for a template");
        }
        VoucherCode settings = parseCodeSettings(section, id);
        List<?> listed = section.isSet("codes") ? section.getList("codes", List.of()) : List.of();
        Map<String, Integer> positions = new HashMap<>();
        List<VoucherCode> codes = new ArrayList<>(listed.size());
        for (int i = 0; i < listed.size(); i++) {
            int position = i + 1;
            if (!(listed.get(i) instanceof String text)) {
                throw new VoucherParseException("code '" + id + "': codes entry " + position + " is "
                    + (listed.get(i) == null ? "empty" : "not text; write it in quotes"));
            }
            if (text.isBlank()) {
                throw new VoucherParseException("code '" + id + "': codes entry " + position + " is blank");
            }
            if (text.codePointCount(0, text.length()) > CodeGeneration.MAX_CODE_LENGTH) {
                throw new VoucherParseException("code '" + id + "': codes entry " + position
                    + " is longer than 64 characters");
            }
            if (!VoucherCode.TYPEABLE.matcher(text).matches()) {
                throw new VoucherParseException("code '" + id + "': codes entry " + position + ", '" + text
                    + "', holds a character other than ASCII letters, digits and _ . + -, so /voucher redeem"
                    + " cannot read it");
            }
            VoucherCode code = settings.withCode(text);
            Integer earlier = positions.putIfAbsent(code.key(), position);
            if (earlier != null) {
                throw new VoucherParseException("code '" + id + "': codes entries " + earlier + " and " + position
                    + " are the same code, '" + text + "'");
            }
            codes.add(code);
        }
        return new CodeFile(settings, codes, true, generation);
    }

    /** The {@code generate:} block of a code file, or {@link CodeGeneration#DEFAULT} when it has none. */
    public static CodeGeneration parseGeneration(ConfigurationSection section, String id) {
        if (!section.isSet("generate")) {
            return CodeGeneration.DEFAULT;
        }
        ConfigurationSection generate = section.getConfigurationSection("generate");
        if (generate == null) {
            throw new VoucherParseException("code '" + id + "': generate must be a section with prefix and length");
        }
        String prefix = "";
        if (generate.isSet("prefix")) {
            if (!generate.isString("prefix")) {
                throw new VoucherParseException("code '" + id + "': generate.prefix must be text; write it in quotes");
            }
            prefix = generate.getString("prefix", "");
            if (!prefix.isEmpty() && !VoucherCode.TYPEABLE.matcher(prefix).matches()) {
                throw new VoucherParseException("code '" + id + "': generate.prefix '" + prefix + "' holds a character"
                    + " other than ASCII letters, digits and _ . + -");
            }
        }
        int room = CodeGeneration.MAX_CODE_LENGTH - prefix.length();
        if (room < CodeGeneration.MIN_LENGTH) {
            throw new VoucherParseException("code '" + id + "': generate.prefix is " + prefix.length()
                + " characters long, which leaves fewer than " + CodeGeneration.MIN_LENGTH
                + " for the random part of a code of at most 64");
        }
        int length = CodeGeneration.DEFAULT_LENGTH;
        if (generate.isSet("length")) {
            if (!generate.isInt("length")) {
                throw new VoucherParseException("code '" + id + "': generate.length must be a whole number");
            }
            length = generate.getInt("length");
        }
        if (length < CodeGeneration.MIN_LENGTH || length > room) {
            throw new VoucherParseException("code '" + id + "': generate.length must be between "
                + CodeGeneration.MIN_LENGTH + " and " + room + ", was " + length);
        }
        return new CodeGeneration(prefix, length);
    }

    /** Parses every setting of a code file but the code itself, which is {@code code}. */
    private static VoucherCode parseCodeSettings(ConfigurationSection section, String code) {
        int usesPerPlayer = section.getInt("uses-per-player", 1);
        if (usesPerPlayer < 1) {
            throw new VoucherParseException("code '" + code + "': uses-per-player must be at least 1");
        }
        Map<String, DefinedItem> definedItems = parseDefinedItems(section, code);
        Map<String, WebhookSpec> discordWebhooks = parseWebhooks(section, code);
        List<RewardLine> rewards = parseRewards(section, code);
        List<RewardSet> randomRewards = parseRandomRewards(section, code);
        validateItemRefs(rewards, randomRewards, definedItems, code);
        validateWebhookRefs(rewards, randomRewards, discordWebhooks, code);
        Map<String, LocationSpec> locations = parseLocations(section, code);
        validateLocationRefs(rewards, randomRewards, locations, code);
        validateOneTeleport(rewards, randomRewards, code);
        return new VoucherCode(
            code,
            section.getBoolean("case-sensitive", false),
            section.getInt("max-uses", -1),
            usesPerPlayer,
            parseExpiry(section, code),
            parseActiveFrom(section, code),
            parseConditions(section, code),
            rewards,
            randomRewards,
            definedItems,
            section.getBoolean("has-argument", false),
            section.getBoolean("enabled", true),
            parseEffects(section, code),
            discordWebhooks,
            locations
        );
    }

    /**
     * The {@code discord-webhooks:} map: named webhooks (a URL, or a {@code url} plus a {@code payload}
     * template) referenced by a {@code discord: @name} reward. Keyed by lower-cased name.
     */
    private static Map<String, WebhookSpec> parseWebhooks(ConfigurationSection section, String id) {
        ConfigurationSection webhooks = section.getConfigurationSection("discord-webhooks");
        if (webhooks == null) {
            return Map.of();
        }
        Map<String, WebhookSpec> result = new LinkedHashMap<>();
        for (String name : webhooks.getKeys(false)) {
            String url;
            Map<String, Object> payload = null;
            ConfigurationSection entry = webhooks.getConfigurationSection(name);
            if (entry != null) {
                url = entry.getString("url", "");
                ConfigurationSection payloadSection = entry.getConfigurationSection("payload");
                if (payloadSection != null && !payloadSection.getKeys(false).isEmpty()) {
                    payload = toMap(payloadSection);
                }
            } else {
                url = webhooks.getString(name, "");
            }
            if (!DiscordRewardPayload.isWebhookUrl(url)) {
                throw new VoucherParseException(
                    id + ": discord-webhook '" + name + "' needs a valid Discord webhook url");
            }
            result.put(name.toLowerCase(Locale.ROOT), new WebhookSpec(url, payload));
        }
        return result;
    }

    private static Map<String, Object> toMap(ConfigurationSection section) {
        Map<String, Object> map = new LinkedHashMap<>();
        for (String key : section.getKeys(false)) {
            Object value = section.get(key);
            map.put(key, value instanceof ConfigurationSection sub ? toMap(sub) : value);
        }
        return map;
    }

    /** The {@code items:} map of reusable decorated items, keyed by lower-cased name. */
    private static Map<String, DefinedItem> parseDefinedItems(ConfigurationSection section, String id) {
        ConfigurationSection items = section.getConfigurationSection("items");
        if (items == null) {
            return Map.of();
        }
        Map<String, DefinedItem> result = new LinkedHashMap<>();
        for (String name : items.getKeys(false)) {
            ConfigurationSection entry = items.getConfigurationSection(name);
            if (entry == null) {
                throw new VoucherParseException("'" + id + "': items." + name + " must be a section");
            }
            result.put(name.toLowerCase(Locale.ROOT), new DefinedItem(
                entry.getString("name"),
                entry.getStringList("lore"),
                parseItem(entry, id + "' items '" + name)));
        }
        return result;
    }

    /** Rejects an {@code item: @name} reward whose name is not in the {@code items:} map. */
    private static void validateItemRefs(List<RewardLine> rewards, List<RewardSet> randomRewards,
                                         Map<String, DefinedItem> definedItems, String id) {
        List<RewardLine> all = new ArrayList<>(rewards);
        for (RewardSet set : randomRewards) {
            all.addAll(set.rewards());
        }
        for (RewardLine line : all) {
            if (line.type() != RewardType.ITEM) {
                continue;
            }
            RewardItemPayload payload = RewardItemPayload.parse(line.payload());
            if (payload.isDefinedRef() && !definedItems.containsKey(payload.definedName())) {
                throw new VoucherParseException("'" + id + "': reward '" + line.payload()
                    + "' references undefined item '" + payload.definedName() + "'");
            }
        }
    }

    /**
     * Validates every {@code discord: @name} reward against the {@code discord-webhooks:} map: the
     * name must exist, and a content-only webhook (no payload template) needs the reward to supply a
     * message.
     */
    private static void validateWebhookRefs(List<RewardLine> rewards, List<RewardSet> randomRewards,
                                            Map<String, WebhookSpec> webhooks, String id) {
        List<RewardLine> all = new ArrayList<>(rewards);
        for (RewardSet set : randomRewards) {
            all.addAll(set.rewards());
        }
        for (RewardLine line : all) {
            if (line.type() != RewardType.DISCORD) {
                continue;
            }
            DiscordRewardPayload payload = DiscordRewardPayload.parse(line.payload());
            if (!payload.isNamedRef()) {
                continue;
            }
            WebhookSpec webhook = webhooks.get(payload.namedRef());
            if (webhook == null) {
                throw new VoucherParseException("'" + id + "': reward '" + line.payload()
                    + "' references undefined webhook '" + payload.namedRef() + "'");
            }
            if (webhook.payload() == null && !payload.hasMessage()) {
                throw new VoucherParseException("'" + id + "': reward '" + line.payload()
                    + "' references content-only webhook '" + payload.namedRef() + "', so it needs a message");
            }
        }
    }

    /**
     * The {@code locations:} map of named places for {@code teleport: @name}, keyed by lower-cased name. Each is
     * written as {@code "<world> <x> <y> <z> [<yaw> <pitch>]"}, or as a section with {@code world}, {@code x},
     * {@code y} and {@code z} and an optional {@code yaw} and {@code pitch}.
     */
    private static Map<String, LocationSpec> parseLocations(ConfigurationSection section, String id) {
        if (!section.isSet("locations")) {
            return Map.of();
        }
        ConfigurationSection locations = section.getConfigurationSection("locations");
        if (locations == null) {
            throw new VoucherParseException("'" + id + "': locations must be a map of names to places");
        }
        Map<String, LocationSpec> result = new LinkedHashMap<>();
        for (String name : locations.getKeys(false)) {
            try {
                ConfigurationSection entry = locations.getConfigurationSection(name);
                LocationSpec location = entry != null
                    ? locationSection(entry) : LocationSpec.parse(locations.getString(name, ""));
                if (location.world().indexOf('%') >= 0 || location.world().indexOf('{') >= 0) {
                    throw new IllegalArgumentException("the world cannot hold a placeholder here; placeholders work"
                        + " in the teleport line, such as teleport: %arg% 0 64 0");
                }
                result.put(name.toLowerCase(Locale.ROOT), location);
            } catch (IllegalArgumentException ex) {
                throw new VoucherParseException("'" + id + "': location '" + name + "': " + ex.getMessage());
            }
        }
        return result;
    }

    private static LocationSpec locationSection(ConfigurationSection entry) {
        String world = entry.getString("world");
        if (world == null || !entry.isSet("x") || !entry.isSet("y") || !entry.isSet("z")) {
            throw new IllegalArgumentException("needs world, x, y and z");
        }
        return new LocationSpec(world,
            LocationSpec.number("x", numberText(entry.get("x"))),
            LocationSpec.number("y", numberText(entry.get("y"))),
            LocationSpec.number("z", numberText(entry.get("z"))),
            entry.isSet("yaw") ? (float) LocationSpec.number("yaw", numberText(entry.get("yaw"))) : null,
            entry.isSet("pitch") ? (float) LocationSpec.number("pitch", numberText(entry.get("pitch"))) : null);
    }

    /** A YAML value as number text; a Double such as {@code 1.0E7} is written out in full. */
    private static String numberText(@Nullable Object value) {
        if (value instanceof Double || value instanceof Float) {
            double number = ((Number) value).doubleValue();
            return Double.isFinite(number) ? new BigDecimal(value.toString()).toPlainString() : value.toString();
        }
        return String.valueOf(value);
    }

    /** Rejects a {@code teleport: @name} reward whose name is not in the {@code locations:} map. */
    private static void validateLocationRefs(List<RewardLine> rewards, List<RewardSet> randomRewards,
                                             Map<String, LocationSpec> locations, String id) {
        List<RewardLine> all = new ArrayList<>(rewards);
        for (RewardSet set : randomRewards) {
            all.addAll(set.rewards());
        }
        for (RewardLine line : all) {
            if (line.type() != RewardType.TELEPORT) {
                continue;
            }
            TeleportRewardPayload payload = TeleportRewardPayload.parse(line.payload());
            if (payload.kind() == TeleportRewardPayload.Kind.NAMED && !payload.namesAPlaceholder()
                && !locations.containsKey(payload.target())) {
                throw new VoucherParseException("'" + id + "': reward '" + line.payload()
                    + "' references undefined location '" + payload.target() + "'");
            }
        }
    }

    /**
     * Rejects a file whose redeem could teleport more than once: {@code rewards:} holds at most one teleport, and a
     * random set holds one only when {@code rewards:} has none.
     */
    private static void validateOneTeleport(List<RewardLine> rewards, List<RewardSet> randomRewards, String id) {
        long always = teleports(rewards);
        if (always > 1) {
            throw new VoucherParseException("'" + id + "': rewards hold " + always
                + " teleport lines, but a redeem can teleport only once");
        }
        for (int i = 0; i < randomRewards.size(); i++) {
            long random = teleports(randomRewards.get(i).rewards());
            if (random > 1) {
                throw new VoucherParseException("'" + id + "': random-rewards[" + (i + 1) + "] holds " + random
                    + " teleport lines, but a redeem can teleport only once");
            }
            if (random == 1 && always == 1) {
                throw new VoucherParseException("'" + id + "': random-rewards[" + (i + 1) + "] holds a teleport line,"
                    + " but rewards already teleport, and a redeem can teleport only once");
            }
        }
    }

    private static long teleports(List<RewardLine> lines) {
        return lines.stream().filter(line -> line.type() == RewardType.TELEPORT).count();
    }

    /** A use limit: {@code -1} (unlimited, the default) or a positive count. */
    private static int parseLimit(ConfigurationSection section, String key, String id) {
        int value = section.getInt(key, -1);
        if (value == 0 || value < -1) {
            throw new VoucherParseException("voucher '" + id + "': " + key + " must be -1 or at least 1");
        }
        return value;
    }

    /** Validates the optional absolute {@code active-from} gate; a relative duration is rejected. */
    @Nullable
    private static String parseActiveFrom(ConfigurationSection section, String id) {
        String raw = emptyToNull(section.getString("active-from", ""));
        if (raw == null) {
            return null;
        }
        if (Expiry.isRelative(raw)) {
            throw new VoucherParseException("'" + id + "': active-from '" + raw
                + "' must be an absolute date or instant, not a relative duration");
        }
        try {
            Expiry.resolveStart(raw);
        } catch (IllegalArgumentException ex) {
            throw new VoucherParseException("'" + id + "': " + ex.getMessage(), ex);
        }
        return raw;
    }

    private static VoucherItem parseItem(ConfigurationSection item, String id) {
        String custom = emptyToNull(item.getString("custom", ""));
        if (custom != null && !ItemBuilder.isSerialized(custom)) {
            CustomItemRef ref;
            try {
                ref = CustomItemRef.parse(custom);
            } catch (IllegalArgumentException ex) {
                throw new VoucherParseException("voucher '" + id + "': item.custom " + ex.getMessage(), ex);
            }
            if (!ref.hasKnownProvider()) {
                throw new VoucherParseException("voucher '" + id + "': item.custom names unknown provider '"
                    + ref.providerHint() + "'");
            }
        }
        String material = item.getString("material", "PAPER");
        if (material == null || material.isBlank()) {
            if (custom == null) {
                throw new VoucherParseException("voucher '" + id + "': item.material must not be blank");
            }
            material = "PAPER";
        }
        try {
            Materials.resolve(material);
        } catch (IllegalArgumentException ex) {
            throw new VoucherParseException("voucher '" + id + "': item.material " + ex.getMessage(), ex);
        }
        Integer cmd = item.contains("custom-model-data") ? item.getInt("custom-model-data") : null;
        SkullSpec skull = parseSkull(item.getConfigurationSection("skull"), id);
        Integer damage = item.contains("damage") ? item.getInt("damage") : null;
        ItemTrim trim = parseTrim(item.getConfigurationSection("trim"), id);
        String itemModel = emptyToNull(item.getString("item-model", ""));
        if (itemModel != null && NamespacedKey.fromString(itemModel) == null) {
            throw new VoucherParseException(
                "voucher '" + id + "': item.item-model '" + itemModel + "' is not a valid namespaced key");
        }
        String color = emptyToNull(item.getString("color", ""));
        if (color != null) {
            try {
                Colors.parse(color);
            } catch (IllegalArgumentException ex) {
                throw new VoucherParseException("voucher '" + id + "': item." + ex.getMessage(), ex);
            }
        }
        return new VoucherItem(material, custom, cmd, item.getBoolean("glow", false), skull,
            parseEnchantments(item.getConfigurationSection("enchantments"), id),
            damage, item.getBoolean("unbreakable", false), trim,
            itemModel, item.getBoolean("hide-tooltip", false), color);
    }

    /** The optional {@code trim} block (material + pattern); validated for presence, resolved at build. */
    @Nullable
    private static ItemTrim parseTrim(@Nullable ConfigurationSection section, String id) {
        if (section == null) {
            return null;
        }
        String material = emptyToNull(section.getString("material", ""));
        String pattern = emptyToNull(section.getString("pattern", ""));
        if (material == null || pattern == null) {
            throw new VoucherParseException("voucher '" + id + "': item.trim needs a material and a pattern");
        }
        return new ItemTrim(material.toLowerCase(Locale.ROOT), pattern.toLowerCase(Locale.ROOT));
    }

    /**
     * The optional {@code enchantments} map (key to level). Only the level is validated: keys
     * resolve against the registry, which is unavailable headless, so an unknown key is skipped
     * when the item is built.
     */
    private static Map<String, Integer> parseEnchantments(@Nullable ConfigurationSection section, String id) {
        if (section == null) {
            return Map.of();
        }
        Map<String, Integer> enchantments = new LinkedHashMap<>();
        for (String key : section.getKeys(false)) {
            int level = section.getInt(key, 0);
            if (level < 1) {
                throw new VoucherParseException(
                    "voucher '" + id + "': enchantment '" + key + "' level must be at least 1");
            }
            enchantments.put(key.toLowerCase(Locale.ROOT), level);
        }
        return enchantments;
    }

    @Nullable
    private static SkullSpec parseSkull(@Nullable ConfigurationSection skull, String id) {
        if (skull == null) {
            return null;
        }
        String sourceRaw = skull.getString("source");
        if (sourceRaw == null || sourceRaw.isBlank()) {
            throw new VoucherParseException("voucher '" + id + "': item.skull.source is required");
        }
        try {
            return new SkullSpec(SkullSpec.source(sourceRaw), skull.getString("value", ""));
        } catch (IllegalArgumentException ex) {
            throw new VoucherParseException("voucher '" + id + "': item.skull " + ex.getMessage(), ex);
        }
    }

    @Nullable
    private static String parseExpiry(ConfigurationSection section, String id) {
        String raw = emptyToNull(section.getString("expiry", ""));
        if (raw != null) {
            try {
                Expiry.resolve(raw, Instant.now());
            } catch (IllegalArgumentException ex) {
                throw new VoucherParseException("voucher '" + id + "': expiry " + ex.getMessage(), ex);
            }
        }
        return raw;
    }

    /**
     * Parses the {@code rewards} list. An empty entry is skipped. An entry that is not text, such as an unquoted
     * {@code - heal: full} that YAML reads as a mapping, fails the file.
     */
    private static List<RewardLine> parseRewards(ConfigurationSection section, String id) {
        Object raw = section.get("rewards");
        if (raw == null) {
            return List.of();
        }
        if (!(raw instanceof List<?> lines)) {
            throw new VoucherParseException("voucher '" + id + "': rewards must be a list of reward lines");
        }
        List<RewardLine> rewards = new ArrayList<>(lines.size());
        int index = 0;
        for (Object line : lines) {
            index++;
            if (line == null) {
                continue;
            }
            try {
                rewards.add(rewardLine(line, index));
            } catch (IllegalArgumentException ex) {
                throw new VoucherParseException("voucher '" + id + "': " + ex.getMessage(), ex);
            }
        }
        return rewards;
    }

    /**
     * Parses one entry of a rewards list, the {@code index}th counting from 1.
     *
     * @throws IllegalArgumentException when the entry is not text or not a valid reward line
     */
    private static RewardLine rewardLine(Object entry, int index) {
        if (entry instanceof Map<?, ?> map) {
            String type = map.size() == 1 && map.keySet().iterator().next() instanceof String key
                ? " (" + key + ")" : "";
            throw new IllegalArgumentException("rewards[" + index + "]" + type + " is not in quotes, so YAML reads"
                + " it as a mapping; put the whole line in quotes, exactly as written, as in - \"heal: full\"");
        }
        if (entry instanceof List<?>) {
            throw new IllegalArgumentException("rewards[" + index + "] is a list, not a reward line");
        }
        return RewardLineParser.parse(String.valueOf(entry));
    }

    private static List<RewardSet> parseRandomRewards(ConfigurationSection section, String id) {
        List<Map<?, ?>> raw = section.getMapList("random-rewards");
        if (raw.isEmpty()) {
            return List.of();
        }
        List<RewardSet> sets = new ArrayList<>(raw.size());
        int index = 0;
        double totalWeight = 0;
        for (Map<?, ?> entry : raw) {
            index++;
            Object weightValue = entry.get("weight");
            double weight = weightValue instanceof Number number ? number.doubleValue() : 1.0;
            if (!(weight > 0) || Double.isInfinite(weight)) {
                throw new VoucherParseException("voucher '" + id + "': random-rewards[" + index
                    + "].weight must be a positive finite number");
            }
            totalWeight += weight;
            if (Double.isInfinite(totalWeight)) {
                throw new VoucherParseException("voucher '" + id + "': the random-rewards weights add up to a"
                    + " number too large to hold; use smaller weights");
            }
            Object rewardsValue = entry.get("rewards");
            if (!(rewardsValue instanceof List<?> rewardList) || rewardList.isEmpty()) {
                throw new VoucherParseException("voucher '" + id + "': random-rewards[" + index
                    + "].rewards must be a non-empty list");
            }
            List<RewardLine> lines = new ArrayList<>(rewardList.size());
            int lineIndex = 0;
            for (Object rewardLine : rewardList) {
                lineIndex++;
                if (rewardLine == null) {
                    continue;
                }
                try {
                    lines.add(rewardLine(rewardLine, lineIndex));
                } catch (IllegalArgumentException ex) {
                    throw new VoucherParseException("voucher '" + id + "': random-rewards[" + index
                        + "]: " + ex.getMessage(), ex);
                }
            }
            if (lines.isEmpty()) {
                throw new VoucherParseException("voucher '" + id + "': random-rewards[" + index
                    + "].rewards must be a non-empty list");
            }
            sets.add(new RewardSet(weight, lines));
        }
        return sets;
    }

    private static List<Map<String, Object>> parseConditions(ConfigurationSection section, String id) {
        List<Map<?, ?>> raw = section.getMapList("conditions");
        if (raw.isEmpty()) {
            return List.of();
        }
        List<Map<String, Object>> conditions = new ArrayList<>(raw.size());
        int index = 0;
        for (Map<?, ?> entry : raw) {
            index++;
            Map<String, Object> condition = new LinkedHashMap<>();
            for (Map.Entry<?, ?> field : entry.entrySet()) {
                condition.put(String.valueOf(field.getKey()), field.getValue());
            }
            Object type = condition.get("type");
            if (!(type instanceof String typeName) || typeName.isBlank()) {
                throw new VoucherParseException("voucher '" + id + "': conditions[" + index
                    + "] is missing a 'type'");
            }
            conditions.add(condition);
        }
        return conditions;
    }

    @Nullable
    private static String emptyToNull(@Nullable String value) {
        return value == null || value.isBlank() ? null : value;
    }
}

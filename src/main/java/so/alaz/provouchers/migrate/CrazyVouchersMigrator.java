package so.alaz.provouchers.migrate;

import org.bukkit.Color;
import org.bukkit.DyeColor;
import org.bukkit.FireworkEffect;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.InvalidConfigurationException;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.configuration.file.YamlConstructor;
import org.bukkit.configuration.serialization.ConfigurationSerialization;
import org.jetbrains.annotations.Nullable;
import org.yaml.snakeyaml.LoaderOptions;
import org.yaml.snakeyaml.Yaml;
import org.yaml.snakeyaml.nodes.AnchorNode;
import org.yaml.snakeyaml.nodes.MappingNode;
import org.yaml.snakeyaml.nodes.Node;
import org.yaml.snakeyaml.nodes.NodeTuple;
import org.yaml.snakeyaml.nodes.ScalarNode;
import org.yaml.snakeyaml.nodes.SequenceNode;
import org.yaml.snakeyaml.nodes.Tag;
import so.alaz.provouchers.platform.ItemBuilder;
import so.alaz.provouchers.util.LegacyText;
import so.alaz.provouchers.voucher.VoucherRegistry;

import java.io.File;
import java.io.IOException;
import java.io.StringReader;
import java.net.MalformedURLException;
import java.net.URI;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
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
 * entries of the other layout are reported as skipped.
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

    /**
     * Why the import leaves out a key that is empty or ends in a dot, which Bukkit, reading each file for it with
     * keys split at dots, does not read as written.
     */
    private static final String UNREAD_KEY = "the import cannot read a key that is empty or ends in a dot";

    /** A number and the whitespace after it at the start of a command, the form of the older inline weight. */
    private static final Pattern LEADING_NUMBER = Pattern.compile("^\\d+(\\.\\d+)?\\s+");

    /** The CrazyVouchers argument token, which a code's command and message lines get the code for. */
    private static final Pattern ARGUMENT = Pattern.compile("{arg}", Pattern.LITERAL);

    /** The CrazyVouchers tokens that the import does not convert and ProVouchers does not fill. */
    private static final List<String> UNFILLED_TOKENS =
        List.of("{world}", "{x}", "{y}", "{z}", "{prefix}", "{permission}");

    /** The custom-item plugins Fusion builds items of, as {@code plugin@id} names them. */
    private static final Set<String> ITEM_PLUGINS = Set.of("craftengine", "itemsadder", "oraxen", "nexo", "hmcwraps");

    /** The plugins of {@link #ITEM_PLUGINS} that ProVouchers builds items of, as the provider of {@code custom}. */
    private static final Set<String> PROVOUCHERS_ITEM_PLUGINS = Set.of("itemsadder", "oraxen", "nexo");

    /**
     * The custom-item plugins Fusion asks, in this order and by plugin name, for an item id without an {@code @}. It
     * asks only the first one that is enabled, and builds the id as a vanilla item when that plugin has no such item.
     */
    private static final List<String> PROBED_ITEM_PLUGINS =
        List.of("CraftEngine", "ItemsAdder", "Oraxen", "Nexo", "HMCWraps");

    /** The keys of the enchantments of Minecraft 26.1 to 26.4.1, without their namespace. */
    private static final Set<String> MINECRAFT_ENCHANTMENTS = Set.of(
        "aqua_affinity", "bane_of_arthropods", "binding_curse", "blast_protection", "breach", "channeling", "density",
        "depth_strider", "efficiency", "feather_falling", "fire_aspect", "fire_protection", "flame", "fortune",
        "frost_walker", "impaling", "infinity", "knockback", "looting", "loyalty", "luck_of_the_sea", "lunge", "lure",
        "mending", "multishot", "piercing", "power", "projectile_protection", "protection", "punch", "quick_charge",
        "respiration", "riptide", "sharpness", "silk_touch", "smite", "soul_speed", "sweeping_edge", "swift_sneak",
        "thorns", "unbreaking", "vanishing_curse", "wind_burst");

    /** The ends of the names of the materials whose items can be damaged, beside those {@link #DAMAGEABLE} lists. */
    private static final List<String> DAMAGEABLE_ENDINGS = List.of(
        "_SWORD", "_PICKAXE", "_AXE", "_SHOVEL", "_HOE", "_SPEAR", "_HELMET", "_CHESTPLATE", "_LEGGINGS", "_BOOTS");

    /** The materials whose items can be damaged, beside those {@link #DAMAGEABLE_ENDINGS} names. */
    private static final Set<String> DAMAGEABLE = Set.of("BOW", "CROSSBOW", "TRIDENT", "SHIELD", "ELYTRA",
        "FISHING_ROD", "FLINT_AND_STEEL", "SHEARS", "CARROT_ON_A_STICK", "WARPED_FUNGUS_ON_A_STICK", "BRUSH", "MACE",
        "WOLF_ARMOR");

    /**
     * The materials Fusion colors from a {@code settings.color} or {@code settings.rgb} as ProVouchers colors them from
     * {@code color}. Fusion also gives a shield a base color, which ProVouchers does not, and colors no other item.
     */
    private static final Set<String> COLORED = Set.of("LEATHER_HELMET", "LEATHER_CHESTPLATE", "LEATHER_LEGGINGS",
        "LEATHER_BOOTS", "LEATHER_HORSE_ARMOR", "POTION", "SPLASH_POTION", "LINGERING_POTION", "TIPPED_ARROW");

    /**
     * The materials whose items Paper 26.1.2 to 26.4.1 gives an {@code ArmorMeta}, the only items ProVouchers trims.
     * Fusion puts a trim whose material and pattern the server has on any item.
     */
    private static final Set<String> TRIMMED = Set.of("LEATHER_HELMET", "LEATHER_CHESTPLATE", "LEATHER_LEGGINGS",
        "LEATHER_BOOTS", "CHAINMAIL_HELMET", "CHAINMAIL_CHESTPLATE", "CHAINMAIL_LEGGINGS", "CHAINMAIL_BOOTS",
        "IRON_HELMET", "IRON_CHESTPLATE", "IRON_LEGGINGS", "IRON_BOOTS", "GOLDEN_HELMET", "GOLDEN_CHESTPLATE",
        "GOLDEN_LEGGINGS", "GOLDEN_BOOTS", "DIAMOND_HELMET", "DIAMOND_CHESTPLATE", "DIAMOND_LEGGINGS", "DIAMOND_BOOTS",
        "NETHERITE_HELMET", "NETHERITE_CHESTPLATE", "NETHERITE_LEGGINGS", "NETHERITE_BOOTS", "COPPER_HELMET",
        "COPPER_CHESTPLATE", "COPPER_LEGGINGS", "COPPER_BOOTS", "TURTLE_HELMET", "WOLF_ARMOR");

    /** The items of {@link #TRIMMED}, as a line names them. */
    private static final String TRIMMED_ITEMS = "a helmet, a chestplate, leggings, boots or wolf armor";

    /**
     * The color names Fusion's {@code ColorUtils.getColor} reads, in lowercase, each with its color. It reads a name in
     * any case and gives white for any other text.
     */
    private static final Map<String, Color> FUSION_COLORS = Map.ofEntries(Map.entry("aqua", Color.AQUA),
        Map.entry("black", Color.BLACK), Map.entry("blue", Color.BLUE), Map.entry("fuchsia", Color.FUCHSIA),
        Map.entry("gray", Color.GRAY), Map.entry("green", Color.GREEN), Map.entry("lime", Color.LIME),
        Map.entry("maroon", Color.MAROON), Map.entry("navy", Color.NAVY), Map.entry("olive", Color.OLIVE),
        Map.entry("orange", Color.ORANGE), Map.entry("purple", Color.PURPLE), Map.entry("red", Color.RED),
        Map.entry("silver", Color.SILVER), Map.entry("teal", Color.TEAL), Map.entry("yellow", Color.YELLOW));

    /**
     * The materials whose items glow by default in Minecraft 26.1 to 26.4.1, from a glint override that Fusion can
     * remove and ProVouchers cannot.
     */
    private static final Set<String> DEFAULT_GLINT = Set.of("NETHER_STAR", "ENCHANTED_BOOK", "ENCHANTED_GOLDEN_APPLE",
        "EXPERIENCE_BOTTLE", "WRITTEN_BOOK", "END_CRYSTAL", "DEBUG_STICK");

    /** The versions of Minecraft whose data components the import knows, in their order. */
    private static final List<String> COMPONENT_VERSIONS = List.of("26.1", "26.2", "26.3", "26.4");

    /** The ids of the data components of every version of {@link #COMPONENT_VERSIONS}, without their namespace. */
    private static final Set<String> DATA_COMPONENTS = Set.of(
        "additional_trade_cost", "attack_range", "attribute_modifiers", "axolotl/variant", "banner_patterns",
        "base_color", "bees", "block_entity_data", "block_state", "blocks_attacks", "break_sound", "bucket_entity_data",
        "bundle_contents", "can_break", "can_place_on", "cat/collar", "cat/sound_variant", "cat/variant",
        "charged_projectiles", "chicken/sound_variant", "chicken/variant", "consumable", "container", "container_loot",
        "cow/sound_variant", "cow/variant", "creative_slot_lock", "custom_data", "custom_model_data", "custom_name",
        "damage", "damage_resistant", "damage_type", "death_protection", "debug_stick_state", "dye", "dyed_color",
        "enchantable", "enchantment_glint_override", "enchantments", "entity_data", "equippable", "firework_explosion",
        "fireworks", "food", "fox/variant", "frog/variant", "glider", "horse/variant", "instrument",
        "intangible_projectile", "item_model", "item_name", "jukebox_playable", "kinetic_weapon", "llama/variant",
        "lock", "lodestone_tracker", "lore", "map_decorations", "map_id", "map_post_processing", "max_damage",
        "max_stack_size", "minimum_attack_charge", "mooshroom/variant", "note_block_sound", "ominous_bottle_amplifier",
        "painting/variant", "parrot/variant", "piercing_weapon", "pig/sound_variant", "pig/variant", "pot_decorations",
        "potion_contents", "potion_duration_scale", "profile", "provides_banner_patterns", "provides_trim_material",
        "rabbit/variant", "rarity", "recipes", "repair_cost", "repairable", "salmon/size", "sheep/color",
        "shulker/color", "stored_enchantments", "suspicious_stew_effects", "tool", "tooltip_display", "tooltip_style",
        "trim", "tropical_fish/base_color", "tropical_fish/pattern", "tropical_fish/pattern_color", "unbreakable",
        "use_cooldown", "use_effects", "use_remainder", "villager/variant", "weapon", "wolf/collar",
        "wolf/sound_variant", "wolf/variant", "writable_book_content", "written_book_content",
        "zombie_nautilus/variant");

    /**
     * The ids of the data components of only some versions of {@link #COMPONENT_VERSIONS}, without their namespace,
     * by those versions.
     */
    private static final Map<String, List<String>> VERSIONED_COMPONENTS = Map.ofEntries(
        Map.entry("map_color", List.of("26.1", "26.2")), Map.entry("swing_animation", List.of("26.1", "26.2")),
        Map.entry("sulfur_cube_content", List.of("26.2", "26.3", "26.4")),
        Map.entry("attack_animation", List.of("26.3", "26.4")), Map.entry("block_transformer", List.of("26.3", "26.4")),
        Map.entry("brewing_fuel", List.of("26.3", "26.4")), Map.entry("compostable", List.of("26.3", "26.4")),
        Map.entry("cooking_fuel", List.of("26.3", "26.4")), Map.entry("cushion/color", List.of("26.3", "26.4")),
        Map.entry("interact_animation", List.of("26.3", "26.4")), Map.entry("mob_visibility", List.of("26.3", "26.4")),
        Map.entry("provides_pottery_pattern", List.of("26.3", "26.4")),
        Map.entry("sign_text_back", List.of("26.3", "26.4")), Map.entry("sign_text_front", List.of("26.3", "26.4")),
        Map.entry("villager_food", List.of("26.3", "26.4")), Map.entry("waxed", List.of("26.3", "26.4")),
        Map.entry("dispense_behavior", List.of("26.4")));

    /** Why Fusion throws on an item model of a namespace and a key. */
    private static final String MODEL_KEY_FAILS = " is not a namespaced key, whose namespace holds only a-z, 0-9, ., _"
        + " and - and whose key holds only those and /";

    /** Why a reward that is an enchanted book with enchantments is held. */
    private static final String STORED_ENCHANTMENTS = "CrazyVouchers gives an enchanted_book its enchantments as"
        + " stored enchantments, which an anvil applies, while ProVouchers gives them as enchantments of the book"
        + " itself, which an anvil does not apply";

    /**
     * A key of the {@code minecraft} namespace. Fusion makes every item, sound, enchantment and trim id without a colon
     * into one, and fails on an id with any other character.
     */
    private static final Pattern MINECRAFT_KEY = Pattern.compile("[a-z0-9/._-]+");

    /** The namespace of a namespaced key. */
    private static final Pattern KEY_NAMESPACE = Pattern.compile("[a-z0-9._-]+");

    /** The address Fusion puts before a player head's texture that does not start with it. */
    private static final String TEXTURE_URL = "https://textures.minecraft.net/texture/";

    /** A name a Minecraft account can have. */
    private static final Pattern PLAYER_NAME = Pattern.compile("[A-Za-z0-9_]{1,16}");

    /** The key of a converted reward item that holds the amount of its reward line, removed before it is written. */
    private static final String AMOUNT = "__amount";

    /** The end of a line for a head that CrazyVouchers and the import both show with no skin. */
    private static final String NO_SKIN = ", so CrazyVouchers shows the head with no skin, and so does the import";

    /** The start of the end of every reason that CrazyVouchers fails to load a definition, before its kind. */
    private static final String LOAD_FAILS = "CrazyVouchers fails to load this ";

    /**
     * The line of a run of the {@code MULTIPLE} layout that holds a definition for a {@link #LOAD_FAILS} reason:
     * CrazyVouchers 6.0.2 catches no error of a file there, so one escapes its enabling and its reload.
     */
    private static final String UNCAUGHT_LOAD_FAILURE = "CrazyVouchers 6.0.2 stops at the first file of its vouchers"
        + " or codes folder that it fails to load, so if it fails to load a definition held for review here, the"
        + " server disables CrazyVouchers at startup, and a reload loads no file after that one";

    /** Why {@link #read} refuses a file in which an alias reaches a value that CrazyVouchers cannot read again. */
    private static final String USED_AGAIN = "a value in it other than an empty section is used again through an alias";

    /** Why {@link #read} refuses a file with a {@code <<} merge key. */
    private static final String MERGE_KEY = "it has a << merge key";

    /** Why {@link #read} refuses a file with a key that YAML reads as null. */
    private static final String NULL_KEY = "it has a key that YAML reads as null, such as ~ or null";

    /** Why {@link #read} refuses a file with a sequence tagged {@code !!omap} or {@code !!pairs} that has an entry. */
    private static final String PAIRS = "it has a list tagged !!omap or !!pairs that is not empty";

    /** Why {@link #read} refuses a file whose bytes are not valid UTF-8. */
    private static final String NOT_UTF8 = "it is not valid UTF-8";

    /** Why Fusion throws on a damage below -1: it sets that damage on the item, and Paper refuses one below 0. */
    private static final String NEGATIVE_DAMAGE = " is below 0, which Paper refuses as the damage of an item";

    /**
     * The end of a text after "if that item is", for a color on an item whose material the import does not know: Fusion
     * replaces the potion contents of a potion or tipped arrow, its potion type, effects and custom potion name
     * included, with only the color it reads, if any, while ProVouchers sets only the color.
     */
    private static final String POTION_CONTENTS = "a potion or tipped arrow, CrazyVouchers drops its potion type,"
        + " effects and custom potion name, which ProVouchers keeps";

    /**
     * {@link #POTION_CONTENTS} for a color Fusion reads as no color: the potion contents it sets then hold no color, so
     * the color of the item goes too.
     */
    private static final String POTION_CONTENTS_AND_COLOR = "a potion or tipped arrow, CrazyVouchers drops its potion"
        + " type, effects, custom potion name and color, which ProVouchers keeps";

    /** Why Fusion throws on a key it looks up in a registry of the server. */
    private static final String KEY_FAILS =
        "is not a key as CrazyVouchers 6.0.2 reads one, of a-z, 0-9, /, ., _ and - with no namespace";

    /** Why Fusion throws on an enchantment name without a colon, which it reads as a key of the minecraft namespace. */
    private static final String ENCHANTMENT_KEY_FAILS =
        "is not a key as CrazyVouchers 6.0.2 reads one, of a-z, 0-9, /, ., _ and -";

    /** The keys of a keyed {@code items} entry the import converts or reports with a line of its own. */
    private static final List<String> KEYED_ITEM_HANDLED = List.of(
        "material", "data", "name", "lore", "amount", "enchantments", "custom-model-data", "hide-tool-tip",
        "hide-tooltip-advanced", "item-model.namespace", "item-model.key", "unbreakable-item", "settings.glowing",
        "settings.player", "settings.damage", "settings.skull", "settings.rgb", "settings.color",
        "settings.trim.pattern", "settings.trim.material", "settings.potions", "settings.patterns");

    /** The voucher keys CrazyVouchers reads only in an entry of a keyed {@code items} map. */
    private static final List<String> KEYED_ITEM_SETTINGS = List.of(
        "settings.glowing", "settings.player", "settings.skull", "settings.damage", "settings.trim");

    /**
     * The older enchantment names of an item string that CrazyVouchers reads as another enchantment, matched in
     * uppercase only. Any other name is read in lowercase.
     */
    private static final Map<String, String> LEGACY_ENCHANTMENTS = Map.ofEntries(
        Map.entry("PROTECTION_ENVIRONMENTAL", "protection"), Map.entry("PROTECTION_FIRE", "fire_protection"),
        Map.entry("PROTECTION_FALL", "feather_falling"), Map.entry("PROTECTION_EXPLOSIONS", "blast_protection"),
        Map.entry("PROTECTION_PROJECTILE", "projectile_protection"), Map.entry("OXYGEN", "respiration"),
        Map.entry("WATER_WORKER", "aqua_affinity"), Map.entry("DAMAGE_ALL", "sharpness"),
        Map.entry("DAMAGE_UNDEAD", "smite"), Map.entry("DAMAGE_ARTHROPODS", "bane_of_arthropods"),
        Map.entry("LOOT_BONUS_MOBS", "looting"), Map.entry("SWEEPING_EDGE", "sweeping"),
        Map.entry("DIG_SPEED", "efficiency"), Map.entry("DURABILITY", "unbreaking"),
        Map.entry("LOOT_BONUS_BLOCKS", "fortune"), Map.entry("ARROW_DAMAGE", "power"),
        Map.entry("ARROW_KNOCKBACK", "punch"), Map.entry("ARROW_FIRE", "flame"),
        Map.entry("ARROW_INFINITE", "infinity"), Map.entry("LUCK", "luck_of_the_sea"));

    /** Where one kind of definition lives in each CrazyVouchers layout. */
    private record Layout(String kind, String folder, String folderRoot, String file, String fileRoot) {
    }

    private static final Layout VOUCHERS = new Layout("voucher", "vouchers", "voucher", "vouchers.yml", "vouchers");
    private static final Layout CODES = new Layout("code", "codes", "voucher-code", "codes.yml", "voucher-codes");

    /**
     * What one run reads once: the CrazyVouchers settings that change how definitions convert, the names of the
     * worlds loaded on the server, {@code itemPlugin}, the plugin of {@link #PROBED_ITEM_PLUGINS} that Fusion asks
     * for an item id without an {@code @}, in lowercase, or {@code null} when none is enabled,
     * {@code configUnreadable}, whether {@code config.yml} is a file that could not be read, so the settings are the
     * defaults, and {@code otherFileSystem}, the {@code settings.file-system} of {@code config.yml}, stripped, when it
     * is neither {@code SINGLE} nor {@code MULTIPLE}, or {@code null}.
     */
    private record Context(boolean singleFile, boolean dupeProtection, boolean keyedItems, List<String> worlds,
                           @Nullable String itemPlugin, boolean configUnreadable, @Nullable String otherFileSystem) {
    }

    /**
     * One CrazyVouchers definition: its ProVouchers id, where it was read, its section, the same section read with
     * each key kept whole, which is {@code section} itself when that read finds no such section, and a hold reason
     * for each key in it whose value is not null and that the read of its file leaves out.
     */
    private record Definition(String id, String source, ConfigurationSection section,
                              ConfigurationSection keysWhole, List<String> unread) {
    }

    /**
     * A key that {@link #read} leaves out: the path of the section it is in, its parts joined by the path separator
     * of the read, and the key.
     */
    private record UnreadKey(String section, String key) {
    }

    /** Writes an imported definition to its file. */
    @FunctionalInterface
    interface Saver {
        void save(YamlConfiguration out, File target) throws IOException;
    }

    private final File sourceDir;
    private final File vouchersDir;
    private final File codesDir;
    private final VoucherRegistry registry;
    private final Supplier<? extends Collection<String>> worlds;
    private final Predicate<String> pluginEnabled;
    private final Saver saver;

    /**
     * @param dataFolder    the ProVouchers data folder, whose sibling {@code CrazyVouchers} folder is the source
     * @param registry      the loaded definitions, whose ids and codes are never overwritten
     * @param worlds        the names of the worlds loaded on the server, read once at the start of each run
     * @param pluginEnabled whether the plugin of a name is enabled on the server, asked at the start of each run
     */
    public CrazyVouchersMigrator(File dataFolder, VoucherRegistry registry,
                                 Supplier<? extends Collection<String>> worlds, Predicate<String> pluginEnabled) {
        this(dataFolder, registry, worlds, pluginEnabled, YamlConfiguration::save);
    }

    /**
     * As {@link #CrazyVouchersMigrator(File, VoucherRegistry, Supplier, Predicate)}, writing each file with
     * {@code saver}.
     */
    CrazyVouchersMigrator(File dataFolder, VoucherRegistry registry, Supplier<? extends Collection<String>> worlds,
                          Predicate<String> pluginEnabled, Saver saver) {
        this.sourceDir = new File(dataFolder.getParentFile(), "CrazyVouchers");
        this.vouchersDir = new File(dataFolder, "vouchers");
        this.codesDir = new File(dataFolder, "codes");
        this.registry = registry;
        this.worlds = worlds;
        this.pluginEnabled = pluginEnabled;
        this.saver = saver;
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
        List<String> unreadable = new ArrayList<>();
        for (Definition entry : readActive(VOUCHERS, context.singleFile(), skipped, unreadable)) {
            if (firstWithId(VOUCHERS, entry, sources, skipped)) {
                importVoucher(entry, context, imported, held, skipped, warnings);
            }
        }
        for (Definition entry : readActive(CODES, context.singleFile(), skipped, unreadable)) {
            if (firstWithId(CODES, entry, sources, skipped)) {
                importCode(entry, context, imported, held, skipped, warnings);
            }
        }
        listInactive(VOUCHERS, context, skipped);
        listInactive(CODES, context, skipped);

        if (!context.singleFile()
            && warnings.stream().anyMatch(line -> line.startsWith(HELD) && line.contains(LOAD_FAILS))) {
            warnings.add(UNCAUGHT_LOAD_FAILURE);
        }
        List<String> atStartup = context.configUnreadable() ? List.of("config.yml") : unreadable;
        if (!atStartup.isEmpty()) {
            warnings.add(startupReadFailure(atStartup));
        }
        warnings.addAll(CLOSING_LINES);
        return new MigrationReport(imported, held, skipped, warnings);
    }

    /**
     * The line of a run in which the import could not read {@code files}, each named from the CrazyVouchers folder:
     * {@code config.yml} alone, or files of the layout the import read. CrazyVouchers 6.0.2 reads {@code config.yml}
     * and each file of the layout it selects at startup, with no catch for a file it cannot read.
     */
    private static String startupReadFailure(List<String> files) {
        return "CrazyVouchers 6.0.2 reads config.yml and each file of its active layout at startup and stops at one it"
            + " cannot read, so if it cannot read " + (files.size() == 1 ? files.getFirst() : "one of " + listed(files))
            + " either, the server disables CrazyVouchers at startup and none of the vouchers and codes imported here"
            + " work in it";
    }

    /**
     * Reads {@code CrazyVouchers/config.yml} as CrazyVouchers does, with its defaults when the file is missing or
     * cannot be read, the loaded worlds, and the custom-item plugin Fusion asks for a bare item id. A key that
     * {@link #read} leaves out is none that CrazyVouchers reads these settings from. An unreadable file, and a
     * {@code settings.file-system} other than {@code SINGLE} or {@code MULTIPLE}, add a line to {@code warnings}.
     */
    private Context readContext(List<String> warnings) {
        YamlConfiguration config = new YamlConfiguration();
        File file = new File(sourceDir, "config.yml");
        boolean unreadable = false;
        if (file.isFile()) {
            try {
                config = load(file);
            } catch (IOException | InvalidConfigurationException ex) {
                unreadable = true;
                warnings.add("CrazyVouchers/config.yml could not be read as YAML (" + firstLine(ex) + "), so the"
                    + " import used its defaults: settings.file-system MULTIPLE, and settings.dupe-protection.enabled"
                    + " and root.use-different-items-layout off");
            }
        }
        String fileSystem = config.getString("settings.file-system", "MULTIPLE").strip();
        boolean singleFile = fileSystem.equalsIgnoreCase("SINGLE");
        String otherFileSystem = null;
        if (!singleFile && !fileSystem.equalsIgnoreCase("MULTIPLE")) {
            otherFileSystem = fileSystem;
            warnings.add("CrazyVouchers/config.yml sets settings.file-system to '" + fileSystem + "', which is neither"
                + " SINGLE nor MULTIPLE, so the import read the vouchers and codes folders, as for MULTIPLE");
        }
        String itemPlugin = PROBED_ITEM_PLUGINS.stream().filter(pluginEnabled).findFirst()
            .map(name -> name.toLowerCase(Locale.ROOT)).orElse(null);
        return new Context(singleFile, isOn(config, "settings.dupe-protection.enabled"),
            isOn(config, "root.use-different-items-layout"), List.copyOf(worlds.get()), itemPlugin, unreadable,
            otherFileSystem);
    }

    /**
     * The definitions of the layout CrazyVouchers loads. Each file that cannot be read, is empty or has no root
     * section, each file of a folder whose name ends in {@code .yml} in another case, and each entry of a single file
     * whose value is not null and that is not a section or that {@link #read} leaves out, adds a line to
     * {@code skipped}. Each file that cannot be read is also added to {@code unreadable}, named as in its line. The
     * entries of a single file are its keys kept whole, as CrazyVouchers reads them, so an entry whose name holds a
     * dot, such as {@code vip.rank}, is one definition, and each entry is read from its own keys alone.
     */
    private List<Definition> readActive(Layout layout, boolean singleFile, List<String> skipped,
                                        List<String> unreadable) {
        List<Definition> entries = new ArrayList<>();
        if (singleFile) {
            File file = new File(sourceDir, layout.file());
            List<UnreadKey> unread = new ArrayList<>();
            ConfigurationSection root =
                file.isFile() ? root(file, layout.file(), layout.fileRoot(), skipped, unreadable, unread) : null;
            if (root != null) {
                List<UnreadKey> unreadWhole = new ArrayList<>();
                ConfigurationSection wholeRoot = keysWhole(file, layout.fileRoot(), unreadWhole);
                for (UnreadKey key : unread) {
                    if (key.section().equals(root.getCurrentPath())) {
                        skipped.add(layout.file() + " entry '" + key.key() + "': not imported, since " + UNREAD_KEY);
                    }
                }
                for (String name : (wholeRoot == null ? root : wholeRoot).getKeys(false)) {
                    String source = layout.file() + " entry '" + name + "'";
                    ConfigurationSection whole = wholeRoot == null ? null : wholeRoot.getConfigurationSection(name);
                    // The split read merges entries whose names are the same up to a dot, such as vip and vip.options.
                    ConfigurationSection section = wholeRoot == null
                        ? root.getConfigurationSection(name)
                        : whole == null ? null : splitAtDots(whole, root.getCurrentPath() + "." + name);
                    if (section == null) {
                        skipped.add(source + ": not imported, since it is not a section");
                    } else {
                        entries.add(new Definition(sanitizeId(name), source, section, whole == null ? section : whole,
                            whole == null ? unreadIn(section, unread, '.') : unreadIn(whole, unreadWhole, WHOLE_KEYS)));
                    }
                }
            }
        } else {
            File folder = new File(sourceDir, layout.folder());
            for (File file : yamlFiles(folder)) {
                String source = layout.folder() + "/" + file.getName();
                List<UnreadKey> unread = new ArrayList<>();
                ConfigurationSection section = root(file, source, layout.folderRoot(), skipped, unreadable, unread);
                if (section != null) {
                    ConfigurationSection whole = keysWhole(file, layout.folderRoot());
                    entries.add(new Definition(sanitizeId(baseName(file)), source, section,
                        whole == null ? section : whole, unreadIn(section, unread, '.')));
                }
            }
            for (File file : otherCaseYamlFiles(folder)) {
                skipped.add(layout.folder() + "/" + file.getName() + ": not imported, since CrazyVouchers loads only"
                    + " files whose names end in .yml in lowercase");
            }
        }
        return entries;
    }

    /**
     * Adds a line to {@code skipped} for each definition of the layout CrazyVouchers does not load, or, when
     * {@code config.yml} could not be read or its {@code settings.file-system} is neither {@code SINGLE} nor
     * {@code MULTIPLE}, of the layout the import did not read. A file of that layout that cannot be read gets one
     * line in place of a line for each of its definitions. The definitions of a single file are its keys kept whole,
     * as in {@link #readActive}.
     */
    private void listInactive(Layout layout, Context context, List<String> skipped) {
        boolean singleFile = context.singleFile();
        String reason = singleFile
            ? " is inactive, since settings.file-system in CrazyVouchers/config.yml is SINGLE, so CrazyVouchers loads"
                + " only " + layout.file()
            : context.configUnreadable()
            ? " is not imported, since CrazyVouchers/config.yml could not be read, so the import read only the "
                + layout.folder() + " folder, as for MULTIPLE"
            : context.otherFileSystem() != null
            ? " is not imported, since settings.file-system in CrazyVouchers/config.yml is '"
                + context.otherFileSystem() + "', which is neither SINGLE nor MULTIPLE, so the import read only the "
                + layout.folder() + " folder, as for MULTIPLE"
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
        List<UnreadKey> unread = new ArrayList<>();
        ConfigurationSection root;
        try {
            root = read(file, '.', unread).getConfigurationSection(layout.fileRoot());
        } catch (IOException | InvalidConfigurationException ex) {
            root = null;
        }
        if (root == null) {
            skipped.add(layout.file() + reason);
            return;
        }
        ConfigurationSection wholeRoot = keysWhole(file, layout.fileRoot());
        for (String name : (wholeRoot == null ? root : wholeRoot).getKeys(false)) {
            skipped.add(layout.kind() + " " + sanitizeId(name) + ": " + layout.file() + reason);
        }
        for (UnreadKey key : unread) {
            if (key.section().equals(root.getCurrentPath())) {
                skipped.add(layout.file() + " entry '" + key.key() + "'" + reason);
            }
        }
    }

    /**
     * The {@code key} section of {@code file}, or {@code null} after adding a line to {@code skipped} that names
     * {@code source}, says why it has none and names each key at the top of the file whose value is not null and
     * that {@link #read} leaves out. When the file cannot be read, {@code source} is also added to
     * {@code unreadable}. Each key of the file whose value is not null and that {@link #read} leaves out is added to
     * {@code unread}.
     */
    @Nullable
    private static ConfigurationSection root(File file, String source, String key, List<String> skipped,
                                             List<String> unreadable, List<UnreadKey> unread) {
        YamlConfiguration yaml;
        try {
            yaml = read(file, '.', unread);
        } catch (IOException | InvalidConfigurationException ex) {
            skipped.add(source + ": not imported, since it could not be read as YAML (" + firstLine(ex) + ")");
            unreadable.add(source);
            return null;
        }
        List<String> rootKeys = unread.stream().filter(left -> left.section().isEmpty())
            .map(left -> "'" + left.key() + "'").toList();
        if (yaml.getKeys(false).isEmpty() && rootKeys.isEmpty()) {
            skipped.add(source + ": not imported, since it is empty");
            return null;
        }
        ConfigurationSection section = yaml.getConfigurationSection(key);
        if (section == null) {
            skipped.add(source + ": not imported, since it has no " + key + ": section" + (rootKeys.isEmpty() ? ""
                : "; " + (rootKeys.size() == 1 ? "its key " + rootKeys.getFirst() + " is" : "its keys "
                    + listed(rootKeys) + " are") + " not read, since " + UNREAD_KEY));
        }
        return section;
    }

    /** {@code file} as a YAML configuration, which splits a key at each dot into nested sections, as {@link #read}. */
    private static YamlConfiguration load(File file) throws IOException, InvalidConfigurationException {
        return read(file, '.', new ArrayList<>());
    }

    /**
     * {@code file} as a YAML configuration, which splits a key at each {@code separator} into nested sections. A file
     * that the YAML reader of CrazyVouchers 6.0.2 fails on for an alias, a {@code <<} merge key, a key that YAML reads
     * as null or a sequence tagged {@code !!omap} or {@code !!pairs} that is not empty, as {@link #unloadable} finds,
     * for more than 50 aliases to mappings and sequences or a node inside more than 50 mappings and sequences, the top
     * level included, or for bytes that are not valid UTF-8, is refused with an {@link InvalidConfigurationException}.
     * When the file has a key that is empty or ends in a dot or in {@code separator}, the file is read as Bukkit reads
     * it but without each such key, and each such key whose value is not null is added to {@code unread}. Bukkit,
     * splitting keys at dots, reads such a key made only of dots, such as {@code .}, as the key {@code ''}, and throws
     * an {@link IllegalArgumentException} on any other such key with a value. Any other unchecked exception of the
     * read, and a {@link StackOverflowError}, is thrown as the cause of an {@link InvalidConfigurationException}.
     */
    private static YamlConfiguration read(File file, char separator, List<UnreadKey> unread)
        throws IOException, InvalidConfigurationException {
        // The alias and nesting limits stay at the SnakeYAML defaults, as in the YAML reader of CrazyVouchers 6.0.2.
        LoaderOptions options = new LoaderOptions();
        options.setCodePointLimit(Integer.MAX_VALUE);
        options.setProcessComments(true);
        String contents;
        try {
            contents = StandardCharsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT)
                .decode(ByteBuffer.wrap(Files.readAllBytes(file.toPath()))).toString();
        } catch (CharacterCodingException ex) {
            throw new InvalidConfigurationException(NOT_UTF8);
        }
        Node root;
        try {
            root = new Yaml(options).compose(new StringReader(contents));
            String reason = root == null ? null : unloadable(root, Collections.newSetFromMap(new IdentityHashMap<>()),
                Collections.newSetFromMap(new IdentityHashMap<>()), Collections.newSetFromMap(new IdentityHashMap<>()));
            if (reason != null) {
                throw new InvalidConfigurationException(reason);
            }
        } catch (RuntimeException | StackOverflowError ex) {
            throw new InvalidConfigurationException(ex);
        }
        YamlConfiguration loaded = new YamlConfiguration();
        loaded.options().pathSeparator(separator);
        try {
            loaded.load(file);
        } catch (IllegalArgumentException ex) {
            loaded = null;
        } catch (RuntimeException | StackOverflowError ex) {
            throw new InvalidConfigurationException(ex);
        }
        YamlConstructor constructor = new YamlConstructor(options);
        YamlConfiguration yaml = new YamlConfiguration();
        yaml.options().pathSeparator(separator);
        List<UnreadKey> found = new ArrayList<>();
        boolean leftOut = false;
        try {
            if (root instanceof MappingNode mapping) {
                leftOut = fill(constructor, mapping, yaml, separator, found);
            } else if (root != null) {
                throw new InvalidConfigurationException("Top level is not a Map.");
            }
        } catch (RuntimeException | StackOverflowError ex) {
            throw new InvalidConfigurationException(ex);
        }
        if (loaded != null && !leftOut) {
            return loaded;
        }
        unread.addAll(found);
        return yaml;
    }

    /**
     * Why the YAML reader of CrazyVouchers 6.0.2 fails on {@code node} for an alias, a {@code <<} merge key, a key that
     * YAML reads as null or a sequence tagged {@code !!omap} or {@code !!pairs}, or {@code null} when it does not fail
     * for one of these. That reader builds a mapping again each time it reaches it, keeps each other value it builds,
     * and fails on reaching a kept value again, so it fails on a scalar or sequence reached a second time, on a mapping
     * reached again with one anywhere under it, and on a mapping reached from inside itself. It also fails on a
     * {@code <<} merge key, on a key that YAML reads as null, and on a sequence tagged {@code !!omap} or
     * {@code !!pairs} that is not empty. {@code reached} holds the nodes reached so far, {@code walking} the mappings
     * on the path to {@code node}, and {@code mappingsOnly} the mappings reached so far with only mappings under them,
     * each compared by identity.
     */
    @Nullable
    private static String unloadable(Node node, Set<Node> reached, Set<Node> walking, Set<Node> mappingsOnly) {
        Node real = realNode(node);
        if (!(real instanceof MappingNode mapping)) {
            if (!reached.add(real)) {
                return USED_AGAIN;
            }
            if (real instanceof SequenceNode sequence) {
                if ((Tag.OMAP.equals(sequence.getTag()) || Tag.PAIRS.equals(sequence.getTag()))
                    && !sequence.getValue().isEmpty()) {
                    return PAIRS;
                }
                for (Node child : sequence.getValue()) {
                    String reason = unloadable(child, reached, walking, mappingsOnly);
                    if (reason != null) {
                        return reason;
                    }
                }
            }
            return null;
        }
        if (walking.contains(mapping)) {
            return USED_AGAIN;
        }
        if (!reached.add(mapping)) {
            return mappingsOnly.contains(mapping) ? null : USED_AGAIN;
        }
        walking.add(mapping);
        boolean onlyMappings = true;
        for (NodeTuple tuple : mapping.getValue()) {
            if (Tag.MERGE.equals(tuple.getKeyNode().getTag())) {
                return MERGE_KEY;
            }
            if (tuple.getKeyNode() instanceof ScalarNode key && Tag.NULL.equals(key.getTag())) {
                return NULL_KEY;
            }
            for (Node child : List.of(tuple.getKeyNode(), tuple.getValueNode())) {
                String reason = unloadable(child, reached, walking, mappingsOnly);
                if (reason != null) {
                    return reason;
                }
                onlyMappings &= mappingsOnly.contains(realNode(child));
            }
        }
        walking.remove(mapping);
        if (onlyMappings) {
            mappingsOnly.add(mapping);
        }
        return null;
    }

    /** {@code node}, or the node an {@link AnchorNode} stands for. */
    private static Node realNode(Node node) {
        Node real = node;
        while (real instanceof AnchorNode anchor) {
            real = anchor.getRealNode();
        }
        return real;
    }

    /**
     * Puts each key of {@code input} in {@code section} as Bukkit loads a file, but without each key that is empty or
     * ends in a dot or in {@code separator}, the path separator of {@code section}, and returns whether it left out
     * any key. Each key it leaves out whose value is not null is added to {@code unread}.
     */
    private static boolean fill(YamlConstructor constructor, MappingNode input, ConfigurationSection section,
                                char separator, List<UnreadKey> unread) {
        constructor.flattenMapping(input);
        boolean leftOut = false;
        for (NodeTuple tuple : input.getValue()) {
            String key = String.valueOf(constructor.construct(tuple.getKeyNode()));
            Node value = tuple.getValueNode();
            while (value instanceof AnchorNode anchor) {
                value = anchor.getRealNode();
            }
            MappingNode mapping = value instanceof MappingNode node && !serialized(node) ? node : null;
            Object constructed = mapping == null ? constructor.construct(value) : null;
            if (key.isEmpty() || key.endsWith(".") || key.charAt(key.length() - 1) == separator) {
                leftOut = true;
                if (mapping != null || constructed != null) {
                    unread.add(new UnreadKey(section.getCurrentPath(), key));
                }
            } else if (mapping != null) {
                leftOut |= fill(constructor, mapping, section.createSection(key), separator, unread);
            } else {
                section.set(key, constructed);
            }
        }
        return leftOut;
    }

    /** Whether Bukkit loads {@code node} as a serialized object rather than as a section. */
    private static boolean serialized(MappingNode node) {
        return node.getValue().stream().anyMatch(tuple -> tuple.getKeyNode() instanceof ScalarNode key
            && key.getValue().equals(ConfigurationSerialization.SERIALIZED_TYPE_KEY));
    }

    /**
     * A hold reason for each key of {@code unread} inside {@code section}, naming the key and the section it is in
     * relative to {@code section}, its parts joined by dots, for a {@code section} and {@code unread} of one read
     * whose path separator is {@code separator}.
     */
    private static List<String> unreadIn(ConfigurationSection section, List<UnreadKey> unread, char separator) {
        String path = section.getCurrentPath();
        List<String> reasons = new ArrayList<>();
        for (UnreadKey key : unread) {
            if (key.section().equals(path) || key.section().startsWith(path + separator)) {
                String under = key.section().equals(path) ? ""
                    : " under " + key.section().substring(path.length() + 1).replace(separator, '.');
                reasons.add("the key '" + key.key() + "'" + under + " is not imported, since " + UNREAD_KEY);
            }
        }
        return reasons;
    }

    /**
     * The {@code key} section of {@code file} read with each key kept whole, as CrazyVouchers reads a key with a dot,
     * such as {@code tier.gold}, or {@code null} when the file cannot be read or has no such section. The read
     * leaves out the keys that {@link #read} leaves out of a read that splits keys at dots.
     */
    @Nullable
    private static ConfigurationSection keysWhole(File file, String key) {
        return keysWhole(file, key, new ArrayList<>());
    }

    /**
     * As {@link #keysWhole(File, String)}, adding each key the read leaves out whose value is not null to
     * {@code unread}, with the path of its section joined by {@link #WHOLE_KEYS}.
     */
    @Nullable
    private static ConfigurationSection keysWhole(File file, String key, List<UnreadKey> unread) {
        try {
            return read(file, WHOLE_KEYS, unread).getConfigurationSection(key);
        } catch (IOException | InvalidConfigurationException ex) {
            return null;
        }
    }

    /**
     * {@code whole}, a section read with each key kept whole, as a read that splits keys at dots reads its keys, as the
     * section at {@code path} of a configuration of its own.
     */
    private static ConfigurationSection splitAtDots(ConfigurationSection whole, String path) {
        ConfigurationSection section = new YamlConfiguration().createSection(path);
        putSplitAtDots(whole, section);
        return section;
    }

    /** Puts each key of {@code whole} in {@code section} in order, as {@link #fill} puts each key of a file. */
    private static void putSplitAtDots(ConfigurationSection whole, ConfigurationSection section) {
        for (String key : whole.getKeys(false)) {
            Object value = whole.get(key);
            if (value instanceof ConfigurationSection child) {
                putSplitAtDots(child, section.createSection(key));
            } else {
                section.set(key, value);
            }
        }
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
        List<String> holds = new ArrayList<>(entry.unread());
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
        return isOn(section.get(path));
    }

    /** Whether {@code value} is on, as {@link #isOn(ConfigurationSection, String)} reads the value at a path. */
    private static boolean isOn(@Nullable Object value) {
        return switch (value) {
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
        convertAppearance(v, context, out, warnings, holds, id);
        if (isOn(v, "has-argument")) {
            out.put("has-argument", true);
        }
        convertTwoStep(v, out);

        RewardText text = new RewardText(null, false, v, whole);
        List<String> rewards = convertRewards(v, text);
        holdUnloadableItems(v, context, holds, "voucher");
        Map<String, Object> definedItems = convertDefinedItems(v, whole, context, warnings, holds, id, "voucher",
            rewards);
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
        convertEffects(v, out, rewards, warnings, holds, id, "voucher");
        boolean unrecorded = limiterOn && context.dupeProtection();
        applyLimiter(v, out, holds, warnings, id, false, unrecorded);
        if (unrecorded) {
            warnings.add(unrecordedLimiterLine(id, out));
        }
        List<Map<String, Object>> conditions = buildConditions(v, whole, context, warnings, holds, id, false);
        if (!conditions.isEmpty()) {
            out.put("conditions", conditions);
        }

        reportUnmapped(v, warnings, id, VOUCHER_HANDLED);
        warnUnfilledTokens(out, warnings, id, text.filledInCommands());
        warnRemovedPrefix(v, conditions, warnings, id);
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

    /** Adds a reason to {@code holds} when {@code out} has no reward line other than a {@code sound} one. */
    private static void holdWithoutRewards(Map<String, Object> out, List<String> holds) {
        boolean gives = out.containsKey("random-rewards")
            || texts(out.get("rewards")).stream().anyMatch(reward -> !reward.startsWith("sound: "));
        if (!gives) {
            holds.add("no reward was converted, so a redeem would give nothing");
        }
    }

    /**
     * The name, lore and item of a voucher, as CrazyVouchers 6.0.2 builds them. {@code item} is lowercased and defaults
     * to {@code stone}, and a {@code #} in it starts custom model data. A {@code player} or {@code skull} head applies
     * only to a {@code player_head}. A {@code components.hide-tooltip-advanced} that hides a component shows a tooltip
     * that {@code components.hide-tooltip} hid. The {@link #itemColor} of the voucher colors the item as
     * {@link #convertColor} writes it for an item that is not a reward, with the material unknown for an item of a
     * plugin. A {@code display-damage}, read as {@link #wholeNumber} reads it, below -1 fails, since Paper refuses a
     * negative damage. A {@code display-trim} is written as {@link #writesTrim} says. Each {@link #KEYED_ITEM_SETTINGS}
     * key, which CrazyVouchers reads only in an entry of a keyed {@code items} map, adds a line to {@code warnings} and
     * is not imported. What CrazyVouchers fails to load the voucher on adds a reason to {@code holds}.
     */
    private static void convertAppearance(ConfigurationSection v, Context context, Map<String, Object> out,
                                          List<String> warnings, List<String> holds, String id) {
        String name = v.getString("name");
        if (name != null) {
            out.put("display-name", LegacyText.toMiniMessage(name));
        }
        List<String> lore = stringList(v, "lore");
        if (!lore.isEmpty()) {
            out.put("lore", lore.stream().map(LegacyText::toMiniMessage).toList());
        }
        String raw = v.getString("item");
        String item = raw == null ? "stone" : raw.toLowerCase(Locale.ROOT);
        List<String> models = new ArrayList<>();
        ItemId resolved;
        if (item.contains("#")) {
            String[] split = item.split("#");
            if (split.length < 2) {
                resolved = new ItemId.Fails("has nothing after its #");
            } else {
                resolved = split[0].isEmpty() ? new ItemId.Fails("has no item before its #")
                    : itemId(split[0], context.itemPlugin());
                models.add(split[1]);
            }
        } else {
            resolved = itemId(item, context.itemPlugin());
        }
        switch (resolved) {
            case ItemId.Fails fails ->
                holds.add("item '" + raw + "' " + fails.reason() + ", so " + LOAD_FAILS + "voucher");
            case ItemId.Stone stone -> warnings.add(id + ": item '" + raw + "' " + stone.reason()
                + ", so CrazyVouchers shows a stone for it, and so does the import");
            case ItemId.Plugin plugin when !plugin.buildable() -> warnings.add(id + ": item '" + raw + "' is "
                + plugin.described() + ", which ProVouchers cannot show, so the voucher shows "
                + plugin.fallback().toLowerCase(Locale.ROOT) + " instead");
            default -> {
            }
        }
        writeItem(resolved, out, "item.");
        String glowing = v.getString("glowing", "none").toLowerCase(Locale.ROOT);
        if (glowing.equals("add_glow") || glowing.equals("true")) {
            out.put("item.glow", true);
        } else if (glowing.equals("remove_glow") || glowing.equals("false")) {
            removedGlint(resolved, false, "glowing '" + glowing + "'", warnings, id + ": item");
        }
        boolean failed = resolved instanceof ItemId.Fails;
        String player = v.getString("player", "");
        if (!player.isEmpty() && !failed) {
            if (!isPlayerHead(resolved)) {
                holds.add("player '" + player + "' is set while item is not player_head, so " + LOAD_FAILS
                    + "voucher" + (resolved instanceof ItemId.Plugin ? " unless that item is a player head"
                    : ""));
            } else {
                Head head = head(player);
                if (head.skull() != null) {
                    out.put("item.skull", head.skull());
                } else if (head.fails()) {
                    holds.add("player " + head.problem() + ", so " + LOAD_FAILS + "voucher");
                } else {
                    warnings.add(id + ": player " + head.problem() + NO_SKIN);
                }
            }
        }
        String hdb = v.getString("skull", "");
        if (!hdb.isBlank() && !failed) {
            if (isPlayerHead(resolved)) {
                out.put("item.custom", "hdb:" + hdb);
            } else {
                warnings.add(id + ": skull '" + hdb + "' is set while item is not player_head, so CrazyVouchers"
                    + " shows no head for it; not imported");
            }
        }
        int damage = wholeNumber(v.get("display-damage")).orElse(-1);
        if (damage > 0) {
            out.put("item.damage", damage);
        } else if (damage < -1) {
            holds.add("display-damage " + damage + NEGATIVE_DAMAGE + ", so " + LOAD_FAILS + "voucher");
        }
        Trim trim = trim(v.getString("display-trim.pattern", "").toLowerCase(Locale.ROOT),
            v.getString("display-trim.material", "").toLowerCase(Locale.ROOT));
        if (trim.trim() != null && !failed && writesTrim(resolved, false, "display-trim", id, warnings)) {
            out.put("item.trim.material", trim.trim().get("material"));
            out.put("item.trim.pattern", trim.trim().get("pattern"));
        }
        if (trim.failure() != null) {
            holds.add("display-trim: " + trim.failure() + ", so " + LOAD_FAILS + "voucher");
        }
        String namespace = v.getString("components.item-model.namespace", "");
        String key = v.getString("components.item-model.key", "");
        if (!namespace.isEmpty() && !key.isEmpty()) {
            if (KEY_NAMESPACE.matcher(namespace).matches() && MINECRAFT_KEY.matcher(key).matches()) {
                out.put("item.item-model", namespace + ":" + key);
            } else {
                holds.add("components.item-model " + namespace + ":" + key + MODEL_KEY_FAILS
                    + ", so " + LOAD_FAILS + "voucher");
            }
        }
        if (isOn(v, "components.hide-tooltip")
            && keepsHiddenTooltip(componentVersions(v, "components.hide-tooltip-advanced"), "components.hide-tooltip",
                "components.hide-tooltip-advanced", warnings, id)) {
            out.put("item.hide-tooltip", true);
        }
        for (String component : unreadableComponents(v, "components.hide-tooltip-advanced")) {
            holds.add("components.hide-tooltip-advanced '" + component + "' " + KEY_FAILS
                + ", so " + LOAD_FAILS + "voucher");
        }
        String color = itemColor(v);
        if (!color.isEmpty() && !failed) {
            List<String> failures = new ArrayList<>();
            convertColor(color, resolved, false, false, "item.color", out, failures, warnings, id);
            failures.forEach(failure -> holds.add(failure + ", so " + LOAD_FAILS + "voucher"));
        }
        if (v.contains("custom-model-data")) {
            models.add(v.getString("custom-model-data", "-1"));
        }
        modelData(models, out.containsKey("item.item-model"), out.containsKey("item.custom"), out,
            "item.custom-model-data", warnings, id + ": item");
        for (String setting : KEYED_ITEM_SETTINGS) {
            if (v.isSet(setting)) {
                warnings.add(id + ": " + setting + " is read by CrazyVouchers only in an entry of a keyed items map,"
                    + " so it does not change the voucher item; not imported");
            }
        }
    }

    /**
     * How CrazyVouchers 6.0.2 builds an item from an item id through Fusion, with {@code custom-items-plugin} in
     * {@code fusion.yml} left at its default.
     */
    private sealed interface ItemId {

        /** A vanilla item, by the name of its {@link Material}. */
        record Vanilla(String material) implements ItemId {
        }

        /**
         * The item {@code id} of the custom-item plugin {@code plugin}, written {@code plugin@id}, or, when
         * {@code probed}, an id that is no vanilla item, which Fusion asks the first enabled plugin of
         * {@link #PROBED_ITEM_PLUGINS} for. {@code fallback} is the material Fusion builds for {@code id} while the
         * plugin is not installed or has no such item.
         */
        record Plugin(String plugin, String id, String fallback, boolean probed) implements ItemId {

            /** Whether ProVouchers builds items of the plugin. */
            boolean buildable() {
                return PROVOUCHERS_ITEM_PLUGINS.contains(plugin);
            }

            String described() {
                return probed
                    ? "not a vanilla item, so CrazyVouchers reads it as the " + plugin + " item " + id + " while "
                        + plugin + " is enabled"
                    : "the " + plugin + " item " + id;
            }
        }

        /** A stone, which Fusion builds for an id it cannot read as an item, for the reason {@code reason} gives. */
        record Stone(String reason) implements ItemId {
        }

        /** No item, since Fusion throws on the id, for the reason {@code reason} gives. */
        record Fails(String reason) implements ItemId {
        }
    }

    /**
     * The item Fusion builds for {@code value}: {@code plugin@id} names an item of a custom-item plugin, an id without
     * a colon is a key of the minecraft namespace, and an id with a colon is a stone when it is not a namespaced key
     * and fails when it is one, since Fusion then puts the whole id in the minecraft namespace. An id that is not a
     * material is a stone, and an empty id fails. {@code probed} is the plugin Fusion asks first for an id without an
     * {@code @}, or {@code null}: an id it would build as a stone is then an item of that plugin, and one it fails on
     * fails only while that plugin has no such item.
     */
    private static ItemId itemId(String value, @Nullable String probed) {
        if (value.isEmpty()) {
            return new ItemId.Fails("is blank");
        }
        if (value.contains("@")) {
            String[] parts = value.split("@");
            if (parts.length < 2 || parts[1].isBlank()) {
                return new ItemId.Fails("has no item id after the @ that names its plugin");
            }
            if (ITEM_PLUGINS.contains(parts[0])) {
                String fallback =
                    vanillaId(parts[1]) instanceof ItemId.Vanilla(String material) ? material : "STONE";
                return new ItemId.Plugin(parts[0], parts[1], fallback, false);
            }
            return vanillaId(value);
        }
        ItemId vanilla = vanillaId(value);
        return switch (vanilla) {
            case ItemId.Stone _ when probed != null -> new ItemId.Plugin(probed, value, "STONE", true);
            case ItemId.Fails fails when probed != null ->
                new ItemId.Fails(fails.reason() + ", unless " + probed + " has an item of that id");
            default -> vanilla;
        };
    }

    /** The item Fusion builds for {@code value} as a vanilla item id, which is not empty. */
    private static ItemId vanillaId(String value) {
        if (value.contains(":")) {
            return NamespacedKey.fromString(value) == null
                ? new ItemId.Stone("is not a namespaced key")
                : new ItemId.Fails("has a namespace, which CrazyVouchers 6.0.2 cannot read in an item id");
        }
        if (!MINECRAFT_KEY.matcher(value).matches()) {
            return new ItemId.Fails("holds a character other than a-z, 0-9, /, ., _ and -");
        }
        Material material = Material.getMaterial(value.toUpperCase(Locale.ROOT));
        return material == null || material.name().startsWith("LEGACY_")
            ? new ItemId.Stone("is not an item")
            : new ItemId.Vanilla(material.name());
    }

    /**
     * Writes the material of {@code resolved} under {@code prefix} in {@code out}, a stone when Fusion builds no item
     * of its own for it, and {@code custom} for an item of a plugin ProVouchers builds items of.
     */
    private static void writeItem(ItemId resolved, Map<String, Object> out, String prefix) {
        switch (resolved) {
            case ItemId.Vanilla(String material) -> out.put(prefix + "material", material);
            case ItemId.Plugin plugin -> {
                out.put(prefix + "material", plugin.fallback());
                if (plugin.buildable()) {
                    out.put(prefix + "custom", plugin.plugin() + ":" + plugin.id());
                }
            }
            case ItemId.Stone _, ItemId.Fails _ -> out.put(prefix + "material", "STONE");
        }
    }

    private static boolean isPlayerHead(ItemId resolved) {
        return resolved instanceof ItemId.Vanilla(String material) && material.equals("PLAYER_HEAD");
    }

    private static boolean isVanilla(ItemId resolved, String material) {
        return resolved instanceof ItemId.Vanilla(String name) && name.equals(material);
    }

    /**
     * Whether the item Fusion builds for {@code resolved} may take damage: a vanilla item that can be damaged, or an
     * item of a plugin. Fusion sets any damage of any other item to 0.
     */
    private static boolean takesDamage(ItemId resolved) {
        return resolved instanceof ItemId.Plugin
            || resolved instanceof ItemId.Vanilla(String material) && damageable(material);
    }

    /** The id of the vanilla item Fusion builds for {@code resolved}, which is a stone when it builds no other. */
    private static String itemName(ItemId resolved) {
        return resolved instanceof ItemId.Vanilla(String material) ? material.toLowerCase(Locale.ROOT) : "stone";
    }

    /** Whether {@code resolved} is a potion or a tipped arrow, the items Fusion gives potion effects. */
    private static boolean takesPotions(ItemId resolved) {
        return resolved instanceof ItemId.Vanilla(String material) && (material.equals("POTION")
            || material.equals("SPLASH_POTION") || material.equals("LINGERING_POTION")
            || material.equals("TIPPED_ARROW"));
    }

    /** Whether {@code resolved} is a banner or a shield, the items Fusion gives banner patterns. */
    private static boolean takesPatterns(ItemId resolved) {
        return resolved instanceof ItemId.Vanilla(String material)
            && (material.endsWith("_BANNER") || material.equals("SHIELD"));
    }

    private static boolean damageable(String material) {
        return DAMAGEABLE.contains(material) || DAMAGEABLE_ENDINGS.stream().anyMatch(material::endsWith);
    }

    /**
     * Adds a reason to {@code holds}, or else a line to {@code warnings}, for the glow of a reward item that is given
     * no enchantment. ProVouchers makes that glow from a hidden Unbreaking I, while CrazyVouchers sets only the glint.
     * The reason, which starts with {@code heldSubject}, is for a vanilla item that can be damaged: Unbreaking makes
     * it wear more slowly, and on an item that is {@code unbreakable}, the hidden enchantments keep any enchantment an
     * anvil gives it later out of its tooltip. The line starts with {@code lineSubject}. {@code fromData} is whether
     * the item is read from {@code data}, whose material the import does not know.
     */
    private static void glowWithoutEnchantments(ItemId resolved, boolean fromData, boolean unbreakable,
                                                String heldSubject, String lineSubject, List<String> holds,
                                                List<String> warnings) {
        if (!fromData && resolved instanceof ItemId.Vanilla(String material) && damageable(material)) {
            String item = material.toLowerCase(Locale.ROOT);
            holds.add(heldSubject + (unbreakable
                ? ": ProVouchers gives a glowing unbreakable " + item + " a hidden Unbreaking I, which keeps each"
                    + " enchantment an anvil gives it later out of its tooltip, while CrazyVouchers gives it only the"
                    + " glint"
                : ": ProVouchers gives a glowing " + item + " a hidden Unbreaking I, which makes it wear more slowly,"
                    + " while CrazyVouchers gives it only the glint"));
        } else {
            warnings.add(lineSubject + ": the glow is imported as a hidden Unbreaking I, as ProVouchers gives it,"
                + " while CrazyVouchers gives the item only the glint");
        }
    }

    /**
     * Adds a line to {@code warnings}, starting with {@code subject}, when {@code setting}, a glowing value that is
     * not on, makes Fusion remove a glint that ProVouchers keeps: the one a vanilla item of {@link #DEFAULT_GLINT}
     * has, or any the item has from its glint override while it is read from {@code data}, as {@code fromData} says,
     * or is an item of a plugin ProVouchers builds items of. A glint that comes from an enchantment stays, so the
     * caller passes only an item given no enchantment.
     */
    private static void removedGlint(ItemId resolved, boolean fromData, String setting, List<String> warnings,
                                     String subject) {
        String glint;
        if (fromData) {
            glint = "any glint the item read from data has without an enchantment";
        } else if (resolved instanceof ItemId.Plugin plugin && plugin.buildable()) {
            glint = "any glint the " + plugin.plugin() + " item " + plugin.id() + " has without an enchantment";
        } else if (resolved instanceof ItemId.Vanilla(String material) && DEFAULT_GLINT.contains(material)) {
            glint = "the default glint of the " + material.toLowerCase(Locale.ROOT);
        } else {
            return;
        }
        warnings.add(subject + ": " + setting + " makes CrazyVouchers remove " + glint + ", which ProVouchers keeps;"
            + " not imported");
    }

    /**
     * The versions of {@link #COMPONENT_VERSIONS}, in their order, on which the list at {@code path} names a data
     * component, by its id without a namespace. Fusion skips an id that names no data component, and on hiding one
     * rebuilds the tooltip display with only the hidden components, which shows a tooltip hidden before it.
     */
    private static List<String> componentVersions(ConfigurationSection section, String path) {
        if (!section.isList(path)) {
            return List.of();
        }
        List<String> ids = stringList(section, path);
        if (ids.stream().anyMatch(DATA_COMPONENTS::contains)) {
            return COMPONENT_VERSIONS;
        }
        Set<String> versions = new HashSet<>();
        ids.forEach(component -> versions.addAll(VERSIONED_COMPONENTS.getOrDefault(component, List.of())));
        return COMPONENT_VERSIONS.stream().filter(versions::contains).toList();
    }

    /**
     * Whether the import writes the hidden tooltip of {@code tooltipKey}, which is on, while {@code advancedKey} hides
     * a data component on the {@code versions} of Minecraft. It writes none when those are every version of
     * {@link #COMPONENT_VERSIONS}, since CrazyVouchers then shows the tooltip again, and writes it when they are only
     * some of them. Either adds a line to {@code warnings}, starting with {@code subject}.
     */
    private static boolean keepsHiddenTooltip(List<String> versions, String tooltipKey, String advancedKey,
                                              List<String> warnings, String subject) {
        if (versions.equals(COMPONENT_VERSIONS)) {
            warnings.add(subject + ": " + tooltipKey + " is not imported, since CrazyVouchers shows the tooltip again"
                + " once " + advancedKey + " hides a component");
            return false;
        }
        if (!versions.isEmpty()) {
            warnings.add(subject + ": " + advancedKey + " hides a component only on Minecraft " + listed(versions)
                + ", on which CrazyVouchers shows the tooltip again, while the import keeps " + tooltipKey);
        }
        return true;
    }

    /** How Fusion adds an enchantment by a name it reads as a key. */
    private enum EnchantmentRead {
        /** An enchantment of Minecraft, which Fusion adds and fails on outside levels 1 to 255. */
        MINECRAFT,
        /** A key of another namespace, which is an enchantment only while a data pack of the server adds one. */
        OTHER,
        /** A key of the minecraft namespace that names no enchantment of Minecraft, which Fusion skips. */
        NONE,
        /** A name Fusion skips before it looks it up, as an empty one or one with a colon that is no namespaced key. */
        INVALID,
        /** A name Fusion throws on. */
        FAILS
    }

    private static EnchantmentRead enchantmentRead(String name) {
        return switch (enchantmentKey(name)) {
            case FAILS -> EnchantmentRead.FAILS;
            case IGNORED -> EnchantmentRead.INVALID;
            case VALID -> {
                int colon = name.indexOf(':');
                if (colon >= 0 && !name.substring(0, colon).equals(NamespacedKey.MINECRAFT)) {
                    yield EnchantmentRead.OTHER;
                }
                yield MINECRAFT_ENCHANTMENTS.contains(name.substring(colon + 1))
                    ? EnchantmentRead.MINECRAFT : EnchantmentRead.NONE;
            }
        };
    }

    /**
     * Why Fusion fails on the enchantment {@code name}, read as {@code read}, at {@code level}, or {@code null}: it
     * fails on a level outside 1 to 255, for an enchantment of another namespace only while a data pack adds it.
     */
    @Nullable
    private static String levelFailure(String name, EnchantmentRead read, int level) {
        if (level >= 1 && level <= 255) {
            return null;
        }
        return "the enchantment '" + name + "' has level " + level + ", outside 1 to 255"
            + (read == EnchantmentRead.OTHER ? ", if a data pack of the server adds that enchantment" : "");
    }

    /**
     * The texts of the list at {@code path} that Fusion throws on as the ids of components to hide: each one that is
     * not empty and is not a key of the minecraft namespace, which Fusion puts every id in.
     */
    private static List<String> unreadableComponents(ConfigurationSection section, String path) {
        if (!section.isList(path)) {
            return List.of();
        }
        return stringList(section, path).stream()
            .filter(text -> !text.isEmpty() && !MINECRAFT_KEY.matcher(text).matches()).toList();
    }

    /**
     * The color Fusion gives an item of {@link #COLORED}: {@code rgb} as r,g,b, or the reason it throws, or neither.
     */
    private record Dye(@Nullable String rgb, @Nullable String failure) {
    }

    /**
     * The color Fusion reads from {@code value}: a text without a comma is one of the {@link #FUSION_COLORS}, and any
     * other name is white, and a text with a comma is three whole numbers of 0 to 255, or no color when it has not
     * three parts.
     */
    private static Dye dye(String value) {
        if (!value.contains(",")) {
            Color color = FUSION_COLORS.getOrDefault(value.toLowerCase(Locale.ROOT), Color.WHITE);
            return new Dye(color.getRed() + "," + color.getGreen() + "," + color.getBlue(), null);
        }
        String[] parts = value.split(",");
        if (parts.length != 3) {
            return new Dye(null, null);
        }
        try {
            Color color = Color.fromRGB(Integer.parseInt(parts[0]), Integer.parseInt(parts[1]),
                Integer.parseInt(parts[2]));
            return new Dye(color.getRed() + "," + color.getGreen() + "," + color.getBlue(), null);
        } catch (IllegalArgumentException ex) {
            return new Dye(null, "'" + value + "' is not three whole numbers of 0 to 255 split by commas with no"
                + " space");
        }
    }

    /**
     * A player head as Fusion builds one from a value that is not empty: {@code skull}, the skull to write, or
     * {@code problem}, which says why there is none and starts with the value. {@code fails} is whether Fusion throws
     * on it.
     */
    private record Head(@Nullable Map<String, Object> skull, @Nullable String problem, boolean fails) {
    }

    /**
     * The head Fusion builds for {@code value}. A value longer than 16 characters is the address of a skin, which
     * starts with {@link #TEXTURE_URL} or gets it put before it, and any other is the name of a player, which Paper
     * refuses when it holds a space or a character outside ASCII.
     */
    private static Head head(String value) {
        if (value.length() > 16) {
            String url = value.startsWith(TEXTURE_URL) ? value : TEXTURE_URL + value;
            try {
                URI.create(url).toURL();
            } catch (IllegalArgumentException | MalformedURLException ex) {
                return new Head(null, "'" + value + "' is longer than 16 characters, so CrazyVouchers reads it as"
                    + " the skin address " + url + ", which is not a valid address", true);
            }
            return new Head(skull("url", url), null, false);
        }
        if (PLAYER_NAME.matcher(value).matches()) {
            return new Head(skull("name", value), null, false);
        }
        if (value.chars().allMatch(c -> c > ' ' && c < 127)) {
            return new Head(null, "'" + value + "' is not a name a player can have", false);
        }
        return new Head(null, "'" + value + "' holds a space or a character outside ASCII, which a player name"
            + " cannot hold", true);
    }

    private static Map<String, Object> skull(String source, String value) {
        Map<String, Object> skull = new LinkedHashMap<>();
        skull.put("source", source);
        skull.put("value", value);
        return skull;
    }

    /**
     * Writes the custom model data CrazyVouchers gives an item from {@code models}, in order: a text that reads as a
     * whole number other than -1 adds that number, and any other text that is not empty adds a text. The first number
     * becomes {@code key} in {@code out}. With an item model, which CrazyVouchers then builds in place of the model
     * data, nothing is written. Each number or text not written adds a line to {@code warnings} that starts with
     * {@code subject}, and so does all model data of a {@code custom} item, which keeps its own.
     */
    private static void modelData(List<String> models, boolean itemModel, boolean custom, Map<String, Object> out,
                                  String key, List<String> warnings, String subject) {
        if (itemModel) {
            return;
        }
        List<Integer> numbers = new ArrayList<>();
        List<String> strings = new ArrayList<>();
        for (String model : models) {
            OptionalInt number = exactInt(model);
            if (number.isPresent() && number.getAsInt() != -1) {
                numbers.add(number.getAsInt());
            } else if (number.isEmpty() && !model.isEmpty()) {
                strings.add(model);
            }
        }
        if (custom) {
            List<String> all = new ArrayList<>(numbers.stream().map(String::valueOf).toList());
            all.addAll(strings);
            if (!all.isEmpty()) {
                warnings.add(subject + ": custom model data " + String.join(", ", all) + " is not imported, since"
                    + " ProVouchers shows a custom item with its own model data");
            }
            return;
        }
        if (!numbers.isEmpty()) {
            out.put(key, numbers.getFirst());
        }
        if (numbers.size() > 1) {
            warnings.add(subject + ": custom model data " + numbers.stream().map(String::valueOf)
                .collect(Collectors.joining(", ")) + " is imported as " + numbers.getFirst() + " alone, since"
                + " ProVouchers gives an item one number");
        }
        for (String text : strings) {
            warnings.add(subject + ": custom model data '" + text + "' is text, which ProVouchers cannot give an"
                + " item; not imported");
        }
    }

    /** {@code value} as {@link Integer#parseInt(String)} reads it, with no space allowed; otherwise empty. */
    private static OptionalInt exactInt(String value) {
        try {
            return OptionalInt.of(Integer.parseInt(value));
        } catch (NumberFormatException ex) {
            return OptionalInt.empty();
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
        List<String> holds = new ArrayList<>(entry.unread());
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
        Map<String, Object> definedItems = convertDefinedItems(c, whole, context, warnings, holds, id, "code", rewards);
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
        convertEffects(c, out, rewards, warnings, holds, id, "code");
        List<Map<String, Object>> conditions = buildConditions(c, whole, context, warnings, holds, id, true);
        if (!conditions.isEmpty()) {
            out.put("conditions", conditions);
        }

        reportUnmapped(c, warnings, id, CODE_HANDLED);
        warnUnfilledTokens(out, warnings, id, text.filledInCommands());
        warnRemovedPrefix(c, conditions, warnings, id);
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
     * Converted {@code chance-commands} add a reason to {@code holds}. A {@code chance-commands} line whose chance is
     * 0 or below, which no weight of a set can express, is not written and adds a reason of its own. A
     * {@code random-commands} list, which CrazyVouchers never runs, and a command of a written entry that starts
     * with a number, which CrazyVouchers runs as part of the command, each add a line to {@code warnings}. Each
     * set's command lines are converted after the guaranteed commands and before the later lines of the same set,
     * the order CrazyVouchers runs them in.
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
            if (chance.isPresent() && chance.getAsInt() <= 0) {
                holds.add("the chance-commands line '" + line.trim() + "' has chance " + chance.getAsInt()
                    + ", which is not above 0, so it is not written");
            } else if (chance.isPresent()) {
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

    /**
     * The sounds and the firework of {@code options}. While the sound toggle is on, CrazyVouchers plays every sound it
     * reads with one volume and pitch: the first becomes {@code effects.sound}, and each other one a {@code sound} line
     * appended to {@code rewards}, which is then written to {@code out} if it was not. A sound that CrazyVouchers
     * fails to load the {@code kind} on adds a reason to {@code holds}, and one that is not empty and that it plays
     * nothing for adds a line to {@code warnings}. While the firework toggle is on, {@link #convertFirework} writes the
     * firework. CrazyVouchers never reads {@code options.fireworks}, which adds a line.
     */
    private static void convertEffects(ConfigurationSection v, Map<String, Object> out, List<String> rewards,
                                       List<String> warnings, List<String> holds, String id, String kind) {
        if (isOn(v, "options.sound.toggle")) {
            String levels = " " + number(v.get("options.sound.volume")).orElse(1.0)
                + " " + number(v.get("options.sound.pitch")).orElse(1.0);
            List<String> sounds = new ArrayList<>();
            for (String sound : stringList(v, "options.sound.sounds")) {
                switch (registryKey(sound)) {
                    case VALID -> sounds.add(sound + levels);
                    case FAILS -> holds.add("sound '" + sound + "' " + KEY_FAILS + ", so " + LOAD_FAILS
                        + kind);
                    case IGNORED -> {
                        if (!sound.isEmpty()) {
                            warnings.add(id + ": sound '" + sound + "' is not a valid namespaced key, so CrazyVouchers"
                                + " plays nothing for it; not imported");
                        }
                    }
                }
            }
            if (!sounds.isEmpty()) {
                out.put("effects.sound", sounds.getFirst());
            }
            if (sounds.size() > 1) {
                sounds.subList(1, sounds.size()).forEach(sound -> rewards.add("sound: " + sound));
                out.putIfAbsent("rewards", rewards);
            }
        }
        if (v.isSet("options.fireworks")) {
            warnings.add(id + ": options.fireworks is not read by CrazyVouchers, which reads only options.firework;"
                + " not imported");
        }
        if (isOn(v, "options.firework.toggle")) {
            convertFirework(v.get("options.firework.colors"), out, warnings, id);
        }
    }

    /**
     * Writes the firework CrazyVouchers 6.0.2 spawns on a redeem while {@code options.firework.toggle} is on: a large
     * ball with no trail, flicker or fade and a power of 0, in the colors of {@code colors}, the value of
     * {@code options.firework.colors}. CrazyVouchers reads that value as a text, splits it at each comma followed by
     * a space, with the empty parts at the end dropped, and gives each part the color {@link #FUSION_COLORS} names
     * in any case, or white. A value that {@link #scalar} reads as no text, such as a list, gives one white color, as
     * it does in CrazyVouchers. A part other than {@code white} that gets white, an empty text included, adds a line
     * to {@code warnings}. A text that leaves no part, such as {@code ", "}, gives CrazyVouchers a firework with no
     * color, which the Minecraft client draws in the firework color of black dye, so the import writes that color and
     * adds a line.
     */
    private static void convertFirework(@Nullable Object colors, Map<String, Object> out, List<String> warnings,
                                        String id) {
        String text = scalar(colors, "");
        String[] parts = text.split(", ");
        List<String> written = new ArrayList<>(Math.max(parts.length, 1));
        List<String> white = new ArrayList<>();
        for (String part : parts) {
            String name = part.toLowerCase(Locale.ROOT);
            if (FUSION_COLORS.containsKey(name)) {
                written.add(name.toUpperCase(Locale.ROOT));
            } else {
                written.add("WHITE");
                if (!name.equals("white")) {
                    white.add("'" + part + "'");
                }
            }
        }
        if (parts.length == 0) {
            Color none = DyeColor.BLACK.getFireworkColor();
            written.add(none.getRed() + "," + none.getGreen() + "," + none.getBlue());
            warnings.add(id + ": options.firework.colors '" + text + "' leaves no color once CrazyVouchers splits it at"
                + " each comma followed by a space, so its firework bursts in the color Minecraft draws for a firework"
                + " explosion with no color, " + written.getFirst() + ", and so does the import");
        } else if (text.isEmpty()) {
            String read = switch (colors) {
                case null -> "is not set";
                case String _ -> "is empty";
                case List<?> _ -> "is a list";
                case ConfigurationSection _ -> "is a section";
                default -> "is not a text";
            };
            warnings.add(id + ": options.firework.colors " + read + ", so CrazyVouchers gives the firework one color,"
                + " white, and so does the import");
        } else if (!white.isEmpty()) {
            boolean one = white.size() == 1;
            boolean split = white.stream().anyMatch(part -> part.contains(","));
            warnings.add(id + ": firework " + (one ? "color " : "colors ") + listed(white)
                + (one ? " is not a color name" : " are not color names") + " CrazyVouchers reads, so it gives white"
                + " for " + (one ? "it" : "each") + ", and so does the import"
                + (split ? "; it splits options.firework.colors only at a comma followed by a space" : ""));
        }
        out.put("effects.firework.colors", written);
        out.put("effects.firework.type", FireworkEffect.Type.BALL_LARGE.name());
    }

    /** How Fusion reads a key that it looks up in a registry of the server. */
    private enum KeyRead {
        /** A key of the minecraft namespace, which is looked up. */
        VALID,
        /** Nothing is looked up, as for an empty key, or for one with a colon that is not a namespaced key. */
        IGNORED,
        /** The lookup throws. */
        FAILS
    }

    /**
     * How Fusion reads {@code value} as a sound, trim, banner pattern or potion effect key: a key without a colon is
     * one of the minecraft namespace, and a namespaced key fails, since Fusion puts all of it, colon included, in the
     * minecraft namespace. {@link #enchantmentKey} reads an enchantment key.
     */
    private static KeyRead registryKey(String value) {
        if (value.isEmpty()) {
            return KeyRead.IGNORED;
        }
        if (value.contains(":")) {
            return NamespacedKey.fromString(value) == null ? KeyRead.IGNORED : KeyRead.FAILS;
        }
        return MINECRAFT_KEY.matcher(value).matches() ? KeyRead.VALID : KeyRead.FAILS;
    }

    /** How Fusion reads {@code value} as an enchantment key, which it looks up as written when it has a colon. */
    private static KeyRead enchantmentKey(String value) {
        if (value.contains(":")) {
            return NamespacedKey.fromString(value) == null ? KeyRead.IGNORED : KeyRead.VALID;
        }
        return registryKey(value);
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

    /**
     * {@code value} as the {@code getInt} of Configurate 4.6.0, which CrazyVouchers 6.0.2 reads each integer with,
     * reads it, or empty where that gives its default: an integer as written, another whole number within the range of
     * an integer, a whole decimal as its absolute value, so {@code -2.0} is 2, and a text as {@link #configurateInt}
     * parses it.
     */
    private static OptionalInt wholeNumber(@Nullable Object value) {
        return switch (value) {
            case Integer number -> OptionalInt.of(number);
            case Double number -> wholeDecimal(number);
            case Float number -> wholeDecimal(number);
            case Number number -> {
                long full = number.longValue();
                yield full < Integer.MIN_VALUE || full > Integer.MAX_VALUE
                    ? OptionalInt.empty() : OptionalInt.of((int) full);
            }
            case String text -> configurateInt(text);
            case null, default -> OptionalInt.empty();
        };
    }

    /** The absolute value of {@code number} when it is whole and at most the largest integer; otherwise empty. */
    private static OptionalInt wholeDecimal(Number number) {
        double absolute = Math.abs(number.doubleValue());
        return absolute - Math.floor(absolute) < Float.MIN_NORMAL && absolute <= Integer.MAX_VALUE
            ? OptionalInt.of((int) absolute) : OptionalInt.empty();
    }

    /**
     * {@code text} as Configurate 4.6.0 parses an integer from a text, or empty where it fails. It trims nothing and
     * reads, in this order, an {@code i} or {@code I} at the end, a {@code u} before that for an unsigned number, a
     * {@code -} or {@code +} at the start, then {@code 0x} or {@code #} for base 16 or {@code 0b} for base 2.
     */
    private static OptionalInt configurateInt(String text) {
        int start = 0;
        int end = text.length();
        if (text.endsWith("i") || text.endsWith("I")) {
            end--;
        }
        boolean unsigned = end > 0 && text.charAt(end - 1) == 'u';
        if (unsigned) {
            end--;
        }
        boolean negative = false;
        if (end > start && text.charAt(start) == '-') {
            if (unsigned) {
                return OptionalInt.empty();
            }
            negative = true;
            start++;
        } else if (end > start && text.charAt(start) == '+') {
            start++;
        }
        int radix = 10;
        if (text.startsWith("0x", start)) {
            radix = 16;
            start += 2;
        } else if (text.length() > start && text.charAt(start) == '#') {
            radix = 16;
            start++;
        } else if (text.startsWith("0b", start)) {
            radix = 2;
            start += 2;
        }
        String digits = (negative ? "-" : "") + text.substring(start, end);
        try {
            return OptionalInt.of(unsigned ? Integer.parseUnsignedInt(digits, radix) : Integer.parseInt(digits, radix));
        } catch (NumberFormatException ex) {
            return OptionalInt.empty();
        }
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
     * The required placeholders are read from {@code whole}, the definition read with each key kept whole, so an
     * entry whose key holds a dot, such as {@code vip.rank}, is one entry, as in CrazyVouchers. Each placeholder gets
     * one condition, for the value of the last entry that names it, the one CrazyVouchers checks, and a line naming
     * the earlier entries for it with another value is added to {@code warnings}.
     */
    private static List<Map<String, Object>> buildConditions(ConfigurationSection v, ConfigurationSection whole,
                                                             Context context, List<String> warnings,
                                                             List<String> holds, String id, boolean code) {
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
        if (at(whole, "options.required-placeholders") instanceof ConfigurationSection required) {
            String message = message(v, "options.required-placeholders-message");
            Map<String, List<Map.Entry<String, String>>> checks = new LinkedHashMap<>();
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
                checks.computeIfAbsent(placeholder, unused -> new ArrayList<>()).add(Map.entry(key, value));
            }
            checks.forEach((placeholder, entries) -> {
                Map.Entry<String, String> last = entries.getLast();
                Map<String, Object> condition = condition("papi", "placeholder", placeholder, message);
                condition.put("operator", "equals");
                condition.put("value", last.getValue());
                conditions.add(condition);
                List<String> dropped = entries.stream().filter(entry -> !entry.getValue().equals(last.getValue()))
                    .map(entry -> "'" + entry.getKey() + "'").toList();
                if (!dropped.isEmpty()) {
                    boolean one = dropped.size() == 1;
                    warnings.add(id + ": options.required-placeholders " + (one ? "entry " : "entries ")
                        + listed(dropped) + (one ? " is" : " are") + " not imported, since the later entry '"
                        + last.getKey() + "' also checks " + placeholder + ", and CrazyVouchers checks a placeholder"
                        + " only for the value of the last entry that names it");
                }
            });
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
     * is on, an {@code items} value that is not a list is the keyed layout, whose entries are read from {@code whole};
     * otherwise each text of {@code items} is an items line, and a section reads as no items. Each item becomes an
     * {@code imported_N} entry of the returned map and an {@code item} line appended to {@code rewards}.
     */
    private static Map<String, Object> convertDefinedItems(ConfigurationSection v, ConfigurationSection whole,
                                                           Context context, List<String> warnings,
                                                           List<String> holds, String id, String kind,
                                                           List<String> rewards) {
        List<Map<String, Object>> items = new ArrayList<>();
        if (context.keyedItems() && !v.isList("items")) {
            ConfigurationSection keyed = whole.getConfigurationSection("items");
            if (keyed != null) {
                for (String key : keyed.getKeys(false)) {
                    items.add(convertKeyedItem(keyed, key, kind, context.itemPlugin(), warnings, holds, id));
                }
            }
        } else {
            List<String> lines = stringList(v, "items");
            for (int index = 0; index < lines.size(); index++) {
                items.add(convertItemLine(lines.get(index), index + 1, context.itemPlugin(), warnings, holds, id));
            }
        }
        Map<String, Object> definedItems = new LinkedHashMap<>();
        for (Map<String, Object> item : items) {
            String key = "imported_" + (definedItems.size() + 1);
            Object amount = item.remove(AMOUNT);
            definedItems.put(key, item);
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
                + " so " + LOAD_FAILS + kind + " and no player could redeem it there");
        }
    }

    /**
     * One items line, number {@code index}, read as CrazyVouchers 6.0.2 reads it, such as
     * {@code 'Item:diamond_sword, Name:&cSword, Lore:one,two, Amount:2, sharpness:5'}. The line splits at each comma
     * followed by a space into options, read in order. An option is named by its text before the first colon, in any
     * case, and its value is the option with every {@code name:} and then every {@code name} removed, with no space
     * trimmed. An option CrazyVouchers does not name is an enchantment, with the level of its value or 1. The item
     * starts as a stone. An empty {@code Item} changes nothing, and any other sets the amount back to 1. One that
     * Fusion builds as a new item, a stone for an id it cannot read as an item, or an item of a plugin, drops every
     * option before it but the name and lore, while a vanilla one keeps what the item has, which adds a reason to
     * {@code holds} when the item is vanilla at the end and the last {@code Item} that built a new item gave an item
     * of a plugin. A player head applies only while the item is a {@code player_head}. A {@code Damage} of 0 or more
     * gives an item that cannot be damaged a damage of 0, which a later vanilla {@code Item} keeps unless its item can
     * be damaged, and gives an item of a plugin that damage as written, and one below -1 throws, since Paper refuses a
     * negative damage. {@code probed} is the plugin Fusion asks for an item id without an {@code @}, or {@code null}.
     * A {@code Glowing} that is not {@code true} removes the glint the item has from its glint override, and an
     * {@code Unbreakable-Item} removes an Unbreakable the item has, whether it is {@code true} or not. A {@code Trim}
     * is written as {@link #writesTrim} says for the item at the end of the line. What the import cannot write adds a
     * line to {@code report}. An option CrazyVouchers throws on makes it give a red terracotta named ERROR in place of
     * the item, which adds a reason to {@code holds} and no line to {@code report}; it reads no option after that one.
     */
    private static Map<String, Object> convertItemLine(String line, int index, @Nullable String probed,
                                                       List<String> report, List<String> holds, String id) {
        String subject = id + ": items line " + index;
        List<String> warnings = new ArrayList<>();
        ItemId resolved = new ItemId.Vanilla("STONE");
        String item = null;
        String name = null;
        List<String> lore = null;
        Integer amount = null;
        Integer damage = null;
        ItemId.Plugin carried = null;
        String carriedItem = null;
        boolean glow = false;
        String unglinted = null;
        Unbreakable unbreakable = Unbreakable.OFF;
        boolean hideTooltip = false;
        boolean patterns = false;
        boolean stored = false;
        Map<String, Object> skull = null;
        String hdb = "";
        Map<String, Object> trim = null;
        Map<String, Integer> enchantments = new LinkedHashMap<>();
        String failure = null;
        for (String option : line.split(", ")) {
            String[] parts = option.split(":");
            if (parts.length == 0) {
                failure = "the option '" + option + "' holds only colons";
                break;
            }
            String key = parts[0];
            String value = option.replace(key + ":", "").replace(key, "");
            switch (key.toLowerCase(Locale.ROOT)) {
                case "item" -> {
                    String read = value.toLowerCase(Locale.ROOT);
                    ItemId next = read.isEmpty() ? null : itemId(read, probed);
                    if (next == null) {
                        if (item == null) {
                            item = read;
                            resolved = new ItemId.Stone("is blank");
                        }
                    } else if (next instanceof ItemId.Fails fails) {
                        failure = "Item '" + read + "' " + fails.reason();
                    } else {
                        if (amount != null && amount > 1) {
                            warnings.add(subject + ": Amount " + amount + " comes before Item '" + read + "', which"
                                + " sets the amount back to 1 in CrazyVouchers, and so does the import");
                        }
                        amount = null;
                        if (next instanceof ItemId.Vanilla) {
                            if (resolved instanceof ItemId.Plugin plugin) {
                                carried = plugin;
                                carriedItem = item;
                            }
                            if (damage != null && damage == 0 && takesDamage(next)) {
                                damage = null;
                            }
                        } else {
                            if (glow || unglinted != null || unbreakable.written() || hideTooltip || patterns
                                || damage != null || trim != null || skull != null || !hdb.isBlank()
                                || !enchantments.isEmpty()) {
                                warnings.add(subject + ": Item '" + read + "' gives a new item, so CrazyVouchers"
                                    + " drops the options before it but Name and Lore, and so does the import");
                            }
                            glow = false;
                            unglinted = null;
                            unbreakable = next instanceof ItemId.Plugin ? Unbreakable.OWN : Unbreakable.OFF;
                            hideTooltip = false;
                            patterns = false;
                            stored = false;
                            damage = null;
                            carried = null;
                            carriedItem = null;
                            hdb = "";
                            trim = null;
                            enchantments.clear();
                        }
                        if (!isPlayerHead(next)) {
                            skull = null;
                        }
                        item = read;
                        resolved = next;
                    }
                }
                case "name" -> name = value.isEmpty() ? null : LegacyText.toMiniMessage(value);
                case "amount" -> {
                    OptionalInt read = exactInt(value);
                    amount = Math.max(read.orElse(1), 1);
                    if (read.isEmpty()) {
                        warnings.add(subject + ": Amount '" + value + "' is not a whole number as CrazyVouchers"
                            + " reads one, with no space, so it gives 1, and so does the import");
                    }
                }
                case "damage" -> {
                    OptionalInt read = exactInt(value);
                    int set = read.orElse(0);
                    if (read.isEmpty()) {
                        warnings.add(subject + ": Damage '" + value + "' is not a whole number as CrazyVouchers"
                            + " reads one, with no space, so it sets a damage of 0, and so does the import");
                    }
                    if (set < -1) {
                        failure = "Damage " + set + NEGATIVE_DAMAGE;
                    } else if (set != -1 && !takesDamage(resolved)) {
                        if (set > 0) {
                            warnings.add(subject + ": Damage " + set + " applies while the item is "
                                + itemName(resolved) + ", which takes no damage, so CrazyVouchers sets a damage of 0,"
                                + " and so does the import");
                        }
                        damage = 0;
                    } else if (set != -1) {
                        damage = set > 0 || set == 0 && resolved instanceof ItemId.Plugin ? set : null;
                    }
                }
                case "lore" -> lore = Arrays.stream(value.split(",")).map(LegacyText::toMiniMessage).toList();
                case "player" -> {
                    if (value.isEmpty()) {
                        skull = null;
                    } else if (!isPlayerHead(resolved)) {
                        warnings.add(subject + ": Player '" + value + "' is set while the item is not player_head,"
                            + " which CrazyVouchers ignores; not imported");
                    } else {
                        Head head = head(value);
                        skull = head.skull();
                        if (head.problem() != null) {
                            warnings.add(subject + ": Player " + head.problem() + NO_SKIN);
                        }
                    }
                }
                case "skull" -> hdb = value;
                case "unbreakable-item" -> unbreakable = unbreakable.after(Boolean.parseBoolean(value));
                case "custom-model-data" -> warnings.add(subject + ": custom-model-data '" + value + "' is not"
                    + " imported, since CrazyVouchers 6.0.2 never applies it in an items line");
                case "hide-tool-tip" -> hideTooltip = true;
                case "trim" -> {
                    String[] split = value.split("!");
                    Trim read = split.length < 2
                        ? new Trim(null, "Trim '" + value + "' has no trim material after a !")
                        : trim(split[0].toLowerCase(Locale.ROOT), split[1].toLowerCase(Locale.ROOT));
                    if (read.trim() != null) {
                        trim = read.trim();
                    }
                    failure = read.failure();
                }
                case "glowing" -> {
                    glow = Boolean.parseBoolean(value);
                    if (glow) {
                        unglinted = null;
                    } else if (resolved instanceof ItemId.Vanilla(String material) && DEFAULT_GLINT.contains(material)
                        || resolved instanceof ItemId.Plugin) {
                        unglinted = "Glowing '" + value + "'";
                    }
                }
                default -> {
                    String enchantment = LEGACY_ENCHANTMENTS.getOrDefault(key, key.toLowerCase(Locale.ROOT));
                    int level = exactInt(value).orElse(1);
                    EnchantmentRead read = enchantmentRead(enchantment);
                    switch (read) {
                        case FAILS -> failure = "the option '" + option + "' is read as the enchantment '" + enchantment
                            + "', which " + ENCHANTMENT_KEY_FAILS + " (a name or lore that holds a comma and a space"
                            + " is split there)";
                        case NONE -> warnings.add(subject + ": the option '" + option + "' is read as the enchantment '"
                            + enchantment + "', which Minecraft does not have, so CrazyVouchers skips it, and so does"
                            + " the import");
                        case MINECRAFT, OTHER -> {
                            failure = levelFailure(enchantment, read, level);
                            if (failure == null && enchantment.contains(".")) {
                                warnings.add(subject + ": the enchantment '" + enchantment + "' has a dot, which"
                                    + " ProVouchers reads as a nested key; not imported");
                            } else if (failure == null) {
                                enchantments.put(enchantment, level);
                                stored |= isVanilla(resolved, "ENCHANTED_BOOK");
                            }
                        }
                        case INVALID -> {
                        }
                    }
                    if (failure == null && takesPatterns(resolved)) {
                        patterns = true;
                        String pattern = value.toLowerCase(Locale.ROOT);
                        if (registryKey(pattern) == KeyRead.FAILS) {
                            failure = "the option '" + option + "' gives the banner pattern '" + pattern + "', which "
                                + KEY_FAILS;
                        }
                    }
                }
            }
            if (failure != null) {
                break;
            }
        }
        if (failure != null) {
            holds.add("items line " + index + ": " + failure + ", so CrazyVouchers gives a red terracotta named ERROR"
                + " in place of the item");
        } else {
            String written = item;
            if (written == null) {
                warnings.add(subject + " has no Item:, so CrazyVouchers gives a stone, and so does the import");
            }
            switch (resolved) {
                case ItemId.Stone stone -> warnings.add(subject + ": Item '" + written + "' " + stone.reason()
                    + ", so CrazyVouchers gives a stone for it, and so does the import");
                case ItemId.Plugin plugin when !plugin.buildable() -> holds.add("items line " + index + ": Item '"
                    + written + "' is " + plugin.described() + ", which ProVouchers cannot give, so the import gives "
                    + plugin.fallback().toLowerCase(Locale.ROOT) + " in its place");
                default -> {
                }
            }
            if (carried != null) {
                holds.add("items line " + index + ": Item '" + written + "' comes after Item '" + carriedItem
                    + "', so the " + itemName(resolved) + " CrazyVouchers gives keeps the name, model, plugin data"
                    + " and other components of the " + carried.plugin() + " item " + carried.id() + " while "
                    + carried.plugin() + " has that item, which ProVouchers cannot give");
            }
            if (stored) {
                holds.add("items line " + index + ": " + STORED_ENCHANTMENTS);
            }
            if (glow && enchantments.isEmpty()) {
                glowWithoutEnchantments(resolved, false, unbreakable.written(), "items line " + index, subject, holds,
                    warnings);
            } else if (unglinted != null && enchantments.isEmpty()) {
                removedGlint(resolved, false, unglinted, warnings, subject);
            }
            if (resolved instanceof ItemId.Plugin plugin && plugin.buildable()
                && (unbreakable == Unbreakable.OFF || unbreakable == Unbreakable.FLIPPED)) {
                warnings.add(subject + ": if the " + plugin.plugin() + " item " + plugin.id() + " is unbreakable,"
                    + " CrazyVouchers makes it breakable, also with Unbreakable-Item:true, while ProVouchers keeps it"
                    + " unbreakable");
            }
            if (!hdb.isBlank() && !isPlayerHead(resolved)) {
                warnings.add(subject + ": Skull '" + hdb + "' is set while the item is not player_head, so"
                    + " CrazyVouchers shows no head for it; not imported");
            }
            if (patterns) {
                warnings.add(subject + ": a banner or shield takes patterns from the options CrazyVouchers reads as"
                    + " enchantments, which the import does not convert");
            }
            if (trim != null && !writesTrim(resolved, false, "Trim", subject, warnings)) {
                trim = null;
            }
            report.addAll(warnings);
        }
        Map<String, Object> out = new LinkedHashMap<>();
        writeItem(resolved, out, "");
        if (!hdb.isBlank() && isPlayerHead(resolved)) {
            out.put("custom", "hdb:" + hdb);
        }
        putIfPresent(out, "name", name);
        putIfPresent(out, "lore", lore);
        putIfPresent(out, "skull", skull);
        if (glow) {
            out.put("glow", true);
        }
        putIfPresent(out, "damage", damage);
        putIfPresent(out, "trim", trim);
        if (unbreakable.written()) {
            out.put("unbreakable", true);
        }
        if (hideTooltip) {
            out.put("hide-tooltip", true);
        }
        if (!enchantments.isEmpty()) {
            out.put("enchantments", enchantments);
        }
        putIfPresent(out, AMOUNT, amount);
        return out;
    }

    /**
     * The Unbreakable of the item Fusion builds from an items line, as its options leave it. Fusion's
     * {@code Unbreakable-Item} removes one the item has, whether it is {@code true} or not, and sets one only on an
     * item without one.
     */
    private enum Unbreakable {
        /** None, as a vanilla item has. */
        OFF,
        /** One an option set. */
        ON,
        /** The one an item of a plugin has of its own, or none. */
        OWN,
        /** One while an item of a plugin has none of its own, and none while it has one. */
        FLIPPED;

        Unbreakable after(boolean on) {
            if (!on) {
                return OFF;
            }
            return switch (this) {
                case OFF -> ON;
                case ON -> OFF;
                case OWN -> FLIPPED;
                case FLIPPED -> OWN;
            };
        }

        /** Whether the import writes {@code unbreakable: true}, which ProVouchers sets on any item. */
        boolean written() {
            return this == ON || this == FLIPPED;
        }
    }

    /**
     * One entry of a keyed {@code items} map, read from a definition read with each key kept whole, as CrazyVouchers
     * 6.0.2 reads it: {@code material}, not lowercased and {@code stone} by default, then {@code data}, the item as
     * Base64, in its place, then the name, lore, amount and the rest. An enchantment gets level 1 unless its level is
     * under a key of its own name, such as {@code sharpness: {sharpness: 5}}, as {@link #wholeNumber} reads it. Fusion
     * sets the damage of {@code settings.damage}, 0 by default, on the item read from {@code data} or from a plugin
     * too, on an item that cannot be damaged sets 0 for any damage of 0 or more, and fails on one below -1, since Paper
     * refuses a negative damage. It removes an Unbreakable the item read from {@code data} or from a plugin has,
     * whatever {@code unbreakable-item} says. A {@code hide-tooltip-advanced} that hides a component shows a tooltip
     * that {@code hide-tool-tip} hid. {@code probed} is the plugin Fusion asks for an item id without an {@code @}, or
     * {@code null}. What CrazyVouchers fails to load the {@code kind} on adds a reason to {@code holds}, and so do
     * {@code settings.potions}, and a color Fusion does not fail on, on an item read from {@code data} or from a plugin
     * ProVouchers builds items of, as {@link #convertColor} returns. Fusion fails on {@code settings.potions} on an
     * item that is not a potion or tipped arrow, and on a potion effect key as {@link #registryKey} reads one. A
     * {@code settings.trim} is written as {@link #writesTrim} says. What the import cannot write adds a line to
     * {@code warnings}.
     */
    private static Map<String, Object> convertKeyedItem(ConfigurationSection items, String key, String kind,
                                                        @Nullable String probed, List<String> warnings,
                                                        List<String> holds, String id) {
        String subject = "items entry '" + key + "'";
        Map<String, Object> out = new LinkedHashMap<>();
        ConfigurationSection entry = items.getConfigurationSection(key);
        if (entry == null) {
            out.put("material", "STONE");
            warnings.add(id + ": " + subject + " is not a section, so CrazyVouchers gives a stone for it, and so does"
                + " the import");
            return out;
        }
        List<String> failures = new ArrayList<>();
        String material = scalar(entry.get("material"), "stone");
        String data = scalar(entry.get("data"), "");
        ItemId resolved = itemId(material, probed);
        boolean failed = resolved instanceof ItemId.Fails;
        boolean known = data.isEmpty() && !(resolved instanceof ItemId.Plugin);
        String built = !data.isEmpty() ? "the item read from data"
            : resolved instanceof ItemId.Plugin plugin && plugin.buildable()
                ? "the " + plugin.plugin() + " item " + plugin.id() : null;
        switch (resolved) {
            case ItemId.Fails fails -> failures.add("material '" + material + "' " + fails.reason());
            case ItemId.Stone stone when data.isEmpty() -> warnings.add(id + ": " + subject + ": material '" + material
                + "' " + stone.reason() + ", so CrazyVouchers gives a stone for it, and so does the import");
            case ItemId.Plugin plugin when !plugin.buildable() && data.isEmpty() -> holds.add(subject + ": material '"
                + material + "' is " + plugin.described() + ", which ProVouchers cannot give, so the import gives "
                + plugin.fallback().toLowerCase(Locale.ROOT) + " in its place");
            default -> {
            }
        }
        if (data.isEmpty()) {
            writeItem(resolved, out, "");
        } else {
            out.put("material", "STONE");
            out.put("custom", ItemBuilder.SERIALIZED_PREFIX + data);
        }
        String name = scalar(entry.get("name"), "");
        if (!name.isEmpty()) {
            out.put("name", LegacyText.toMiniMessage(name));
        }
        List<String> lore = stringList(entry, "lore");
        if (!lore.isEmpty()) {
            out.put("lore", lore.stream().map(LegacyText::toMiniMessage).toList());
        }
        if (entry.contains("amount")) {
            out.put(AMOUNT, Math.max(wholeNumber(entry.get("amount")).orElse(1), 1));
        }
        Map<String, Integer> enchantments = keyedEnchantments(entry.getConfigurationSection("enchantments"),
            failures, warnings, id + ": " + subject);
        List<String> hidden = componentVersions(entry, "hide-tooltip-advanced");
        if (isOn(entry, "hide-tool-tip")
            && keepsHiddenTooltip(hidden, "hide-tool-tip", "hide-tooltip-advanced", warnings, id + ": " + subject)) {
            out.put("hide-tooltip", true);
        }
        for (String component : unreadableComponents(entry, "hide-tooltip-advanced")) {
            failures.add("hide-tooltip-advanced '" + component + "' " + KEY_FAILS);
        }
        if (!hidden.isEmpty()) {
            warnings.add(id + ": " + subject + ": hide-tooltip-advanced is not imported, since ProVouchers hides the"
                + " whole tooltip or none of it");
        }
        boolean itemModel = false;
        if (entry.contains("item-model")) {
            String namespace = scalar(at(entry, "item-model.namespace"), "");
            String model = scalar(at(entry, "item-model.key"), "");
            if (!namespace.isEmpty() && !model.isEmpty()) {
                if (KEY_NAMESPACE.matcher(namespace).matches() && MINECRAFT_KEY.matcher(model).matches()) {
                    out.put("item-model", namespace + ":" + model);
                    itemModel = true;
                } else {
                    failures.add("item-model " + namespace + ":" + model + MODEL_KEY_FAILS);
                }
            }
        }
        boolean unbreakable = isOn(entry, "unbreakable-item");
        if (unbreakable) {
            out.put("unbreakable", true);
        }
        if (built != null && !failed) {
            warnings.add(id + ": " + subject + ": if " + built + " is unbreakable, CrazyVouchers makes it breakable,"
                + " also with unbreakable-item on, while ProVouchers keeps it unbreakable");
        }
        String glowing = scalar(at(entry, "settings.glowing"), "none").toLowerCase(Locale.ROOT);
        boolean glow = glowing.equals("add_glow") || glowing.equals("true");
        if (glow) {
            out.put("glow", true);
        }
        String player = scalar(at(entry, "settings.player"), "");
        if (!player.isEmpty() && !failed) {
            if (!known) {
                holds.add(subject + ": settings.player is set on an item read from data or from a plugin, so "
                    + LOAD_FAILS + kind + " unless that item is a player head");
            } else if (!isPlayerHead(resolved)) {
                failures.add("settings.player is set while material is not player_head");
            } else {
                Head head = head(player);
                if (head.skull() != null) {
                    out.put("skull", head.skull());
                } else if (head.fails()) {
                    failures.add("settings.player " + head.problem());
                } else {
                    warnings.add(id + ": " + subject + ": settings.player " + head.problem() + NO_SKIN);
                }
            }
        }
        int damage = wholeNumber(at(entry, "settings.damage")).orElse(0);
        if (damage < -1) {
            failures.add("settings.damage " + damage + NEGATIVE_DAMAGE);
        } else if (known && !takesDamage(resolved)) {
            if (damage > 0 && !failed) {
                warnings.add(id + ": " + subject + ": settings.damage " + damage + " is set while the item is "
                    + itemName(resolved) + ", which takes no damage, so CrazyVouchers sets a damage of 0, and so does"
                    + " the import");
            }
            if (damage != -1) {
                out.put("damage", 0);
            }
        } else if (damage > 0 || damage == 0 && !known) {
            out.put("damage", damage);
        }
        String hdb = scalar(at(entry, "settings.skull"), "");
        if (!hdb.isBlank()) {
            if (!data.isEmpty()) {
                warnings.add(id + ": " + subject + ": settings.skull '" + hdb + "' is set on an item read from data,"
                    + " which ProVouchers gives as data holds it; not imported");
            } else if (isPlayerHead(resolved)) {
                out.put("custom", "hdb:" + hdb);
            } else {
                warnings.add(id + ": " + subject + ": settings.skull '" + hdb + "' is set while material is not"
                    + " player_head, so CrazyVouchers shows no head for it; not imported");
            }
        }
        String color = itemColor(entry);
        String potion = color.isEmpty() || failed ? null
            : convertColor(color, resolved, !data.isEmpty(), true, "color", out, failures, warnings,
                id + ": " + subject);
        if (potion != null) {
            holds.add(subject + ": item color '" + color + "' is set on an item read from data or from a plugin, so"
                + " if that item is " + potion);
        }
        Trim trim = trim(scalar(at(entry, "settings.trim.pattern"), ""),
            scalar(at(entry, "settings.trim.material"), ""));
        if (trim.trim() != null && !failed
            && writesTrim(resolved, !data.isEmpty(), "settings.trim", id + ": " + subject, warnings)) {
            out.put("trim", trim.trim());
        }
        if (trim.failure() != null) {
            failures.add(trim.failure());
        }
        Object potions = at(entry, "settings.potions");
        if (potions != null) {
            if (known && !failed && !takesPotions(resolved)) {
                failures.add("settings.potions is set while material is not a potion or tipped arrow");
            } else {
                if (!known && !failed) {
                    holds.add(subject + ": settings.potions is set on an item read from data or from a plugin, so "
                        + LOAD_FAILS + kind + " unless that item is a potion or tipped arrow");
                }
                if (potions instanceof ConfigurationSection section && !failed) {
                    for (String effect : section.getKeys(false)) {
                        if (registryKey(effect) == KeyRead.FAILS) {
                            failures.add("the potion effect '" + effect + "' " + KEY_FAILS);
                        }
                    }
                }
                holds.add(subject + ": settings.potions is not imported, since ProVouchers cannot give a reward item"
                    + " potion effects");
            }
        }
        Object patterns = at(entry, "settings.patterns");
        if (patterns != null && !failed) {
            if (!known) {
                holds.add(subject + ": settings.patterns is set on an item read from data or from a plugin, so "
                    + LOAD_FAILS + kind + " unless that item is a banner or shield");
            } else if (!takesPatterns(resolved)) {
                failures.add("settings.patterns is set while material is not a banner or shield");
            } else {
                if (patterns instanceof ConfigurationSection section) {
                    for (String pattern : section.getKeys(false)) {
                        if (registryKey(pattern.toLowerCase(Locale.ROOT)) == KeyRead.FAILS) {
                            failures.add("the banner pattern '" + pattern + "' " + KEY_FAILS);
                        }
                    }
                }
                warnings.add(id + ": " + subject + ": settings.patterns is not imported, since ProVouchers cannot give"
                    + " a reward item banner patterns");
            }
        }
        if (!enchantments.isEmpty()) {
            out.put("enchantments", enchantments);
            if (data.isEmpty() && isVanilla(resolved, "ENCHANTED_BOOK")) {
                holds.add(subject + ": " + STORED_ENCHANTMENTS);
            }
        } else if (glow && !failed) {
            glowWithoutEnchantments(resolved, !data.isEmpty(), unbreakable, subject, id + ": " + subject, holds,
                warnings);
        } else if ((glowing.equals("remove_glow") || glowing.equals("false")) && !failed) {
            removedGlint(resolved, !data.isEmpty(), "settings.glowing '" + glowing + "'", warnings,
                id + ": " + subject);
        }
        modelData(List.of(scalar(entry.get("custom-model-data"), "")), itemModel, out.containsKey("custom"), out,
            "custom-model-data", warnings, id + ": " + subject);
        List<String> leaves = new ArrayList<>();
        leaves(entry, "", leaves);
        for (String leaf : leaves) {
            boolean handled = KEYED_ITEM_HANDLED.stream().map(path -> path.replace('.', WHOLE_KEYS))
                .anyMatch(path -> leaf.equals(path) || leaf.startsWith(path + WHOLE_KEYS));
            if (!handled) {
                warnings.add(id + ": " + subject + ": no equivalent for '" + leaf.replace(WHOLE_KEYS, '.')
                    + "', not imported");
            }
        }
        for (String failure : failures) {
            holds.add(subject + ": " + failure + ", so " + LOAD_FAILS + kind);
        }
        return out;
    }

    /**
     * The {@code settings.color} of an item, or its {@code settings.rgb} while that is empty, as CrazyVouchers 6.0.2
     * reads them: a blank color is not empty, so it is read in place of {@code settings.rgb}.
     */
    private static String itemColor(ConfigurationSection section) {
        String color = scalar(at(section, "settings.color"), "");
        return color.isEmpty() ? scalar(at(section, "settings.rgb"), "") : color;
    }

    /**
     * Writes {@code color}, as {@link #itemColor} reads it, as {@code key} in {@code out}, as Fusion colors
     * {@code resolved}, or the item read from {@code data} in its place as {@code fromData} says. An item of
     * {@link #COLORED} gets the color Fusion reads, and a shield or any other vanilla item gets none, with a line. An
     * item read from {@code data} or from a plugin, whose material the import does not know, gets the color Fusion
     * reads, which ProVouchers gives a leather item, wolf armor, potion or tipped arrow (and a filled map only on
     * Minecraft 26.1 and 26.2), and a line: Fusion colors no wolf armor or filled map, sets the base color of a
     * shield, which ProVouchers does not, and replaces the potion contents of a potion or tipped arrow with only the
     * color it reads, if any, as {@link #POTION_CONTENTS} and {@link #POTION_CONTENTS_AND_COLOR} say, which the line
     * names only while {@code reward} is off. An item of a plugin ProVouchers cannot build shows its fallback in
     * ProVouchers, so it gets the color only when that fallback is of {@link #COLORED}, which Fusion colors as
     * ProVouchers does, and its line names only the shield.
     * A color Fusion fails on adds a reason to {@code failures}, which for an item of unknown material names that
     * condition. Each line starts with {@code subject}.
     *
     * @param fromData whether the item is read from {@code data}, in place of {@code resolved}
     * @param reward   whether the item is a reward, whose potion contents are part of what it pays
     * @return when {@code reward} is on, the material is unknown, ProVouchers shows that item and Fusion reads the
     *     color without failing, the end of a text after "if that item is" that says how the item differs if it is a
     *     potion or tipped arrow; otherwise {@code null}
     */
    @Nullable
    private static String convertColor(String color, ItemId resolved, boolean fromData, boolean reward, String key,
                                       Map<String, Object> out, List<String> failures, List<String> warnings,
                                       String subject) {
        boolean known = !fromData && !(resolved instanceof ItemId.Plugin);
        String fallback = !fromData && resolved instanceof ItemId.Plugin plugin && !plugin.buildable()
            ? plugin.fallback() : null;
        if (known && !(resolved instanceof ItemId.Vanilla(String material) && COLORED.contains(material))) {
            warnings.add(isVanilla(resolved, "SHIELD")
                ? subject + ": item color '" + color + "' is the base color of a shield in CrazyVouchers, which"
                    + " ProVouchers does not give; not imported"
                : subject + ": item color '" + color + "' is not imported, since CrazyVouchers colors only leather"
                    + " items, potions, tipped arrows and shields");
            return null;
        }
        Dye dye = dye(color);
        if (dye.rgb() != null) {
            if (fallback == null || COLORED.contains(fallback)) {
                out.put(key, dye.rgb());
            }
        } else if (dye.failure() != null) {
            failures.add("item color " + dye.failure()
                + (known ? "" : ", if the item is a leather item, a potion or a tipped arrow"));
        } else {
            warnings.add(subject + ": item color '" + color + "' has not three parts split by commas, so"
                + " CrazyVouchers gives no color" + (known ? "" : ", if the item is a leather item")
                + ", and so does the import");
        }
        if (known) {
            return null;
        }
        boolean shown = fallback == null;
        String potion = dye.failure() != null || !shown ? null
            : dye.rgb() != null ? POTION_CONTENTS : POTION_CONTENTS_AND_COLOR;
        List<String> kinds = new ArrayList<>();
        if (potion != null && !reward) {
            kinds.add(potion);
        }
        kinds.add("a shield, CrazyVouchers sets its base color, which ProVouchers does not");
        if (dye.rgb() != null && shown) {
            kinds.add("wolf armor, or a filled map on Minecraft 26.1 or 26.2, ProVouchers colors it, which"
                + " CrazyVouchers does not");
        }
        StringBuilder line = new StringBuilder(subject).append(": item color '").append(color)
            .append("' is set on an item whose kind the import does not know, so if that item is ")
            .append(kinds.getFirst());
        for (int i = 1; i < kinds.size(); i++) {
            line.append(i == kinds.size() - 1 ? "; and if it is " : "; if it is ").append(kinds.get(i));
        }
        warnings.add(line.toString());
        return reward ? potion : null;
    }

    /**
     * The enchantments of a keyed {@code items} entry as CrazyVouchers 6.0.2 reads them, each with the level under a
     * key of its own name, as {@link #wholeNumber} reads it, or 1. What it fails on adds to {@code failures}, and each
     * other enchantment not written, and each level written as 1 in place of another, adds a line to
     * {@code warnings} that starts with {@code subject}.
     */
    private static Map<String, Integer> keyedEnchantments(@Nullable ConfigurationSection section,
                                                          List<String> failures, List<String> warnings,
                                                          String subject) {
        Map<String, Integer> enchantments = new LinkedHashMap<>();
        if (section == null) {
            return enchantments;
        }
        for (String enchantment : section.getKeys(false)) {
            EnchantmentRead read = enchantmentRead(enchantment);
            switch (read) {
                case FAILS -> failures.add("the enchantment '" + enchantment + "' " + ENCHANTMENT_KEY_FAILS);
                case INVALID -> warnings.add(subject + ": the enchantment '" + enchantment + "' is not a valid"
                    + " namespaced key, so CrazyVouchers skips it; not imported");
                case NONE -> warnings.add(subject + ": the enchantment '" + enchantment + "' is not an enchantment of"
                    + " Minecraft, so CrazyVouchers skips it; not imported");
                case MINECRAFT, OTHER -> {
                    Object value = section.get(enchantment);
                    OptionalInt own = value instanceof ConfigurationSection nested
                        ? wholeNumber(nested.get(enchantment)) : OptionalInt.empty();
                    int level = own.orElse(1);
                    String example = enchantment + ": {" + enchantment + ": "
                        + (wholeNumber(value).isPresent() ? value : "5") + "}";
                    if (value instanceof ConfigurationSection nested) {
                        Object written = nested.get(enchantment);
                        if (own.isEmpty() && written != null) {
                            String shown = written instanceof ConfigurationSection || written instanceof List<?>
                                ? "" : " '" + written + "'";
                            warnings.add(subject + ": the level" + shown + " of enchantment " + enchantment
                                + " is not a whole number as CrazyVouchers 6.0.2 reads one, so it gives level 1, and"
                                + " so does the import");
                        } else if (own.isEmpty()) {
                            warnings.add(subject + ": enchantment " + enchantment + " gets level 1, since"
                                + " CrazyVouchers 6.0.2 reads a level only under a key of the enchantment's own name,"
                                + " such as " + example);
                        }
                    } else if (wholeNumber(value).orElse(0) != 1) {
                        warnings.add(subject + ": enchantment " + enchantment + " gets level 1, not " + value
                            + ", since CrazyVouchers 6.0.2 reads a level only under a key of the enchantment's own"
                            + " name, such as " + example);
                    }
                    String failure = levelFailure(enchantment, read, level);
                    if (failure != null) {
                        failures.add(failure);
                    } else if (enchantment.contains(".")) {
                        warnings.add(subject + ": the enchantment '" + enchantment + "' has a dot, which ProVouchers"
                            + " reads as a nested key; not imported");
                    } else {
                        enchantments.put(enchantment, level);
                    }
                }
            }
        }
        return enchantments;
    }

    /** A trim Fusion applies, or none, and the reason it fails when it throws. */
    private record Trim(@Nullable Map<String, Object> trim, @Nullable String failure) {
    }

    /**
     * The trim Fusion applies for {@code pattern} and {@code material}: none when either is empty, and otherwise
     * as each reads as a key, the material first.
     */
    private static Trim trim(String pattern, String material) {
        if (pattern.isEmpty() || material.isEmpty()) {
            return new Trim(null, null);
        }
        for (Map.Entry<String, String> part : List.of(Map.entry("material", material), Map.entry("pattern", pattern))) {
            switch (registryKey(part.getValue())) {
                case FAILS -> {
                    return new Trim(null, "the trim " + part.getKey() + " '" + part.getValue() + "' " + KEY_FAILS);
                }
                case IGNORED -> {
                    return new Trim(null, null);
                }
                case VALID -> {
                }
            }
        }
        Map<String, Object> trim = new LinkedHashMap<>();
        trim.put("material", material);
        trim.put("pattern", pattern);
        return new Trim(trim, null);
    }

    /**
     * Whether the import writes the trim that {@code setting} gives {@code resolved}, or the item read from
     * {@code data} in its place as {@code fromData} says. Fusion puts a trim whose material and pattern the server
     * has on any item, and ProVouchers trims only an item of {@link #TRIMMED}. An item read from {@code data} or of
     * a plugin ProVouchers builds items of, whose kind the import does not know, gets the trim and a line. Any other
     * item gets the trim only when the item ProVouchers shows or gives for it, the fallback of an item of a plugin it
     * cannot build included, is of {@link #TRIMMED}, and a line otherwise. Each line starts with {@code subject}.
     */
    private static boolean writesTrim(ItemId resolved, boolean fromData, String setting, String subject,
                                      List<String> warnings) {
        if (fromData || resolved instanceof ItemId.Plugin plugin && plugin.buildable()) {
            warnings.add(subject + ": " + setting + " is set on an item whose kind the import does not know, so if"
                + " the server has that trim material and pattern and that item is not " + TRIMMED_ITEMS
                + ", CrazyVouchers gives it the trim, which ProVouchers does not");
            return true;
        }
        String shown = switch (resolved) {
            case ItemId.Vanilla(String material) -> material;
            case ItemId.Plugin plugin -> plugin.fallback();
            case ItemId.Stone _, ItemId.Fails _ -> "STONE";
        };
        if (TRIMMED.contains(shown)) {
            return true;
        }
        String item = shown.toLowerCase(Locale.ROOT);
        warnings.add(subject + ": " + setting + " is not imported, since ProVouchers trims only " + TRIMMED_ITEMS
            + (resolved instanceof ItemId.Plugin plugin
                ? ", and the import writes " + item + " in place of the " + plugin.plugin() + " item " + plugin.id()
                    + ", which CrazyVouchers gives the trim if the server has that trim material and pattern"
                : ", while CrazyVouchers gives any item a trim whose material and pattern the server has, this "
                    + item + " included"));
        return false;
    }

    /**
     * The value at {@code path}, read one dot-separated part at a time, so that it reads a section read with each key
     * kept whole as a section read with each dot splitting the key.
     */
    @Nullable
    private static Object at(ConfigurationSection section, String path) {
        String[] parts = path.split("\\.");
        ConfigurationSection current = section;
        for (int i = 0; i < parts.length - 1 && current != null; i++) {
            current = current.getConfigurationSection(parts[i]);
        }
        return current == null ? null : current.get(parts[parts.length - 1]);
    }

    /**
     * Adds the path of each value of {@code section} that is not a section to {@code paths}, its parts joined by
     * {@link #WHOLE_KEYS}.
     */
    private static void leaves(ConfigurationSection section, String prefix, List<String> paths) {
        for (String key : section.getKeys(false)) {
            ConfigurationSection child = section.getConfigurationSection(key);
            if (child == null) {
                paths.add(prefix + key);
            } else {
                leaves(child, prefix + key + WHOLE_KEYS, paths);
            }
        }
    }

    /**
     * {@code value} as Configurate reads a text: a text, number or boolean as written, and anything else as
     * {@code def}.
     */
    private static String scalar(@Nullable Object value, String def) {
        return switch (value) {
            case String text -> text;
            case Number number -> number.toString();
            case Boolean on -> on.toString();
            case null, default -> def;
        };
    }

    private static void putIfPresent(Map<String, Object> out, String key, @Nullable Object value) {
        if (value != null) {
            out.put(key, value);
        }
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

    /**
     * Adds one line to {@code warnings} naming each CrazyVouchers message that holds {@code {prefix}} and is written
     * without it: {@code options.message}, written as the {@code message} reward, and
     * {@code options.whitelist-worlds.message} and {@code options.required-placeholders-message}, written as the
     * {@code deny} text of the {@code world} and {@code papi} conditions of {@code conditions}. CrazyVouchers fills
     * {@code {prefix}} in each of them with its prefix.
     */
    private static void warnRemovedPrefix(ConfigurationSection v, List<Map<String, Object>> conditions,
                                          List<String> warnings, String id) {
        Set<String> written = new LinkedHashSet<>();
        if (message(v, "options.message") != null) {
            written.add("options.message");
        }
        for (Map<String, Object> condition : conditions) {
            String path = switch (String.valueOf(condition.get("type"))) {
                case "world" -> "options.whitelist-worlds.message";
                case "papi" -> "options.required-placeholders-message";
                default -> null;
            };
            if (path != null && condition.containsKey("deny")) {
                written.add(path);
            }
        }
        List<String> prefixed = written.stream()
            .filter(path -> stringList(v, path).stream().anyMatch(line -> line.contains("{prefix}")))
            .toList();
        if (!prefixed.isEmpty()) {
            boolean one = prefixed.size() == 1;
            warnings.add(id + ": " + listed(prefixed) + (one ? " holds" : " hold") + " {prefix}, which CrazyVouchers"
                + " fills with its prefix, while the import removes it, so the message" + (one ? " shows" : "s show")
                + " without the prefix");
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
     * Saves {@code data} to {@code target}, where no file is, and adds the definition to {@code imported}, or to
     * {@code skipped} when the file cannot be written, after deleting the part of it that was written, so that no
     * partial definition loads. Returns whether it was saved.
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
            saver.save(out, target);
            imported.add(kind + " " + id);
            return true;
        } catch (IOException ex) {
            if (target.isFile()) {
                target.delete();
            }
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

    private static String sanitizeId(String name) {
        return name.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9_-]", "_");
    }
}

package so.alaz.provouchers.comficonf;

import com.comficonf.api.bukkit.SectionMapper;
import com.comficonf.api.schema.ConfigField;
import com.comficonf.api.schema.ConfigSchema;
import com.comficonf.api.schema.VisibilityCondition;
import so.alaz.provouchers.config.RedeemLimits;
import so.alaz.provouchers.config.StashExpiry;

/**
 * Editable fields of config.yml. Undeclared keys ({@code cooldown.tiers}, whose keys are tier names) are never sent
 * to ComfiConf and are kept on every write. {@code shop.listings} is a keyed section: each listing is stored as a
 * section under its name, which is the listing's {@code id} field.
 *
 * <p>config.yml files written by older ProVouchers versions can lack {@code storage.ssl-mode} and every key outside
 * {@code storage} except {@code anti-dupe.remove-on-discovery}, and the plugin has a default for each of them, so
 * those fields are {@code optional()}. Every field the plugin reads only in {@code onEnable} is
 * {@code restartRequired()}; {@code stash.overflow} is read on every give, and the shop title, rows and listings
 * when the shop opens and at each purchase, so they are live.
 */
final class ConfigYmlSchema {

    /** Shows a storage field while {@code storage.backend} names a database server. */
    private static final VisibilityCondition NETWORKED_BACKEND = VisibilityCondition.whenNotEquals("backend", "sqlite");

    /**
     * Shows a field while the sibling {@code enabled} is not {@code false}; a file without the key reads as null, and
     * the plugin treats that as on.
     */
    private static final VisibilityCondition SWITCHED_ON = VisibilityCondition.whenNotEquals("enabled", false);

    private static final String ALIAS = "\\S{1,64}";
    private static final String ALIAS_MESSAGE = "One word per alias, without spaces.";
    private static final String LISTING = "[A-Za-z0-9_-]{1,64}";
    private static final String NODE = "\\S{1,128}";

    private ConfigYmlSchema() {
    }

    static SectionMapper mapper() {
        return SectionMapper.builder(create()).keyedSection("shop.listings").build();
    }

    static ConfigSchema create() {
        return ConfigSchema.of(
            ConfigField.stringList("command-aliases").label("/voucher aliases")
                .description("Extra names for /voucher, such as pv when no other plugin uses it (PlayerVaults "
                    + "does). An empty list registers none; /voucher itself always works. Aliases are lower-cased.")
                .optional().uniqueItems().ordered(false).itemPattern(ALIAS, ALIAS_MESSAGE).placeholder("vouchers")
                .restartRequired(),
            ConfigField.object("locale").label("Language").fields(
                ConfigField.string("default").label("Default language")
                    .description("Code of the language file used for plugin messages and the console: "
                        + "lang/<code>.yml in the plugin folder, for example de for lang/de.yml. Keys a "
                        + "translation leaves out, and an empty value, fall back to English.")
                    .optional().pattern("[A-Za-z0-9_.-]{1,32}",
                        "Use the name of a file in the lang folder without .yml, for example en or de.")
                    .placeholder("en").restartRequired(),
                ConfigField.bool("per-player").label("Per-player language")
                    .description("Show each player the messages in their Minecraft client language when a "
                        + "matching lang/<code>.yml exists, otherwise in the default language.")
                    .optional().restartRequired()),
            ConfigField.object("storage").label("Storage").fields(
                ConfigField.enumeration("backend")
                    .description("SQLite is a file in the plugin folder and needs no extra setup; the others "
                        + "connect to a database server with the settings below.")
                    .choice("sqlite", "SQLite").choice("mysql", "MySQL").choice("mariadb", "MariaDB")
                    .choice("postgres", "PostgreSQL").restartRequired(),
                ConfigField.string("host").placeholder("localhost").visibleWhen(NETWORKED_BACKEND)
                    .restartRequired(),
                ConfigField.integer("port").range(0, 65535)
                    .description("0 uses the backend's default port: 3306 for MySQL and MariaDB, 5432 for "
                        + "PostgreSQL.")
                    .visibleWhen(NETWORKED_BACKEND).restartRequired(),
                ConfigField.string("database").visibleWhen(NETWORKED_BACKEND).restartRequired(),
                ConfigField.string("username").visibleWhen(NETWORKED_BACKEND).restartRequired(),
                ConfigField.string("password").optional().writeOnly().visibleWhen(NETWORKED_BACKEND)
                    .restartRequired(),
                ConfigField.enumeration("ssl-mode").label("SSL mode")
                    .description("Encryption of the connection to the database server. Prefer connects to MariaDB "
                        + "unencrypted, since its driver has no such mode.")
                    .choice("disable", "Disable", "Not encrypted.")
                    .choice("prefer", "Prefer", "Encrypted when the server offers TLS; the certificate is not "
                        + "checked.")
                    .choice("trust", "Trust", "Always encrypted; the certificate is not checked. Fails on a server "
                        + "without TLS.")
                    .choice("verify-full", "Verify", "Encrypted; the certificate and host name are checked against "
                        + "Java's trust store. MariaDB 11.4 and later can instead prove a certificate through the "
                        + "password, without a host name check.")
                    .optional().visibleWhen(NETWORKED_BACKEND).restartRequired(),
                ConfigField.integer("pool-size").label("Connection pool size")
                    .description("Most database connections ProVouchers keeps open at once.").min(1)
                    .unit("connections").visibleWhen(NETWORKED_BACKEND).restartRequired()),
            ConfigField.object("anti-dupe").label("Anti-dupe").fields(
                ConfigField.bool("remove-on-discovery")
                    .description("Remove a duplicate voucher found on redeem instead of returning it to the "
                        + "player. Anti-dupe covers vouchers with stackable: false; stackable vouchers are not "
                        + "tracked."),
                ConfigField.object("warning").label("Duplicate warning").fields(
                    ConfigField.bool("enabled")
                        .description("Add a warning line to the lore of a duplicate that is returned to the "
                            + "player (Remove on discovery off).")
                        .optional(),
                    ConfigField.string("text").label("Warning line").description("MiniMessage text.")
                        .optional().placeholder("<red>This item has been duplicated")),
                ConfigField.object("notify").label("Staff alerts").fields(
                    ConfigField.bool("enabled")
                        .description("Alert players with provouchers.notify when a duplicate voucher is caught. "
                            + "The message is staff.duplicate-alert in the language file.")
                        .optional())),
            ConfigField.object("redeem").label("Redeeming").fields(
                ConfigField.bool("left-click-preview")
                    .description("Left-click a held voucher to preview its rewards in a menu. Experimental.")
                    .optional(),
                ConfigField.bool("block-entity-use")
                    .description("Keep a held voucher from acting on a mob, armor stand or other entity, where "
                        + "the game can spend it with no reward. While a voucher is held this also stops "
                        + "trading, mounting and clicking a non-player NPC. Item frames are always blocked.")
                    .optional(),
                ConfigField.bool("batch-open-quiet")
                    .description("When a stack is opened at once (shift-right-click), show one summary line "
                        + "instead of the messages, titles and sounds of every voucher.")
                    .optional(),
                ConfigField.integer("confirm-window-seconds").label("Confirmation window")
                    .description("How long the confirmation of a voucher with two-step-authentication: true "
                        + "stays valid. In the menu style, Redeem works while the menu is open, and the "
                        + "window counts from when the menu opens.")
                    .optional().min(1).unit("seconds"),
                ConfigField.enumeration("confirm-style").label("Confirmation style")
                    .choice("chat", "Chat", "Click again after a chat prompt.")
                    .choice("gui", "Menu", "A confirm or cancel menu showing the voucher.")
                    .optional(),
                ConfigField.object("rate-limit").label("Rate limit").fields(
                    ConfigField.bool("enabled")
                        .description("Limit how fast one player can start redeems: right-clicks on a voucher and the "
                            + "player's own /voucher redeem, together. Players with provouchers.bypass.rate-limit "
                            + "are not limited.")
                        .optional(),
                    ConfigField.integer("burst").label("Redeems at once")
                        .description("Redeems a player can start at once before the limit applies.")
                        .optional().range(RedeemLimits.MIN_RATE, RedeemLimits.MAX_RATE).unit("redeems")
                        .visibleWhen(SWITCHED_ON),
                    ConfigField.integer("per-second").label("Redeems per second")
                        .description("Redeems a player can start each second after that. Holding right-click on a "
                            + "voucher sends about 5 a second, 10 with a voucher in each hand.")
                        .optional().range(RedeemLimits.MIN_RATE, RedeemLimits.MAX_RATE).unit("redeems")
                        .visibleWhen(SWITCHED_ON)),
                ConfigField.object("code-guessing").label("Unknown codes").fields(
                    ConfigField.bool("enabled")
                        .description("Limit how many unknown codes a player can try with /voucher redeem. While a "
                            + "player is over the limit, every code is refused with the time left. Players with "
                            + "provouchers.bypass.code-guessing are not counted.")
                        .optional(),
                    ConfigField.integer("unknown-codes").label("Unknown codes at once")
                        .description("Unknown codes a player can try at once before waiting.")
                        .optional().range(RedeemLimits.MIN_UNKNOWN_CODES, RedeemLimits.MAX_UNKNOWN_CODES)
                        .unit("codes").visibleWhen(SWITCHED_ON),
                    ConfigField.string("per").label("Per")
                        .description("After those, one more code each time this time divided by that number "
                            + "passes: a number followed by s, m, h or d, at most 1d.")
                        .optional().pattern(RedeemLimits.PER_PATTERN,
                            "Use a number followed by s, m, h or d, for example 10m.")
                        .placeholder("10m").visibleWhen(SWITCHED_ON),
                    ConfigField.bool("notify-staff")
                        .description("Tell players with provouchers.notify when a player reaches the limit, once until "
                            + "that player's whole allowance is back. The message is staff.code-guessing in the "
                            + "language file.")
                        .optional().visibleWhen(SWITCHED_ON))),
            ConfigField.object("auto-give").label("Auto-give").fields(
                ConfigField.stringList("first-join").label("First-join vouchers")
                    .description("Voucher ids given once to a player joining the server for the first time, "
                        + "and bundles written as @ and the bundle id, such as @starter. The ids are looked up at "
                        + "each join; an unknown id is logged.")
                    .optional().itemMinLength(1).placeholder("welcome_crate").restartRequired()),
            ConfigField.object("stash").label("Stash").fields(
                ConfigField.bool("enabled")
                    .description("The Stash holds virtual vouchers a player claims from a menu (/stash). Gives "
                        + "to offline players and overflow can land there instead of being lost.")
                    .optional().restartRequired(),
                ConfigField.stringList("command-aliases").label("/stash aliases")
                    .description("Extra names for /stash. Aliases are lower-cased.")
                    .optional().uniqueItems().ordered(false).itemPattern(ALIAS, ALIAS_MESSAGE)
                    .placeholder("rewards").restartRequired(),
                ConfigField.string("title").label("Menu title").description("MiniMessage text.")
                    .optional().placeholder("<gradient:#FFD700:#FF8A00>Your Stash"),
                ConfigField.integer("rows").label("Menu rows")
                    .description("Height of the Stash menu. It always has at least 3 rows, so 1 and 2 show as 3.")
                    .range(1, 6).optional(),
                ConfigField.bool("notify-on-join")
                    .description("Tell a joining player when rewards are waiting in their Stash.")
                    .optional().restartRequired(),
                ConfigField.string("expire-after")
                    .description("Stash entries lapse after this time: a number followed by s, m, h or d, for "
                        + "example 30d. Empty keeps them until claimed.")
                    .optional().pattern(StashExpiry.PATTERN,
                        "Use a number followed by s, m, h or d, for example 30d, or leave it empty.")
                    .placeholder("30d").restartRequired(),
                ConfigField.enumeration("overflow")
                    .description("What happens when a give does not fit in the player's inventory. Used while "
                        + "the Stash is enabled.")
                    .choice("drop", "Drop", "Drop the items that do not fit.")
                    .choice("stash", "Stash", "Queue the items that do not fit in the player's Stash.")
                    .optional()),
            ConfigField.object("shop").label("Shop").fields(
                ConfigField.bool("enabled")
                    .description("A menu (/vouchershop) where players buy vouchers with the server economy through "
                        + "Vault. Nothing is for sale until you add listings; ProVouchers sets no prices.")
                    .optional().restartRequired(),
                ConfigField.stringList("command-aliases").label("/vouchershop aliases")
                    .description("Extra names for /vouchershop, such as shop when no other plugin uses it. An alias "
                        + "never replaces another plugin's command. Aliases are lower-cased.")
                    .optional().uniqueItems().ordered(false).itemPattern(ALIAS, ALIAS_MESSAGE)
                    .placeholder("vshop").restartRequired(),
                ConfigField.string("title").label("Menu title").description("MiniMessage text.")
                    .optional().placeholder("<gradient:#FFD700:#FF8A00>Voucher Shop"),
                ConfigField.integer("rows").label("Menu rows")
                    .description("Height of the shop menu. It always has at least 3 rows, so 1 and 2 show as 3.")
                    .range(1, 6).optional(),
                ConfigField.objectList("listings").label("Listings").itemLabel("listing").itemKey("id")
                    .description("What the shop sells, in menu order. Every price here is yours to set.")
                    .fields(
                        ConfigField.string("id").label("Listing")
                            .pattern(LISTING, "Letters, digits, _ and -, up to 64 characters."),
                        ConfigField.string("voucher")
                            .description("Id of the voucher to sell. Empty sells the voucher named like the listing.")
                            .optional(),
                        ConfigField.decimal("price")
                            .description("What one purchase costs in your economy's money. It is rounded to the "
                                + "economy's decimal places when charged.")
                            .min(0.0001),
                        ConfigField.integer("amount")
                            .description("Copies of the voucher one purchase gives; 1 when empty.").range(1, 64)
                            .optional(),
                        ConfigField.string("permission")
                            .description("A permission a player needs to see and buy this listing. Empty: everyone "
                                + "who can open the shop.")
                            .optional().pattern(NODE, "One permission node, without spaces."))
                    .optional()),
            ConfigField.object("placeholders").label("Placeholders").fields(
                ConfigField.bool("enabled")
                    .description("Provide %provouchers_...% to PlaceholderAPI and <provouchers_...> to "
                        + "MiniPlaceholders for scoreboards, tab lists and holograms.")
                    .optional().restartRequired()),
            ConfigField.object("metrics").label("Metrics").fields(
                ConfigField.bool("enabled").label("Submit usage statistics")
                    .description("Submit pseudonymous usage statistics to bStats and FastStats.")
                    .optional().restartRequired()));
    }
}

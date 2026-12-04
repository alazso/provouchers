package so.alaz.provouchers.reward;

import org.jetbrains.annotations.Nullable;

import java.util.Locale;

/**
 * The kinds of reward action a voucher can run. Each reward line in config is
 * written as {@code "<type>: <payload>"}, or as the keyword alone for a type with a
 * {@link #defaultValue()}; the leading keyword, or one of its aliases, maps to one
 * of these values.
 */
public enum RewardType {

    /** Run a command from the server console. */
    CONSOLE_COMMAND,
    /** Run a command as the redeeming player. */
    PLAYER_COMMAND,
    /** Send a private message to the redeeming player. */
    MESSAGE,
    /** Broadcast a message to the whole server. */
    BROADCAST,
    /** Show a title (and optional subtitle, separated by {@code |}) to the player. */
    TITLE,
    /** Show an action bar message to the player. */
    ACTIONBAR,
    /** Play a sound (a namespaced key) to the player. */
    SOUND,
    /** Give an item: a vanilla material or a {@code provider:id} custom item. */
    ITEM,
    /** Give or take currency through the server's economy (Vault and compatibles). */
    CURRENCY,
    /** Give experience points or levels. */
    XP,
    /** Add or remove a permission group (LuckPerms), optionally for a duration. */
    GROUP,
    /** Set or clear a permission node (LuckPerms). */
    PERMISSION,
    /** Post a message to a Discord webhook (a URL or a configured {@code @name}). */
    DISCORD,
    /** Restore health: all of it, a number of points, or a percent of the player's maximum. */
    HEAL,
    /** Restore food and saturation. */
    FEED,
    /** Apply a potion effect to the player. */
    POTION_EFFECT,
    /** Repair damaged items in the player's hands, armor or whole inventory. */
    REPAIR,
    /** Teleport the player to coordinates, a named location or a world's spawn point. */
    TELEPORT,
    /** Give copies of a voucher, as {@code /voucher give} does. */
    VOUCHER,
    /**
     * Give copies of a voucher bundle: each voucher it lists that is loaded and fits one give, delivered as
     * {@code /voucher bundle give} delivers it. The others are logged.
     */
    BUNDLE;

    /**
     * Resolves a reward keyword (case-insensitive) to its type, or {@code null}
     * if the keyword is not recognised.
     */
    @Nullable
    public static RewardType fromKeyword(String keyword) {
        return switch (keyword.trim().toLowerCase(Locale.ROOT)) {
            case "command", "console-command", "console" -> CONSOLE_COMMAND;
            case "player-command", "p-command", "run-as-player" -> PLAYER_COMMAND;
            case "message", "msg", "tell" -> MESSAGE;
            case "broadcast", "announce" -> BROADCAST;
            case "title" -> TITLE;
            case "actionbar", "action-bar" -> ACTIONBAR;
            case "sound" -> SOUND;
            case "item", "give-item", "itemsadder", "ia", "oraxen", "nexo" -> ITEM;
            case "currency", "economy", "money", "eco" -> CURRENCY;
            case "xp", "experience", "exp" -> XP;
            case "group", "rank" -> GROUP;
            case "permission", "perm" -> PERMISSION;
            case "discord" -> DISCORD;
            case "heal", "health" -> HEAL;
            case "feed", "food", "hunger" -> FEED;
            case "effect", "potion-effect", "potion" -> POTION_EFFECT;
            case "repair", "fix" -> REPAIR;
            case "teleport", "tp" -> TELEPORT;
            case "voucher" -> VOUCHER;
            case "bundle" -> BUNDLE;
            default -> null;
        };
    }

    /**
     * The value a line of this type stands for when it gives none, written as just its keyword or as
     * {@code "<keyword>:"} with nothing after the colon, or {@code null} when the type needs a value.
     */
    public @Nullable String defaultValue() {
        return switch (this) {
            case HEAL, FEED -> "full";
            case REPAIR -> "held";
            case CONSOLE_COMMAND, PLAYER_COMMAND, MESSAGE, BROADCAST, TITLE, ACTIONBAR, SOUND, ITEM, CURRENCY, XP,
                 GROUP, PERMISSION, DISCORD, POTION_EFFECT, TELEPORT, VOUCHER, BUNDLE -> null;
        };
    }

    /**
     * If {@code keyword} is a provider alias (such as {@code itemsadder}), the
     * canonical provider prefix to prepend to the item reference; otherwise
     * {@code null}. {@code "itemsadder: foo"} thus means {@code "item: itemsadder:foo"}.
     */
    @Nullable
    public static String providerPrefix(String keyword) {
        return switch (keyword.trim().toLowerCase(Locale.ROOT)) {
            case "itemsadder", "ia" -> "itemsadder";
            case "oraxen" -> "oraxen";
            case "nexo" -> "nexo";
            default -> null;
        };
    }
}

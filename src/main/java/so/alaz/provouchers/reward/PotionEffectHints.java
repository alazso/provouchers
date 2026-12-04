package so.alaz.provouchers.reward;

import org.jetbrains.annotations.Nullable;

import java.util.Locale;
import java.util.Map;
import java.util.function.Predicate;

/**
 * Suggests the current key for an effect key that is not known: the old Bukkit names (such as
 * {@code INCREASE_DAMAGE} for {@code strength}) and keys written with hyphens instead of underscores. A
 * suggestion is a candidate only; the caller checks it against the effect registry before showing it.
 */
public final class PotionEffectHints {

    private static final Map<String, String> BUKKIT_NAMES = Map.of(
        "slow", "slowness",
        "fast_digging", "haste",
        "slow_digging", "mining_fatigue",
        "increase_damage", "strength",
        "heal", "instant_health",
        "harm", "instant_damage",
        "jump", "jump_boost",
        "confusion", "nausea",
        "damage_resistance", "resistance");

    private PotionEffectHints() {
    }

    /**
     * The key to suggest for {@code key}, or {@code null} when there is none. The key is read in lower case,
     * with or without the {@code minecraft:} namespace.
     */
    public static @Nullable String suggest(String key) {
        String name = key.trim().toLowerCase(Locale.ROOT);
        if (name.startsWith("minecraft:")) {
            name = name.substring("minecraft:".length());
        }
        String renamed = BUKKIT_NAMES.get(name);
        if (renamed != null) {
            return renamed;
        }
        String underscored = name.replace('-', '_');
        return underscored.equals(name) ? null : underscored;
    }

    /**
     * The text to append to a message about an unknown effect key: <code> (did you mean '&lt;key&gt;'?)</code>
     * when {@link #suggest} has a suggestion that {@code known} accepts, and an empty string otherwise.
     */
    public static String didYouMean(String key, Predicate<String> known) {
        String suggestion = suggest(key);
        return suggestion != null && known.test(suggestion) ? " (did you mean '" + suggestion + "'?)" : "";
    }
}

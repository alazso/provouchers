package so.alaz.provouchers.platform;

import io.papermc.paper.registry.RegistryAccess;
import io.papermc.paper.registry.RegistryKey;
import org.bukkit.NamespacedKey;
import org.bukkit.potion.PotionEffectType;
import org.jetbrains.annotations.Nullable;

import java.util.Locale;

/**
 * Looks up potion effect types in the server's effect registry, which needs a running server. The registry
 * is frozen once the server has started, so a lookup is safe from any thread.
 */
public final class PotionEffects {

    private PotionEffects() {
    }

    /**
     * The effect type for {@code text}, read in lower case, with or without the {@code minecraft:} namespace,
     * or {@code null} when the text is not a valid key or names no effect.
     */
    public static @Nullable PotionEffectType find(String text) {
        NamespacedKey key = NamespacedKey.fromString(text.toLowerCase(Locale.ROOT));
        return key == null ? null : RegistryAccess.registryAccess().getRegistry(RegistryKey.MOB_EFFECT).get(key);
    }

    /** Whether {@code text} names an effect type, as {@link #find} reads it. */
    public static boolean isKnown(String text) {
        return find(text) != null;
    }
}

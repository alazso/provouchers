package so.alaz.provouchers.hook;

import org.bukkit.OfflinePlayer;
import org.jetbrains.annotations.Nullable;

/**
 * Economy operations behind one interface, backing the currency reward, the economy condition and the voucher
 * shop.
 */
public interface EconomyHook extends Hook {

    /** {@code true} if the player can afford the amount. */
    boolean has(OfflinePlayer player, double amount);

    /** Withdraws the amount; returns {@code true} on success. */
    boolean withdraw(OfflinePlayer player, double amount);

    /** Deposits the amount; returns {@code true} on success. */
    boolean deposit(OfflinePlayer player, double amount);

    /**
     * The number of decimal places an amount of this economy is rounded to, from 0 to 4. The default is 2.
     */
    default int scale() {
        return 2;
    }

    /**
     * The economy's own text for {@code amount}, or {@code null} when it gives none. The default is {@code null}.
     *
     * <p>The text is returned as the economy gave it. It can hold legacy colour codes and is not MiniMessage.
     */
    default @Nullable String format(double amount) {
        return null;
    }

    /**
     * The {@link #scale()} of an economy that keeps {@code fractionalDigits} decimal places: at most 4, and 2 when
     * {@code fractionalDigits} is negative, which is how an economy reports no rounding.
     */
    static int scaleOf(int fractionalDigits) {
        return fractionalDigits < 0 ? 2 : Math.min(4, fractionalDigits);
    }
}

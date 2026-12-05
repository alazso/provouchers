package so.alaz.provouchers.hook;

import net.milkbowl.vault.economy.Economy;
import org.bukkit.Bukkit;
import org.bukkit.OfflinePlayer;
import org.jetbrains.annotations.Nullable;
import so.alaz.provouchers.metrics.ErrorReports;
import so.alaz.provouchers.platform.Classes;

/**
 * Vault-backed {@link EconomyHook}, using the economy provider registered with Bukkit's services
 * manager. Lookups are guarded and wrapped, so a missing Vault, or Vault with no economy plugin
 * behind it, degrades to unavailable/no-op. {@link #scale()} and {@link #format(double)} give the
 * defaults of {@link EconomyHook} when the economy is missing or its call throws.
 */
public final class VaultEconomyHook implements EconomyHook {

    private final boolean present = Classes.present("net.milkbowl.vault.economy.Economy", getClass());

    @Override
    public String name() {
        return "Vault";
    }

    @Override
    public boolean isAvailable() {
        return present && economy() != null;
    }

    @Override
    public boolean has(OfflinePlayer player, double amount) {
        Economy economy = economy();
        return economy != null && economy.has(player, amount);
    }

    @Override
    public boolean withdraw(OfflinePlayer player, double amount) {
        Economy economy = economy();
        return economy != null && economy.withdrawPlayer(player, amount).transactionSuccess();
    }

    @Override
    public boolean deposit(OfflinePlayer player, double amount) {
        Economy economy = economy();
        return economy != null && economy.depositPlayer(player, amount).transactionSuccess();
    }

    /** {@link EconomyHook#scaleOf} of the economy's fractional digits. */
    @Override
    public int scale() {
        Economy economy = economy();
        if (economy == null) {
            return EconomyHook.super.scale();
        }
        try {
            return EconomyHook.scaleOf(economy.fractionalDigits());
        } catch (Throwable ex) {
            ErrorReports.report("hook.vault", ex);
            return EconomyHook.super.scale();
        }
    }

    /** The economy's {@code format} text; a blank text reads as none. */
    @Override
    @Nullable
    public String format(double amount) {
        Economy economy = economy();
        if (economy == null) {
            return EconomyHook.super.format(amount);
        }
        try {
            String text = economy.format(amount);
            return text == null || text.isBlank() ? EconomyHook.super.format(amount) : text;
        } catch (Throwable ex) {
            ErrorReports.report("hook.vault", ex);
            return EconomyHook.super.format(amount);
        }
    }

    @Nullable
    private Economy economy() {
        try {
            var registration = Bukkit.getServicesManager().getRegistration(Economy.class);
            return registration != null ? registration.getProvider() : null;
        } catch (Throwable ex) {
            ErrorReports.report("hook.vault", ex);
            // A broken or version-incompatible Vault degrades to unavailable.
            return null;
        }
    }
}

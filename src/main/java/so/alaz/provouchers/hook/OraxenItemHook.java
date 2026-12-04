package so.alaz.provouchers.hook;

import io.th0rgal.oraxen.api.OraxenItems;
import io.th0rgal.oraxen.mechanics.provided.gameplay.durability.DurabilityMechanicFactory;
import org.bukkit.Bukkit;
import org.bukkit.inventory.ItemStack;
import org.jetbrains.annotations.Nullable;
import so.alaz.provouchers.metrics.ErrorReports;
import so.alaz.provouchers.platform.Classes;

/**
 * Oraxen-backed {@link ItemHook}. Lookups are guarded and wrapped, so a missing Oraxen degrades to
 * {@code null} instead of throwing.
 */
public final class OraxenItemHook implements ItemHook {

    private final boolean present = Classes.present("io.th0rgal.oraxen.api.OraxenItems", getClass());
    private final boolean durabilityMechanic = Classes.present(
        "io.th0rgal.oraxen.mechanics.provided.gameplay.durability.DurabilityMechanicFactory", getClass());

    @Override
    public String name() {
        return "Oraxen";
    }

    @Override
    public boolean isAvailable() {
        return present && Bukkit.getPluginManager().isPluginEnabled("Oraxen");
    }

    @Override
    @Nullable
    public ItemStack createItem(String id) {
        try {
            return OraxenItems.exists(id) ? OraxenItems.getItemById(id).build() : null;
        } catch (Throwable ex) {
            ErrorReports.report("hook.oraxen", ex);
            return null;
        }
    }

    /**
     * Whether the item uses Oraxen's durability mechanic, which keeps its own count. Oraxen deprecates that
     * mechanic on 1.20.5 and later for the vanilla durability component, which a vanilla damage change keeps.
     */
    @Override
    @SuppressWarnings("removal")
    public boolean ownsDurability(ItemStack item) {
        if (!durabilityMechanic) {
            return false;
        }
        try {
            DurabilityMechanicFactory durability = DurabilityMechanicFactory.get();
            return durability != null && durability.getMechanic(item) != null;
        } catch (Throwable ex) {
            ErrorReports.report("hook.oraxen", ex);
            return false;
        }
    }
}

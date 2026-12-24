package so.alaz.provouchers.gui;

import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.jetbrains.annotations.Nullable;

/**
 * Marks an inventory as a ProVouchers menu and carries its {@link GuiSession}. Menus are recognised in
 * events by this holder, never by title.
 */
final class GuiHolder implements InventoryHolder {

    GuiSession session;
    @Nullable Inventory backing;

    @Override
    public Inventory getInventory() {
        return backing;
    }

    /**
     * The menu holder of {@code inventory}, or null when it is not a ProVouchers menu.
     *
     * <p>A menu has no location, so an inventory with one (a block or an entity) is ruled out before its holder is
     * read. Paper resolves a block container's holder by reading the block from the world, which loads the block's
     * chunk when it is not loaded, and that load throws while the server is removing a player or unloading chunks.
     * The holder of the rest is read with {@code getHolder(false)}, which takes no snapshot of a container's items.
     */
    static @Nullable GuiHolder of(Inventory inventory) {
        return inventory.getLocation() == null && inventory.getHolder(false) instanceof GuiHolder holder
            ? holder
            : null;
    }
}

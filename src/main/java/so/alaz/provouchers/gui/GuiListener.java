package so.alaz.provouchers.gui;

import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryCloseEvent;
import org.bukkit.event.inventory.InventoryDragEvent;

/**
 * Routes inventory events for ProVouchers menus by holder identity, never by title. Every click in a
 * menu's view is cancelled, including shift-clicks, hotbar swaps, and double-click collects; drags into
 * a menu are blocked; closing a menu untracks its session. Clicks and drags are cancelled again at
 * {@link EventPriority#HIGHEST}, so a listener of another plugin that un-cancels them at a lower priority
 * cannot move items in or out of a menu.
 *
 * <p>These handlers run for every inventory on the server, including a block container closed while its
 * viewer is removed from the world, so a menu is recognised through {@link GuiHolder#of}, which never reads
 * the world.
 */
public final class GuiListener implements Listener {

    private final GuiManager manager;

    public GuiListener(GuiManager manager) {
        this.manager = manager;
    }

    @EventHandler
    public void onClick(InventoryClickEvent event) {
        GuiHolder holder = GuiHolder.of(event.getInventory());
        if (holder == null) {
            return;
        }
        event.setCancelled(true);
        if (event.getClickedInventory() != event.getView().getTopInventory()) {
            return;
        }
        manager.handleClick(holder.session, event.getRawSlot(), event.getClick());
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onClickLate(InventoryClickEvent event) {
        if (GuiHolder.of(event.getInventory()) != null) {
            event.setCancelled(true);
        }
    }

    @EventHandler
    public void onDrag(InventoryDragEvent event) {
        if (dragsIntoMenu(event)) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onDragLate(InventoryDragEvent event) {
        if (dragsIntoMenu(event)) {
            event.setCancelled(true);
        }
    }

    @EventHandler
    public void onClose(InventoryCloseEvent event) {
        GuiHolder holder = GuiHolder.of(event.getInventory());
        if (holder != null) {
            manager.untrack(holder.session);
        }
    }

    /** Whether the drag places items in a slot of a menu's top inventory. */
    private static boolean dragsIntoMenu(InventoryDragEvent event) {
        if (GuiHolder.of(event.getInventory()) == null) {
            return false;
        }
        int topSize = event.getView().getTopInventory().getSize();
        return event.getRawSlots().stream().anyMatch(slot -> slot < topSize);
    }
}

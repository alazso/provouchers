package so.alaz.provouchers.gui;

import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.event.inventory.ClickType;
import org.bukkit.inventory.Inventory;
import org.jetbrains.annotations.Nullable;

import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Opens menus and tracks open sessions. Inventories are identified by a {@link GuiHolder}, never by
 * title; {@link GuiListener} cancels clicks, blocks drags into a menu, and routes clicks and closes here.
 *
 * <p>Must be called from the thread that owns the player (the player's region thread on Folia).
 */
public final class GuiManager {

    private final org.bukkit.plugin.Plugin plugin;
    private final Map<UUID, GuiSession> sessions = new ConcurrentHashMap<>();

    public GuiManager(org.bukkit.plugin.Plugin plugin) {
        this.plugin = plugin;
    }

    public void open(Gui gui, Player player) {
        open(gui, player, 0);
    }

    /**
     * Opens {@code gui} for {@code player} at {@code page} (the menu clamps it when rendering). The menu is
     * tracked only when it opened; one whose opening another plugin cancelled is dropped.
     */
    public void open(Gui gui, Player player, int page) {
        GuiSession session = new GuiSession(player, gui, this);
        session.setPage(page);
        GuiHolder holder = new GuiHolder();
        holder.session = session;
        Inventory inventory = Bukkit.createInventory(holder, clampRows(gui.rows()) * 9, gui.title());
        holder.backing = inventory;
        show(session, inventory);
    }

    /** Renders {@code session} into {@code inventory}, opens it for the viewer, and tracks it if it opened. */
    void show(GuiSession session, Inventory inventory) {
        session.inventory = inventory;
        render(session);
        session.viewer().openInventory(inventory);
        if (isOpen(session)) {
            sessions.put(session.viewer().getUniqueId(), session);
        }
    }

    /**
     * Whether {@code session}'s menu is the inventory its viewer has open, so a later step started from it may
     * still change it. Call it on the viewer's thread.
     */
    public boolean isOpen(GuiSession session) {
        return session.viewer().getOpenInventory().getTopInventory().getHolder(false) instanceof GuiHolder holder
            && holder.session == session;
    }

    public void closeAll() {
        List.copyOf(sessions.values()).forEach(session -> session.viewer().closeInventory());
    }

    void render(GuiSession session) {
        Inventory inventory = session.inventory;
        if (inventory == null) {
            return;
        }
        inventory.clear();
        session.gui().render(session).forEach((slot, button) -> {
            if (slot >= 0 && slot < inventory.getSize()) {
                inventory.setItem(slot, button.item());
            }
        });
    }

    void handleClick(GuiSession session, int rawSlot, ClickType clickType) {
        Button button = session.gui().render(session).get(rawSlot);
        if (button == null) {
            return;
        }
        applyAction(session, button.onClick().handle(new GuiClick(session, clickType)));
    }

    void untrack(GuiSession session) {
        sessions.remove(session.viewer().getUniqueId(), session);
    }

    private void applyAction(GuiSession session, GuiAction action) {
        @Nullable net.kyori.adventure.text.Component message = action.message();
        if (message != null) {
            session.viewer().sendMessage(message);
        }
        switch (action.kind()) {
            case NONE -> {
            }
            case OPEN -> {
                Gui target = action.target();
                if (target != null) {
                    open(target, session.viewer());
                }
            }
        }
    }

    private static int clampRows(int rows) {
        return Math.max(1, Math.min(6, rows));
    }
}

package so.alaz.provouchers.gui;

import org.bukkit.entity.Player;
import org.bukkit.inventory.Inventory;
import org.jetbrains.annotations.Nullable;

/**
 * A live, open menu for one viewer. Carries the current page (for paginated menus) and lets a
 * click handler {@link #refresh()} the menu. Created by the {@link GuiManager} when a {@link Gui}
 * is opened.
 */
public final class GuiSession {

    private final Player viewer;
    private final Gui gui;
    private final GuiManager manager;
    @Nullable Inventory inventory;
    private int page;
    private boolean busy;

    GuiSession(Player viewer, Gui gui, GuiManager manager) {
        this.viewer = viewer;
        this.gui = gui;
        this.manager = manager;
    }

    public Player viewer() {
        return viewer;
    }

    public Gui gui() {
        return gui;
    }

    /** Current page (0-based); meaningful for paginated menus. */
    public int page() {
        return page;
    }

    public void setPage(int page) {
        this.page = page;
    }

    /**
     * Whether a click handler marked this menu as running work that calls back later. Read and written on the
     * viewer's thread only. A closed menu needs no release, and opening a menu creates a session that is not busy.
     */
    public boolean busy() {
        return busy;
    }

    /** Marks this menu as running, or no longer running, work started from it. Call it on the viewer's thread. */
    public void busy(boolean busy) {
        this.busy = busy;
    }

    /** Re-renders the current menu's items (does not change the title). */
    public void refresh() {
        manager.render(this);
    }
}

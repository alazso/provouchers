package so.alaz.provouchers.listener;

import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerQuitEvent;
import so.alaz.provouchers.placeholder.VoucherPlaceholders;

/** Drops the cached placeholder values of a player who quits. */
public final class PlaceholderQuitListener implements Listener {

    private final VoucherPlaceholders placeholders;

    public PlaceholderQuitListener(VoucherPlaceholders placeholders) {
        this.placeholders = placeholders;
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onQuit(PlayerQuitEvent event) {
        placeholders.forget(event.getPlayer().getUniqueId());
    }
}

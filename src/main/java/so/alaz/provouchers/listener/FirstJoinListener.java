package so.alaz.provouchers.listener;

import net.kyori.adventure.text.logger.slf4j.ComponentLogger;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerJoinEvent;
import so.alaz.provouchers.give.BundleService;
import so.alaz.provouchers.give.VoucherGiveService;
import so.alaz.provouchers.voucher.Voucher;
import so.alaz.provouchers.voucher.VoucherRegistry;

import java.util.List;

/**
 * Gives the {@code auto-give.first-join} entries to a player joining the server for the first time: one copy of
 * each voucher id, and one of each bundle named as {@code @} and its id. Entries are resolved on each join, so a
 * voucher or bundle added or fixed by a reload applies without a restart. An unknown voucher or bundle, or a disabled
 * bundle, is logged and not given; a disabled voucher is given, as {@code /voucher give} gives it. A bundle gives each
 * voucher it lists that is loaded and logs the others.
 */
public final class FirstJoinListener implements Listener {

    private final VoucherRegistry registry;
    private final VoucherGiveService giveService;
    private final BundleService bundles;
    private final List<String> entries;
    private final ComponentLogger logger;

    public FirstJoinListener(VoucherRegistry registry, VoucherGiveService giveService, BundleService bundles,
                             List<String> entries, ComponentLogger logger) {
        this.registry = registry;
        this.giveService = giveService;
        this.bundles = bundles;
        this.entries = List.copyOf(entries);
        this.logger = logger;
    }

    @EventHandler
    public void onFirstJoin(PlayerJoinEvent event) {
        Player player = event.getPlayer();
        if (player.hasPlayedBefore()) {
            return;
        }
        for (String entry : entries) {
            if (entry.startsWith("@")) {
                giveBundle(player, entry.substring(1));
                continue;
            }
            Voucher voucher = registry.getVoucher(entry).orElse(null);
            if (voucher == null) {
                logger.warn("auto-give.first-join lists unknown voucher '{}'", entry);
                continue;
            }
            giveService.give(player, voucher, 1);
        }
    }

    private void giveBundle(Player player, String bundleId) {
        try {
            for (String leftOut : bundles.giveAvailable(player, bundleId, 1)) {
                logger.warn("auto-give.first-join bundle '@{}': {}", bundleId, leftOut);
            }
        } catch (IllegalArgumentException ex) {
            logger.warn("auto-give.first-join lists bundle '@{}', which was not given: {}", bundleId, ex.getMessage());
        }
    }
}

package so.alaz.provouchers.gui;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.TextDecoration;
import net.kyori.adventure.text.logger.slf4j.ComponentLogger;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.jetbrains.annotations.Nullable;
import so.alaz.provouchers.config.LiveSettings;
import so.alaz.provouchers.locale.Messages;
import so.alaz.provouchers.platform.ItemBuilder;
import so.alaz.provouchers.platform.Scheduler;
import so.alaz.provouchers.platform.Text;
import so.alaz.provouchers.stash.StashCard;
import so.alaz.provouchers.stash.StashService;
import so.alaz.provouchers.voucher.Voucher;
import so.alaz.provouchers.voucher.VoucherItemFactory;
import so.alaz.provouchers.voucher.VoucherRegistry;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Supplier;
import java.util.concurrent.CompletableFuture;

/**
 * The player's Stash: a paginated chest of their waiting virtual vouchers, one card per
 * {@link StashCard}, rendered from the voucher's icon with an amount, an optional expiry, and a claim
 * hint. The bottom row is a menu bar (previous, claim-all, close, next), separated from the cards by a
 * buffer row of panes. Clicking a card claims the entries it was built from and refreshes; claiming the
 * last one closes the menu. Cards are built and the menu is opened on the viewer's thread.
 *
 * <p>A claim marks its menu {@linkplain GuiSession#busy() busy}, so the menu ignores further card and claim-all
 * clicks until the refresh opens a new one; page turns keep the mark, and navigation and close still act. The
 * refresh after a claim changes nothing once the viewer has closed that menu or opened another inventory.
 *
 * <p>A card whose voucher icon cannot be built is logged and shows a {@linkplain MenuIcons#fallback fallback icon},
 * and can still be claimed. Cards show their tooltip even for a voucher with {@code item.hide-tooltip}.
 */
public final class StashGui {

    private final StashService stashService;
    private final VoucherRegistry registry;
    private final VoucherItemFactory factory;
    private final GuiManager guiManager;
    private final Scheduler scheduler;
    private final Text text;
    private final Messages messages;
    /** Read when a menu opens, so a changed title or height applies without a restart. */
    private final Supplier<LiveSettings> settings;
    private final ComponentLogger logger;
    private final ItemStack pane;

    public StashGui(StashService stashService, VoucherRegistry registry, VoucherItemFactory factory,
                    GuiManager guiManager, Scheduler scheduler, Text text, Messages messages,
                    Supplier<LiveSettings> settings, ComponentLogger logger) {
        this.stashService = stashService;
        this.registry = registry;
        this.factory = factory;
        this.guiManager = guiManager;
        this.scheduler = scheduler;
        this.text = text;
        this.messages = messages;
        this.settings = settings;
        this.logger = logger;
        this.pane = new ItemBuilder(Material.GRAY_STAINED_GLASS_PANE)
            .name(text.render(" ").decoration(TextDecoration.ITALIC, false))
            .build();
    }

    /** Opens the viewer's Stash on its first page. */
    public void open(Player viewer) {
        refresh(viewer, null);
    }

    /**
     * Loads the viewer's cards and opens the menu, on its first page, or after a claim from {@code origin} on the
     * page {@code origin} shows then. After a claim the new menu replaces {@code origin} and an empty Stash closes
     * it, only while {@code origin} is still open.
     */
    private void refresh(Player viewer, @Nullable GuiSession origin) {
        stashService.cards(viewer.getUniqueId(),
            cards -> scheduler.entity(viewer, () -> build(viewer, cards, origin)));
    }

    private void build(Player viewer, List<StashCard> cards, @Nullable GuiSession origin) {
        if (origin != null && !guiManager.isOpen(origin)) {
            return;
        }
        List<StashCard> shown = new ArrayList<>();
        List<CompletableFuture<ItemStack>> icons = new ArrayList<>();
        for (StashCard card : cards) {
            Voucher voucher = registry.getVoucher(card.voucherId()).orElse(null);
            if (voucher == null) {
                continue;   // unloaded by a reload after the cards were read
            }
            shown.add(card);
            icons.add(MenuIcons.orNull(() -> factory.buildDisplay(voucher, viewer), error -> logger.warn(
                "Stash: the icon of voucher '{}' could not be built, so its card shows a fallback icon",
                voucher.id(), error)));
        }
        if (shown.isEmpty()) {
            if (origin != null) {
                viewer.closeInventory();
            }
            text.send(viewer, messages.get(viewer, "stash.empty"));
            return;
        }
        // card() edits item meta, so it runs on the viewer's thread, never on the async thread that
        // completed a skull icon's future.
        CompletableFuture.allOf(icons.toArray(CompletableFuture[]::new)).thenRun(() ->
            scheduler.entity(viewer, () -> {
                if (origin != null && !guiManager.isOpen(origin)) {
                    return;
                }
                List<Button> buttons = new ArrayList<>(shown.size());
                for (int i = 0; i < shown.size(); i++) {
                    StashCard card = shown.get(i);
                    ItemStack icon = icons.get(i).join();
                    buttons.add(card(viewer, card, icon != null ? icon : MenuIcons.fallback(card.voucherId())));
                }
                // At least three rows: content, the buffer row, and the menu bar.
                int rows = Math.min(6, Math.max(3, settings.get().stashRows()));
                int menuRow = (rows - 1) * 9;
                PaginatedGui gui = PaginatedGui.builder(rows)
                    .title(settings.get().stashTitle())
                    .contentRows(rows - 2)
                    .content(buttons)
                    .navigation(menuRow, menuRow + 8, navItem(viewer, "stash.previous"), navItem(viewer, "stash.next"))
                    .fixed(menuRow + 3, claimAll(viewer, shown))
                    .fixed(menuRow + 5, closeButton(viewer))
                    .filler(pane)
                    .build();
                guiManager.open(gui, viewer, origin != null ? origin.page() : 0);
            }));
    }

    private Button card(Player viewer, StashCard card, ItemStack icon) {
        ItemStack item = icon.clone();
        int amount = card.amount();
        Long expiresAt = card.expiresAt();
        // The stack count caps at 64; the lore shows the full amount.
        item.setAmount(Math.min(64, Math.max(1, amount)));
        item.editMeta(meta -> {
            meta.setHideTooltip(false);
            List<Component> lore = meta.lore() != null ? new ArrayList<>(meta.lore()) : new ArrayList<>();
            lore.add(Component.empty());
            if (amount > 1) {
                lore.add(line(messages.get(viewer, "stash.lore.amount", "amount", amount)));
            }
            if (expiresAt != null) {
                lore.add(line(messages.get(viewer, "stash.lore.expires",
                    "time", relativeTime(expiresAt - System.currentTimeMillis()))));
            }
            lore.add(line(messages.get(viewer, "stash.lore.claim")));
            meta.lore(lore);
        });
        return Button.of(item, click -> {
            GuiSession session = click.session;
            if (session.busy()) {
                return GuiAction.none();
            }
            session.busy(true);
            stashService.claim(click.getPlayer(), card, () -> refresh(click.getPlayer(), session));
            return GuiAction.none();
        });
    }

    private Button claimAll(Player viewer, List<StashCard> cards) {
        ItemStack icon = new ItemBuilder(Material.CHEST)
            .name(line(messages.get(viewer, "stash.claim-all")))
            .build();
        return Button.of(icon, click -> {
            GuiSession session = click.session;
            if (session.busy()) {
                return GuiAction.none();
            }
            session.busy(true);
            stashService.claimAll(click.getPlayer(), cards, () -> refresh(click.getPlayer(), session));
            return GuiAction.none();
        });
    }

    private Button closeButton(Player viewer) {
        ItemStack icon = new ItemBuilder(Material.BARRIER)
            .name(line(messages.get(viewer, "stash.close")))
            .build();
        return Button.of(icon, click -> {
            click.getPlayer().closeInventory();
            return GuiAction.none();
        });
    }

    /** A short relative duration for a card's expiry line: days, else hours, else at least one minute. */
    private static String relativeTime(long millis) {
        long seconds = Math.max(0, millis / 1000);
        if (seconds >= 86_400) {
            return (seconds / 86_400) + "d";
        }
        if (seconds >= 3_600) {
            return (seconds / 3_600) + "h";
        }
        return Math.max(1, seconds / 60) + "m";
    }

    private Component line(String miniMessage) {
        return text.render(miniMessage).decoration(TextDecoration.ITALIC, false);
    }

    private ItemStack navItem(Player viewer, String key) {
        return new ItemBuilder(Material.ARROW)
            .name(line(messages.get(viewer, key)))
            .build();
    }
}

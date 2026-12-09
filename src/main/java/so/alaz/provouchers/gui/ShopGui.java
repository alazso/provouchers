package so.alaz.provouchers.gui;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.TextDecoration;
import net.kyori.adventure.text.logger.slf4j.ComponentLogger;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.event.inventory.ClickType;
import org.bukkit.event.inventory.InventoryType;
import org.bukkit.inventory.ItemStack;
import so.alaz.provouchers.config.LiveSettings;
import so.alaz.provouchers.hook.EconomyHook;
import so.alaz.provouchers.hook.HookRegistry;
import so.alaz.provouchers.locale.Messages;
import so.alaz.provouchers.platform.ItemBuilder;
import so.alaz.provouchers.platform.Scheduler;
import so.alaz.provouchers.platform.Text;
import so.alaz.provouchers.shop.ShopListing;
import so.alaz.provouchers.shop.ShopPrices;
import so.alaz.provouchers.shop.ShopService;
import so.alaz.provouchers.shop.ShopSettings;
import so.alaz.provouchers.voucher.Voucher;
import so.alaz.provouchers.voucher.VoucherItemFactory;
import so.alaz.provouchers.voucher.VoucherRegistry;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;

/**
 * The voucher shop: a paginated chest of the listings the viewer may buy, in the order of {@code shop.listings}, each
 * shown as its voucher with the price, the amount and a buy hint. The bottom row is a menu bar (previous, close,
 * next), separated from the listings by a buffer row of panes. Clicking a listing opens a confirm menu, whose Buy
 * button hands the purchase to {@link ShopService} and opens the shop again afterwards.
 *
 * <p>Listings, Buy and Cancel act only on left and right clicks, with or without shift, and Buy ignores clicks for
 * the first 250 milliseconds after the confirm menu opens. Menus are built and opened on the viewer's thread.
 */
public final class ShopGui {

    /** How long Buy ignores clicks after the confirm menu opens. */
    private static final long OPENING_WINDOW_NANOS = TimeUnit.MILLISECONDS.toNanos(250);

    /**
     * A listing as the menu shows it.
     *
     * @param charge the listing's price rounded to the economy's scale when the menu opened
     * @param price the MiniMessage text of {@code charge}
     */
    private record Offer(ShopListing listing, Voucher voucher, BigDecimal charge, String price) {
    }

    private final ShopService shop;
    private final VoucherRegistry registry;
    private final HookRegistry hooks;
    private final VoucherItemFactory factory;
    private final GuiManager guiManager;
    private final Scheduler scheduler;
    private final Text text;
    private final Messages messages;
    /** Read when a menu opens, so a changed title, height or listing applies without a restart. */
    private final Supplier<LiveSettings> settings;
    private final ComponentLogger logger;
    private final ItemStack pane;

    public ShopGui(ShopService shop, VoucherRegistry registry, HookRegistry hooks, VoucherItemFactory factory,
                   GuiManager guiManager, Scheduler scheduler, Text text, Messages messages,
                   Supplier<LiveSettings> settings, ComponentLogger logger) {
        this.shop = shop;
        this.registry = registry;
        this.hooks = hooks;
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

    /** Opens the shop for {@code viewer} on its first page. Safe on any thread. */
    public void open(Player viewer) {
        open(viewer, 0);
    }

    /** Opens the shop for {@code viewer} at {@code page}. Safe on any thread: the work runs on the viewer's thread. */
    public void open(Player viewer, int page) {
        scheduler.entity(viewer, () -> build(viewer, page, false));
    }

    /**
     * Whether a click of this type acts on a listing, Buy or Cancel: a left or right click, with or without shift.
     * Number keys, drops, double clicks, middle clicks and creative clicks do not.
     */
    static boolean acceptsClick(ClickType type) {
        return type == ClickType.LEFT || type == ClickType.SHIFT_LEFT
            || type == ClickType.RIGHT || type == ClickType.SHIFT_RIGHT;
    }

    /** Opens the shop at {@code page} after a purchase, unless the player has opened another inventory by then. */
    private void reopen(Player viewer, int page) {
        scheduler.entity(viewer, () -> {
            if (noInventoryOpen(viewer)) {
                build(viewer, page, true);
            }
        });
    }

    /**
     * Whether the player sees only their own inventory, which is the view of a player with nothing open. The top
     * inventory's type is read because the view's own type is {@code CREATIVE} for a player in creative mode.
     */
    private static boolean noInventoryOpen(Player viewer) {
        return viewer.getOpenInventory().getTopInventory().getType() == InventoryType.CRAFTING;
    }

    /** Runs on the viewer's thread. With {@code reopening}, nothing opens over an inventory opened meanwhile. */
    private void build(Player viewer, int page, boolean reopening) {
        EconomyHook economy = hooks.get(EconomyHook.class);
        if (economy == null) {
            text.send(viewer, messages.get(viewer, "shop.no-economy"));
            return;
        }
        ShopSettings current = settings.get().shop();
        int scale = economy.scale();
        Instant now = Instant.now();
        List<Offer> offers = new ArrayList<>();
        List<CompletableFuture<ItemStack>> displays = new ArrayList<>();
        for (ShopListing listing : current.listings()) {
            Voucher voucher = registry.getVoucher(listing.voucherId()).orElse(null);
            if (voucher == null || !shop.shows(viewer, listing, voucher, now)) {
                continue;
            }
            BigDecimal charge = ShopPrices.charge(listing.price(), scale);
            if (charge == null) {
                continue;
            }
            offers.add(new Offer(listing, voucher, charge,
                ShopPrices.display(economy.format(charge.doubleValue()), charge)));
            displays.add(display(listing, voucher, viewer));
        }
        if (offers.isEmpty()) {
            text.send(viewer, messages.get(viewer, "shop.empty"));
            return;
        }
        // The icons edit item meta, so they are made on the viewer's thread, never on the async thread that
        // completed a skull's future.
        CompletableFuture.allOf(displays.toArray(CompletableFuture[]::new)).thenRun(() ->
            scheduler.entity(viewer, () -> {
                if (reopening && !noInventoryOpen(viewer)) {
                    return;
                }
                List<Button> buttons = new ArrayList<>(offers.size());
                for (int i = 0; i < offers.size(); i++) {
                    ItemStack display = displays.get(i).join();
                    if (display != null) {
                        buttons.add(listingButton(viewer, offers.get(i), display));
                    }
                }
                if (buttons.isEmpty()) {
                    text.send(viewer, messages.get(viewer, "shop.empty"));
                    return;
                }
                // At least three rows: listings, the buffer row, and the menu bar.
                int rows = Math.min(6, Math.max(3, current.rows()));
                int menuRow = (rows - 1) * 9;
                PaginatedGui gui = PaginatedGui.builder(rows)
                    .title(current.title())
                    .contentRows(rows - 2)
                    .content(buttons)
                    .navigation(menuRow, menuRow + 8, navItem(viewer, "shop.previous"), navItem(viewer, "shop.next"))
                    .fixed(menuRow + 4, closeButton(viewer))
                    .filler(pane)
                    .build();
                guiManager.open(gui, viewer, page);
            }));
    }

    /** The display copy of {@code voucher}, or {@code null} when it cannot be built; the listing is then left out. */
    private CompletableFuture<ItemStack> display(ShopListing listing, Voucher voucher, Player viewer) {
        return MenuIcons.orNull(() -> factory.buildDisplay(voucher, viewer), error -> logger.warn(
            "Shop: the icon of listing '{}' could not be built, so the menu leaves it out", listing.key(), error));
    }

    /**
     * The listing's icon: its voucher with the price, amount and buy hint added to the lore. It shows its tooltip
     * even for a voucher with {@code item.hide-tooltip}.
     */
    private Button listingButton(Player viewer, Offer offer, ItemStack display) {
        ItemStack icon = display.clone();
        int amount = offer.listing().amount();
        icon.setAmount(Math.min(64, Math.max(1, amount)));
        icon.editMeta(meta -> {
            meta.setHideTooltip(false);
            List<Component> lore = meta.lore() != null ? new ArrayList<>(meta.lore()) : new ArrayList<>();
            lore.add(Component.empty());
            lore.add(line(messages.get(viewer, "shop.lore.price", "price", offer.price())));
            if (amount > 1) {
                lore.add(line(messages.get(viewer, "shop.lore.amount", "amount", amount)));
            }
            lore.add(line(messages.get(viewer, "shop.lore.buy")));
            meta.lore(lore);
        });
        return Button.of(icon, click -> {
            Player player = click.getPlayer();
            if (acceptsClick(click.getClickType()) && shop.stillOffered(player, offer.listing(), offer.voucher())) {
                int page = click.session.page();
                scheduler.entity(player, () -> confirm(player, offer, display, page));
            }
            return GuiAction.none();
        });
    }

    /**
     * Opens the confirm menu of {@code offer}, whose voucher shows its tooltip even with {@code item.hide-tooltip};
     * Cancel and a purchase lead back to {@code page}.
     */
    private void confirm(Player player, Offer offer, ItemStack display, int page) {
        ItemStack shown = display.clone();
        shown.setAmount(Math.min(64, Math.max(1, offer.listing().amount())));
        shown.editMeta(meta -> meta.setHideTooltip(false));
        long openedAt = System.nanoTime();
        Gui gui = ChestGui.builder(3)
            .title(messages.get(player, "shop.confirm.title"))
            .button(11, Button.of(buyIcon(player, offer), click -> {
                if (acceptsClick(click.getClickType()) && System.nanoTime() - openedAt >= OPENING_WINDOW_NANOS) {
                    Player buyer = click.getPlayer();
                    buyer.closeInventory();
                    shop.buy(buyer, offer.listing(), offer.voucher(), offer.charge(), () -> reopen(buyer, page));
                }
                return GuiAction.none();
            }))
            .button(13, Button.display(shown))
            .button(15, Button.of(cancelIcon(player), click -> {
                if (acceptsClick(click.getClickType())) {
                    click.getPlayer().closeInventory();
                    open(click.getPlayer(), page);
                }
                return GuiAction.none();
            }))
            .build();
        guiManager.open(gui, player);
    }

    private ItemStack buyIcon(Player player, Offer offer) {
        return new ItemBuilder(Material.LIME_CONCRETE)
            .name(line(messages.get(player, "shop.confirm.buy")))
            .lore(List.of(line(messages.get(player, "shop.confirm.buy-lore", "price", offer.price(),
                "amount", offer.listing().amount(), "voucher", offer.voucher().id()))))
            .build();
    }

    private ItemStack cancelIcon(Player player) {
        return new ItemBuilder(Material.RED_CONCRETE)
            .name(line(messages.get(player, "shop.confirm.cancel")))
            .lore(List.of(line(messages.get(player, "shop.confirm.cancel-lore"))))
            .build();
    }

    private Button closeButton(Player viewer) {
        ItemStack icon = new ItemBuilder(Material.BARRIER)
            .name(line(messages.get(viewer, "shop.close")))
            .build();
        return Button.of(icon, click -> {
            click.getPlayer().closeInventory();
            return GuiAction.none();
        });
    }

    private ItemStack navItem(Player viewer, String key) {
        return new ItemBuilder(Material.ARROW)
            .name(line(messages.get(viewer, key)))
            .build();
    }

    private Component line(String miniMessage) {
        return text.render(miniMessage).decoration(TextDecoration.ITALIC, false);
    }
}

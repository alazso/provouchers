package so.alaz.provouchers.gui;

import net.kyori.adventure.text.format.TextDecoration;
import net.kyori.adventure.text.logger.slf4j.ComponentLogger;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.jetbrains.annotations.Nullable;
import so.alaz.provouchers.give.VoucherGiveService;
import so.alaz.provouchers.voucher.Voucher;
import so.alaz.provouchers.voucher.VoucherItemFactory;
import so.alaz.provouchers.platform.ItemBuilder;
import so.alaz.provouchers.platform.Scheduler;
import so.alaz.provouchers.platform.Text;
import so.alaz.provouchers.voucher.VoucherRegistry;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.concurrent.CompletableFuture;

/**
 * The staff voucher browser: a paginated chest of every loaded voucher. Right-clicking an
 * entry gives the viewer one; any other click opens its admin info menu. Opened by
 * {@code /voucher preview [id]}, which requires {@code provouchers.preview}. A voucher whose
 * icon cannot be built is logged and shows a {@linkplain MenuIcons#fallback fallback icon}.
 */
public final class PreviewGui {

    private final VoucherRegistry registry;
    private final VoucherItemFactory factory;
    private final VoucherGiveService giveService;
    private final VoucherAdminMenu adminMenu;
    private final GuiManager guiManager;
    private final Scheduler scheduler;
    private final Text text;
    private final ComponentLogger logger;

    public PreviewGui(VoucherRegistry registry, VoucherItemFactory factory, VoucherGiveService giveService,
                      VoucherAdminMenu adminMenu, GuiManager guiManager, Scheduler scheduler,
                      Text text, ComponentLogger logger) {
        this.registry = registry;
        this.factory = factory;
        this.giveService = giveService;
        this.adminMenu = adminMenu;
        this.guiManager = guiManager;
        this.scheduler = scheduler;
        this.text = text;
        this.logger = logger;
    }

    /** Waits for every icon, then opens the menu on the viewer's thread. */
    public void open(Player viewer) {
        List<Voucher> vouchers = new ArrayList<>(registry.vouchers());
        vouchers.sort(Comparator.comparing(Voucher::id));
        if (vouchers.isEmpty()) {
            viewer.sendMessage(text.render("<gray>No vouchers are loaded."));
            return;
        }
        List<CompletableFuture<ItemStack>> icons =
            vouchers.stream().map(voucher -> icon(voucher, viewer)).toList();
        CompletableFuture.allOf(icons.toArray(CompletableFuture[]::new)).thenRun(() ->
            scheduler.entity(viewer, () -> {
                List<Button> buttons = new ArrayList<>(vouchers.size());
                for (int i = 0; i < vouchers.size(); i++) {
                    buttons.add(entry(vouchers.get(i), orFallback(icons.get(i).join(), vouchers.get(i))));
                }
                PaginatedGui gui = PaginatedGui.builder(6)
                    .title("<gradient:#FFD700:#FF8A00>Vouchers</gradient>")
                    .content(buttons)
                    .navigation(45, 53, navItem("<yellow>Previous"), navItem("<yellow>Next"))
                    .build();
                guiManager.open(gui, viewer);
            }));
    }

    /** Opens one voucher's admin info menu once its icon is built. Back opens the full browser. */
    public void openVoucher(Player viewer, Voucher voucher) {
        icon(voucher, viewer).thenAccept(icon -> scheduler.entity(viewer,
            () -> guiManager.open(infoMenu(voucher, orFallback(icon, voucher)), viewer)));
    }

    /**
     * The voucher's display icon, showing its tooltip even with {@code item.hide-tooltip}, or {@code null} when it
     * cannot be built, which is logged.
     */
    private CompletableFuture<ItemStack> icon(Voucher voucher, Player viewer) {
        return MenuIcons.orNull(() -> factory.buildDisplay(voucher, viewer).thenApply(MenuIcons::withTooltip),
            error -> logger.warn("Preview: the icon of voucher '{}' could not be built, so it shows a fallback icon",
                voucher.id(), error));
    }

    private static ItemStack orFallback(@Nullable ItemStack icon, Voucher voucher) {
        return icon != null ? icon : MenuIcons.fallback(voucher.id());
    }

    private Button entry(Voucher voucher, ItemStack icon) {
        return Button.of(icon, click -> {
            if (click.getClickType().isRightClick()) {
                giveService.give(click.getPlayer(), voucher, 1);
                return GuiAction.none()
                    .withMessage(text.render("<green>Gave <gold>" + voucher.id() + "</gold>."));
            }
            return GuiAction.open(infoMenu(voucher, icon));
        });
    }

    private Gui infoMenu(Voucher voucher, ItemStack icon) {
        return adminMenu.build(voucher, icon, back -> {
            open(back.getPlayer());
            return GuiAction.none();
        });
    }

    private ItemStack navItem(String name) {
        return new ItemBuilder(Material.ARROW)
            .name(text.render(name).decoration(TextDecoration.ITALIC, false))
            .build();
    }
}

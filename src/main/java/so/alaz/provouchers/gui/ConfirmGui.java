package so.alaz.provouchers.gui;

import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import so.alaz.provouchers.locale.Messages;
import so.alaz.provouchers.platform.ItemBuilder;
import so.alaz.provouchers.platform.Scheduler;
import so.alaz.provouchers.platform.Text;
import so.alaz.provouchers.voucher.Voucher;
import so.alaz.provouchers.voucher.VoucherItemFactory;

import java.util.List;
import java.util.function.BooleanSupplier;

/**
 * The GUI variant of two-step confirmation ({@code redeem.confirm-style: gui}). Shows the
 * voucher between a Redeem and a Cancel button, with the texts of {@code redeem.confirm-menu} in
 * the viewer's language. Closing the menu without clicking leaves the pending confirmation to
 * lapse with its window.
 */
public final class ConfirmGui {

    private final VoucherItemFactory factory;
    private final GuiManager guiManager;
    private final Scheduler scheduler;
    private final Text text;
    private final Messages messages;

    public ConfirmGui(VoucherItemFactory factory, GuiManager guiManager, Scheduler scheduler, Text text,
                      Messages messages) {
        this.factory = factory;
        this.guiManager = guiManager;
        this.scheduler = scheduler;
        this.text = text;
        this.messages = messages;
    }

    /**
     * Waits for the voucher's display item, then, on the player's thread, opens the menu if {@code show}
     * returns {@code true} at that moment. The voucher shows its tooltip even with
     * {@code item.hide-tooltip}. {@code onConfirm} runs when Redeem is clicked and {@code onCancel}
     * when Cancel is clicked, each on the player's thread after the menu closes.
     */
    public void open(Player player, Voucher voucher, BooleanSupplier show, Runnable onConfirm, Runnable onCancel) {
        factory.buildDisplay(voucher, player).thenAccept(display -> scheduler.entity(player, () -> {
            if (!show.getAsBoolean()) {
                return;
            }
            Gui gui = ChestGui.builder(3)
                .title(messages.get(player, "redeem.confirm-menu.title", "voucher", voucher.id()))
                .button(11, Button.of(button(player, Material.LIME_CONCRETE, "redeem"), click -> {
                    click.getPlayer().closeInventory();
                    onConfirm.run();
                    return GuiAction.none();
                }))
                .button(13, Button.display(MenuIcons.withTooltip(display)))
                .button(15, Button.of(button(player, Material.RED_CONCRETE, "cancel"), click -> {
                    click.getPlayer().closeInventory();
                    onCancel.run();
                    return GuiAction.none();
                }))
                .build();
            guiManager.open(gui, player);
        }));
    }

    /** A button named by {@code redeem.confirm-menu.<key>}, with {@code <key>-lore} as its lore. */
    private ItemStack button(Player player, Material material, String key) {
        return new ItemBuilder(material)
            .name(text.render(messages.get(player, "redeem.confirm-menu." + key), player))
            .lore(List.of(text.render(messages.get(player, "redeem.confirm-menu." + key + "-lore"), player)))
            .build();
    }
}

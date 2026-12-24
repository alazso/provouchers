package so.alaz.provouchers.gui;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.jetbrains.annotations.Nullable;
import so.alaz.provouchers.locale.Messages;
import so.alaz.provouchers.platform.Scheduler;
import so.alaz.provouchers.platform.Text;
import so.alaz.provouchers.voucher.RewardLore;
import so.alaz.provouchers.voucher.Voucher;
import so.alaz.provouchers.voucher.VoucherItemFactory;

import java.util.ArrayList;
import java.util.List;

/**
 * A read-only reward preview for a single voucher, opened when a player left-clicks a
 * held voucher. Shows the voucher's icon with its tooltip, followed by the guaranteed and random rewards its lore
 * does not already list, in the {@code reward-preview} wording.
 */
public final class RewardPreviewGui {

    private final VoucherItemFactory factory;
    private final GuiManager guiManager;
    private final Scheduler scheduler;
    private final Text text;
    private final Messages messages;

    public RewardPreviewGui(VoucherItemFactory factory, GuiManager guiManager, Scheduler scheduler, Text text,
                            Messages messages) {
        this.factory = factory;
        this.guiManager = guiManager;
        this.scheduler = scheduler;
        this.text = text;
        this.messages = messages;
    }

    /** Waits for the icon, then adds the reward list and opens the preview on the viewer's thread. */
    public void open(Player viewer, Voucher voucher) {
        RewardLore.Listing rest = RewardLore.notListedIn(voucher.lore(), factory.listing(voucher, viewer));
        factory.buildDisplay(voucher, viewer).thenAccept(icon -> scheduler.entity(viewer, () -> {
            Gui gui = ChestGui.builder(3)
                .title("<gradient:#FFD700:#FF8A00>" + voucher.id() + "</gradient>")
                .button(13, Button.display(withRewardLore(icon, rest, viewer)))
                .build();
            guiManager.open(gui, viewer);
        }));
    }

    /**
     * The icon with its tooltip shown, followed by {@code rest}: a heading and its entries, nothing when it is empty,
     * or the {@code reward-preview.none} text when it is {@code null} because the voucher has nothing to list.
     */
    private ItemStack withRewardLore(ItemStack icon, RewardLore.@Nullable Listing rest, Player viewer) {
        ItemStack item = icon.clone();
        item.editMeta(meta -> {
            meta.setHideTooltip(false);
            if (rest != null && rest.isEmpty()) {
                return;
            }
            List<Component> lore = meta.lore() != null ? new ArrayList<>(meta.lore()) : new ArrayList<>();
            if (rest == null) {
                lore.add(line("reward-preview.none", viewer));
            } else {
                lore.add(Component.empty());
                lore.add(line("reward-preview.heading", viewer));
                lore.addAll(RewardLore.renderEntries(text, rest, viewer));
            }
            meta.lore(lore);
        });
        return item;
    }

    private Component line(String key, Player viewer) {
        return text.render(messages.get(viewer, key), viewer).decoration(TextDecoration.ITALIC, false);
    }
}

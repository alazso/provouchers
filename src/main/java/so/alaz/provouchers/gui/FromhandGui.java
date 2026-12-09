package so.alaz.provouchers.gui;

import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import so.alaz.provouchers.antidupe.VoucherStamp;
import so.alaz.provouchers.config.ConfigManager;
import so.alaz.provouchers.locale.Messages;
import so.alaz.provouchers.platform.ItemBuilder;
import so.alaz.provouchers.platform.ItemBytes;
import so.alaz.provouchers.platform.Text;

import java.io.File;
import java.io.IOException;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.Files;
import java.nio.file.StandardOpenOption;
import java.util.List;

/**
 * The {@code /voucher fromhand} confirmation menu. Shows the held item rebuilt from its
 * serialized form, which is the exact item the voucher produces. Confirming writes
 * {@code vouchers/<id>.yml} and registers it; cancelling or closing writes nothing.
 */
public final class FromhandGui {

    private final GuiManager guiManager;
    private final ConfigManager configManager;
    private final Messages messages;
    private final Text text;
    private final VoucherStamp stamp;
    private final File vouchersDir;

    public FromhandGui(GuiManager guiManager, ConfigManager configManager, Messages messages,
                       Text text, VoucherStamp stamp, File dataFolder) {
        this.guiManager = guiManager;
        this.configManager = configManager;
        this.messages = messages;
        this.text = text;
        this.stamp = stamp;
        this.vouchersDir = new File(dataFolder, "vouchers");
    }

    /**
     * Serializes one of {@code held} for a voucher file with its ProVouchers stamp (voucher id, uid, give
     * time, owner and warning marker) removed, so items built from it carry none of the held item's stamp.
     */
    public String capture(ItemStack held) {
        return ItemBuilder.serialize(stripped(held));
    }

    /**
     * Whether the item {@link #capture} would store for {@code held} still carries a ProVouchers voucher id or
     * anti-dupe id anywhere in its data: an item inside it at any depth, such as a voucher in a shulker box, a
     * bundle, an item frame's entity data or a spawner's block data. Throws what serializing the item throws.
     */
    public boolean holdsVoucher(ItemStack held) {
        return ItemBytes.contains(stripped(held).serializeAsBytes(), stamp.markerKeys());
    }

    private ItemStack stripped(ItemStack held) {
        ItemStack captured = held.asOne();
        captured.editMeta(stamp::clear);
        return captured;
    }

    /** Whether a voucher or code file with this id already exists on disk. */
    public boolean fileExists(String id) {
        return new File(vouchersDir, id + ".yml").isFile();
    }

    /** Opens the confirm menu; {@code preview} is the item rebuilt from {@code serialized}. */
    public void open(Player admin, String id, String serialized, ItemStack preview) {
        Gui gui = ChestGui.builder(3)
            .title("<gradient:#FFD700:#FF8A00>Confirm voucher: " + id + "</gradient>")
            .button(11, Button.of(confirmIcon(admin, id), click -> {
                confirm(click.getPlayer(), id, serialized);
                return GuiAction.none();
            }))
            .button(13, Button.display(preview))
            .button(15, Button.of(cancelIcon(admin), click -> {
                click.getPlayer().closeInventory();
                send(click.getPlayer(), "command.fromhand.cancelled");
                return GuiAction.none();
            }))
            .build();
        guiManager.open(gui, admin);
    }

    private void confirm(Player admin, String id, String serialized) {
        admin.closeInventory();
        File file = new File(vouchersDir, id + ".yml");
        try {
            Files.createDirectories(vouchersDir.toPath());
            // CREATE_NEW makes the existence check and the write one atomic step, so an existing file,
            // including one written by a concurrent confirm, is never overwritten.
            Files.writeString(file.toPath(), template(id, serialized), StandardOpenOption.CREATE_NEW);
        } catch (FileAlreadyExistsException ex) {
            send(admin, "command.fromhand.exists", "id", id);
            return;
        } catch (IOException ex) {
            send(admin, "command.fromhand.failed");
            return;
        }
        configManager.reloadOne(id);
        send(admin, "command.fromhand.created", "id", id, "file", "vouchers/" + id + ".yml");
    }

    private String template(String id, String serialized) {
        return """
            # Created with /voucher fromhand. The base item is the captured one, full fidelity.
            # Add rewards, conditions, and behaviour; apply edits with /voucher reload %s.
            item:
              custom: "%s"
            rewards:
              - "message: <green>You redeemed %s!"
            """.formatted(id, serialized, id);
    }

    private ItemStack confirmIcon(Player admin, String id) {
        return new ItemBuilder(Material.LIME_CONCRETE)
            .name(text.render("<green><b>Create voucher</b>", admin))
            .lore(List.of(
                text.render("<gray>Writes <yellow>vouchers/" + id + ".yml</yellow>", admin),
                text.render("<gray>and loads it immediately.", admin)))
            .build();
    }

    private ItemStack cancelIcon(Player admin) {
        return new ItemBuilder(Material.RED_CONCRETE)
            .name(text.render("<red><b>Cancel</b>", admin))
            .lore(List.of(text.render("<gray>No file will be written.", admin)))
            .build();
    }

    private void send(Player player, String key, Object... placeholders) {
        text.send(player, messages.get(player, key, placeholders));
    }
}

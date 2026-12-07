package so.alaz.provouchers.command;

import com.mojang.brigadier.Command;
import com.mojang.brigadier.tree.LiteralCommandNode;
import io.papermc.paper.command.brigadier.CommandSourceStack;
import io.papermc.paper.command.brigadier.Commands;
import io.papermc.paper.plugin.lifecycle.event.types.LifecycleEvents;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;
import org.jetbrains.annotations.Nullable;
import so.alaz.provouchers.gui.ShopGui;
import so.alaz.provouchers.locale.Messages;
import so.alaz.provouchers.platform.Text;

import java.util.List;

/**
 * The {@code /vouchershop} command: opens the voucher shop for the player running it, or for the executor of
 * {@code execute as <player> run vouchershop}. Registered only when {@code shop.enabled} is set at startup; its
 * aliases come from config.
 */
public final class ShopCommand {

    private static final String LABEL = "vouchershop";

    private static final String PERM_SHOP = "provouchers.shop";

    private final ShopGui shopGui;
    private final Text text;
    private final Messages messages;

    public ShopCommand(ShopGui shopGui, Text text, Messages messages) {
        this.shopGui = shopGui;
        this.text = text;
        this.messages = messages;
    }

    /** Registers {@code /vouchershop} (with {@code aliases}) for {@code plugin}. Call during {@code onEnable}. */
    public void register(Plugin plugin, List<String> aliases) {
        List<String> names = CommandAliases.normalize(aliases, LABEL);
        plugin.getLifecycleManager().registerEventHandler(LifecycleEvents.COMMANDS, event ->
            event.registrar().register(buildTree(), "Open the voucher shop", names));
    }

    private LiteralCommandNode<CommandSourceStack> buildTree() {
        return Commands.literal(LABEL)
            .requires(source -> source.getSender().hasPermission(PERM_SHOP))
            .executes(ctx -> {
                Player player = asPlayer(ctx.getSource());
                if (player != null) {
                    shopGui.open(player);
                } else {
                    ctx.getSource().getSender().sendMessage(
                        text.render(messages.get(null, "command.shop.players-only")));
                }
                return Command.SINGLE_SUCCESS;
            })
            .build();
    }

    @Nullable
    private static Player asPlayer(CommandSourceStack source) {
        if (source.getExecutor() instanceof Player player) {
            return player;
        }
        return source.getSender() instanceof Player player ? player : null;
    }
}

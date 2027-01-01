package so.alaz.provouchers.command;

import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.context.CommandContext;
import com.mojang.brigadier.context.CommandContextBuilder;
import com.mojang.brigadier.context.ParsedArgument;
import io.papermc.paper.command.brigadier.CommandSourceStack;
import io.papermc.paper.command.brigadier.argument.resolvers.selector.PlayerSelectorArgumentResolver;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.bukkit.Server;
import org.bukkit.command.ConsoleCommandSender;
import org.bukkit.configuration.InvalidConfigurationException;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;
import org.jetbrains.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import so.alaz.provouchers.config.VoucherParser;
import so.alaz.provouchers.give.GiveServices;
import so.alaz.provouchers.give.VoucherGiveService;
import so.alaz.provouchers.locale.Messages;
import so.alaz.provouchers.metrics.MetricCounters;
import so.alaz.provouchers.platform.Scheduler;
import so.alaz.provouchers.platform.Text;
import so.alaz.provouchers.stash.StashService;
import so.alaz.provouchers.stash.StashSource;
import so.alaz.provouchers.storage.StorageConfig;
import so.alaz.provouchers.storage.StorageProvider;
import so.alaz.provouchers.storage.VoucherStorage;
import so.alaz.provouchers.voucher.VoucherRegistry;

import java.lang.reflect.Proxy;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.logging.Logger;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The success line of {@code /voucher give} and {@code /voucher stashgive} goes to the command sender, here the
 * console, and not to the player who receives the voucher.
 */
class GiveConfirmationTest {

    private static final UUID TARGET_ID = UUID.fromString("00000000-0000-0000-0000-000000000001");
    private static final String TARGET_NAME = "Steve";

    @TempDir
    Path dir;

    /** What the console was sent, as plain text. */
    private final List<String> consoleLines = new ArrayList<>();
    /** What the receiving player was sent, as plain text. */
    private final List<String> targetLines = new ArrayList<>();
    private final Player target = targetPlayer();
    private final CommandSourceStack source = consoleSource();
    private final Text text = new Text();
    private final VoucherRegistry registry = registry();

    @Test
    void giveSendsTheSuccessLineToTheConsoleAndNotToTheTarget() {
        Messages messages = new Messages(dir.toFile(), "en", false);
        List<String> gives = new ArrayList<>();
        VoucherCommand command = command(messages, GiveServices.recording(gives), null);
        PlayerSelectorArgumentResolver selector = stack -> List.of(target);

        command.give(context("voucher give crate 2 Steve",
            Map.of("id", "crate", "amount", 2, "target", selector)), 2, true);

        assertThat(gives).containsExactly("2x crate to Steve");
        assertThat(consoleLines).containsExactly(plain(messages.get(null, "command.give.success",
            "amount", 2, "voucher", "crate", "target", TARGET_NAME)));
        assertThat(targetLines).isEmpty();
    }

    @Test
    void stashgiveSendsTheSuccessLineToTheConsoleAndNotToTheTarget() throws Exception {
        VoucherStorage storage = new VoucherStorage(
            new StorageProvider(StorageConfig.sqlite(dir.resolve("stash.db").toString())));
        storage.init().get(60, TimeUnit.SECONDS);
        try {
            Messages messages = new Messages(dir.toFile(), "en", false);
            // The plugin reports itself disabled, so the Scheduler writes the Stash row on the calling thread.
            StashService stash = new StashService(storage, registry, null, new Scheduler(disabledPlugin()), text,
                messages, Logger.getAnonymousLogger(), new MetricCounters(), 0);
            VoucherCommand command = command(messages, null, stash);

            command.stashGive(context("voucher stashgive Steve crate 2",
                Map.of("target", TARGET_NAME, "id", "crate", "amount", 2)), 2, null);

            assertThat(storage.listStash(TARGET_ID, System.currentTimeMillis()))
                .singleElement()
                .satisfies(entry -> {
                    assertThat(entry.voucherId()).isEqualTo("crate");
                    assertThat(entry.amount()).isEqualTo(2);
                    assertThat(entry.source()).isEqualTo(StashSource.ADMIN);
                });
            assertThat(consoleLines).containsExactly(plain(messages.get(null, "command.stashgive.success",
                "amount", 2, "voucher", "crate", "target", TARGET_NAME)));
            assertThat(targetLines).isEmpty();
        } finally {
            storage.shutdown().get(30, TimeUnit.SECONDS);
        }
    }

    private VoucherCommand command(Messages messages, @Nullable VoucherGiveService giveService,
                                   @Nullable StashService stashService) {
        return new VoucherCommand(registry, giveService, null, null, null, text, messages, null, null, null, null,
            null, stashService, null, null, null, null, null);
    }

    /** A context for {@code input} that holds {@code arguments} as its parsed arguments. */
    private CommandContext<CommandSourceStack> context(String input, Map<String, Object> arguments) {
        CommandDispatcher<CommandSourceStack> dispatcher = new CommandDispatcher<>();
        CommandContextBuilder<CommandSourceStack> builder =
            new CommandContextBuilder<>(dispatcher, source, dispatcher.getRoot(), 0);
        arguments.forEach((name, value) -> builder.withArgument(name, new ParsedArgument<>(0, input.length(), value)));
        return builder.build(input);
    }

    private static VoucherRegistry registry() {
        YamlConfiguration yaml = new YamlConfiguration();
        try {
            yaml.loadFromString("item:\n  material: PAPER\n");
        } catch (InvalidConfigurationException ex) {
            throw new IllegalStateException(ex);
        }
        VoucherRegistry registry = new VoucherRegistry();
        registry.register(VoucherParser.parseVoucher(yaml, "crate"));
        return registry;
    }

    private Player targetPlayer() {
        return proxy(Player.class, (method, args) -> switch (method) {
            case "getName" -> TARGET_NAME;
            case "getUniqueId" -> TARGET_ID;
            case "sendMessage" -> record(targetLines, args);
            default -> throw new UnsupportedOperationException(method);
        });
    }

    /** A source whose sender is the console, with no executing entity. */
    private CommandSourceStack consoleSource() {
        Server server = proxy(Server.class, (method, args) -> switch (method) {
            case "getPlayerExact" -> TARGET_NAME.equalsIgnoreCase((String) args[0]) ? target : null;
            case "getPlayer" -> TARGET_ID.equals(args[0]) || TARGET_NAME.equalsIgnoreCase(String.valueOf(args[0]))
                ? target : null;
            case "getOfflinePlayerIfCached" -> null;
            default -> throw new UnsupportedOperationException(method);
        });
        ConsoleCommandSender console = proxy(ConsoleCommandSender.class, (method, args) -> switch (method) {
            case "getServer" -> server;
            case "getName" -> "CONSOLE";
            case "sendMessage" -> record(consoleLines, args);
            default -> throw new UnsupportedOperationException(method);
        });
        return proxy(CommandSourceStack.class, (method, args) -> switch (method) {
            case "getSender" -> console;
            case "getExecutor" -> null;
            default -> throw new UnsupportedOperationException(method);
        });
    }

    private static Plugin disabledPlugin() {
        return proxy(Plugin.class, (method, args) -> switch (method) {
            case "isEnabled" -> false;
            case "getName" -> "ProVouchers";
            default -> throw new UnsupportedOperationException(method);
        });
    }

    /** Adds the message in {@code args[0]} to {@code into} as plain text. */
    private static Object record(List<String> into, Object[] args) {
        into.add(args[0] instanceof Component component ? plain(component) : String.valueOf(args[0]));
        return null;
    }

    private String plain(String miniMessage) {
        return plain(text.render(miniMessage));
    }

    private static String plain(Component component) {
        return PlainTextComponentSerializer.plainText().serialize(component);
    }

    @FunctionalInterface
    private interface Handler {
        Object handle(String method, Object[] args);
    }

    private static <T> T proxy(Class<T> type, Handler handler) {
        return type.cast(Proxy.newProxyInstance(type.getClassLoader(), new Class<?>[] {type},
            (self, method, args) -> switch (method.getName()) {
                case "equals" -> self == args[0];
                case "hashCode" -> System.identityHashCode(self);
                case "toString" -> type.getSimpleName();
                default -> handler.handle(method.getName(), args == null ? new Object[0] : args);
            }));
    }
}

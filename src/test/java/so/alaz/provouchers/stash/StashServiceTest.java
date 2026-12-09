package so.alaz.provouchers.stash;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import so.alaz.provouchers.locale.Messages;
import so.alaz.provouchers.metrics.MetricCounters;
import so.alaz.provouchers.platform.Scheduler;
import so.alaz.provouchers.platform.Text;
import so.alaz.provouchers.storage.StorageConfig;
import so.alaz.provouchers.storage.StorageProvider;
import so.alaz.provouchers.storage.VoucherStorage;
import so.alaz.provouchers.voucher.VoucherRegistry;

import java.lang.reflect.Proxy;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.logging.Logger;

import static org.assertj.core.api.Assertions.assertThat;

/** Claims of {@link StashService} that settle on the player's thread without reaching a scheduler. */
class StashServiceTest {

    @Test
    void aCardWhoseVoucherIsNotLoadedIsRefusedAndKeepsItsRows(@TempDir Path dir) throws Exception {
        VoucherStorage storage = new VoucherStorage(
            new StorageProvider(StorageConfig.sqlite(dir.resolve("stash.db").toString())));
        storage.init().get(60, TimeUnit.SECONDS);
        try {
            UUID playerId = UUID.randomUUID();
            long now = System.currentTimeMillis();
            storage.addStash(new StashEntry(UUID.randomUUID(), playerId, "crate_key", 3, null, StashSource.ADMIN,
                now, null));
            storage.addStash(new StashEntry(UUID.randomUUID(), playerId, "crate_key", 2, null, StashSource.ADMIN,
                now, null));
            StashCard card = StashCard.group(storage.listStash(playerId, now)).getFirst();
            Text text = new Text();
            Messages messages = new Messages(dir.toFile(), "en", false);
            // Any scheduling throws here, since no server is running: the refusal must not reach storage.
            StashService service = new StashService(storage, new VoucherRegistry(), null, new Scheduler(plugin()),
                text, messages, Logger.getAnonymousLogger(), new MetricCounters(), 0);
            List<String> sent = new ArrayList<>();
            AtomicBoolean done = new AtomicBoolean();

            service.claim(player(sent), card, () -> done.set(true));

            assertThat(done).isTrue();
            assertThat(sent).containsExactly(text.plain(messages.get(null, "stash.not-configured"), null));
            assertThat(StashCard.group(storage.listStash(playerId, now)))
                .singleElement()
                .satisfies(kept -> {
                    assertThat(kept.amount()).isEqualTo(5);
                    assertThat(kept.entries()).containsExactlyInAnyOrderElementsOf(card.entries());
                });
        } finally {
            storage.shutdown().get(30, TimeUnit.SECONDS);
        }
    }

    private static Plugin plugin() {
        return proxy(Plugin.class, (method, args) -> switch (method) {
            case "isEnabled" -> true;
            case "getName" -> "ProVouchers";
            default -> throw new UnsupportedOperationException(method);
        });
    }

    private static Player player(List<String> sent) {
        return proxy(Player.class, (method, args) -> switch (method) {
            case "locale" -> Locale.ENGLISH;
            case "sendMessage" -> {
                sent.add(PlainTextComponentSerializer.plainText().serialize((Component) args[0]));
                yield null;
            }
            default -> throw new UnsupportedOperationException(method);
        });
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

package so.alaz.provouchers.gui;

import net.kyori.adventure.text.Component;
import org.bukkit.Material;
import org.bukkit.inventory.ItemStack;
import so.alaz.provouchers.platform.ItemBuilder;

import java.util.concurrent.CompletableFuture;
import java.util.function.Consumer;
import java.util.function.Supplier;

/** Builds menu icons so that one icon that cannot be built leaves the rest of its menu working. */
final class MenuIcons {

    private MenuIcons() {
    }

    /**
     * The icon shown in place of a voucher's own icon when that cannot be built: paper named with the voucher's
     * id. Requires a running server.
     */
    static ItemStack fallback(String voucherId) {
        return new ItemBuilder(Material.PAPER).name(Component.text(voucherId)).build();
    }

    /**
     * The future of the icon {@code build} makes. When {@code build} throws, or its future completes
     * exceptionally, the returned future completes with {@code null} instead, after {@code onFailure} has
     * received the error. {@code onFailure} runs on the calling thread or on the thread that failed the future.
     */
    static <T> CompletableFuture<T> orNull(Supplier<CompletableFuture<T>> build, Consumer<Throwable> onFailure) {
        CompletableFuture<T> built;
        try {
            built = build.get();
        } catch (RuntimeException ex) {
            built = CompletableFuture.failedFuture(ex);
        }
        return built.exceptionally(error -> {
            onFailure.accept(error);
            return null;
        });
    }
}

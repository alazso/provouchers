package so.alaz.provouchers.gui;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;

import static org.assertj.core.api.Assertions.assertThat;

/** How {@link MenuIcons#orNull} turns an icon that cannot be built into a {@code null} icon. */
class MenuIconsTest {

    private final List<Throwable> failures = new ArrayList<>();

    @Test
    void passesABuiltIconThrough() {
        CompletableFuture<String> icon = MenuIcons.orNull(() -> CompletableFuture.completedFuture("paper"),
            failures::add);

        assertThat(icon.join()).isEqualTo("paper");
        assertThat(failures).isEmpty();
    }

    @Test
    void aBuildThatThrowsGivesNullAndReportsTheError() {
        IllegalArgumentException error = new IllegalArgumentException("material 'CARROTS' is not an obtainable item");

        CompletableFuture<String> icon = MenuIcons.orNull(() -> {
            throw error;
        }, failures::add);

        assertThat(icon).isCompleted();
        assertThat(icon.join()).isNull();
        assertThat(failures).containsExactly(error);
    }

    @Test
    void aFutureThatFailsLaterGivesNullAndReportsTheError() {
        CompletableFuture<String> pending = new CompletableFuture<>();
        CompletableFuture<String> icon = MenuIcons.orNull(() -> pending, failures::add);
        assertThat(icon).isNotDone();

        IllegalStateException error = new IllegalStateException("provider down");
        pending.completeExceptionally(error);

        assertThat(icon.join()).isNull();
        assertThat(failures).containsExactly(error);
    }

    @Test
    void oneFailedIconLetsTheOthersComplete() {
        List<CompletableFuture<String>> icons = List.of(
            MenuIcons.orNull(() -> CompletableFuture.completedFuture("paper"), failures::add),
            MenuIcons.orNull(() -> CompletableFuture.failedFuture(new IllegalStateException()), failures::add),
            MenuIcons.orNull(() -> CompletableFuture.completedFuture("diamond"), failures::add));

        CompletableFuture<Void> all = CompletableFuture.allOf(icons.toArray(CompletableFuture[]::new));

        assertThat(all).isCompleted();
        assertThat(icons).extracting(CompletableFuture::join).containsExactly("paper", null, "diamond");
        assertThat(failures).hasSize(1);
    }
}

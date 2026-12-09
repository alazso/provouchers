package so.alaz.provouchers.redeem;

import org.junit.jupiter.api.Test;

import java.util.OptionalLong;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicLong;

import static org.assertj.core.api.Assertions.assertThat;

class ConfirmationTrackerTest {

    private final UUID player = UUID.randomUUID();
    private final AtomicLong now = new AtomicLong(0);
    private final ConfirmationTracker tracker = new ConfirmationTracker(() -> 5, now::get);

    @Test
    void firstClickNeedsConfirmSecondConfirms() {
        assertThat(tracker.click(player, "vip")).isPresent();
        assertThat(tracker.click(player, "vip")).isEmpty();
        assertThat(tracker.click(player, "vip")).isPresent();
    }

    @Test
    void differentVoucherRestartsConfirmation() {
        assertThat(tracker.click(player, "vip")).isPresent();
        assertThat(tracker.click(player, "daily")).isPresent();
        assertThat(tracker.click(player, "daily")).isEmpty();
    }

    @Test
    void confirmationExpiresAfterWindow() {
        assertThat(tracker.click(player, "vip")).isPresent();
        now.set(6000);
        assertThat(tracker.click(player, "vip")).isPresent();
    }

    @Test
    void eachPromptHasItsOwnToken() {
        long first = token(tracker.click(player, "vip"));
        long second = token(tracker.click(player, "daily"));

        assertThat(second).isNotEqualTo(first);
    }

    @Test
    void theMenuConfirmsItsPromptOnce() {
        long token = token(tracker.click(player, "vip"));

        assertThat(tracker.confirm(player, "vip", token)).isTrue();
        assertThat(tracker.confirm(player, "vip", token)).isFalse();
        assertThat(tracker.click(player, "vip")).isPresent();
    }

    @Test
    void aClickThatAlreadyConfirmedLeavesTheMenuNothingToConfirm() {
        long token = token(tracker.click(player, "vip"));
        assertThat(tracker.click(player, "vip")).isEmpty();

        assertThat(tracker.restart(player, token)).isFalse();
        assertThat(tracker.confirm(player, "vip", token)).isFalse();
    }

    @Test
    void theMenuConfirmsOnlyTheVoucherItWasOpenedFor() {
        long token = token(tracker.click(player, "vip"));

        assertThat(tracker.confirm(player, "daily", token)).isFalse();
        assertThat(tracker.confirm(player, "vip", token)).isFalse();
    }

    @Test
    void voucherIdsMatchIgnoringCaseAsTheRegistryDoes() {
        long token = token(tracker.click(player, "VIP"));
        assertThat(tracker.confirm(player, "vip", token)).isTrue();

        assertThat(tracker.click(player, "Daily")).isPresent();
        assertThat(tracker.click(player, "daily")).isEmpty();
    }

    @Test
    void theMenuConfirmsItsPromptAfterTheWindowPassed() {
        long token = token(tracker.click(player, "vip"));
        now.set(60_000);

        assertThat(tracker.confirm(player, "vip", token)).isTrue();
    }

    @Test
    void restartingGivesThePromptAFullWindowFromNow() {
        long token = token(tracker.click(player, "vip"));
        now.set(9000);

        assertThat(tracker.restart(player, token)).isTrue();
        now.set(14_000);
        assertThat(tracker.click(player, "vip")).isEmpty();
    }

    @Test
    void aNewerPromptReplacesTheMenusPrompt() {
        long menu = token(tracker.click(player, "vip"));
        long newer = token(tracker.click(player, "daily"));

        assertThat(tracker.restart(player, menu)).isFalse();
        assertThat(tracker.confirm(player, "vip", menu)).isFalse();
        assertThat(tracker.confirm(player, "daily", newer)).isTrue();
    }

    @Test
    void cancelClearsOnlyItsOwnPrompt() {
        long menu = token(tracker.click(player, "vip"));
        long newer = token(tracker.click(player, "daily"));

        tracker.cancel(player, menu);
        assertThat(tracker.confirm(player, "daily", newer)).isTrue();

        long again = token(tracker.click(player, "vip"));
        tracker.cancel(player, again);
        assertThat(tracker.click(player, "vip")).isPresent();
    }

    @Test
    void windowSecondsReflectsConstructor() {
        assertThat(new ConfirmationTracker(() -> 7).windowSeconds()).isEqualTo(7);
    }

    private static long token(OptionalLong prompt) {
        assertThat(prompt).isPresent();
        return prompt.getAsLong();
    }
}

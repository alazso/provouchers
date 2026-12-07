package so.alaz.provouchers.limit;

import org.junit.jupiter.api.Test;

import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class RewardCommandsTest {

    @Test
    void marksTheThreadOnlyInsideRun() {
        boolean[] inside = {false};
        assertThat(RewardCommands.running()).isFalse();

        RewardCommands.run(() -> inside[0] = RewardCommands.running());

        assertThat(inside[0]).isTrue();
        assertThat(RewardCommands.running()).isFalse();
    }

    @Test
    void clearsTheMarkWhenTheCommandThrows() {
        assertThatThrownBy(() -> RewardCommands.run(() -> {
            throw new IllegalStateException("boom");
        })).isInstanceOf(IllegalStateException.class).hasMessage("boom");

        assertThat(RewardCommands.running()).isFalse();
    }

    @Test
    void keepsTheMarkThroughANestedRun() {
        boolean[] afterNested = {false};
        RewardCommands.run(() -> {
            RewardCommands.run(() -> {
            });
            afterNested[0] = RewardCommands.running();
        });

        assertThat(afterNested[0]).isTrue();
        assertThat(RewardCommands.running()).isFalse();
    }

    @Test
    void leavesOtherThreadsUnmarked() throws Exception {
        boolean[] elsewhere = {true};
        RewardCommands.run(() -> {
            try {
                elsewhere[0] = CompletableFuture.supplyAsync(RewardCommands::running).get(30, TimeUnit.SECONDS);
            } catch (Exception e) {
                throw new IllegalStateException(e);
            }
        });

        assertThat(elsewhere[0]).isFalse();
    }
}

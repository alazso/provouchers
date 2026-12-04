package so.alaz.provouchers.redeem;

import org.junit.jupiter.api.Test;
import so.alaz.provouchers.reward.RewardLine;
import so.alaz.provouchers.reward.RewardType;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class RewardRunOrderTest {

    @Test
    void runsATeleportLastAndKeepsTheOrderOfTheRest() {
        RewardLine teleport = new RewardLine(RewardType.TELEPORT, "spawn");
        RewardLine message = new RewardLine(RewardType.MESSAGE, "hi");
        RewardLine item = new RewardLine(RewardType.ITEM, "DIAMOND 1");
        RewardLine command = new RewardLine(RewardType.CONSOLE_COMMAND, "say hi");

        assertThat(RewardExecutor.inRunOrder(List.of(teleport, message, item, command)))
            .containsExactly(message, item, command, teleport);
        assertThat(RewardExecutor.inRunOrder(List.of(message, item))).containsExactly(message, item);
        assertThat(RewardExecutor.inRunOrder(List.of())).isEmpty();
    }
}

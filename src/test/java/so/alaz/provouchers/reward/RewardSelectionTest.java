package so.alaz.provouchers.reward;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Random;

import static org.assertj.core.api.Assertions.assertThat;

class RewardSelectionTest {

    private static final RewardLine ALWAYS = new RewardLine(RewardType.MESSAGE, "always");
    private static final RewardLine HALF = new RewardLine(RewardType.MESSAGE, "half", 50);
    private static final RewardLine RARE = new RewardLine(RewardType.MESSAGE, "rare", 1);

    /** A random whose doubles are {@code values} in turn. */
    private static Random doubles(double... values) {
        return new Random() {
            private int next;

            @Override
            public double nextDouble() {
                return values[next++];
            }
        };
    }

    @Test
    void keepsALineWhoseRollFallsUnderItsChanceAndRollsOnlyLinesWithOne() {
        assertThat(RewardSelection.roll(List.of(ALWAYS, HALF, RARE, ALWAYS), doubles(0.4999, 0.0099)))
            .containsExactly(ALWAYS, HALF, RARE, ALWAYS);
        assertThat(RewardSelection.roll(List.of(ALWAYS, HALF, RARE), doubles(0.5, 0.01)))
            .containsExactly(ALWAYS);
    }

    @Test
    void rollsEachLineOnItsOwn() {
        assertThat(RewardSelection.roll(List.of(HALF, HALF, HALF), doubles(0.9, 0.1, 0.7)))
            .containsExactly(HALF);
    }

    @Test
    void aChanceWinsAboutThatShareOfRedeems() {
        Random random = new Random(11);
        int won = 0;
        for (int i = 0; i < 20_000; i++) {
            won += RewardSelection.roll(List.of(new RewardLine(RewardType.MESSAGE, "x", 12.5)), random).size();
        }
        assertThat(won).isBetween(2_250, 2_750);
    }

    @Test
    void rollsTheLinesOfTheChosenRandomSetToo() {
        RewardSet set = new RewardSet(1, List.of(HALF));
        List<RewardLine> gathered = RewardSelection.gather(List.of(ALWAYS), List.of(set), new Random(1));
        assertThat(gathered).containsExactly(ALWAYS, HALF);
        assertThat(RewardSelection.roll(gathered, doubles(0.6))).containsExactly(ALWAYS);
    }
}

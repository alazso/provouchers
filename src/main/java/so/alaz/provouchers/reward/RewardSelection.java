package so.alaz.provouchers.reward;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;

/**
 * Combines a voucher's always-run rewards with one weighted random set into the
 * final list of reward lines granted by a single redemption.
 */
public final class RewardSelection {

    private RewardSelection() {
    }

    /** The rewards to grant: {@code always} plus one set from {@code random}, picked by weight with {@code rng}. */
    public static List<RewardLine> gather(List<RewardLine> always, List<RewardSet> random, Random rng) {
        List<RewardLine> granted = new ArrayList<>(always);
        RewardSet chosen = WeightedRewardPicker.pick(random, rng);
        if (chosen != null) {
            granted.addAll(chosen.rewards());
        }
        return granted;
    }

    /**
     * The lines of {@code lines} that run, in order: every line without a chance, and each line with one that wins
     * its own roll with {@code rng}.
     */
    public static List<RewardLine> roll(List<RewardLine> lines, Random rng) {
        List<RewardLine> kept = new ArrayList<>(lines.size());
        for (RewardLine line : lines) {
            if (!line.hasChance() || rng.nextDouble() * RewardLine.ALWAYS < line.chance()) {
                kept.add(line);
            }
        }
        return kept;
    }
}

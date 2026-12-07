package so.alaz.provouchers.give;

import org.bukkit.entity.Player;
import org.jetbrains.annotations.Nullable;
import so.alaz.provouchers.metrics.MetricCounters;
import so.alaz.provouchers.reward.RewardResolutionException;
import so.alaz.provouchers.stash.StashService;
import so.alaz.provouchers.stash.StashSource;
import so.alaz.provouchers.voucher.VoucherBundle;
import so.alaz.provouchers.voucher.VoucherRegistry;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * Gives and stashes bundles: resolves a bundle's vouchers against the loaded ones, then hands the grants to
 * {@link VoucherGiveService} or the Stash, and counts each bundle given to one player.
 */
public final class BundleService {

    private final VoucherRegistry registry;
    private final VoucherGiveService gives;
    private final MetricCounters counters;

    public BundleService(VoucherRegistry registry, VoucherGiveService gives, MetricCounters counters) {
        this.registry = registry;
        this.gives = gives;
        this.counters = counters;
    }

    /** Plans {@code bundle} given {@code times} over, against the vouchers loaded now. */
    public BundlePlan plan(VoucherBundle bundle, int times) {
        return BundlePlan.of(bundle, times, registry::getVoucher);
    }

    /**
     * Gives the grants of {@code plan} to {@code target} in one delivery, which follows the overflow and logout rules
     * of {@link VoucherGiveService#give(Player, java.util.List)}. A plan with no grant gives nothing.
     */
    public void give(Player target, BundlePlan plan) {
        if (plan.grants().isEmpty()) {
            return;
        }
        gives.give(target, plan.grants());
        counters.recordBundleGive();
    }

    /** Queues each grant of {@code plan} in the Stash of {@code target}. A plan with no grant stashes nothing. */
    public void stash(StashService stash, UUID target, BundlePlan plan, StashSource source) {
        stash(sink(stash), target, plan, source);
    }

    void stash(VoucherGiveService.StashSink stash, UUID target, BundlePlan plan, StashSource source) {
        if (plan.grants().isEmpty()) {
            return;
        }
        for (VoucherGiveService.Grant grant : plan.grants()) {
            stash.stash(target, grant.voucher().id(), grant.amount(), source);
        }
        counters.recordBundleGive();
    }

    /**
     * Gives {@code times} copies of the bundle {@code bundleId} to {@code target} only when it can be given whole, as
     * {@code /voucher bundle give} does.
     *
     * @return {@code false}, giving nothing, when {@code times} is below 1, no enabled bundle with that id is loaded,
     *     or the bundle lists a voucher that is not loaded or would give more than {@link VoucherBundle#MAX_AMOUNT}
     *     of one voucher
     */
    public boolean giveWhole(Player target, String bundleId, int times) {
        BundlePlan plan = wholePlan(bundleId, times);
        if (plan == null) {
            return false;
        }
        give(target, plan);
        return true;
    }

    /**
     * Queues {@code times} copies of the bundle {@code bundleId} in the Stash of {@code target} only when it can be
     * given whole.
     *
     * @return {@code false}, stashing nothing, in the cases {@link #giveWhole} returns {@code false}
     */
    public boolean stashWhole(StashService stash, UUID target, String bundleId, int times, StashSource source) {
        return stashWhole(sink(stash), target, bundleId, times, source);
    }

    boolean stashWhole(VoucherGiveService.StashSink stash, UUID target, String bundleId, int times,
                       StashSource source) {
        BundlePlan plan = wholePlan(bundleId, times);
        if (plan == null) {
            return false;
        }
        stash(stash, target, plan, source);
        return true;
    }

    /**
     * Gives what can be given of {@code times} copies of the bundle {@code bundleId}, for a reward or an auto-give
     * where no admin is present: every entry whose voucher is loaded and whose amount fits one give.
     *
     * @return what was left out, one sentence each for the caller to log, or an empty list when nothing was
     * @throws RewardResolutionException when {@code times} is below 1 or no enabled bundle with that id is loaded
     */
    public List<String> giveAvailable(Player target, String bundleId, int times) {
        if (times < 1) {
            throw new RewardResolutionException("the bundle amount must be at least 1, was " + times);
        }
        VoucherBundle bundle = registry.getBundle(bundleId)
            .orElseThrow(() -> new RewardResolutionException("no bundle '" + bundleId + "' is loaded"));
        if (!bundle.enabled()) {
            throw new RewardResolutionException("bundle '" + bundle.id() + "' is disabled");
        }
        BundlePlan plan = plan(bundle, times);
        give(target, plan);
        List<String> leftOut = new ArrayList<>(2);
        if (!plan.unknownIds().isEmpty()) {
            leftOut.add("bundle '" + bundle.id() + "' lists vouchers that are not loaded, which were left out: "
                + String.join(", ", plan.unknownIds()));
        }
        if (!plan.overLimit().isEmpty()) {
            leftOut.add("bundle '" + bundle.id() + "' given " + times + " times would give more than "
                + VoucherBundle.MAX_AMOUNT + " of " + String.join(", ",
                plan.overLimit().stream().map(VoucherBundle.Entry::voucherId).toList())
                + " at once, which were left out");
        }
        return leftOut;
    }

    private @Nullable BundlePlan wholePlan(@Nullable String bundleId, int times) {
        if (bundleId == null || times < 1) {
            return null;
        }
        VoucherBundle bundle = registry.getBundle(bundleId).orElse(null);
        if (bundle == null || !bundle.enabled()) {
            return null;
        }
        BundlePlan plan = plan(bundle, times);
        return plan.complete() ? plan : null;
    }

    private static VoucherGiveService.StashSink sink(StashService stash) {
        return (player, voucherId, amount, source) -> stash.stash(player, voucherId, amount, null, source);
    }
}

package so.alaz.provouchers.give;

import org.bukkit.entity.Player;
import so.alaz.provouchers.metrics.MetricCounters;
import so.alaz.provouchers.stash.StashService;
import so.alaz.provouchers.stash.StashSource;
import so.alaz.provouchers.voucher.VoucherBundle;
import so.alaz.provouchers.voucher.VoucherRegistry;

import java.util.UUID;

/**
 * Gives and stashes bundles: resolves a bundle's vouchers against the loaded ones, then hands the grants to
 * {@link VoucherGiveService} or the Stash, and counts each bundle given to one player.
 */
public final class BundleService {

    private final VoucherRegistry registry;
    private final VoucherGiveService gives;
    private final StashService stash;
    private final MetricCounters counters;

    public BundleService(VoucherRegistry registry, VoucherGiveService gives, StashService stash,
                         MetricCounters counters) {
        this.registry = registry;
        this.gives = gives;
        this.stash = stash;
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
    public void stash(UUID target, BundlePlan plan, StashSource source) {
        if (plan.grants().isEmpty()) {
            return;
        }
        for (VoucherGiveService.Grant grant : plan.grants()) {
            stash.stash(target, grant.voucher().id(), grant.amount(), null, source);
        }
        counters.recordBundleGive();
    }
}

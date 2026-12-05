package so.alaz.provouchers.give;

import so.alaz.provouchers.voucher.Voucher;
import so.alaz.provouchers.voucher.VoucherBundle;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.function.Function;

/**
 * What giving a bundle {@code times} over hands out.
 *
 * @param grants     one grant for each entry whose voucher is loaded and whose amount fits, in file order
 * @param unknownIds the voucher ids of the entries whose voucher is not loaded, in file order
 * @param overLimit  the entries whose amount times {@code times} is more than {@link VoucherBundle#MAX_AMOUNT}, in
 *                   file order, left out of {@code grants}
 */
public record BundlePlan(VoucherBundle bundle, int times, List<VoucherGiveService.Grant> grants,
                         List<String> unknownIds, List<VoucherBundle.Entry> overLimit) {

    public BundlePlan {
        grants = List.copyOf(grants);
        unknownIds = List.copyOf(unknownIds);
        overLimit = List.copyOf(overLimit);
    }

    /**
     * Plans {@code bundle} given {@code times} over, looking each voucher up through {@code vouchers}.
     *
     * @param times the copies of the whole bundle, at least 1
     */
    public static BundlePlan of(VoucherBundle bundle, int times, Function<String, Optional<Voucher>> vouchers) {
        if (times < 1) {
            throw new IllegalArgumentException("times must be at least 1: " + times);
        }
        List<VoucherGiveService.Grant> grants = new ArrayList<>(bundle.entries().size());
        List<String> unknown = new ArrayList<>();
        List<VoucherBundle.Entry> overLimit = new ArrayList<>();
        for (VoucherBundle.Entry entry : bundle.entries()) {
            Voucher voucher = vouchers.apply(entry.voucherId()).orElse(null);
            if (voucher == null) {
                unknown.add(entry.voucherId());
                continue;
            }
            long amount = (long) entry.amount() * times;
            if (amount > VoucherBundle.MAX_AMOUNT) {
                overLimit.add(entry);
                continue;
            }
            grants.add(new VoucherGiveService.Grant(voucher, (int) amount));
        }
        return new BundlePlan(bundle, times, grants, unknown, overLimit);
    }

    /** Whether every entry's voucher is loaded and every amount fits one give. */
    public boolean complete() {
        return unknownIds.isEmpty() && overLimit.isEmpty();
    }
}

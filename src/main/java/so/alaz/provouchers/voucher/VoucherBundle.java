package so.alaz.provouchers.voucher;

import org.jetbrains.annotations.Nullable;

import java.util.List;

/**
 * A named list of vouchers given together, loaded from {@code bundles/<id>.yml}. Each entry names a voucher by id,
 * resolved when the bundle is given, so a bundle can list a voucher that is not loaded.
 *
 * @param id          the bundle id, the file name without extension
 * @param displayName the MiniMessage name shown in command replies, or {@code null} to show the id
 * @param enabled     if {@code false} the bundle loads but cannot be given
 * @param entries     the vouchers in file order, each voucher id at most once, ignoring case
 */
public record VoucherBundle(String id, @Nullable String displayName, boolean enabled, List<Entry> entries) {

    public VoucherBundle {
        entries = List.copyOf(entries);
    }

    /**
     * One voucher of a bundle.
     *
     * @param voucherId the voucher id as the file wrote it
     * @param amount    the copies one bundle holds, from 1 to {@link #MAX_AMOUNT}
     */
    public record Entry(String voucherId, int amount) {
    }

    /** The most copies of one voucher a single give hands out: 36 inventory slots of 64. */
    public static final int MAX_AMOUNT = 2304;
}

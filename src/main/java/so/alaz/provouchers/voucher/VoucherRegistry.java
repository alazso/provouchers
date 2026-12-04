package so.alaz.provouchers.voucher;

import org.jetbrains.annotations.Nullable;

import java.util.Collection;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

/**
 * The in-memory store of loaded vouchers and codes. Lookups are case-insensitive
 * for voucher ids; codes honour their own case-sensitivity flag. A full reload
 * replaces every voucher and code in one step through {@link #replaceWith}, so a
 * lookup from any thread sees either the old set or the new one, never a partial one.
 */
public final class VoucherRegistry {

    /** One complete set of vouchers and codes; replaced as a whole on a full reload. */
    private record Contents(Map<String, Voucher> vouchers, Map<String, VoucherCode> codes) {

        Contents() {
            this(new ConcurrentHashMap<>(), new ConcurrentHashMap<>());
        }
    }

    private volatile Contents contents = new Contents();

    /** Registers a voucher, replacing any existing voucher with the same id. */
    public void register(Voucher voucher) {
        contents.vouchers().put(voucher.id().toLowerCase(Locale.ROOT), voucher);
    }

    /** Registers a code, replacing any existing code with the same key. */
    public void register(VoucherCode code) {
        contents.codes().put(code.key(), code);
    }

    public Optional<Voucher> getVoucher(String id) {
        return Optional.ofNullable(contents.vouchers().get(id.toLowerCase(Locale.ROOT)));
    }

    /** The code matching this typed input, honouring per-code case-sensitivity. */
    @Nullable
    public VoucherCode findCode(String input) {
        Map<String, VoucherCode> codes = contents.codes();
        VoucherCode caseInsensitive = codes.get(input.toLowerCase(Locale.ROOT));
        if (caseInsensitive != null && caseInsensitive.matches(input)) {
            return caseInsensitive;
        }
        VoucherCode exact = codes.get(input);
        if (exact != null && exact.matches(input)) {
            return exact;
        }
        for (VoucherCode code : codes.values()) {
            if (code.matches(input)) {
                return code;
            }
        }
        return null;
    }

    /** All loaded voucher ids, sorted. */
    public List<String> voucherIds() {
        return contents.vouchers().values().stream().map(Voucher::id).sorted().toList();
    }

    public Collection<VoucherCode> codes() {
        return List.copyOf(contents.codes().values());
    }

    /** All loaded vouchers, in no particular order. */
    public Collection<Voucher> vouchers() {
        return List.copyOf(contents.vouchers().values());
    }

    public int voucherCount() {
        return contents.vouchers().size();
    }

    public int codeCount() {
        return contents.codes().size();
    }

    /** Drops every voucher and code in one step. */
    public void clear() {
        contents = new Contents();
    }

    /**
     * Replaces every voucher and code with those of {@code loaded}, in one step. Later changes to
     * {@code loaded} do not reach this registry.
     */
    public void replaceWith(VoucherRegistry loaded) {
        Contents next = loaded.contents;
        contents = new Contents(new ConcurrentHashMap<>(next.vouchers()), new ConcurrentHashMap<>(next.codes()));
    }
}

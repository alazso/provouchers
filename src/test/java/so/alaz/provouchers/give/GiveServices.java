package so.alaz.provouchers.give;

import java.util.List;
import java.util.concurrent.CompletableFuture;

/** {@link VoucherGiveService} instances for tests outside this package. */
public final class GiveServices {

    private GiveServices() {
    }

    /**
     * A service that adds each grant it is asked to build to {@code gives} as
     * {@code "<amount>x <voucher> to <target>"}. Its items never finish building, so it delivers, schedules and
     * logs nothing.
     */
    public static VoucherGiveService recording(List<String> gives) {
        return new VoucherGiveService((voucher, amount, target) -> {
            gives.add(amount + "x " + voucher.id() + " to " + target.getName());
            return new CompletableFuture<>();
        }, null, null);
    }
}

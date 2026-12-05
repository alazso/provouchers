package so.alaz.provouchers.give;

import org.bukkit.configuration.file.YamlConfiguration;
import org.junit.jupiter.api.Test;
import so.alaz.provouchers.config.VoucherParser;
import so.alaz.provouchers.voucher.Voucher;
import so.alaz.provouchers.voucher.VoucherBundle;
import so.alaz.provouchers.voucher.VoucherRegistry;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Turning a bundle and a number of copies into grants. */
class BundlePlanTest {

    private final VoucherRegistry registry = new VoucherRegistry();

    private Voucher load(String id) throws Exception {
        YamlConfiguration yaml = new YamlConfiguration();
        yaml.loadFromString("item:\n  material: PAPER\n");
        Voucher voucher = VoucherParser.parseVoucher(yaml, id);
        registry.register(voucher);
        return voucher;
    }

    private static VoucherBundle bundle(VoucherBundle.Entry... entries) {
        return new VoucherBundle("starter", null, true, List.of(entries));
    }

    @Test
    void multipliesEachEntryInFileOrderAndResolvesIdsIgnoringCase() throws Exception {
        Voucher crate = load("crate_key");
        Voucher welcome = load("welcome");

        BundlePlan plan = BundlePlan.of(bundle(new VoucherBundle.Entry("Crate_Key", 3),
            new VoucherBundle.Entry("welcome", 1)), 4, registry::getVoucher);

        assertThat(plan.complete()).isTrue();
        assertThat(plan.grants()).containsExactly(
            new VoucherGiveService.Grant(crate, 12), new VoucherGiveService.Grant(welcome, 4));
        assertThat(plan.times()).isEqualTo(4);
    }

    @Test
    void reportsTheVouchersThatAreNotLoadedAndPlansTheRest() throws Exception {
        Voucher crate = load("crate_key");

        BundlePlan plan = BundlePlan.of(bundle(new VoucherBundle.Entry("gone", 1),
            new VoucherBundle.Entry("crate_key", 2), new VoucherBundle.Entry("missing", 5)), 1, registry::getVoucher);

        assertThat(plan.complete()).isFalse();
        assertThat(plan.unknownIds()).containsExactly("gone", "missing");
        assertThat(plan.grants()).containsExactly(new VoucherGiveService.Grant(crate, 2));
        assertThat(plan.overLimit()).isEmpty();
    }

    @Test
    void reportsEveryEntryThatWouldGiveMoreThanOneGiveHandsOut() throws Exception {
        Voucher crate = load("crate_key");
        load("gem");
        load("dust");

        BundlePlan atLimit = BundlePlan.of(bundle(new VoucherBundle.Entry("crate_key", 1152)), 2,
            registry::getVoucher);
        BundlePlan over = BundlePlan.of(bundle(new VoucherBundle.Entry("crate_key", 1),
            new VoucherBundle.Entry("gem", 1000), new VoucherBundle.Entry("dust", 2304)), 3, registry::getVoucher);
        BundlePlan huge = BundlePlan.of(bundle(new VoucherBundle.Entry("crate_key", VoucherBundle.MAX_AMOUNT)),
            Integer.MAX_VALUE, registry::getVoucher);

        assertThat(atLimit.complete()).isTrue();
        assertThat(atLimit.grants()).containsExactly(new VoucherGiveService.Grant(crate, 2304));
        assertThat(over.complete()).isFalse();
        assertThat(over.overLimit()).containsExactly(
            new VoucherBundle.Entry("gem", 1000), new VoucherBundle.Entry("dust", 2304));
        assertThat(over.grants()).containsExactly(new VoucherGiveService.Grant(crate, 3));
        assertThat(huge.overLimit()).containsExactly(new VoucherBundle.Entry("crate_key", VoucherBundle.MAX_AMOUNT));
        assertThat(huge.grants()).isEmpty();
    }

    @Test
    void rejectsFewerThanOneCopy() {
        assertThatThrownBy(() -> BundlePlan.of(bundle(new VoucherBundle.Entry("a", 1)), 0, registry::getVoucher))
            .isInstanceOf(IllegalArgumentException.class);
    }
}

package so.alaz.provouchers.redeem;

import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.junit.jupiter.api.Test;
import so.alaz.provouchers.config.VoucherParser;
import so.alaz.provouchers.metrics.MetricCounters;
import so.alaz.provouchers.voucher.Voucher;

import java.lang.reflect.Proxy;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** The {@code stash_claims} count that {@link RedeemHandler#grantClaim} records. */
class StashClaimMetricTest {

    @Test
    void countsEveryCopyOfAClaimWhoseGrantThrows() throws Exception {
        MetricCounters counters = new MetricCounters();
        // With no reward executor, granting the first copy throws.
        RedeemHandler handler = new RedeemHandler(null, null, null, null, null, null, null, null, null, null,
            counters, null, null, null, () -> null);
        YamlConfiguration yaml = new YamlConfiguration();
        yaml.loadFromString("item:\n  material: PAPER\nrewards:\n  - \"message: hi\"\n");
        Voucher voucher = VoucherParser.parseVoucher(yaml, "crate");
        Player player = (Player) Proxy.newProxyInstance(Player.class.getClassLoader(), new Class<?>[] {Player.class},
            (self, method, args) -> {
                throw new UnsupportedOperationException(method.getName());
            });

        assertThatThrownBy(() -> handler.grantClaim(player, voucher, 3, null)).isInstanceOf(NullPointerException.class);

        assertThat(counters.stashClaims()).isEqualTo(3);
    }
}

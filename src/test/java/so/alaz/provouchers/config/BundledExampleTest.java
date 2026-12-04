package so.alaz.provouchers.config;

import org.bukkit.configuration.file.YamlConfiguration;
import org.junit.jupiter.api.Test;
import so.alaz.provouchers.voucher.Voucher;
import so.alaz.provouchers.voucher.VoucherBundle;

import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;

/** Parses the example voucher, code and bundle files shipped in the plugin jar. */
class BundledExampleTest {

    @Test
    void exampleVoucherParses() throws Exception {
        assertThatCode(() -> VoucherParser.parseVoucher(load("/vouchers/example.yml"), "example"))
            .doesNotThrowAnyException();
    }

    @Test
    void exampleCodeParses() throws Exception {
        assertThatCode(() -> VoucherParser.parseCode(load("/codes/example.yml"), "example"))
            .doesNotThrowAnyException();
    }

    @Test
    void exampleBundleParsesAndListsTheExampleVoucher() throws Exception {
        VoucherBundle bundle = VoucherParser.parseBundle(load("/bundles/example.yml"), "example");
        Voucher voucher = VoucherParser.parseVoucher(load("/vouchers/example.yml"), "example");

        assertThat(bundle.entries()).extracting(VoucherBundle.Entry::voucherId).containsExactly(voucher.id());
    }

    private static YamlConfiguration load(String resource) throws Exception {
        try (InputStream in = BundledExampleTest.class.getResourceAsStream(resource)) {
            assertThat(in).as("bundled resource %s", resource).isNotNull();
            return YamlConfiguration.loadConfiguration(
                new InputStreamReader(in, StandardCharsets.UTF_8));
        }
    }
}

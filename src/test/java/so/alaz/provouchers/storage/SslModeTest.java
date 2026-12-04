package so.alaz.provouchers.storage;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Locale;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class SslModeTest {

    @Test
    void namedFindsEachModeInAnyCaseWithEitherSeparator() {
        assertThat(SslMode.named("disable")).isEqualTo(SslMode.DISABLE);
        assertThat(SslMode.named(" Prefer\t")).isEqualTo(SslMode.PREFER);
        assertThat(SslMode.named("TRUST")).isEqualTo(SslMode.TRUST);
        assertThat(SslMode.named("verify-full")).isEqualTo(SslMode.VERIFY_FULL);
        assertThat(SslMode.named("verify_full")).isEqualTo(SslMode.VERIFY_FULL);
        assertThat(SslMode.named("VERIFY-FULL\n")).isEqualTo(SslMode.VERIFY_FULL);
    }

    @Test
    void namedFindsNoModeForAnyOtherValue() {
        for (String other : new String[] {"", "  ", "verify", "require", "required", "true", "verify full",
            "verify-ful", "sql ite"}) {
            assertThat(SslMode.named(other)).as(other).isNull();
        }
        assertThat(SslMode.named(null)).isNull();
    }

    @Test
    void namedComparesCaseWithoutTheDefaultLocale() {
        Locale previous = Locale.getDefault();
        Locale.setDefault(Locale.forLanguageTag("tr-TR"));
        try {
            assertThat(SslMode.named("disable")).isEqualTo(SslMode.DISABLE);
            assertThat(SslMode.named("verify-full")).isEqualTo(SslMode.VERIFY_FULL);
            assertThat(SslMode.VERIFY_FULL.configName()).isEqualTo("verify-full");
        } finally {
            Locale.setDefault(previous);
        }
    }

    @Test
    void writesEachModeAsConfigYmlDoes() {
        assertThat(List.of(SslMode.values())).extracting(SslMode::configName)
            .containsExactly("disable", "prefer", "trust", "verify-full");
    }

    @Test
    void aMissingOrBlankValueMeansPrefer() {
        assertThat(SslMode.fromConfig(null)).isEqualTo(SslMode.PREFER);
        assertThat(SslMode.fromConfig("")).isEqualTo(SslMode.PREFER);
        assertThat(SslMode.fromConfig("   ")).isEqualTo(SslMode.PREFER);
        assertThat(SslMode.fromConfig("Trust")).isEqualTo(SslMode.TRUST);
    }

    @Test
    void saysWhyAValueNamesNoMode() {
        assertThatThrownBy(() -> SslMode.fromConfig("verify-ful"))
            .isInstanceOf(IllegalArgumentException.class)
            .hasMessage("storage.ssl-mode in config.yml is 'verify-ful', which is not one of disable, prefer, trust"
                + " or verify-full.");
        assertThatThrownBy(() -> SslMode.fromConfig(Boolean.FALSE))
            .hasMessage("storage.ssl-mode in config.yml is false, which is not one of disable, prefer, trust or"
                + " verify-full. YAML reads an unquoted off, no or false as false, so write the mode's name:"
                + " disable.");
        assertThatThrownBy(() -> SslMode.fromConfig(Boolean.TRUE))
            .hasMessage("storage.ssl-mode in config.yml is true, which is not one of disable, prefer, trust or"
                + " verify-full. YAML reads an unquoted on, yes or true as true, so write the mode's name.");
        assertThatThrownBy(() -> SslMode.fromConfig(1)).hasMessageContaining("is '1'");
        assertThatThrownBy(() -> SslMode.fromConfig(List.of("trust")))
            .hasMessage("storage.ssl-mode in config.yml is not a single value; write one of disable, prefer, trust"
                + " or verify-full.");
    }
}

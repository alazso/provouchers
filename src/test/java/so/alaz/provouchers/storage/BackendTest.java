package so.alaz.provouchers.storage;

import org.junit.jupiter.api.Test;

import java.util.Locale;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;

class BackendTest {

    @Test
    void everyBackendNamesALoadableDriverClass() {
        for (Backend backend : Backend.values()) {
            assertThatCode(() -> Class.forName(backend.driverClassName()))
                .as("driver class for %s", backend)
                .doesNotThrowAnyException();
        }
    }

    @Test
    void namedFindsEachBackendInAnyCaseWithSurroundingWhitespace() {
        assertThat(Backend.named("sqlite")).isEqualTo(Backend.SQLITE);
        assertThat(Backend.named("MySQL")).isEqualTo(Backend.MYSQL);
        assertThat(Backend.named(" mariadb\t")).isEqualTo(Backend.MARIADB);
        assertThat(Backend.named("POSTGRES\n")).isEqualTo(Backend.POSTGRES);
    }

    @Test
    void namedFindsNoBackendForAnyOtherValue() {
        assertThat(Backend.named(null)).isNull();
        assertThat(Backend.named("")).isNull();
        assertThat(Backend.named("   ")).isNull();
        assertThat(Backend.named("mysq1")).isNull();
        assertThat(Backend.named("postgresql")).isNull();
        assertThat(Backend.named("sql ite")).isNull();
    }

    @Test
    void namedComparesCaseWithoutTheDefaultLocale() {
        Locale previous = Locale.getDefault();
        Locale.setDefault(Locale.forLanguageTag("tr-TR"));
        try {
            assertThat(Backend.named("sqlite")).isEqualTo(Backend.SQLITE);
            assertThat(Backend.named("mariadb")).isEqualTo(Backend.MARIADB);
        } finally {
            Locale.setDefault(previous);
        }
    }
}

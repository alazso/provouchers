package so.alaz.provouchers.storage;

import org.junit.jupiter.api.Test;

import java.util.LinkedHashMap;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class StorageConfigTest {

    private static final String SERVER = "//db.example.net:3306/provouchers";

    @Test
    void writesTheDriversOwnParametersForEachMode() {
        Map<String, String> expected = new LinkedHashMap<>();
        expected.put("MYSQL DISABLE", "jdbc:mysql:" + SERVER + "?sslMode=DISABLED&allowPublicKeyRetrieval=true");
        expected.put("MYSQL PREFER", "jdbc:mysql:" + SERVER + "?sslMode=PREFERRED&allowPublicKeyRetrieval=true");
        expected.put("MYSQL TRUST", "jdbc:mysql:" + SERVER + "?sslMode=REQUIRED");
        expected.put("MYSQL VERIFY_FULL", "jdbc:mysql:" + SERVER + "?sslMode=VERIFY_IDENTITY");
        expected.put("MARIADB DISABLE", "jdbc:mariadb:" + SERVER + "?sslMode=disable&allowPublicKeyRetrieval=true");
        expected.put("MARIADB PREFER", "jdbc:mariadb:" + SERVER + "?sslMode=disable&allowPublicKeyRetrieval=true");
        expected.put("MARIADB TRUST", "jdbc:mariadb:" + SERVER + "?sslMode=trust");
        expected.put("MARIADB VERIFY_FULL", "jdbc:mariadb:" + SERVER + "?sslMode=verify-full");
        expected.put("POSTGRES DISABLE", "jdbc:postgresql:" + SERVER + "?sslmode=disable");
        expected.put("POSTGRES PREFER", "jdbc:postgresql:" + SERVER + "?sslmode=prefer");
        expected.put("POSTGRES TRUST", "jdbc:postgresql:" + SERVER + "?sslmode=require");
        expected.put("POSTGRES VERIFY_FULL", "jdbc:postgresql:" + SERVER
            + "?sslmode=verify-full&sslfactory=org.postgresql.ssl.DefaultJavaSSLFactory");

        Map<String, String> actual = new LinkedHashMap<>();
        for (Backend backend : new Backend[] {Backend.MYSQL, Backend.MARIADB, Backend.POSTGRES}) {
            for (SslMode mode : SslMode.values()) {
                actual.put(backend + " " + mode,
                    StorageConfig.serverUrl(backend, "db.example.net", 3306, "provouchers", mode));
            }
        }
        assertThat(actual).containsExactlyEntriesOf(expected);
    }

    @Test
    void theFactoriesUseTheModesUrlAndSqliteKeepsItsOwn() {
        assertThat(StorageConfig.mariadb("db", 3306, "pv", "u", "p", SslMode.TRUST, 3, "pool").jdbcUrl)
            .isEqualTo("jdbc:mariadb://db:3306/pv?sslMode=trust");
        assertThat(StorageConfig.postgres("db", 5432, "pv", "u", "p", SslMode.PREFER, 3, "pool").jdbcUrl)
            .isEqualTo("jdbc:postgresql://db:5432/pv?sslmode=prefer");
        assertThat(StorageConfig.sqlite("/data/data.db").jdbcUrl).isEqualTo("jdbc:sqlite:/data/data.db");
        assertThatThrownBy(() -> StorageConfig.serverUrl(Backend.SQLITE, "db", 1, "pv", SslMode.PREFER))
            .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void refusesConnectionOptionsInTheHostOrDatabase() {
        assertThatCode(() -> StorageConfig.requireNoOptions("db.example.net", "provouchers_1-$"))
            .doesNotThrowAnyException();
        assertThatThrownBy(() -> StorageConfig.requireNoOptions("localhost", "provouchers?useSSL=false"))
            .isInstanceOf(IllegalArgumentException.class)
            .hasMessage("storage.database in config.yml is 'provouchers?useSSL=false', which holds '?' and so adds"
                + " connection options to the database address. Remove them, and use storage.ssl-mode to choose"
                + " the encryption.");
        assertThatThrownBy(() -> StorageConfig.requireNoOptions("db;x=1", "provouchers"))
            .hasMessageStartingWith("storage.host in config.yml is 'db;x=1', which holds ';'");
        assertThatThrownBy(() -> StorageConfig.requireNoOptions("db", "a&b"))
            .hasMessageStartingWith("storage.database in config.yml is 'a&b', which holds '&'");
    }
}

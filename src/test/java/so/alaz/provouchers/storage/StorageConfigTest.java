package so.alaz.provouchers.storage;

import org.bukkit.configuration.file.YamlConfiguration;
import org.junit.jupiter.api.Test;

import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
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
    void usesTheBackendsDefaultPortForAPortThatIsNotAboveZero() {
        for (int configured : new int[] {0, -1, Integer.MIN_VALUE}) {
            assertThat(StorageConfig.port(Backend.MYSQL, configured)).as("mysql %s", configured).isEqualTo(3306);
            assertThat(StorageConfig.port(Backend.MARIADB, configured)).as("mariadb %s", configured).isEqualTo(3306);
            assertThat(StorageConfig.port(Backend.POSTGRES, configured)).as("postgres %s", configured)
                .isEqualTo(5432);
        }
        assertThatThrownBy(() -> StorageConfig.port(Backend.SQLITE, 0)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void keepsAPortAboveZero() {
        assertThat(StorageConfig.port(Backend.MYSQL, 5432)).isEqualTo(5432);
        assertThat(StorageConfig.port(Backend.MARIADB, 3307)).isEqualTo(3307);
        assertThat(StorageConfig.port(Backend.POSTGRES, 3306)).isEqualTo(3306);
        assertThat(StorageConfig.port(Backend.POSTGRES, 1)).isEqualTo(1);
    }

    @Test
    void theShippedFileConnectsEachBackendToItsDefaultPort() throws Exception {
        YamlConfiguration shipped;
        try (InputStream in = StorageConfigTest.class.getResourceAsStream("/config.yml")) {
            assertThat(in).isNotNull();
            shipped = YamlConfiguration.loadConfiguration(new InputStreamReader(in, StandardCharsets.UTF_8));
        }
        int configured = shipped.getInt("storage.port", 0);

        assertThat(StorageConfig.port(Backend.MYSQL, configured)).isEqualTo(3306);
        assertThat(StorageConfig.port(Backend.MARIADB, configured)).isEqualTo(3306);
        assertThat(StorageConfig.port(Backend.POSTGRES, configured)).isEqualTo(5432);
    }

    @Test
    void acceptsTheHostsAndDatabasesTaffyAccepts() {
        for (String host : new String[] {"db.example.net", "localhost", "10.0.0.5", "[::1]", "[2001:db8::7]",
            "my-db_1"}) {
            assertThat(StorageConfig.hostProblem(host)).as(host).isNull();
        }
        for (String database : new String[] {"provouchers", "provouchers_1-$", "a".repeat(64)}) {
            assertThat(StorageConfig.databaseProblem(database)).as(database).isNull();
        }
        assertThatCode(() -> StorageConfig.requireValidServer("db.example.net", "provouchers_1-$"))
            .doesNotThrowAnyException();
    }

    @Test
    void refusesConnectionOptionsInTheHostOrDatabase() {
        for (String host : new String[] {"address=(host=db)(sslMode=disable)(x=",
            "(host=db,port=3306,sslMode=DISABLED),x", "address=(host=db)(port=3306)(sslMode=DISABLED),x", "db;x=1",
            "db#x", "db,other", "user@db", "db/x", "db x", "::1", ""}) {
            assertThat(StorageConfig.hostProblem(host)).as(host).isNotNull();
        }
        for (String database : new String[] {"provouchers?useSSL=false", "provouchers#2", "a&b", "a;b", "a.b",
            "a".repeat(65), ""}) {
            assertThat(StorageConfig.databaseProblem(database)).as(database).isNotNull();
        }
        assertThatThrownBy(() -> StorageConfig.requireValidServer("localhost", "provouchers?useSSL=false"))
            .isInstanceOf(IllegalArgumentException.class)
            .hasMessage("storage.database in config.yml is 'provouchers?useSSL=false'. Use up to 64 letters, digits,"
                + " underscores, dollar signs and hyphens. Connection options cannot be added there;"
                + " storage.ssl-mode chooses the encryption.");
        assertThatThrownBy(() -> StorageConfig.requireValidServer("(host=db,sslMode=DISABLED),x", "provouchers"))
            .isInstanceOf(IllegalArgumentException.class)
            .hasMessage("storage.host in config.yml is '(host=db,sslMode=DISABLED),x'. Write only a host name, an"
                + " IPv4 address or an IPv6 address in brackets such as [::1]. Connection options cannot be added"
                + " there; storage.ssl-mode chooses the encryption.");
    }
}

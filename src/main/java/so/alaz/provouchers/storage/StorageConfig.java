package so.alaz.provouchers.storage;

import org.jetbrains.annotations.Nullable;

import java.util.regex.Pattern;

/** Connection settings for the {@link StorageProvider}, built through one static factory per backend. */
public final class StorageConfig {

    /** The host names and addresses Taffy's {@code StorageSettings} accepts. */
    private static final Pattern HOST = Pattern.compile("[A-Za-z0-9._-]+|\\[[0-9A-Fa-f.]*:[0-9A-Fa-f:.]*]");

    /** The database names Taffy's {@code StorageSettings} accepts. */
    private static final Pattern DATABASE = Pattern.compile("[A-Za-z0-9_$-]{1,64}");

    final Backend backend;
    final String jdbcUrl;
    @Nullable final String username;
    @Nullable final String password;
    final int maxPoolSize;
    final String poolName;

    private StorageConfig(Backend backend, String jdbcUrl, @Nullable String username,
                          @Nullable String password, int maxPoolSize, String poolName) {
        this.backend = backend;
        this.jdbcUrl = jdbcUrl;
        this.username = username;
        this.password = password;
        this.maxPoolSize = maxPoolSize;
        this.poolName = poolName;
    }

    /** File-based SQLite. Pool size is fixed at 1 (SQLite is single-writer). */
    public static StorageConfig sqlite(String filePath) {
        return new StorageConfig(Backend.SQLITE, "jdbc:sqlite:" + filePath, null, null, 1, "provouchers-sqlite");
    }

    public static StorageConfig mysql(String host, int port, String database, String username,
                                      String password, SslMode sslMode, int maxPoolSize, String poolName) {
        return new StorageConfig(Backend.MYSQL, serverUrl(Backend.MYSQL, host, port, database, sslMode),
            username, password, maxPoolSize, poolName);
    }

    public static StorageConfig mariadb(String host, int port, String database, String username,
                                        String password, SslMode sslMode, int maxPoolSize, String poolName) {
        return new StorageConfig(Backend.MARIADB, serverUrl(Backend.MARIADB, host, port, database, sslMode),
            username, password, maxPoolSize, poolName);
    }

    public static StorageConfig postgres(String host, int port, String database, String username,
                                         String password, SslMode sslMode, int maxPoolSize, String poolName) {
        return new StorageConfig(Backend.POSTGRES, serverUrl(Backend.POSTGRES, host, port, database, sslMode),
            username, password, maxPoolSize, poolName);
    }

    /**
     * The port of {@code backend}'s database server for the configured {@code storage.port}: {@code configured} when
     * it is above zero, otherwise the backend's default port, 3306 for MySQL and MariaDB and 5432 for PostgreSQL.
     *
     * @throws IllegalArgumentException when {@code backend} is SQLite, which has no server
     */
    public static int port(Backend backend, int configured) {
        int defaultPort = switch (backend) {
            case MYSQL, MARIADB -> 3306;
            case POSTGRES -> 5432;
            case SQLITE -> throw new IllegalArgumentException("SQLite is not a database server");
        };
        return configured > 0 ? configured : defaultPort;
    }

    /**
     * The JDBC URL of a database server, with the driver's own parameters for {@code sslMode}, as Taffy's
     * {@code Storage.serverUrl} writes them. MariaDB's driver has no mode that encrypts without a certificate check
     * only when the server offers TLS (its {@code allow} mode checks the certificate and the host name), so
     * {@link SslMode#PREFER} connects to MariaDB unencrypted. MySQL and MariaDB also allow public key
     * retrieval when the link may be unencrypted, which a MySQL 8 {@code caching_sha2_password} login needs without
     * TLS. PostgreSQL's {@link SslMode#VERIFY_FULL} checks the certificate against the Java trust store.
     */
    static String serverUrl(Backend backend, String host, int port, String database, SslMode sslMode) {
        String base = "//" + host + ":" + port + "/" + database;
        return switch (backend) {
            case MYSQL -> "jdbc:mysql:" + base + "?sslMode=" + switch (sslMode) {
                case DISABLE -> "DISABLED&allowPublicKeyRetrieval=true";
                case PREFER -> "PREFERRED&allowPublicKeyRetrieval=true";
                case TRUST -> "REQUIRED";
                case VERIFY_FULL -> "VERIFY_IDENTITY";
            };
            case MARIADB -> "jdbc:mariadb:" + base + "?sslMode=" + switch (sslMode) {
                case DISABLE, PREFER -> "disable&allowPublicKeyRetrieval=true";
                case TRUST -> "trust";
                case VERIFY_FULL -> "verify-full";
            };
            case POSTGRES -> "jdbc:postgresql:" + base + "?sslmode=" + switch (sslMode) {
                case DISABLE -> "disable";
                case PREFER -> "prefer";
                case TRUST -> "require";
                case VERIFY_FULL -> "verify-full&sslfactory=org.postgresql.ssl.DefaultJavaSSLFactory";
            };
            case SQLITE -> throw new IllegalArgumentException("SQLite is not a database server");
        };
    }

    /**
     * Rejects a host or database name that Taffy's {@code StorageSettings} would refuse, as connection options written
     * into either, such as {@code provouchers?useSSL=false} or MySQL's {@code address=(host=db)(sslMode=DISABLED)},
     * would override the parameters {@link #serverUrl} adds.
     *
     * @throws IllegalArgumentException naming the setting and what to write instead, for the console
     */
    public static void requireValidServer(String host, String database) {
        String problem = hostProblem(host);
        if (problem != null) {
            throw new IllegalArgumentException("storage.host in config.yml is '" + host + "'. " + problem);
        }
        problem = databaseProblem(database);
        if (problem != null) {
            throw new IllegalArgumentException("storage.database in config.yml is '" + database + "'. " + problem);
        }
    }

    /**
     * What to write instead of {@code host}, or {@code null} when it is a host name, an IPv4 address or an IPv6
     * address in brackets.
     */
    public static @Nullable String hostProblem(String host) {
        return HOST.matcher(host).matches() ? null : "Write only a host name, an IPv4 address or an IPv6 address in"
            + " brackets such as [::1]. Connection options cannot be added there; storage.ssl-mode chooses the"
            + " encryption.";
    }

    /**
     * What to write instead of {@code database}, or {@code null} when it is up to 64 letters, digits, underscores,
     * dollar signs and hyphens.
     */
    public static @Nullable String databaseProblem(String database) {
        return DATABASE.matcher(database).matches() ? null : "Use up to 64 letters, digits, underscores, dollar signs"
            + " and hyphens. Connection options cannot be added there; storage.ssl-mode chooses the encryption.";
    }
}

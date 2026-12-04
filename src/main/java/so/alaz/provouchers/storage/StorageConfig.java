package so.alaz.provouchers.storage;

import org.jetbrains.annotations.Nullable;

/** Connection settings for the {@link StorageProvider}, built through one static factory per backend. */
public final class StorageConfig {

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
     * The JDBC URL of a database server, with the driver's own parameters for {@code sslMode}, as Taffy's
     * {@code Storage.serverUrl} writes them. MariaDB's driver has no mode that encrypts only when the server offers
     * TLS, so {@link SslMode#PREFER} connects to MariaDB unencrypted. MySQL and MariaDB also allow public key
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
     * Rejects a host or database name that carries connection options, such as {@code provouchers?useSSL=false},
     * which would clash with the parameters {@link #serverUrl} adds.
     *
     * @throws IllegalArgumentException naming the setting and what to do instead, for the console
     */
    public static void requireNoOptions(String host, String database) {
        requireNoOption("storage.host", host);
        requireNoOption("storage.database", database);
    }

    private static void requireNoOption(String key, String value) {
        for (char separator : new char[] {'?', '&', ';'}) {
            if (value.indexOf(separator) >= 0) {
                throw new IllegalArgumentException(key + " in config.yml is '" + value + "', which holds '"
                    + separator + "' and so adds connection options to the database address. Remove them, and use"
                    + " storage.ssl-mode to choose the encryption.");
            }
        }
    }
}

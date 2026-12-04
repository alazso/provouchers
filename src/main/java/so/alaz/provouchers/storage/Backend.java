package so.alaz.provouchers.storage;

import org.jetbrains.annotations.Nullable;

import java.util.Locale;

/** Supported storage backends. SQLite is the zero-config, file-based default. */
public enum Backend {
    SQLITE("org.sqlite.JDBC"),
    MYSQL("com.mysql.cj.jdbc.Driver"),
    MARIADB("org.mariadb.jdbc.Driver"),
    POSTGRES("org.postgresql.Driver");

    private final String driverClassName;

    Backend(String driverClassName) {
        this.driverClassName = driverClassName;
    }

    /**
     * The backend whose name is {@code name}, ignoring case and leading and trailing whitespace, or {@code null} when
     * {@code name} is null or names no backend. Case is compared without the server's default locale.
     */
    public static @Nullable Backend named(@Nullable String name) {
        if (name == null) {
            return null;
        }
        String wanted = name.trim().toUpperCase(Locale.ROOT);
        for (Backend backend : values()) {
            if (backend.name().equals(wanted)) {
                return backend;
            }
        }
        return null;
    }

    /**
     * The JDBC driver class for this backend. The pool names it explicitly because Paper's library
     * loader puts the drivers on the plugin classloader, where {@link java.sql.DriverManager} cannot
     * find them by URL.
     */
    public String driverClassName() {
        return driverClassName;
    }
}

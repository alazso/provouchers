package so.alaz.provouchers.storage;

import org.jetbrains.annotations.Nullable;

import java.util.Locale;

/**
 * How the connection to a MySQL, MariaDB or PostgreSQL server is encrypted, set by {@code storage.ssl-mode}. The
 * names and their meaning per driver are those of Taffy's {@code StorageSettings.SslMode}.
 */
public enum SslMode {
    /** Not encrypted. */
    DISABLE,
    /**
     * Encrypted when the server offers TLS, without a certificate check. MariaDB's driver has no such mode, so a
     * MariaDB connection is not encrypted.
     */
    PREFER,
    /** Always encrypted, without a certificate check; fails on a server without TLS. */
    TRUST,
    /**
     * Encrypted, with the certificate and the host name checked against the Java trust store. MariaDB's driver also
     * accepts a certificate outside the trust store that a MariaDB 11.4 or later server proves through the password
     * login, and then checks no host name.
     */
    VERIFY_FULL;

    /**
     * The mode whose name is {@code name}, ignoring case, leading and trailing whitespace, and whether a hyphen or an
     * underscore separates its words, or {@code null} when {@code name} is null or names no mode. Case is compared
     * without the server's default locale.
     */
    public static @Nullable SslMode named(@Nullable String name) {
        if (name == null) {
            return null;
        }
        String wanted = name.trim().toUpperCase(Locale.ROOT).replace('-', '_');
        for (SslMode mode : values()) {
            if (mode.name().equals(wanted)) {
                return mode;
            }
        }
        return null;
    }

    /**
     * The mode a {@code storage.ssl-mode} value selects: {@link #PREFER} for a missing or blank value.
     *
     * @param raw the value as config.yml holds it, or {@code null} when the key is missing
     * @throws IllegalArgumentException when the value names no mode; the message says why, for the console
     */
    public static SslMode fromConfig(@Nullable Object raw) {
        if (raw == null || raw instanceof String text && text.isBlank()) {
            return PREFER;
        }
        String choices = "disable, prefer, trust or verify-full";
        if (raw instanceof Boolean flag) {
            throw new IllegalArgumentException("storage.ssl-mode in config.yml is " + flag + ", which is not one of "
                + choices + ". YAML reads an unquoted " + (flag ? "on, yes or true as true" : "off, no or false as"
                + " false") + ", so write the mode's name" + (flag ? "." : ": disable."));
        }
        if (!(raw instanceof String) && !(raw instanceof Number)) {
            throw new IllegalArgumentException("storage.ssl-mode in config.yml is not a single value; write one of "
                + choices + ".");
        }
        SslMode mode = named(raw.toString());
        if (mode == null) {
            throw new IllegalArgumentException("storage.ssl-mode in config.yml is '" + raw + "', which is not one of "
                + choices + ".");
        }
        return mode;
    }

    /** The name as config.yml writes it, such as {@code verify-full}. */
    public String configName() {
        return name().toLowerCase(Locale.ROOT).replace('_', '-');
    }
}

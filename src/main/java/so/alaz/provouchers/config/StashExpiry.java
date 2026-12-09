package so.alaz.provouchers.config;

import org.bukkit.configuration.ConfigurationSection;
import org.jetbrains.annotations.Nullable;
import so.alaz.provouchers.util.Durations;

import java.time.Duration;
import java.util.function.Consumer;

/** How long a new Stash entry lasts, as config.yml's {@code stash.expire-after} sets it. */
public final class StashExpiry {

    /** The path of the setting in config.yml. */
    public static final String PATH = "stash.expire-after";

    /**
     * The form the web editor accepts: up to nine digits followed by s, m, h or d. It also accepts a zero lifetime
     * such as {@code 0d}, which {@link #millis} reports, so a config.yml that holds one can still be saved.
     */
    public static final String PATTERN = "[0-9]{1,9}[smhdSMHD]";

    /** The longest lifetime, the longest value in the form of {@link #PATTERN}. */
    public static final Duration MAX = Duration.ofDays(999_999_999L);

    private static final String NEW_NEVER = "; new Stash entries will not expire";
    private static final String NEW_NEVER_AFTER_RESTART = "; after a restart, new Stash entries will not expire";

    private StashExpiry() {
    }

    /**
     * Reads the lifetime of a new Stash entry from a loaded config.yml by its full path, so the defaults of the jar's
     * copy are never consulted.
     *
     * <p>A missing or blank value means entries never expire, without a problem. Any other value is read as a
     * number followed by s, m, h or d, such as {@code 30d}. A value not in that form, or one outside 1 second to
     * {@link #MAX}, also means entries never expire and sends {@code problems} one line naming the value. Entries
     * already stored keep the expiry they were given.
     *
     * @return the lifetime in milliseconds, or 0 when entries never expire
     */
    public static long millis(ConfigurationSection config, Consumer<String> problems) {
        return read(config, problems, NEW_NEVER);
    }

    /**
     * Sends {@code problems} the line {@link #millis} would for the value in a reloaded config.yml, saying that it
     * takes effect after a restart, since the lifetime in use is the one read at startup.
     */
    public static void checkReloaded(ConfigurationSection config, Consumer<String> problems) {
        read(config, problems, NEW_NEVER_AFTER_RESTART);
    }

    private static long read(ConfigurationSection config, Consumer<String> problems, String never) {
        Object value = config.get(PATH, null);
        // The web editor saves a cleared optional text field as an empty string.
        if (value == null || value instanceof String blank && blank.isBlank()) {
            return 0L;
        }
        Duration lifetime = value instanceof String text ? parse(text) : null;
        if (lifetime == null) {
            problems.accept(RedeemLimits.problem(PATH, RedeemLimits.shown(value)
                + " is not a number followed by s, m, h or d, such as 30d" + never));
            return 0L;
        }
        if (lifetime.isNegative() || lifetime.isZero() || lifetime.compareTo(MAX) > 0) {
            problems.accept(RedeemLimits.problem(PATH, RedeemLimits.shown(value) + " is not between 1s and "
                + MAX.toDays() + "d" + never));
            return 0L;
        }
        return lifetime.toMillis();
    }

    /**
     * {@code text} as {@link Durations#parseOrNull} reads it, or {@link #MAX} plus one day when its number is too
     * large for a {@link Duration}.
     */
    private static @Nullable Duration parse(String text) {
        try {
            return Durations.parseOrNull(text);
        } catch (ArithmeticException tooLarge) {
            return MAX.plusDays(1);
        }
    }
}

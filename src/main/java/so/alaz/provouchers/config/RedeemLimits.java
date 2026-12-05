package so.alaz.provouchers.config;

import org.bukkit.configuration.ConfigurationSection;
import org.jetbrains.annotations.Nullable;

import java.math.BigInteger;
import java.util.List;
import java.util.function.Consumer;

/**
 * The limits config.yml sets on how fast one player starts redeems ({@code redeem.rate-limit}).
 *
 * @param rateLimit whether the rate limit applies
 * @param burst the redeems a player can start at once, {@value #MIN_RATE} to {@value #MAX_RATE}
 * @param perSecond the redeems a player can start each second after those, {@value #MIN_RATE} to
 *     {@value #MAX_RATE}
 */
public record RedeemLimits(boolean rateLimit, int burst, int perSecond) {

    /** The lowest {@code burst} and {@code per-second}. */
    public static final int MIN_RATE = 1;

    /** The highest {@code burst} and {@code per-second}. */
    public static final int MAX_RATE = 100;

    /** The limits of a config.yml that sets none: the shipped values. */
    public static final RedeemLimits DEFAULTS = new RedeemLimits(true, 10, 10);

    private static final String SECTION = "redeem.rate-limit";

    /** @throws IllegalArgumentException when {@code burst} or {@code perSecond} is out of range */
    public RedeemLimits {
        if (burst < MIN_RATE || burst > MAX_RATE || perSecond < MIN_RATE || perSecond > MAX_RATE) {
            throw new IllegalArgumentException("burst and perSecond must be " + MIN_RATE + " to " + MAX_RATE
                + ", not " + burst + " and " + perSecond);
        }
    }

    /**
     * Reads the limits from a loaded config.yml, each key by its full path, so the defaults of the jar's copy are
     * never consulted. A missing key takes its value in {@link #DEFAULTS}. A value of the wrong type also takes it,
     * and a whole number out of range is clamped; each of these sends {@code problems} one line naming the path.
     * A {@code redeem.rate-limit} that is not a section takes the default burst and per-second, and is read as the
     * switch when it is true or false; it also sends one line.
     */
    public static RedeemLimits from(ConfigurationSection config, Consumer<String> problems) {
        Object section = config.get(SECTION, null);
        if (section != null && !(section instanceof ConfigurationSection)) {
            boolean enabled = section instanceof Boolean flag ? flag : DEFAULTS.rateLimit();
            problems.accept(problem(SECTION, shown(section) + " is not a section; using enabled: " + enabled
                + " with the default burst and per-second"));
            return new RedeemLimits(enabled, DEFAULTS.burst(), DEFAULTS.perSecond());
        }
        return new RedeemLimits(
            readBoolean(config, SECTION + ".enabled", DEFAULTS.rateLimit(), problems),
            readInt(config, SECTION + ".burst", DEFAULTS.burst(), MIN_RATE, MAX_RATE, problems),
            readInt(config, SECTION + ".per-second", DEFAULTS.perSecond(), MIN_RATE, MAX_RATE, problems));
    }

    private static boolean readBoolean(ConfigurationSection config, String path, boolean fallback,
                                       Consumer<String> problems) {
        Object value = config.get(path, null);
        if (value == null) {
            return fallback;
        }
        if (value instanceof Boolean flag) {
            return flag;
        }
        problems.accept(problem(path, shown(value) + " is not true or false; using " + fallback));
        return fallback;
    }

    /** A whole number between {@code min} and {@code max}; a decimal with no fraction counts as whole. */
    private static int readInt(ConfigurationSection config, String path, int fallback, int min, int max,
                               Consumer<String> problems) {
        Object value = config.get(path, null);
        if (value == null) {
            return fallback;
        }
        Long number = wholeNumber(value);
        if (number == null) {
            problems.accept(problem(path, shown(value) + " is not a whole number; using " + fallback));
            return fallback;
        }
        if (number < min || number > max) {
            int clamped = number < min ? min : max;
            problems.accept(problem(path, shown(value) + " is not between " + min + " and " + max + "; using "
                + clamped));
            return clamped;
        }
        return number.intValue();
    }

    /**
     * {@code value}, as YAML parses a number, as a long saturated at the long range, or {@code null} when it is not
     * a whole number.
     */
    private static @Nullable Long wholeNumber(Object value) {
        return switch (value) {
            case Integer number -> number.longValue();
            case Long number -> number;
            case BigInteger number -> number.max(BigInteger.valueOf(Long.MIN_VALUE))
                .min(BigInteger.valueOf(Long.MAX_VALUE)).longValue();
            case Double number when Double.isFinite(number) && number == Math.rint(number) -> number.longValue();
            default -> null;
        };
    }

    private static String shown(Object value) {
        return switch (value) {
            case String text -> "\"" + text + "\"";
            case ConfigurationSection ignored -> "a section";
            case List<?> ignored -> "a list";
            default -> String.valueOf(value);
        };
    }

    private static String problem(String path, String detail) {
        return "config.yml " + path + ": " + detail + ".";
    }
}

package so.alaz.provouchers.config;

import org.bukkit.configuration.ConfigurationSection;
import org.jetbrains.annotations.Nullable;
import so.alaz.provouchers.util.Durations;

import java.math.BigInteger;
import java.time.Duration;
import java.util.List;
import java.util.Objects;
import java.util.function.Consumer;
import java.util.regex.Pattern;

/**
 * The limits config.yml sets on how fast one player starts redeems ({@code redeem.rate-limit}) and on how many
 * unknown codes one player can try with {@code /voucher redeem} ({@code redeem.code-guessing}).
 *
 * @param rateLimit whether the rate limit applies
 * @param burst the redeems a player can start at once, {@value #MIN_RATE} to {@value #MAX_RATE}
 * @param perSecond the redeems a player can start each second after those, {@value #MIN_RATE} to
 *     {@value #MAX_RATE}
 * @param codeGuessing whether the unknown-code limit applies
 * @param unknownCodes the unknown codes a player can try at once, {@value #MIN_UNKNOWN_CODES} to
 *     {@value #MAX_UNKNOWN_CODES}
 * @param per the time over which {@code unknownCodes} more unknown codes are allowed, more than zero and at most
 *     {@link #MAX_PER}
 * @param notifyStaff whether players with {@code provouchers.notify} are told when a player reaches the
 *     unknown-code limit
 */
public record RedeemLimits(boolean rateLimit, int burst, int perSecond,
                           boolean codeGuessing, int unknownCodes, Duration per, boolean notifyStaff) {

    /** The lowest {@code burst} and {@code per-second}. */
    public static final int MIN_RATE = 1;

    /** The highest {@code burst} and {@code per-second}. */
    public static final int MAX_RATE = 100;

    /** The lowest {@code unknown-codes}. */
    public static final int MIN_UNKNOWN_CODES = 1;

    /** The highest {@code unknown-codes}. */
    public static final int MAX_UNKNOWN_CODES = 50;

    /** The longest {@code per}; a longer value is used as this. */
    public static final Duration MAX_PER = Duration.ofDays(1);

    /** The form of {@code per}: a number from 1 to 999999999 followed by s, m, h or d. */
    public static final String PER_PATTERN = "[1-9][0-9]{0,8}[smhdSMHD]";

    /** The limits of a config.yml that sets none: the shipped values. */
    public static final RedeemLimits DEFAULTS = new RedeemLimits(true, 10, 10, true, 5, Duration.ofMinutes(10), true);

    private static final Pattern PER_FORM = Pattern.compile(PER_PATTERN);

    private static final String RATE_SECTION = "redeem.rate-limit";

    private static final String GUESSING_SECTION = "redeem.code-guessing";

    /**
     * @throws IllegalArgumentException when {@code burst}, {@code perSecond}, {@code unknownCodes} or {@code per} is
     *     out of range
     */
    public RedeemLimits {
        if (burst < MIN_RATE || burst > MAX_RATE || perSecond < MIN_RATE || perSecond > MAX_RATE) {
            throw new IllegalArgumentException("burst and perSecond must be " + MIN_RATE + " to " + MAX_RATE
                + ", not " + burst + " and " + perSecond);
        }
        if (unknownCodes < MIN_UNKNOWN_CODES || unknownCodes > MAX_UNKNOWN_CODES) {
            throw new IllegalArgumentException("unknownCodes must be " + MIN_UNKNOWN_CODES + " to "
                + MAX_UNKNOWN_CODES + ", not " + unknownCodes);
        }
        Objects.requireNonNull(per, "per");
        if (per.isNegative() || per.isZero() || per.compareTo(MAX_PER) > 0) {
            throw new IllegalArgumentException("per must be more than zero and at most " + MAX_PER + ", not " + per);
        }
    }

    /**
     * Reads the limits from a loaded config.yml, each key by its full path, so the defaults of the jar's copy are
     * never consulted. A missing key, and a blank {@code per}, takes its value in {@link #DEFAULTS}, without a
     * problem. A value of the wrong type also takes it, a whole number out of range is clamped, a {@code per} not in
     * the form of {@link #PER_PATTERN} takes the default and one longer than {@link #MAX_PER} is used as that; each
     * of these sends {@code problems} one line naming the path. A {@code redeem.rate-limit} or
     * {@code redeem.code-guessing} that is not a section takes the defaults of its other keys, and is read as the
     * switch when it is true or false; it also sends one line.
     */
    public static RedeemLimits from(ConfigurationSection config, Consumer<String> problems) {
        boolean rateLimit;
        int burst = DEFAULTS.burst();
        int perSecond = DEFAULTS.perSecond();
        Object rate = config.get(RATE_SECTION, null);
        if (rate != null && !(rate instanceof ConfigurationSection)) {
            rateLimit = scalarSwitch(RATE_SECTION, rate, DEFAULTS.rateLimit(), "burst and per-second", problems);
        } else {
            rateLimit = readBoolean(config, RATE_SECTION + ".enabled", DEFAULTS.rateLimit(), problems);
            burst = readInt(config, RATE_SECTION + ".burst", DEFAULTS.burst(), MIN_RATE, MAX_RATE, problems);
            perSecond = readInt(config, RATE_SECTION + ".per-second", DEFAULTS.perSecond(), MIN_RATE, MAX_RATE,
                problems);
        }
        boolean codeGuessing;
        int unknownCodes = DEFAULTS.unknownCodes();
        Duration per = DEFAULTS.per();
        boolean notifyStaff = DEFAULTS.notifyStaff();
        Object guessing = config.get(GUESSING_SECTION, null);
        if (guessing != null && !(guessing instanceof ConfigurationSection)) {
            codeGuessing = scalarSwitch(GUESSING_SECTION, guessing, DEFAULTS.codeGuessing(),
                "unknown-codes, per and notify-staff", problems);
        } else {
            codeGuessing = readBoolean(config, GUESSING_SECTION + ".enabled", DEFAULTS.codeGuessing(), problems);
            unknownCodes = readInt(config, GUESSING_SECTION + ".unknown-codes", DEFAULTS.unknownCodes(),
                MIN_UNKNOWN_CODES, MAX_UNKNOWN_CODES, problems);
            per = readPer(config, GUESSING_SECTION + ".per", problems);
            notifyStaff = readBoolean(config, GUESSING_SECTION + ".notify-staff", DEFAULTS.notifyStaff(), problems);
        }
        return new RedeemLimits(rateLimit, burst, perSecond, codeGuessing, unknownCodes, per, notifyStaff);
    }

    /**
     * Parses {@code value} in the form of {@link #PER_PATTERN}, such as {@code 10m} or {@code 1D}, without clamping
     * it to {@link #MAX_PER}.
     *
     * @return the duration, or {@code null} when {@code value} is not in that form
     */
    public static @Nullable Duration parsePer(@Nullable String value) {
        if (value == null || !PER_FORM.matcher(value).matches()) {
            return null;
        }
        long amount = Long.parseLong(value.substring(0, value.length() - 1));
        return switch (Character.toLowerCase(value.charAt(value.length() - 1))) {
            case 's' -> Duration.ofSeconds(amount);
            case 'm' -> Duration.ofMinutes(amount);
            case 'h' -> Duration.ofHours(amount);
            default -> Duration.ofDays(amount);
        };
    }

    /** The switch a section written as one value stands for: the value when it is true or false. */
    private static boolean scalarSwitch(String path, Object value, boolean fallback, String otherKeys,
                                        Consumer<String> problems) {
        boolean enabled = value instanceof Boolean flag ? flag : fallback;
        problems.accept(problem(path, shown(value) + " is not a section; using enabled: " + enabled
            + " with the default " + otherKeys));
        return enabled;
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

    /** A {@code per} in the form of {@link #PER_PATTERN}, at most {@link #MAX_PER}. */
    private static Duration readPer(ConfigurationSection config, String path, Consumer<String> problems) {
        Object value = config.get(path, null);
        // The web editor saves a cleared optional text field as an empty string.
        if (value == null || value instanceof String blank && blank.isBlank()) {
            return DEFAULTS.per();
        }
        Duration per = value instanceof String text ? parsePer(text) : null;
        if (per == null) {
            problems.accept(problem(path, shown(value) + " is not a number followed by s, m, h or d; using "
                + Durations.countdown(DEFAULTS.per())));
            return DEFAULTS.per();
        }
        if (per.compareTo(MAX_PER) > 0) {
            String longest = Durations.countdown(MAX_PER);
            problems.accept(problem(path, shown(value) + " is longer than " + longest + "; using " + longest));
            return MAX_PER;
        }
        return per;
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

    /** {@code value} as a config.yml problem line shows it: a string in double quotes, a section or list by kind. */
    static String shown(Object value) {
        return switch (value) {
            case String text -> "\"" + text + "\"";
            case ConfigurationSection ignored -> "a section";
            case List<?> ignored -> "a list";
            default -> String.valueOf(value);
        };
    }

    /** One config.yml problem line: the file, {@code path}, and {@code detail} ended with a period. */
    static String problem(String path, String detail) {
        return "config.yml " + path + ": " + detail + ".";
    }
}

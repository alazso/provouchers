package so.alaz.provouchers.util;

import org.jetbrains.annotations.Nullable;

import java.time.Duration;

/**
 * Parses short relative durations such as {@code 30d}, {@code 12h}, {@code 90m},
 * and {@code 45s} (a number followed by a unit of seconds, minutes, hours, or
 * days).
 */
public final class Durations {

    private Durations() {
    }

    /** Parses a duration, or returns {@code null} if {@code value} is not a valid relative duration. */
    @Nullable
    public static Duration parseOrNull(@Nullable String value) {
        if (value == null || value.length() < 2) {
            return null;
        }
        char unit = Character.toLowerCase(value.charAt(value.length() - 1));
        long amount;
        try {
            amount = Long.parseLong(value.substring(0, value.length() - 1));
        } catch (NumberFormatException ex) {
            return null;
        }
        return switch (unit) {
            case 's' -> Duration.ofSeconds(amount);
            case 'm' -> Duration.ofMinutes(amount);
            case 'h' -> Duration.ofHours(amount);
            case 'd' -> Duration.ofDays(amount);
            default -> null;
        };
    }

    /**
     * Writes a time left compactly with its two largest units, such as {@code 2h 14m}, {@code 1m 30s} or
     * {@code 45s}. Part of a second counts as a whole second, a second unit of zero is left out ({@code 1d}), and
     * zero or less is {@code 0s}.
     */
    public static String countdown(Duration left) {
        long seconds = ceilSeconds(left);
        long[] sizes = {86_400L, 3_600L, 60L, 1L};
        String[] units = {"d", "h", "m", "s"};
        for (int i = 0; i < sizes.length; i++) {
            long amount = seconds / sizes[i];
            if (amount > 0 || i == sizes.length - 1) {
                String text = amount + units[i];
                if (i + 1 < sizes.length) {
                    long next = seconds % sizes[i] / sizes[i + 1];
                    if (next > 0) {
                        text += " " + next + units[i + 1];
                    }
                }
                return text;
            }
        }
        throw new AssertionError("the last unit always matches");
    }

    /** The whole seconds in {@code left}, counting part of a second as a whole one; zero for zero or less. */
    public static long ceilSeconds(Duration left) {
        if (left.isNegative() || left.isZero()) {
            return 0L;
        }
        long seconds = left.getSeconds();
        return left.getNano() > 0 && seconds < Long.MAX_VALUE ? seconds + 1 : seconds;
    }

    /** Parses a duration, throwing when {@code value} is not a valid relative duration. */
    public static Duration parse(String value) {
        Duration duration = parseOrNull(value);
        if (duration == null) {
            throw new IllegalArgumentException("invalid duration '" + value
                + "': expected a number followed by s, m, h, or d (for example 7d)");
        }
        return duration;
    }
}

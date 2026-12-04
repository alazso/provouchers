package so.alaz.provouchers.reward;

import java.util.Locale;
import java.util.regex.Pattern;

/**
 * How much of something a reward restores: all of it, a number of points, or a percent of the maximum.
 * Written as {@code full}, {@code <points>} or {@code <percent>%}, where the number is a plain
 * decimal such as {@code 6} or {@code 2.5}.
 */
public record RestoreAmount(Kind kind, double value) {

    /** The form an amount is written in. */
    public enum Kind {
        /** Everything up to the maximum. */
        FULL,
        /** A number of points. */
        POINTS,
        /** A percent of the maximum. */
        PERCENT
    }

    private static final Pattern NUMBER = Pattern.compile("\\d{1,9}(\\.\\d{1,9})?");

    /** All of it. */
    public static final RestoreAmount FULL = new RestoreAmount(Kind.FULL, 0);

    public RestoreAmount {
        if (kind == null) {
            throw new IllegalArgumentException("kind must not be null");
        }
    }

    /**
     * Parses {@code text}: {@code full} (any case), a positive number of points, or a positive number followed
     * by {@code %}.
     *
     * @throws IllegalArgumentException naming {@code what} when {@code text} is blank or none of these
     */
    public static RestoreAmount parse(String text, String what) {
        String trimmed = text.strip();
        if (trimmed.isEmpty()) {
            throw new IllegalArgumentException(what + " is empty");
        }
        if (trimmed.toLowerCase(Locale.ROOT).equals("full")) {
            return FULL;
        }
        boolean percent = trimmed.endsWith("%");
        String number = percent ? trimmed.substring(0, trimmed.length() - 1) : trimmed;
        if (!NUMBER.matcher(number).matches()) {
            throw new IllegalArgumentException(what + " '" + trimmed + "' is not 'full', a number or a percent");
        }
        double value = Double.parseDouble(number);
        if (value <= 0) {
            throw new IllegalArgumentException(what + " must be more than 0, was '" + trimmed + "'");
        }
        return new RestoreAmount(percent ? Kind.PERCENT : Kind.POINTS, value);
    }

    /**
     * Whether {@code text} is a placeholder that is only filled in at redeem time, which is when it starts with
     * {@code %} or <code>{</code>.
     */
    public static boolean isDeferred(String text) {
        String trimmed = text.strip();
        return trimmed.startsWith("%") || trimmed.startsWith("{");
    }

    /** The amount out of {@code maximum}: all of it, the points, or the percent of it. */
    public double of(double maximum) {
        return switch (kind) {
            case FULL -> maximum;
            case POINTS -> value;
            case PERCENT -> maximum * value / 100.0;
        };
    }
}

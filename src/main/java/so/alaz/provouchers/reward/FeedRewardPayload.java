package so.alaz.provouchers.reward;

import org.jetbrains.annotations.Nullable;

import java.util.Locale;
import java.util.regex.Pattern;

/**
 * The payload of a {@code feed} reward: {@code full}, or {@code <food> [<saturation>]}. Full sets food and
 * saturation to 20 and clears exhaustion. Otherwise the food points are added, up to 20, and the saturation
 * points, when given, are added up to the new food level, which is the most vanilla allows; without them
 * saturation is kept, but no higher than the new food level. A number that holds a placeholder is checked once
 * the placeholder is filled in; the rest of the payload is checked at load.
 */
public record FeedRewardPayload(String text) {

    /** The most food and saturation a player can have. */
    public static final int MAX_FOOD = 20;

    private static final Pattern FOOD = Pattern.compile("\\d{1,9}");
    private static final Pattern SATURATION = Pattern.compile("\\d{1,9}(\\.\\d{1,9})?");

    /** The state a feed leaves a player in. */
    public record Fed(int food, float saturation, boolean clearExhaustion) {
    }

    public FeedRewardPayload {
        if (text == null) {
            throw new IllegalArgumentException("text must not be null");
        }
    }

    /** Parses {@code payload} and checks every part of it that holds no placeholder. */
    public static FeedRewardPayload parse(String payload) {
        FeedRewardPayload parsed = new FeedRewardPayload(payload.strip());
        String[] parts = parsed.parts();
        checkShape(parsed.text, parts);
        if (!isFull(parts) && !RestoreAmount.isDeferred(parts[0])) {
            food(parts[0]);
        }
        if (parts.length == 2 && !RestoreAmount.isDeferred(parts[1])) {
            saturation(parts[1]);
        }
        return parsed;
    }

    /**
     * The state after feeding a player who has {@code food} and {@code saturation}.
     *
     * @throws IllegalArgumentException when the payload, with any placeholder filled in, is not valid
     */
    public Fed feed(int food, float saturation) {
        Amounts amounts = amounts();
        if (amounts == null) {
            return new Fed(MAX_FOOD, MAX_FOOD, true);
        }
        int newFood = (int) Math.min(MAX_FOOD, Math.max(0L, (long) food) + amounts.food());
        float newSaturation = amounts.saturation() == null ? Math.min(saturation, newFood)
            : (float) Math.min(newFood, Math.max(0.0, saturation) + amounts.saturation());
        return new Fed(newFood, newSaturation, false);
    }

    private record Amounts(long food, @Nullable Double saturation) {
    }

    /** The food and saturation points, or {@code null} for full. */
    private @Nullable Amounts amounts() {
        String[] parts = parts();
        checkShape(text, parts);
        if (isFull(parts)) {
            return null;
        }
        return new Amounts(food(parts[0]), parts.length == 2 ? saturation(parts[1]) : null);
    }

    private String[] parts() {
        return text.isEmpty() ? new String[0] : text.split("\\s+");
    }

    private static boolean isFull(String[] parts) {
        return parts.length == 1 && parts[0].toLowerCase(Locale.ROOT).equals("full");
    }

    private static void checkShape(String text, String[] parts) {
        if (parts.length == 0) {
            throw new IllegalArgumentException("feed amount is empty");
        }
        if (parts.length > 2 || (parts.length == 2 && parts[0].toLowerCase(Locale.ROOT).equals("full"))) {
            throw new IllegalArgumentException("feed '" + text + "' is not 'full' or '<food> [<saturation>]'");
        }
    }

    private static long food(String text) {
        if (text.endsWith("%")) {
            throw new IllegalArgumentException("feed food '" + text + "' cannot be a percent");
        }
        if (!FOOD.matcher(text).matches()) {
            throw new IllegalArgumentException("feed food '" + text + "' is not 'full' or a whole number");
        }
        long food = Long.parseLong(text);
        if (food <= 0) {
            throw new IllegalArgumentException("feed food must be more than 0, was '" + text + "'");
        }
        return food;
    }

    private static double saturation(String text) {
        if (text.endsWith("%")) {
            throw new IllegalArgumentException("feed saturation '" + text + "' cannot be a percent");
        }
        if (!SATURATION.matcher(text).matches()) {
            throw new IllegalArgumentException("feed saturation '" + text + "' is not a number");
        }
        double saturation = Double.parseDouble(text);
        if (saturation <= 0) {
            throw new IllegalArgumentException("feed saturation must be more than 0, was '" + text + "'");
        }
        return saturation;
    }
}

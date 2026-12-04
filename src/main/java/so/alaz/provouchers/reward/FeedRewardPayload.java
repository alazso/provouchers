package so.alaz.provouchers.reward;

import org.jetbrains.annotations.Nullable;

import java.util.Locale;
import java.util.regex.Pattern;

/**
 * The payload of a {@code feed} reward: {@code full} (the default), or {@code <food> [<saturation>]}. Full sets
 * food and saturation to 20 and clears exhaustion. Otherwise the food points are added, up to 20, and the
 * saturation points, when given, are added up to the new food level, which is the most vanilla allows; without
 * them saturation is left as it is. A payload with a placeholder is accepted at load and checked once the
 * placeholder is filled in.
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

    /** Parses and, unless it holds a placeholder, checks {@code payload}. */
    public static FeedRewardPayload parse(String payload) {
        FeedRewardPayload parsed = new FeedRewardPayload(payload.strip());
        if (!RestoreAmount.isDeferred(parsed.text) && parsed.text.indexOf('%') < 0) {
            parsed.amounts();
        } else if (!RestoreAmount.isDeferred(parsed.text)) {
            throw new IllegalArgumentException("feed amount '" + parsed.text + "' cannot be a percent");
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
        String[] parts = text.isEmpty() ? new String[0] : text.split("\\s+");
        if (parts.length == 0 || (parts.length == 1 && parts[0].toLowerCase(Locale.ROOT).equals("full"))) {
            return null;
        }
        if (parts.length > 2) {
            throw new IllegalArgumentException("feed '" + text + "' is not 'full' or '<food> [<saturation>]'");
        }
        if (!FOOD.matcher(parts[0]).matches()) {
            throw new IllegalArgumentException("feed food '" + parts[0] + "' is not 'full' or a whole number");
        }
        long food = Long.parseLong(parts[0]);
        if (food <= 0) {
            throw new IllegalArgumentException("feed food must be more than 0, was '" + parts[0] + "'");
        }
        Double saturation = null;
        if (parts.length == 2) {
            if (!SATURATION.matcher(parts[1]).matches()) {
                throw new IllegalArgumentException("feed saturation '" + parts[1] + "' is not a number");
            }
            saturation = Double.parseDouble(parts[1]);
            if (saturation <= 0) {
                throw new IllegalArgumentException("feed saturation must be more than 0, was '" + parts[1] + "'");
            }
        }
        return new Amounts(food, saturation);
    }
}

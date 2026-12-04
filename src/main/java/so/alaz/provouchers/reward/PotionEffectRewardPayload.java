package so.alaz.provouchers.reward;

import org.bukkit.NamespacedKey;
import org.bukkit.potion.PotionEffect;

import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The parsed payload of an {@code effect} reward, {@code "<effect> [duration] [level] [options...]"}.
 *
 * <p>The effect is a key such as {@code speed} or {@code minecraft:night_vision}, in any letter case. The
 * duration is a whole number followed by {@code s}, {@code m}, {@code h} or {@code d} in any letter case, or
 * {@code infinite}; it defaults to {@code 30s}. The level counts from 1 ({@code 2} is Speed II), from 1 to
 * 255, and defaults to {@code 1}. The options {@code hide-particles}, {@code hide-icon} and {@code ambient}
 * may appear anywhere after the effect.
 *
 * <p>Parsing checks syntax only and never reads the effect registry, which needs a running server. A token
 * holding a placeholder ({@code %} or <code>{</code>) is accepted as it is and checked by
 * {@link #resolveTicks()} and {@link #resolveAmplifier()} once the placeholder is replaced.
 */
public record PotionEffectRewardPayload(String key, String duration, String level, boolean hideParticles,
                                        boolean hideIcon, boolean ambient) {

    /** The duration used when the line gives none. */
    public static final String DEFAULT_DURATION = "30s";

    /** The level used when the line gives none. */
    public static final String DEFAULT_LEVEL = "1";

    /** The highest level, which is amplifier 254. */
    public static final int MAX_LEVEL = 255;

    private static final String INFINITE = "infinite";
    private static final Pattern DURATION = Pattern.compile("(\\d{1,18})([smhd])", Pattern.CASE_INSENSITIVE);
    private static final Pattern WHOLE_NUMBER = Pattern.compile("\\d+");
    /** A whole {@code %random:a-b%} or <code>{random:a-b}</code>, optionally named, then the letters after it. */
    private static final Pattern RANDOM_TOKEN =
        Pattern.compile("[%{]random:(-?\\d{1,18})-(-?\\d{1,18})(?::\\w+)?[%}]([a-zA-Z]*)");
    private static final long TICKS_PER_SECOND = 20;

    public PotionEffectRewardPayload {
        if (key == null || key.isBlank()) {
            throw new IllegalArgumentException("effect reward is missing an effect");
        }
    }

    /**
     * Parses a payload.
     *
     * @throws IllegalArgumentException when the effect is missing or not a valid key, or when the duration,
     *     the level or an option is not valid
     */
    public static PotionEffectRewardPayload parse(String payload) {
        String trimmed = payload == null ? "" : payload.trim();
        if (trimmed.isEmpty()) {
            throw new IllegalArgumentException("effect reward is missing an effect");
        }
        String[] tokens = trimmed.split("\\s+");
        String key = tokens[0];
        if (!isDeferred(key) && NamespacedKey.fromString(key.toLowerCase(Locale.ROOT)) == null) {
            throw new IllegalArgumentException("effect '" + key + "' is not a valid effect key");
        }
        String duration = null;
        String level = null;
        boolean hideParticles = false;
        boolean hideIcon = false;
        boolean ambient = false;
        for (int i = 1; i < tokens.length; i++) {
            String token = tokens[i];
            switch (token.toLowerCase(Locale.ROOT)) {
                case "hide-particles" -> hideParticles = true;
                case "hide-icon" -> hideIcon = true;
                case "ambient" -> ambient = true;
                default -> {
                    if (duration == null) {
                        duration = token;
                    } else if (level == null) {
                        level = token;
                    } else {
                        throw new IllegalArgumentException("unknown effect option '" + token
                            + "' (use hide-particles, hide-icon or ambient)");
                    }
                }
            }
        }
        String durationText = duration == null ? DEFAULT_DURATION : duration;
        if (isDeferred(durationText)) {
            checkRandomDuration(durationText);
        } else {
            ticks(durationText);
        }
        String levelText = level == null ? DEFAULT_LEVEL : level;
        if (isDeferred(levelText)) {
            checkRandomLevel(levelText);
        } else {
            levelText = Integer.toString(levelValue(levelText));
        }
        return new PotionEffectRewardPayload(key, durationText, levelText, hideParticles, hideIcon, ambient);
    }

    /**
     * Checks a duration that is a random placeholder and nothing else but a unit, such as {@code %random:10-30%s}:
     * it always becomes a whole number, so it needs a unit, and every number it can give must be at least 1. Any
     * other placeholder is left to {@link #resolveTicks()}.
     */
    private static void checkRandomDuration(String text) {
        Matcher random = RANDOM_TOKEN.matcher(text);
        if (!random.matches()) {
            return;
        }
        String unit = random.group(3);
        if (unit.isEmpty()) {
            throw new IllegalArgumentException("effect duration '" + text + "' needs a unit after the placeholder,"
                + " such as " + text + "s (the level follows the duration: 'speed 30s 2' is Speed II)");
        }
        if (!unit.matches("[smhdSMHD]")) {
            throw new IllegalArgumentException("effect duration '" + text + "' is not valid: expected a whole"
                + " number followed by s, m, h or d, or infinite");
        }
        if (Math.min(Long.parseLong(random.group(1)), Long.parseLong(random.group(2))) < 1) {
            throw new IllegalArgumentException("effect duration '" + text + "' can roll a number below 1");
        }
    }

    /**
     * Checks a level that is a random placeholder alone, such as {@code %random:1-3%}: every number it can give
     * must be a level from 1 to {@link #MAX_LEVEL}. Any other placeholder is left to {@link #resolveAmplifier()}.
     */
    private static void checkRandomLevel(String text) {
        Matcher random = RANDOM_TOKEN.matcher(text);
        if (!random.matches()) {
            return;
        }
        if (!random.group(3).isEmpty()) {
            throw new IllegalArgumentException("effect level '" + text + "' is not a number");
        }
        long first = Long.parseLong(random.group(1));
        long second = Long.parseLong(random.group(2));
        if (Math.min(first, second) < 1 || Math.max(first, second) > MAX_LEVEL) {
            throw new IllegalArgumentException("effect level '" + text + "' can roll outside 1 to " + MAX_LEVEL);
        }
    }

    /** Whether {@code token} holds a placeholder, so it is checked only once the placeholder is replaced. */
    public static boolean isDeferred(String token) {
        return token.indexOf('%') >= 0 || token.indexOf('{') >= 0;
    }

    /** Whether the duration is {@code infinite}. */
    public boolean isInfinite() {
        return duration.equalsIgnoreCase(INFINITE);
    }

    /**
     * The duration in ticks, or {@link PotionEffect#INFINITE_DURATION} for {@code infinite}.
     *
     * @throws IllegalArgumentException when the duration is not valid, including a placeholder left in it
     */
    public int resolveTicks() {
        return ticks(duration);
    }

    /**
     * The amplifier, which is the level minus one.
     *
     * @throws IllegalArgumentException when the level is not valid, including a placeholder left in it
     */
    public int resolveAmplifier() {
        return levelValue(level) - 1;
    }

    private static int ticks(String text) {
        if (text.equalsIgnoreCase(INFINITE)) {
            return PotionEffect.INFINITE_DURATION;
        }
        if (WHOLE_NUMBER.matcher(text).matches()) {
            throw new IllegalArgumentException("effect duration '" + text + "' needs a unit, such as 30s, 5m, 1h"
                + " or infinite (the level follows the duration: 'speed 30s 2' is Speed II)");
        }
        Matcher match = DURATION.matcher(text);
        if (!match.matches()) {
            throw new IllegalArgumentException("effect duration '" + text + "' is not valid: expected a whole"
                + " number followed by s, m, h or d, or infinite");
        }
        long secondsPerUnit = switch (match.group(2).toLowerCase(Locale.ROOT)) {
            case "s" -> 1;
            case "m" -> 60;
            case "h" -> 3_600;
            default -> 86_400;
        };
        long ticks;
        try {
            ticks = Math.multiplyExact(Math.multiplyExact(Long.parseLong(match.group(1)), secondsPerUnit),
                TICKS_PER_SECOND);
        } catch (ArithmeticException tooLong) {
            ticks = Long.MAX_VALUE;
        }
        if (ticks < 1) {
            throw new IllegalArgumentException("effect duration must be at least one tick");
        }
        if (ticks > Integer.MAX_VALUE) {
            throw new IllegalArgumentException("effect duration '" + text + "' is too long; use infinite");
        }
        return (int) ticks;
    }

    private static int levelValue(String text) {
        if (!WHOLE_NUMBER.matcher(text).matches()) {
            throw new IllegalArgumentException("effect level '" + text + "' is not a number");
        }
        int value;
        try {
            value = Integer.parseInt(text);
        } catch (NumberFormatException tooLarge) {
            value = Integer.MAX_VALUE;
        }
        if (value < 1 || value > MAX_LEVEL) {
            throw new IllegalArgumentException("effect level must be from 1 to " + MAX_LEVEL + ", was " + text);
        }
        return value;
    }
}

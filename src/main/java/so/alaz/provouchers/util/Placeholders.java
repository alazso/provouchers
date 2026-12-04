package so.alaz.provouchers.util;

import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.concurrent.ThreadLocalRandom;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Substitutes the dynamic placeholders ProVouchers supports inside reward and message
 * strings: {@code %player%} for the redeemer's name, {@code %arg%} for a parametric
 * voucher's argument, and {@code %random:min-max%} for a random integer in the
 * inclusive range. A random can be named ({@code %random:min-max:name%}): the first
 * occurrence rolls and caches under that name, and later occurrences with the same name
 * reuse the value. The deprecated curly-brace forms ({@code {player}}, {@code {arg}},
 * {@code {random:min-max}}) are also accepted; the config loader warns when it sees them.
 * Randoms are rolled before the player's name is inserted, and before the argument unless it is
 * a whole number: a numeric argument can set a random's bounds ({@code %random:1-%arg%%}),
 * while an argument that holds a random placeholder stays literal text.
 *
 * <p>These are ProVouchers' own placeholders, distinct from PlaceholderAPI. MiniMessage
 * markup and PlaceholderAPI placeholders are left for the text renderer to resolve.
 */
public final class Placeholders {

    /** Random placeholder, with an optional capture name: {@code %random:a-b%} or {@code %random:a-b:name%}. */
    private static final Pattern RANDOM = Pattern.compile("[%{]random:(-?\\d+)-(-?\\d+)(?::(\\w+))?[%}]");

    /** The argument placeholder in either form. */
    private static final Pattern ARG = Pattern.compile("%arg%|\\{arg\\}");

    /** An argument inserted before randoms roll; it holds no character that can form a placeholder. */
    private static final Pattern WHOLE_NUMBER = Pattern.compile("-?\\d+");

    /** The expiry token, valid in a voucher's display name and lore, resolved at build time. */
    public static final String EXPIRY = "%expiry%";

    private Placeholders() {
    }

    /** Replaces {@link #EXPIRY} with the rendered expiry description ("in 30d", "never"). */
    public static String applyExpiry(String input, String description) {
        return input.replace(EXPIRY, description);
    }

    /** {@link #applyExpiry(String, String)} over every line. */
    public static List<String> applyExpiryAll(List<String> lines, String description) {
        List<String> out = new ArrayList<>(lines.size());
        for (String line : lines) {
            out.add(applyExpiry(line, description));
        }
        return out;
    }

    /** Applies all placeholders using the shared thread-local random for {@code %random:%}. */
    public static String apply(String input, String playerName, @Nullable String arg) {
        return apply(input, playerName, arg, ThreadLocalRandom.current());
    }

    /** Applies all placeholders, drawing {@code %random:min-max%} values from {@code random}. */
    public static String apply(String input, String playerName, @Nullable String arg, Random random) {
        return apply(input, playerName, arg, random, new HashMap<>());
    }

    /**
     * Applies all placeholders, sharing {@code namedRolls} so a named random
     * ({@code %random:a-b:name%}) reuses one roll across calls (e.g. across the reward lines of a
     * single redeem). Plain {@code %random:a-b%} is independent every time.
     */
    public static String apply(String input, String playerName, @Nullable String arg, Random random,
                               Map<String, Long> namedRolls) {
        if (input == null || input.isEmpty()) {
            return input;
        }
        String argValue = arg == null ? "" : arg;
        boolean wholeNumber = WHOLE_NUMBER.matcher(argValue).matches();
        String text = wholeNumber ? insertArg(input, argValue) : input;
        text = applyRandom(text, random, namedRolls)
            .replace("%player%", playerName)
            .replace("{player}", playerName);
        return wholeNumber ? text : insertArg(text, argValue);
    }

    /** Replaces both argument forms in one pass, so the inserted value is never read again. */
    private static String insertArg(String input, String argValue) {
        if (input.indexOf("arg") < 0) {
            return input;
        }
        return ARG.matcher(input).replaceAll(Matcher.quoteReplacement(argValue));
    }

    /**
     * Applies all placeholders to each line, returning a new list. Named randoms are shared across
     * the lines; plain randoms are drawn independently.
     */
    public static List<String> applyAll(List<String> lines, String playerName, @Nullable String arg) {
        Map<String, Long> namedRolls = new HashMap<>();
        List<String> out = new ArrayList<>(lines.size());
        for (String line : lines) {
            out.add(apply(line, playerName, arg, ThreadLocalRandom.current(), namedRolls));
        }
        return out;
    }

    private static String applyRandom(String input, Random random, Map<String, Long> namedRolls) {
        if (input.indexOf("random:") < 0) {
            return input;
        }
        Matcher matcher = RANDOM.matcher(input);
        StringBuilder out = new StringBuilder();
        while (matcher.find()) {
            long low = Long.parseLong(matcher.group(1));
            long high = Long.parseLong(matcher.group(2));
            if (low > high) {
                long swap = low;
                low = high;
                high = swap;
            }
            String name = matcher.group(3);
            long value;
            if (name != null && namedRolls.containsKey(name)) {
                value = namedRolls.get(name);
            } else {
                value = low + Math.floorMod(random.nextLong(), high - low + 1L);
                if (name != null) {
                    namedRolls.put(name, value);
                }
            }
            matcher.appendReplacement(out, Long.toString(value));
        }
        matcher.appendTail(out);
        return out.toString();
    }
}

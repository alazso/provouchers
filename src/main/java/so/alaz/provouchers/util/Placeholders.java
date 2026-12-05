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
 * markup and PlaceholderAPI placeholders are left for the text renderer to resolve. Message,
 * broadcast, title and actionbar rewards take the argument through {@link #applyWithArgTag}.
 */
public final class Placeholders {

    /** Random placeholder, with an optional capture name: {@code %random:a-b%} or {@code %random:a-b:name%}. */
    private static final Pattern RANDOM = Pattern.compile("[%{]random:(-?\\d+)-(-?\\d+)(?::(\\w+))?[%}]");

    /** The argument placeholder in either form. */
    private static final Pattern ARG = Pattern.compile("%arg%|\\{arg\\}");

    /** The player and argument placeholders in either form. */
    private static final Pattern PLAYER_OR_ARG = Pattern.compile("%(?:player|arg)%|\\{(?:player|arg)\\}");

    /** An argument inserted before randoms roll; it holds no character that can form a placeholder. */
    private static final Pattern WHOLE_NUMBER = Pattern.compile("-?\\d+");

    /** An argument that is safe to insert anywhere; see {@link #isWord}. */
    private static final Pattern WORD = Pattern.compile("[A-Za-z0-9_.:-]+");

    /** The MiniMessage tag name {@link #applyWithArgTag} inserts for an argument that is not a word. */
    public static final String ARG_TAG = "pv_arg";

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
        return apply(input, playerName, arg == null ? "" : arg, false, random, namedRolls);
    }

    /**
     * {@link #apply(String, String, String, Random, Map)} for text that is rendered as MiniMessage: outside a tag, an
     * argument that is not a {@linkplain #isWord word} is inserted as the {@code <}{@link #ARG_TAG}{@code >} tag,
     * which the renderer fills with the argument as unparsed text, so PlaceholderAPI, MiniMessage and a title's
     * {@code |} never read it. Inside a tag's arguments, such as the command of a {@code <click>}, MiniMessage
     * fills no tag, so the argument is inserted as written there; {@link #mentionsArgInsideTag} finds such text.
     * A word or an empty argument is inserted as written everywhere.
     */
    public static String applyWithArgTag(String input, String playerName, @Nullable String arg, Random random,
                                         Map<String, Long> namedRolls) {
        return apply(input, playerName, arg == null ? "" : arg, true, random, namedRolls);
    }

    /** Whether {@code text} holds the argument placeholder inside a MiniMessage tag's arguments. */
    public static boolean mentionsArgInsideTag(String text) {
        Matcher matcher = ARG.matcher(text);
        while (matcher.find()) {
            if (insideTag(text, matcher.start())) {
                return true;
            }
        }
        return false;
    }

    /**
     * Whether {@code value} is one word of ASCII letters, digits and {@code _ . : -}: text that no placeholder,
     * MiniMessage tag, command selector or wildcard can be formed from, and that a command reads as one argument.
     */
    public static boolean isWord(String value) {
        return WORD.matcher(value).matches();
    }

    /** Whether {@code text} holds the argument placeholder in either form. */
    public static boolean mentionsArg(String text) {
        return ARG.matcher(text).find();
    }

    private static String apply(String input, String playerName, String argValue, boolean argAsTag, Random random,
                                Map<String, Long> namedRolls) {
        if (input == null || input.isEmpty()) {
            return input;
        }
        String text = WHOLE_NUMBER.matcher(argValue).matches() ? insert(ARG, input, playerName, argValue) : input;
        String rolled = applyRandom(text, random, namedRolls);
        String outsideTags = argAsTag && !argValue.isEmpty() && !isWord(argValue) ? "<" + ARG_TAG + ">" : argValue;
        return PLAYER_OR_ARG.matcher(rolled).replaceAll(match -> Matcher.quoteReplacement(
            match.group().contains("player") ? playerName
                : outsideTags.equals(argValue) || insideTag(rolled, match.start()) ? argValue : outsideTags));
    }

    /**
     * Whether the text before {@code index} leaves a MiniMessage tag open: a {@code <} not escaped by a backslash and
     * not yet closed by a {@code >} outside quotes. A {@code <} inside an open tag starts the tag again, as MiniMessage
     * reads it. A {@code <} that MiniMessage would show as text, such as one never closed, also counts as open.
     */
    private static boolean insideTag(String text, int index) {
        boolean inTag = false;
        char quote = 0;
        for (int i = 0; i < index; i++) {
            char c = text.charAt(i);
            if (c == '\\') {
                i++;
            } else if (!inTag) {
                inTag = c == '<';
            } else if (quote != 0) {
                quote = c == quote ? 0 : quote;
            } else if (c == '\'' || c == '"') {
                quote = c;
            } else if (c == '>') {
                inTag = false;
            }
        }
        return inTag;
    }

    /**
     * Replaces every token {@code pattern} matches with the player's name or the argument in one pass, so an
     * inserted value is never read again.
     */
    private static String insert(Pattern pattern, String input, String playerName, String argValue) {
        return pattern.matcher(input).replaceAll(match ->
            Matcher.quoteReplacement(match.group().contains("player") ? playerName : argValue));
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
                value = low + Math.floorMod(random.nextLong(), span(low, high));
                if (name != null) {
                    namedRolls.put(name, value);
                }
            }
            matcher.appendReplacement(out, Long.toString(value));
        }
        matcher.appendTail(out);
        return out.toString();
    }

    /**
     * The count of whole numbers from {@code low} to {@code high}.
     *
     * @throws IllegalArgumentException when the count does not fit in a {@code long}
     */
    private static long span(long low, long high) {
        try {
            return Math.addExact(Math.subtractExact(high, low), 1L);
        } catch (ArithmeticException ex) {
            throw new IllegalArgumentException("the random range " + low + " to " + high + " is too wide", ex);
        }
    }
}

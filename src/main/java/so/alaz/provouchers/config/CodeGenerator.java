package so.alaz.provouchers.config;

import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.function.Predicate;
import java.util.random.RandomGenerator;

/**
 * Makes random codes for {@code /voucher gencodes}. Not thread-safe: callers make one batch at a time.
 */
public final class CodeGenerator {

    /** The characters of the random part: upper-case letters and digits without 0, O, 1, I and L. */
    public static final String ALPHABET = "ABCDEFGHJKMNPQRSTUVWXYZ23456789";

    /** How many draws each requested code may take on average before {@link #generate} gives up. */
    private static final int DRAWS_PER_CODE = 20;

    private final RandomGenerator random;
    private final String alphabet;

    /** A generator drawing from {@link #ALPHABET} with a {@link SecureRandom}. */
    public CodeGenerator() {
        this(new SecureRandom(), ALPHABET);
    }

    CodeGenerator(RandomGenerator random, String alphabet) {
        if (alphabet.isEmpty()) {
            throw new IllegalArgumentException("alphabet must not be empty");
        }
        this.random = random;
        this.alphabet = alphabet;
    }

    /**
     * Makes {@code count} different codes, each {@code prefix} followed by {@code length} random characters. No two
     * of them are equal ignoring case, and none is one that {@code taken} accepts.
     *
     * @param taken tells whether a code is already in use; it is given each code as made
     * @throws IllegalStateException when {@code count} unused codes are not found within the draws allowed
     */
    public List<String> generate(int count, String prefix, int length, Predicate<String> taken) {
        if (count < 0 || length < 1) {
            throw new IllegalArgumentException("count must be at least 0 and length at least 1");
        }
        List<String> codes = new ArrayList<>(count);
        Set<String> folded = new HashSet<>();
        long draws = (long) count * DRAWS_PER_CODE;
        StringBuilder code = new StringBuilder(prefix.length() + length);
        while (codes.size() < count) {
            if (draws-- <= 0) {
                throw new IllegalStateException("found only " + codes.size() + " of " + count + " unused codes; use a"
                    + " longer generate.length or another prefix");
            }
            code.setLength(0);
            code.append(prefix);
            for (int i = 0; i < length; i++) {
                code.append(alphabet.charAt(random.nextInt(alphabet.length())));
            }
            String candidate = code.toString();
            if (!taken.test(candidate) && folded.add(candidate.toLowerCase(Locale.ROOT))) {
                codes.add(candidate);
            }
        }
        return codes;
    }
}

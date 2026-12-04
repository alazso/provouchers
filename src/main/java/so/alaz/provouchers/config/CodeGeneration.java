package so.alaz.provouchers.config;

import so.alaz.provouchers.voucher.VoucherCode;

/**
 * How {@code /voucher gencodes} makes codes from a template: the {@code generate:} block of a code file.
 *
 * @param prefix the text every code starts with, made of the characters {@link VoucherCode#TYPEABLE} allows, or
 *     empty
 * @param length the number of random characters after the prefix
 */
public record CodeGeneration(String prefix, int length) {

    /** The random characters a code gets when {@code generate.length} is not set. */
    public static final int DEFAULT_LENGTH = 10;

    /** The fewest random characters {@code generate.length} allows. */
    public static final int MIN_LENGTH = 8;

    /** The most characters a code can have, prefix included; the use counters store at most this many. */
    public static final int MAX_CODE_LENGTH = 64;

    /** The settings of a template without a {@code generate:} block, and of a batch made without a template. */
    public static final CodeGeneration DEFAULT = new CodeGeneration("", DEFAULT_LENGTH);
}

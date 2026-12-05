package so.alaz.provouchers.reward;

import so.alaz.provouchers.voucher.VoucherBundle;

import java.util.function.UnaryOperator;

/**
 * The parsed payload of a {@code voucher} or {@code bundle} reward: the id of a voucher or a bundle, and the copies to
 * give, which default to 1. The id is resolved when the reward runs. The amount is a whole number from 1 to
 * {@link VoucherBundle#MAX_AMOUNT}.
 *
 * <p>The id and the amount may each be a placeholder such as {@code %arg%} or {@code %random:1-3%}: a part that holds
 * {@code %} or <code>{</code> is accepted as written and checked once the placeholders are replaced, when the reward
 * runs. {@link #withPlaceholders} replaces them in each part on its own, so a value cannot change the form or move a
 * number to another place.
 *
 * @param kind the reward keyword, {@code voucher} or {@code bundle}, used in error messages
 */
public record GiveRewardPayload(String kind, String id, String amount) {

    /** Parses {@code "<id> [amount]"}. */
    public static GiveRewardPayload parse(String payload, String kind) {
        String text = payload.strip();
        if (text.isEmpty()) {
            throw new IllegalArgumentException(kind + " reward is missing a " + kind + " id");
        }
        String[] parts = text.split("\\s+");
        if (parts.length > 2) {
            throw new IllegalArgumentException(kind + " reward '" + text + "' must be a " + kind
                + " id and an optional amount, such as " + (kind.equals("bundle") ? "starter 2" : "crate_key 3"));
        }
        String amount = parts.length > 1 ? parts[1] : "1";
        if (!isPlaceholder(amount)) {
            amount(kind, amount);
        }
        return new GiveRewardPayload(kind, parts[0], amount);
    }

    /**
     * This payload with {@code substitute} applied to the id and to the amount separately. A part without a
     * placeholder stays as it is.
     *
     * @throws IllegalArgumentException if a part with a placeholder becomes empty or holds whitespace
     */
    public GiveRewardPayload withPlaceholders(UnaryOperator<String> substitute) {
        return new GiveRewardPayload(kind, replace(id, substitute), replace(amount, substitute));
    }

    /** Resolves the amount, with its placeholders replaced, to a number from 1 to the cap. */
    public int resolveAmount() {
        return amount(kind, amount);
    }

    private static String replace(String part, UnaryOperator<String> substitute) {
        if (!isPlaceholder(part)) {
            return part;
        }
        String value = substitute.apply(part);
        if (value.isEmpty() || value.chars().anyMatch(Character::isWhitespace)) {
            throw new IllegalArgumentException("'" + part + "' became '" + value + "', which is not one word");
        }
        return value;
    }

    private static boolean isPlaceholder(String part) {
        return part.indexOf('%') >= 0 || part.indexOf('{') >= 0;
    }

    private static int amount(String kind, String value) {
        int parsed;
        try {
            parsed = Integer.parseInt(value);
        } catch (NumberFormatException ex) {
            parsed = -1;
        }
        if (parsed < 1 || parsed > VoucherBundle.MAX_AMOUNT) {
            throw new IllegalArgumentException(kind + " reward amount '" + value
                + "' is not a whole number from 1 to " + VoucherBundle.MAX_AMOUNT);
        }
        return parsed;
    }
}

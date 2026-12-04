package so.alaz.provouchers.reward;

/**
 * The payload of a {@code heal} reward: {@code full} (the default), a number of health points (two points are
 * one heart) or a percent of the player's maximum health, such as {@code 50%}. A payload with a placeholder,
 * such as {@code %random:2-8%}, is accepted at load and checked once the placeholder is filled in.
 */
public record HealRewardPayload(String amount) {

    public HealRewardPayload {
        if (amount == null) {
            throw new IllegalArgumentException("amount must not be null");
        }
    }

    /** Parses and, unless it holds a placeholder, checks {@code payload}. */
    public static HealRewardPayload parse(String payload) {
        HealRewardPayload parsed = new HealRewardPayload(payload.strip());
        if (!RestoreAmount.isDeferred(parsed.amount)) {
            parsed.restore();
        }
        return parsed;
    }

    /** The amount, once any placeholder is filled in. */
    public RestoreAmount restore() {
        return RestoreAmount.parse(amount, "heal amount");
    }

    /**
     * The health to add to a player at {@code health} out of {@code maxHealth}: the amount, capped so the
     * player ends at most at {@code maxHealth}, and never negative.
     */
    public double healthToAdd(double health, double maxHealth) {
        double room = maxHealth - health;
        if (!(room > 0)) {
            return 0;
        }
        return Math.min(restore().of(maxHealth), room);
    }
}

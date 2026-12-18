package so.alaz.provouchers.reward;

/**
 * A single parsed reward action: its {@link RewardType}, the raw payload that
 * follows the keyword (a command, message, sound key, and so on), and the
 * percent chance that the line runs on a redeem. The payload may still contain
 * placeholders and MiniMessage markup; those are resolved at redemption time.
 */
public record RewardLine(RewardType type, String payload, double chance) {

    /** The chance of a line that always runs. */
    public static final double ALWAYS = 100.0;

    /**
     * @throws IllegalArgumentException if {@code type} or {@code payload} is {@code null}, or {@code chance} is not
     *     above 0 and at most {@value #ALWAYS}
     */
    public RewardLine {
        if (type == null) {
            throw new IllegalArgumentException("Reward type must not be null");
        }
        if (payload == null) {
            throw new IllegalArgumentException("Reward payload must not be null");
        }
        if (!(chance > 0 && chance <= ALWAYS)) {
            throw new IllegalArgumentException("Reward chance must be above 0% and at most 100%, was " + chance);
        }
    }

    /** A line that runs on every redeem. */
    public RewardLine(RewardType type, String payload) {
        this(type, payload, ALWAYS);
    }

    /** Whether the line runs on only some redeems. */
    public boolean hasChance() {
        return chance < ALWAYS;
    }
}

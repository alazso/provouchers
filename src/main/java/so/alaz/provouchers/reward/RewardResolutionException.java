package so.alaz.provouchers.reward;

/**
 * Thrown when a value of a reward, as configured or after its placeholders, is not valid or names nothing that is
 * loaded, such as a voucher id no loaded voucher has or an amount that is not a number. The value comes from the
 * configuration or from a code's argument, and the message names it.
 */
public final class RewardResolutionException extends IllegalArgumentException {

    public RewardResolutionException(String message) {
        super(message);
    }

    /** Carries the message of {@code cause}, which rejected the value. */
    public RewardResolutionException(IllegalArgumentException cause) {
        super(cause.getMessage(), cause);
    }
}

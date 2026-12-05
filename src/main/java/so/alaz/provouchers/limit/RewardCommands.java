package so.alaz.provouchers.limit;

/**
 * Marks the thread that runs one of ProVouchers' own {@code player-command:} reward lines, so a command that line
 * dispatches can tell it was not sent by the player. The mark is thread-local and lasts only for the synchronous
 * {@link #run} call.
 */
public final class RewardCommands {

    private static final ThreadLocal<Boolean> RUNNING = new ThreadLocal<>();

    private RewardCommands() {
    }

    /** Runs {@code command} with this thread marked, and clears the mark when it returns or throws. */
    public static void run(Runnable command) {
        if (running()) {
            command.run();
            return;
        }
        RUNNING.set(Boolean.TRUE);
        try {
            command.run();
        } finally {
            RUNNING.remove();
        }
    }

    /** Whether this thread is inside {@link #run}. */
    public static boolean running() {
        return Boolean.TRUE.equals(RUNNING.get());
    }
}

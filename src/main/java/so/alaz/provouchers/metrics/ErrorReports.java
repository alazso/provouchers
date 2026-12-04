package so.alaz.provouchers.metrics;

import org.jetbrains.annotations.Nullable;

import java.util.function.BiConsumer;

/**
 * Where the plugin reports an error it caught and handled.
 *
 * <p>The metrics provider captures only an error that escapes to the server or kills a thread, so
 * anything handled inside the plugin has to be reported here to be seen. Static because the classes
 * that handle these errors (storage, hooks, the anti-dupe check) hold no plugin reference, and
 * inert until {@link #install} runs, so a server with metrics disabled behaves exactly as before.
 */
public final class ErrorReports {

    @Nullable private static volatile BiConsumer<String, Throwable> target;

    private ErrorReports() {
    }

    /** Routes later reports, as source and error, to {@code handle}, or nowhere when it is {@code null}. */
    public static void install(@Nullable BiConsumer<String, Throwable> handle) {
        target = handle;
    }

    /** Stops reporting. Called on disable after every other shutdown step, right before the provider shuts down. */
    public static void clear() {
        target = null;
    }

    /**
     * Reports {@code error}, identified by a short stable {@code source} key such as
     * {@code antidupe.claim}. Never throws, and does nothing when nothing is installed.
     */
    public static void report(String source, Throwable error) {
        BiConsumer<String, Throwable> handle = target;
        if (handle == null) {
            return;
        }
        try {
            handle.accept(source, error);
        } catch (Throwable ignored) {
            // A failure inside the reporter must not reach the code that was handling an error.
        }
    }
}

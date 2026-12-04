package so.alaz.provouchers.platform;

import java.time.Duration;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.LongSupplier;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * Logs a failure that can repeat many times a second, such as a placeholder asked for by every scoreboard. The first
 * failure of a source is logged as a warning with its stack trace, and later ones of the same source at most once per
 * {@link #WINDOW}, without it. A source is a short fixed key, never text a player typed.
 *
 * <p>Thread-safe.
 */
public final class ThrowLog {

    /** The least time between two warnings of the same source after the first. */
    public static final Duration WINDOW = Duration.ofMinutes(1);

    private static final long WINDOW_NANOS = WINDOW.toNanos();

    private final Logger logger;
    private final LongSupplier nanoTime;
    private final Map<String, Long> lastLogged = new ConcurrentHashMap<>();

    public ThrowLog(Logger logger) {
        this(logger, System::nanoTime);
    }

    ThrowLog(Logger logger, LongSupplier nanoTime) {
        this.logger = Objects.requireNonNull(logger, "logger");
        this.nanoTime = nanoTime;
    }

    /** Logs {@code message} for {@code source} as the class description states. */
    public void warn(String source, String message, Throwable failure) {
        long now = nanoTime.getAsLong();
        boolean[] first = {false};
        boolean[] due = {false};
        lastLogged.compute(source, (key, last) -> {
            if (last == null) {
                first[0] = true;
                return now;
            }
            if (now - last >= WINDOW_NANOS) {
                due[0] = true;
                return now;
            }
            return last;
        });
        if (first[0]) {
            logger.log(Level.WARNING, message, failure);
        } else if (due[0]) {
            logger.warning(message);
        }
    }
}

package so.alaz.provouchers.platform;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicLong;
import java.util.logging.Handler;
import java.util.logging.LogRecord;
import java.util.logging.Logger;

import static org.assertj.core.api.Assertions.assertThat;

class ThrowLogTest {

    private final List<LogRecord> records = new CopyOnWriteArrayList<>();
    private final AtomicLong now = new AtomicLong(5_000L);
    private final ThrowLog log = new ThrowLog(logger(), now::get);

    private Logger logger() {
        Logger logger = Logger.getAnonymousLogger();
        logger.setUseParentHandlers(false);
        logger.addHandler(new Handler() {
            @Override
            public void publish(LogRecord record) {
                records.add(record);
            }

            @Override
            public void flush() {
            }

            @Override
            public void close() {
            }
        });
        return logger;
    }

    @Test
    void logsTheFirstFailureWithItsStackTraceThenOnceAWindowWithout() {
        IllegalStateException failure = new IllegalStateException("boom");

        log.warn("a", "first", failure);
        now.addAndGet(ThrowLog.WINDOW.toNanos() - 1);
        log.warn("a", "too soon", failure);
        now.addAndGet(1);
        log.warn("a", "due", failure);
        log.warn("a", "too soon again", failure);

        assertThat(records).extracting(LogRecord::getMessage).containsExactly("first", "due");
        assertThat(records.get(0).getThrown()).isSameAs(failure);
        assertThat(records.get(1).getThrown()).isNull();
    }

    @Test
    void keepsEachSourceApart() {
        IllegalStateException failure = new IllegalStateException("boom");

        log.warn("a", "a first", failure);
        log.warn("b", "b first", failure);
        log.warn("a", "a again", failure);

        assertThat(records).extracting(LogRecord::getMessage).containsExactly("a first", "b first");
        assertThat(records).allSatisfy(record -> assertThat(record.getThrown()).isSameAs(failure));
    }
}

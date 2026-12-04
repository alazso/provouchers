package so.alaz.provouchers.placeholder;

import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.logging.Handler;
import java.util.logging.LogRecord;
import java.util.logging.Logger;

/** A logger that keeps what it is given, for tests. */
final class LogRecords extends Handler {

    final List<LogRecord> records = new CopyOnWriteArrayList<>();
    final Logger logger = Logger.getAnonymousLogger();

    LogRecords() {
        logger.setUseParentHandlers(false);
        logger.addHandler(this);
    }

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
}

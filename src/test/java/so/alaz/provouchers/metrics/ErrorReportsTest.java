package so.alaz.provouchers.metrics;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;

class ErrorReportsTest {

    private final List<String> received = new ArrayList<>();

    @AfterEach
    void clear() {
        ErrorReports.clear();
    }

    @Test
    void deliversEachReportToTheInstalledTarget() {
        ErrorReports.install((source, thrown) -> received.add(source + ":" + thrown.getMessage()));

        ErrorReports.report("antidupe.claim", new IllegalStateException("boom"));
        ErrorReports.report("storage.reserve", new IllegalStateException("again"));

        assertThat(received).containsExactly("antidupe.claim:boom", "storage.reserve:again");
    }

    @Test
    void dropsReportsWhileNothingIsInstalled() {
        ErrorReports.report("before", new IllegalStateException());
        ErrorReports.install((source, thrown) -> received.add(source));
        ErrorReports.install(null);
        ErrorReports.report("uninstalled", new IllegalStateException());
        ErrorReports.install((source, thrown) -> received.add(source));
        ErrorReports.clear();
        ErrorReports.report("cleared", new IllegalStateException());

        assertThat(received).isEmpty();
    }

    @Test
    void neverPassesOnAFailureOfTheTarget() {
        ErrorReports.install((source, thrown) -> {
            throw new IllegalStateException("reporter failed");
        });
        assertThatCode(() -> ErrorReports.report("x", new RuntimeException())).doesNotThrowAnyException();

        ErrorReports.install((source, thrown) -> {
            throw new NoClassDefFoundError("dev/faststats/Missing");
        });
        assertThatCode(() -> ErrorReports.report("x", new RuntimeException())).doesNotThrowAnyException();
    }
}

package so.alaz.provouchers.metrics;

import dev.faststats.FastStatsContext;
import org.junit.jupiter.api.Test;
import so.alaz.provouchers.metrics.TestContexts.TestConfig;

import java.io.IOException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;

class MetricsTest {

    private final LogLines log = new LogLines();
    private final Metrics neither = new Metrics(null, null, false, log.logger);

    @Test
    void reportsNothingStartedWhenNoProviderIsConfigured() {
        assertThat(neither.bStatsStarted()).isFalse();
        assertThat(neither.fastStatsSdk()).isNull();
        assertThat(neither.fastStatsEnabled()).isFalse();
        assertThat(neither.fastStatsSubmitting()).isFalse();
        assertThat(neither.fastStatsErrorTracking()).isFalse();
    }

    @Test
    void reportsFastStatsAsNotSubmittingUntilSubmissionStarted() {
        FastStatsContext context = TestContexts.idle(new TestConfig(true, true, true));

        Metrics waiting = new Metrics(null, context, false, log.logger);
        assertThat(waiting.fastStatsEnabled()).isTrue();
        assertThat(waiting.fastStatsSubmitting()).isFalse();
        assertThat(waiting.fastStatsErrorTracking()).isFalse();

        Metrics started = new Metrics(null, context, true, log.logger);
        assertThat(started.fastStatsSubmitting()).isTrue();
        assertThat(started.fastStatsErrorTracking()).isTrue();
    }

    @Test
    void followsTheServersFastStatsConfigOnceSubmissionStarted() {
        Metrics optedOut = new Metrics(null, TestContexts.idle(new TestConfig(false, false, false)), true, log.logger);
        assertThat(optedOut.fastStatsEnabled()).isFalse();
        assertThat(optedOut.fastStatsSubmitting()).isFalse();
        assertThat(optedOut.fastStatsErrorTracking()).isFalse();

        Metrics errorsOff = new Metrics(null, TestContexts.idle(new TestConfig(true, true, false)), true, log.logger);
        assertThat(errorsOff.fastStatsSubmitting()).isTrue();
        assertThat(errorsOff.fastStatsErrorTracking()).isFalse();
    }

    @Test
    void reportMergesOneKindFromOneSourceIntoOneErrorThatCarriesTheSource() throws Exception {
        try (LoopbackSink sink = new LoopbackSink()) {
            sink.point();
            FastStatsContext context = TestContexts.submitting(new ArrayList<>());
            Metrics metrics = new Metrics(null, context, true, log.logger);
            IllegalStateException error = new IllegalStateException("storage offline");

            for (int i = 0; i < 3; i++) {
                metrics.report("storage", error);
            }
            metrics.report("hook.vault", error);
            metrics.shutdown(Duration.ofSeconds(10));

            assertThat(sink.errorBodies()).singleElement().satisfies(body -> assertThat(body)
                .contains("\"source\":\"storage\"").contains("\"source\":\"hook.vault\"")
                .contains("\"count\":3").contains("\"handled\":true"));
        }
    }

    @Test
    void reportSendsNothingWhileFastStatsDoesNotSubmitErrorReports() throws Exception {
        try (LoopbackSink sink = new LoopbackSink()) {
            sink.point();
            FastStatsContext context = TestContexts.submitting(new ArrayList<>());
            Metrics waiting = new Metrics(null, context, false, log.logger);

            waiting.report("storage", new IllegalStateException("storage offline"));
            neither.report("storage", new IllegalStateException("storage offline"));
            context.shutdown();

            assertThat(sink.errorBodies()).isEmpty();
        }
    }

    @Test
    void reportHidesHostNamesAccountNamesAndPaths() throws Exception {
        try (LoopbackSink sink = new LoopbackSink()) {
            sink.point();
            FastStatsContext context = TestContexts.submitting(new ArrayList<>());
            Metrics metrics = new Metrics(null, context, true, log.logger);

            metrics.report("storage", new IllegalStateException("Connection to db.example.net:5432 refused",
                new IllegalStateException("Could not connect to address=(host=db.example.net)(port=3306)"
                    + "(type=primary) : Access denied for user 'mc_prod'@'10.0.0.5' reading /home/john/data.db")));
            metrics.shutdown(Duration.ofSeconds(10));

            assertThat(sink.errorBodies()).singleElement().asString()
                .contains("Connection to [host hidden]:5432 refused")
                .doesNotContain("db.example.net").doesNotContain("mc_prod").doesNotContain("john");
        }
    }

    @Test
    void reportNeverThrows() throws IOException {
        try (LoopbackSink sink = new LoopbackSink()) {
            sink.point();
            Metrics metrics = new Metrics(null, TestContexts.submitting(new ArrayList<>()), true, log.logger);

            assertThatCode(() -> metrics.report("storage", null)).doesNotThrowAnyException();
            assertThatCode(() -> metrics.report(null, new IllegalStateException())).doesNotThrowAnyException();
        }
    }

    @Test
    void shutsDownWithoutProviders() {
        assertThatCode(() -> neither.shutdown(Duration.ofSeconds(1))).doesNotThrowAnyException();
        assertThatCode(() -> neither.shutdown(Duration.ofSeconds(1))).doesNotThrowAnyException();
    }

    @Test
    void boundedRunReportsATaskThatFinishesOnADaemonThread() throws InterruptedException {
        AtomicBoolean ranOnDaemon = new AtomicBoolean();

        boolean finished = Metrics.runBounded("metrics-test-quick",
            () -> ranOnDaemon.set(Thread.currentThread().isDaemon()), Duration.ofSeconds(10));

        assertThat(finished).isTrue();
        assertThat(ranOnDaemon).isTrue();
    }

    @Test
    void boundedRunStopsWaitingForAStalledTaskAtTheLimit() throws InterruptedException {
        CountDownLatch release = new CountDownLatch(1);
        try {
            long start = System.nanoTime();

            boolean finished = Metrics.runBounded("metrics-test-stalled", () -> {
                try {
                    release.await(30, TimeUnit.SECONDS);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
            }, Duration.ofMillis(200));

            assertThat(finished).isFalse();
            assertThat(Duration.ofNanos(System.nanoTime() - start)).isLessThan(Duration.ofSeconds(10));
        } finally {
            release.countDown();
        }
    }
}

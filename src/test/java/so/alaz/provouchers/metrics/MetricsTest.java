package so.alaz.provouchers.metrics;

import dev.faststats.Config;
import dev.faststats.ErrorTracker;
import dev.faststats.FastStatsContext;
import dev.faststats.SimpleContext;
import dev.faststats.internal.PlatformLoggerFactory;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;

class MetricsTest {

    private final Metrics neither = new Metrics(null, null, false);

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
        FastStatsContext context = context(new TestConfig(true, true, true));

        Metrics waiting = new Metrics(null, context, false);
        assertThat(waiting.fastStatsEnabled()).isTrue();
        assertThat(waiting.fastStatsSubmitting()).isFalse();
        assertThat(waiting.fastStatsErrorTracking()).isFalse();

        Metrics started = new Metrics(null, context, true);
        assertThat(started.fastStatsSubmitting()).isTrue();
        assertThat(started.fastStatsErrorTracking()).isTrue();
    }

    @Test
    void followsTheServersFastStatsConfigOnceSubmissionStarted() {
        Metrics optedOut = new Metrics(null, context(new TestConfig(false, false, false)), true);
        assertThat(optedOut.fastStatsEnabled()).isFalse();
        assertThat(optedOut.fastStatsSubmitting()).isFalse();
        assertThat(optedOut.fastStatsErrorTracking()).isFalse();

        Metrics errorsOff = new Metrics(null, context(new TestConfig(true, true, false)), true);
        assertThat(errorsOff.fastStatsSubmitting()).isTrue();
        assertThat(errorsOff.fastStatsErrorTracking()).isFalse();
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

    /** A context that is never made ready, so it schedules and sends nothing. */
    private static FastStatsContext context(Config config) {
        return new SimpleContext.Builder("test")
            .loggerFactory(new PlatformLoggerFactory((level, error, message) -> { }))
            .config(config)
            .projectName("MetricsTest")
            .token("0".repeat(32))
            .metrics(factory -> factory.create())
            .errorTrackerService(ErrorTracker.contextUnaware())
            .build();
    }

    /** {@code enabled} gates the other two, as the server's FastStats config file does. */
    private record TestConfig(boolean enabled, boolean metrics, boolean errors) implements Config {

        @Override
        public UUID serverId() {
            return new UUID(0, 1);
        }

        @Override
        public boolean submitMetrics() {
            return enabled && metrics;
        }

        @Override
        public boolean errorTracking() {
            return enabled && errors;
        }

        @Override
        public boolean additionalMetrics() {
            return false;
        }

        @Override
        public boolean debug() {
            return false;
        }
    }
}

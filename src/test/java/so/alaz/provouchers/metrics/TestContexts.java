package so.alaz.provouchers.metrics;

import dev.faststats.Config;
import dev.faststats.ErrorTracker;
import dev.faststats.FastStatsContext;
import dev.faststats.SimpleContext;
import dev.faststats.internal.PlatformLoggerFactory;

import java.util.List;
import java.util.UUID;

/** FastStats contexts for tests, each with a context-unaware global tracker, so no handler is attached. */
final class TestContexts {

    private TestContexts() {
    }

    /** A context with {@code config} and a metrics service, never made ready, so it schedules and sends nothing. */
    static FastStatsContext idle(Config config) {
        return new SimpleContext.Builder("test")
            .loggerFactory(new PlatformLoggerFactory((level, error, message) -> { }))
            .config(config)
            .projectName("MetricsTest")
            .token("0".repeat(32))
            .metrics(factory -> factory.create())
            .errorTrackerService(ErrorTracker.contextUnaware())
            .build();
    }

    /**
     * A ready context with every submission allowed and only an error service, which sends to the server that
     * {@link LoopbackSink#point()} set. Submission has started; its scheduler adds each task to {@code scheduled}
     * instead of running it, so errors are sent when a test runs such a task and inside {@code shutdown()}.
     */
    static FastStatsContext submitting(List<Runnable> scheduled) {
        SimpleContext context = new SimpleContext.Builder("test")
            .loggerFactory(new PlatformLoggerFactory((level, error, message) -> { }))
            .config(new TestConfig(true, true, true))
            .projectName("SourceTrackersTest")
            .token("0".repeat(32))
            .scheduler((task, initialDelay, period, unit) -> {
                scheduled.add(task);
                return () -> { };
            })
            .errorTrackerService(ErrorTracker.contextUnaware())
            .build();
        context.ready();
        context.startSubmission();
        return context;
    }

    /** {@code enabled} gates the other two, as the server's FastStats config file does. */
    record TestConfig(boolean enabled, boolean metrics, boolean errors) implements Config {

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

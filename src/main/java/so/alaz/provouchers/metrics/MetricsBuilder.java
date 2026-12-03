package so.alaz.provouchers.metrics;

import dev.faststats.ErrorTracker;
import dev.faststats.FastStatsContext;
import dev.faststats.bukkit.FastStatsBukkit;
import dev.faststats.data.Metric;
import org.bstats.charts.AdvancedPie;
import org.bstats.charts.CustomChart;
import org.bstats.charts.SimplePie;
import org.bstats.charts.SingleLineChart;
import org.bukkit.plugin.java.JavaPlugin;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.regex.Pattern;

/**
 * Accumulates provider ids and charts, then on {@link #start()} initializes each enabled backend and
 * routes every chart to it. A backend that fails to start (bad id, network, missing context) is
 * logged and skipped without failing plugin enable.
 */
public final class MetricsBuilder {

    // FastStats default anonymizers: scrub common secrets from error traces before upload.
    private static final String[][] ANONYMIZERS = {
        {"[\\w.-]+@([\\w-]+\\.)+[\\w-]{2,4}", "[email hidden]"},
        {"Bearer [A-Za-z0-9._~+/=-]+", "Bearer [token hidden]"},
        {"AKIA[0-9A-Z]{16}", "[aws-key hidden]"},
        {"[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}", "[uuid hidden]"},
        {"([?&](?:api_?key|token|secret)=)[^&\\s]+", "$1[redacted]"},
        {"jdbc:[^\\s\"']+", "jdbc:[redacted]"},
        {"(?i)\\b(SELECT|INSERT|UPDATE|DELETE)\\b[^\\n]{0,200}", "[sql hidden]"},
        {"[A-Za-z]:\\\\[^\\s\"']+", "[path hidden]"},
    };

    private final JavaPlugin plugin;
    private final Map<MetricProvider, String> ids = new EnumMap<>(MetricProvider.class);
    private final List<MetricChart> charts = new ArrayList<>();
    private boolean errorTracking;

    public MetricsBuilder(JavaPlugin plugin) {
        this.plugin = plugin;
    }

    /** Enables a provider with its bStats service id or FastStats project token. */
    public MetricsBuilder enable(MetricProvider provider, String id) {
        ids.put(provider, id);
        return this;
    }

    /** Adds a custom chart, routed to every enabled provider. */
    public MetricsBuilder addChart(MetricChart chart) {
        charts.add(chart);
        return this;
    }

    /** Enables FastStats error tracking with the default anonymizers. No effect without FastStats. */
    public MetricsBuilder errorTracking(boolean enabled) {
        this.errorTracking = enabled;
        return this;
    }

    /** Starts submission for all enabled providers and returns the live handle. */
    public Metrics start() {
        org.bstats.bukkit.Metrics bStats = ids.containsKey(MetricProvider.BSTATS)
            ? startBStats(ids.get(MetricProvider.BSTATS)) : null;
        FastStatsStart fastStats = ids.containsKey(MetricProvider.FASTSTATS)
            ? startFastStats(ids.get(MetricProvider.FASTSTATS)) : null;
        return fastStats == null
            ? new Metrics(bStats, null, false)
            : new Metrics(bStats, fastStats.context(), fastStats.submissionStarted());
    }

    /** A FastStats context that was made ready, and whether it started submitting then. */
    private record FastStatsStart(FastStatsContext context, boolean submissionStarted) {
    }

    @Nullable
    private org.bstats.bukkit.Metrics startBStats(String id) {
        try {
            org.bstats.bukkit.Metrics metrics = new org.bstats.bukkit.Metrics(plugin, Integer.parseInt(id));
            for (MetricChart chart : charts) {
                metrics.addCustomChart(toBStatsChart(chart));
            }
            return metrics;
        } catch (RuntimeException ex) {
            plugin.getLogger().warning("bStats metrics failed to start: " + ex.getMessage());
            return null;
        }
    }

    @Nullable
    private FastStatsStart startFastStats(String token) {
        AtomicBoolean madeReady = new AtomicBoolean();
        AtomicBoolean submissionStarted = new AtomicBoolean();
        ErrorTracker tracker = errorTracking ? defaultErrorTracker() : null;
        try {
            FastStatsContext.Builder builder = FastStatsBukkit.builder(plugin)
                .token(token)
                .metrics(metricsFactory -> {
                    var built = metricsFactory;
                    List<CounterMark> counters = new ArrayList<>();
                    for (MetricChart chart : charts) {
                        built = built.addMetric(toFastStatsMetric(chart, counters));
                    }
                    if (!counters.isEmpty()) {
                        // Runs only after an accepted submission, on the thread that read the metrics.
                        built = built.onFlush(() -> counters.forEach(CounterMark::commit));
                    }
                    return built.create();
                })
                // Ready hooks run in the order they were added, so this runs after the platform's own hook. That hook
                // starts submission unless the JVM-wide faststats.first-run property is set, which it sets itself when
                // this context's builder created plugins/faststats/config.properties, and which a context made ready
                // earlier on this boot may have set the same way.
                .onReady(context -> {
                    submissionStarted.set(!Boolean.getBoolean("faststats.first-run"));
                    madeReady.set(true);
                });
            if (tracker != null) {
                builder = builder.errorTrackerService(tracker);
            }
            FastStatsContext context = builder.build();
            // A failed ready hook is logged by FastStats and leaves the context not ready instead of throwing.
            context.ready();
            if (!madeReady.get()) {
                ignoreEverything(tracker);
                context.shutdown();
                plugin.getLogger().warning("FastStats metrics failed to start; FastStats logged the cause above.");
                return null;
            }
            if (!submissionStarted.get() || !context.getConfig().errorTracking()) {
                ignoreEverything(tracker);
            }
            return new FastStatsStart(context, submissionStarted.get());
        } catch (RuntimeException ex) {
            ignoreEverything(tracker);
            plugin.getLogger().warning("FastStats metrics failed to start: " + ex.getMessage());
            return null;
        }
    }

    /**
     * Makes {@code tracker} drop every error it is given. FastStats holds a tracked error in memory until a
     * submission sends it, and its Paper listener and uncaught-exception capture keep tracking errors for a context
     * that never sends them, so such a tracker would otherwise hold every error until shutdown.
     */
    private static void ignoreEverything(@Nullable ErrorTracker tracker) {
        if (tracker != null) {
            // find() on an empty pattern matches every message, including an empty one.
            tracker.ignoreError(Pattern.compile(""));
        }
    }

    private static CustomChart toBStatsChart(MetricChart chart) {
        return switch (chart.type) {
            case STRING -> new SimplePie(chart.id, () -> chart.stringSupplier.get());
            case NUMBER -> new SingleLineChart(chart.id, () -> chart.intSupplier.get());
            case BOOL -> new SimplePie(chart.id, () -> chart.boolSupplier.get().toString());
            case STRING_LIST -> new AdvancedPie(chart.id, () -> frequency(chart.listSupplier.get()));
            case COUNTER -> {
                // bStats reads each chart once per submission and has no success callback: advance on read.
                CounterMark mark = new CounterMark(chart.counterSupplier);
                yield new SingleLineChart(chart.id, () -> (int) Math.min(Integer.MAX_VALUE, mark.takeDelta()));
            }
        };
    }

    /** Converts a chart; a counter's mark is added to {@code counters} so {@code onFlush} can commit it. */
    private static Metric<?> toFastStatsMetric(MetricChart chart, List<CounterMark> counters) {
        return switch (chart.type) {
            case STRING -> Metric.string(chart.id, () -> chart.stringSupplier.get());
            case NUMBER -> Metric.number(chart.id, () -> chart.intSupplier.get());
            case BOOL -> Metric.bool(chart.id, () -> chart.boolSupplier.get());
            case STRING_LIST -> Metric.stringArray(chart.id, () -> chart.listSupplier.get().toArray(String[]::new));
            case COUNTER -> {
                // FastStats also runs every supplier when it assembles an error report, on a separate task, so
                // a read must not advance the mark: it moves only when onFlush reports an accepted submission.
                CounterMark mark = new CounterMark(chart.counterSupplier);
                counters.add(mark);
                yield Metric.number(chart.id, mark::peekDelta);
            }
        };
    }

    private static Map<String, Integer> frequency(List<String> values) {
        Map<String, Integer> counts = new HashMap<>();
        for (String value : values) {
            counts.merge(value, 1, Integer::sum);
        }
        return counts;
    }

    private static ErrorTracker defaultErrorTracker() {
        ErrorTracker tracker = ErrorTracker.contextAware();
        for (String[] rule : ANONYMIZERS) {
            tracker = tracker.anonymize(rule[0], rule[1]);
        }
        return tracker;
    }
}

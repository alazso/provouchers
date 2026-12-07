package so.alaz.provouchers.metrics;

import dev.faststats.FastStatsContext;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.function.IntConsumer;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.IntStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatNullPointerException;

/**
 * Reports go through a real FastStats context from {@link TestContexts#submitting}, whose global tracker is
 * context-unaware so no handler is attached. The context sends its errors to {@link LoopbackSink} inside
 * {@code shutdown()}.
 */
class SourceTrackersTest {

    private final List<Runnable> scheduled = new ArrayList<>();
    private final LogLines log = new LogLines();
    private LoopbackSink sink;
    private FastStatsContext context;
    private SourceTrackers trackers;

    @BeforeEach
    void setUp() throws IOException {
        sink = new LoopbackSink();
        sink.point();
        context = TestContexts.submitting(scheduled);
        trackers = new SourceTrackers(context.errorTrackerService().orElseThrow(), log.logger);
    }

    @AfterEach
    void tearDown() {
        context.shutdown();
        sink.close();
    }

    @Test
    void theSameErrorFromOneSourceMergesIntoOneErrorWithItsCount() {
        IllegalStateException error = new IllegalStateException("storage offline");

        for (int i = 0; i < 3; i++) {
            trackers.report("storage", error);
        }

        String body = errorBody();
        assertThat(count(body, "\"error\":\"java.lang.IllegalStateException\"")).isEqualTo(1);
        assertThat(body).contains("\"count\":3").contains("\"source\":\"storage\"").contains("\"handled\":true");
    }

    @Test
    void twoSourcesGiveTwoErrorsEachWithItsSource() {
        IllegalStateException error = new IllegalStateException("storage offline");

        trackers.report("storage", error);
        trackers.report("shutdown", error);

        String body = errorBody();
        assertThat(count(body, "\"source\":\"")).isEqualTo(2);
        assertThat(body).contains("\"source\":\"storage\"").contains("\"source\":\"shutdown\"")
            .doesNotContain("\"count\"");
    }

    @Test
    void sourcesPastTheBoundGoToTheGlobalTrackerWithoutASource() {
        IllegalStateException error = new IllegalStateException("storage offline");

        for (int i = 0; i <= SourceTrackers.MAX_SOURCES; i++) {
            trackers.report("source_" + i, error);
        }

        assertThat(SourceTrackers.MAX_SOURCES).isEqualTo(64);
        assertThat(trackers.sources()).isEqualTo(64);
        String body = errorBody();
        assertThat(count(body, "\"handled\":true")).isEqualTo(65);
        assertThat(count(body, "\"source\":\"")).isEqualTo(64);
        assertThat(body).contains("\"source\":\"source_63\"").doesNotContain("\"source\":\"source_64\"");
    }

    @Test
    void aSourcePastTheBoundStillMergesOnTheGlobalTracker() {
        IllegalStateException error = new IllegalStateException("storage offline");
        for (int i = 0; i < SourceTrackers.MAX_SOURCES; i++) {
            trackers.report("source_" + i, error);
        }

        trackers.report("late", error);
        trackers.report("late", error);
        trackers.report("source_0", error);

        String body = errorBody();
        assertThat(count(body, "\"handled\":true")).isEqualTo(65);
        assertThat(count(body, "\"count\":2")).isEqualTo(2);
        assertThat(body).doesNotContain("\"source\":\"late\"");
    }

    @Test
    void racingSourcesNeverPassTheBound() throws Exception {
        IllegalStateException error = new IllegalStateException("storage offline");

        race(200, index -> trackers.report("source_" + index, error));

        assertThat(trackers.sources()).isEqualTo(SourceTrackers.MAX_SOURCES);
        String body = errorBody();
        assertThat(count(body, "\"handled\":true")).isEqualTo(65);
        assertThat(count(body, "\"source\":\"")).isEqualTo(64);
        assertThat(body).contains("\"count\":136");
    }

    @Test
    void reportsWhoseMessagesDifferOnlyInWhatTheRulesHideMergeIntoOneError() {
        for (int i = 0; i < 3; i++) {
            trackers.report("storage", new IllegalStateException("could not save profile " + UUID.randomUUID(),
                new IllegalArgumentException("player " + UUID.randomUUID())));
        }

        String body = errorBody();
        assertThat(count(body, "\"error\":\"java.lang.IllegalStateException\"")).isEqualTo(1);
        assertThat(body).contains("could not save profile [uuid hidden]").contains("\"count\":3");
    }

    @Test
    void reportsThatDifferInAnUnhiddenPartStaySeparate() {
        for (int i = 0; i < 3; i++) {
            trackers.report("storage", new IllegalStateException("could not save item " + word(i)));
        }

        String body = errorBody();
        assertThat(count(body, "\"error\":\"java.lang.IllegalStateException\"")).isEqualTo(3);
        assertThat(body).doesNotContain("\"count\"");
    }

    @Test
    void aSourceSendsAtMostTheBoundOfKindsAndAKnownKindStillCounts() {
        int[] failures = IntStream.concat(IntStream.range(0, SourceTrackers.MAX_KINDS + 5), IntStream.of(0)).toArray();
        for (int i : failures) {
            trackers.report("storage", new IllegalStateException("failure " + word(i)));
        }
        trackers.report("hook.example", new IllegalStateException("failure " + word(40)));

        assertThat(SourceTrackers.MAX_KINDS).isEqualTo(32);
        String body = errorBody();
        assertThat(count(body, "\"source\":\"storage\"")).isEqualTo(32);
        assertThat(body).contains("failure " + word(31)).doesNotContain("failure " + word(32))
            .contains("\"count\":2").contains("\"source\":\"hook.example\"");
    }

    @Test
    void theKindThatFillsASourceLogsOneWarningThatNamesIt() {
        for (int i = 0; i < SourceTrackers.MAX_KINDS - 1; i++) {
            trackers.report("storage.save", new IllegalStateException("failure " + word(i)));
        }
        trackers.report("hook.example", new IllegalStateException("failure"));
        assertThat(log.lines()).isEmpty();

        for (int i = SourceTrackers.MAX_KINDS - 1; i < SourceTrackers.MAX_KINDS + 5; i++) {
            trackers.report("storage.save", new IllegalStateException("failure " + word(i)));
        }
        trackers.report("storage.save", new IllegalStateException("failure " + word(0)));

        assertThat(log.lines()).containsExactly("WARNING Error reports from the source 'storage.save'"
            + " reached 32 kinds. A report of any further kind from there is not sent to FastStats until metrics"
            + " start again.");
    }

    @Test
    void theKindThatFillsTheSourcesPastTheBoundLogsOneWarning() {
        IllegalStateException error = new IllegalStateException("storage offline");
        for (int i = 0; i < SourceTrackers.MAX_SOURCES; i++) {
            trackers.report("source_" + i, error);
        }

        for (int i = 0; i < SourceTrackers.MAX_KINDS + 5; i++) {
            trackers.report("late_" + i, new IllegalStateException("late " + word(i)));
        }

        assertThat(log.lines()).containsExactly("WARNING Error reports from the sources past the first 64"
            + " reached 32 kinds. A report of any further kind from there is not sent to FastStats until metrics"
            + " start again.");
    }

    @Test
    void reportsWhoseMessagesDifferOnlyInDigitsOrAddressesMergeAndCarryTheFirstMessage() {
        String[] waits = {"timeout after 5003ms", "timeout after 71ms", "timeout after 12ms"};
        String[] hosts = {"10.0.0.5:3306", "192.168.1.20:3307", "172.16.4.9:25565"};
        String[] routes = {"2001:db8::8a2e:370:7334", "fe80::1", "::1"};
        for (int i = 0; i < 3; i++) {
            trackers.report("storage.save", new IllegalStateException(waits[i],
                new IllegalArgumentException("Connection refused: " + hosts[i] + " through " + routes[i])));
        }
        for (int i = 0; i < SourceTrackers.MAX_KINDS + 5; i++) {
            trackers.report("storage.load", new IllegalStateException("could not load row " + i));
        }

        String body = errorBody();
        assertThat(count(body, "\"error\":\"java.lang.IllegalStateException\"")).isEqualTo(2);
        assertThat(body).contains("timeout after 5003ms").doesNotContain("timeout after 71ms")
            .contains("could not load row 0").contains("\"count\":3").contains("\"count\":37");
        assertThat(log.lines()).isEmpty();
    }

    @Test
    void aMessageKeyReplacesAddressesAndDigitRunsAfterTheAnonymizeRules() {
        assertThat(SourceTrackers.messageKey("Connection refused: 10.0.0.5:3306"))
            .isEqualTo("Connection refused: [address]:[number]");
        assertThat(SourceTrackers.messageKey("no route to fe80::1a2b, ::1 or 2001:0db8:85a3:0:0:8a2e:370:7334"))
            .isEqualTo("no route to [address], [address] or [address]");
        assertThat(SourceTrackers.messageKey("timeout after 5003ms for shop 12"))
            .isEqualTo("timeout after [number]ms for shop [number]");
        assertThat(SourceTrackers.messageKey("player 123e4567-e89b-12d3-a456-426614174000 has 3 items"))
            .isEqualTo("player [uuid hidden] has [number] items");
        assertThat(SourceTrackers.messageKey("Reward::give failed: no item named ruby"))
            .isEqualTo("Reward::give failed: no item named ruby");
        assertThat(SourceTrackers.messageKey(null)).isNull();
    }

    @Test
    void aMessageKeyReadsOnlyTheFirstCharactersFastStatsKeeps() {
        String head = "could not parse item 12 from 10.0.0.5: " + "a".repeat(SourceTrackers.MAX_MESSAGE_LENGTH);
        head = head.substring(0, SourceTrackers.MAX_MESSAGE_LENGTH);

        assertThat(SourceTrackers.MAX_MESSAGE_LENGTH).isEqualTo(1000);
        assertThat(SourceTrackers.messageKey(head + " near 192.168.0.1 and 77 more"))
            .isEqualTo(SourceTrackers.messageKey(head))
            .startsWith("could not parse item [number] from [address]: aaa").endsWith("aaa");
        assertThat(SourceTrackers.messageKey("b".repeat(SourceTrackers.MAX_MESSAGE_LENGTH)))
            .isEqualTo("b".repeat(SourceTrackers.MAX_MESSAGE_LENGTH));
    }

    @Test
    void reportsWhoseMessagesDifferOnlyPastTheFirstCharactersMergeIntoOneError() {
        String head = "x".repeat(SourceTrackers.MAX_MESSAGE_LENGTH);
        for (String tail : List.of(" first", " second")) {
            trackers.report("storage", new IllegalStateException(head + tail));
        }

        String body = errorBody();
        assertThat(count(body, "\"error\":\"java.lang.IllegalStateException\"")).isEqualTo(1);
        assertThat(body).contains("\"count\":2");
    }

    @Test
    void theSourcesPastTheBoundShareOneBoundOfKinds() {
        IllegalStateException error = new IllegalStateException("storage offline");
        for (int i = 0; i < SourceTrackers.MAX_SOURCES; i++) {
            trackers.report("source_" + i, error);
        }

        for (int i = 0; i < SourceTrackers.MAX_KINDS + 5; i++) {
            trackers.report("late_" + i, new IllegalStateException("late " + word(i)));
        }

        String body = errorBody();
        assertThat(count(body, "\"handled\":true")).isEqualTo(SourceTrackers.MAX_SOURCES + SourceTrackers.MAX_KINDS);
        assertThat(body).contains("late " + word(31)).doesNotContain("late " + word(32));
    }

    @Test
    void aKindCoversTheWholeCauseChainAndSurvivesACycle() {
        IllegalStateException first = new IllegalStateException("outer");
        IllegalArgumentException cause = new IllegalArgumentException("inner " + UUID.randomUUID());
        first.initCause(cause);
        cause.initCause(first);

        assertThat(SourceTrackers.kindOf(first)).hasSize(6).contains("inner [uuid hidden]");
        assertThat(SourceTrackers.kindOf(new IllegalStateException((String) null))).hasSize(3).containsNull();
    }

    @Test
    void aNullErrorIsRefused() {
        assertThatNullPointerException().isThrownBy(() -> trackers.report("storage", null)).withMessage("error");
        assertThat(trackers.sources()).isZero();
    }

    @Test
    void theAnonymizeRulesApplyToASourceReport() {
        trackers.report("storage", new IllegalStateException("mail admin@example.org failed"));

        assertThat(errorBody()).contains("mail [email hidden] failed").doesNotContain("admin@example.org");
    }

    @Test
    void oneSourceKeepsOneTracker() {
        trackers.report("storage", new IllegalStateException("first"));
        trackers.report("storage", new IllegalArgumentException("second"));

        assertThat(trackers.sources()).isEqualTo(1);
        String body = errorBody();
        assertThat(count(body, "\"source\":\"storage\"")).isEqualTo(2);
    }

    @Test
    void aRegisteredSourcePostsAnEmptyErrorsArrayAtEverySendAfterItsReportsWereSent() {
        trackers.report("storage", new IllegalStateException("storage offline"));
        assertThat(scheduled).hasSize(1);

        scheduled.getFirst().run();
        scheduled.getFirst().run();
        context.shutdown();

        List<String> bodies = sink.errorBodies();
        assertThat(bodies).hasSize(3);
        assertThat(bodies.getFirst()).contains("\"source\":\"storage\"");
        assertThat(bodies.subList(1, 3)).allSatisfy(body -> assertThat(body).contains("\"errors\":[]"));
    }

    @Test
    void noReportSendsNoErrors() {
        context.shutdown();

        assertThat(sink.errorBodies()).isEmpty();
    }

    /** Shuts the context down, which sends its errors, and returns the one error body the sink received. */
    private String errorBody() {
        context.shutdown();
        List<String> bodies = sink.errorBodies();
        assertThat(bodies).hasSize(1);
        return bodies.getFirst();
    }

    /** Runs {@code task} for each index below {@code tasks} on several threads that all start at once. */
    private static void race(int tasks, IntConsumer task) throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(16);
        try {
            CountDownLatch start = new CountDownLatch(1);
            List<Future<?>> done = new ArrayList<>();
            for (int i = 0; i < tasks; i++) {
                int index = i;
                done.add(pool.submit(() -> {
                    start.await();
                    task.accept(index);
                    return null;
                }));
            }
            start.countDown();
            for (Future<?> future : done) {
                future.get(30, TimeUnit.SECONDS);
            }
        } finally {
            pool.shutdownNow();
        }
    }

    /** A word of letters that differs for each {@code index} below 52. */
    private static String word(int index) {
        return "kind" + "abcdefghijklmnopqrstuvwxyzABCDEFGHIJKLMNOPQRSTUVWXYZ".charAt(index);
    }

    private static int count(String text, String part) {
        Matcher matcher = Pattern.compile(Pattern.quote(part)).matcher(text);
        int found = 0;
        while (matcher.find()) {
            found++;
        }
        return found;
    }
}

package so.alaz.provouchers.platform;

import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;

class RunningTasksTest {

    private static final Duration LONG_WAIT = Duration.ofSeconds(30);

    @Test
    void awaitReturnsAtOnceWhenNothingRuns() {
        RunningTasks tasks = new RunningTasks();
        tasks.track(CompletableFuture.completedFuture(null));
        tasks.track(CompletableFuture.failedFuture(new IllegalStateException("write failed")));

        long started = System.nanoTime();
        assertThat(tasks.await(LONG_WAIT)).isZero();
        assertThat(Duration.ofNanos(System.nanoTime() - started)).isLessThan(Duration.ofSeconds(5));
    }

    @Test
    void trackReturnsTheSameFuture() {
        RunningTasks tasks = new RunningTasks();
        CompletableFuture<String> task = new CompletableFuture<>();

        assertThat(tasks.track(task)).isSameAs(task);
    }

    @Test
    void countsTheTasksStillRunningWhenTheWaitEnds() {
        RunningTasks tasks = new RunningTasks();
        CompletableFuture<Void> first = tasks.track(new CompletableFuture<>());
        tasks.track(new CompletableFuture<Void>());

        assertThat(tasks.await(Duration.ofMillis(20))).isEqualTo(2);
        first.complete(null);
        assertThat(tasks.await(Duration.ZERO)).isEqualTo(1);
    }

    @Test
    void aFailedTaskCountsAsComplete() {
        RunningTasks tasks = new RunningTasks();
        CompletableFuture<Void> failing = tasks.track(new CompletableFuture<>());
        CompletableFuture<Void> running = tasks.track(new CompletableFuture<>());

        failing.completeExceptionally(new IllegalStateException("write failed"));
        assertThat(tasks.await(Duration.ZERO)).isEqualTo(1);
        running.complete(null);
        assertThat(tasks.await(Duration.ZERO)).isZero();
    }

    @Test
    void waitsForATaskThatCompletesDuringTheWait() {
        RunningTasks tasks = new RunningTasks();
        CompletableFuture<Void> task = tasks.track(new CompletableFuture<>());
        ScheduledExecutorService pool = Executors.newSingleThreadScheduledExecutor();
        try {
            pool.schedule(() -> task.complete(null), 50, TimeUnit.MILLISECONDS);

            assertThat(tasks.await(LONG_WAIT)).isZero();
            assertThat(task).isDone();
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    void waitsForATaskTrackedDuringTheWait() {
        RunningTasks tasks = new RunningTasks();
        CompletableFuture<Void> first = tasks.track(new CompletableFuture<>());
        CompletableFuture<Void> second = new CompletableFuture<>();
        ScheduledExecutorService pool = Executors.newSingleThreadScheduledExecutor();
        try {
            // The second task is tracked before the first completes, so the wait sees it before it could end.
            pool.schedule(() -> {
                tasks.track(second);
                first.complete(null);
            }, 50, TimeUnit.MILLISECONDS);
            pool.schedule(() -> second.complete(null), 150, TimeUnit.MILLISECONDS);

            assertThat(tasks.await(LONG_WAIT)).isZero();
            assertThat(second).isDone();
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    void anInterruptEndsTheWaitAndStaysSet() {
        RunningTasks tasks = new RunningTasks();
        tasks.track(new CompletableFuture<Void>());

        Thread.currentThread().interrupt();
        long started = System.nanoTime();
        try {
            assertThat(tasks.await(LONG_WAIT)).isEqualTo(1);
            assertThat(Thread.currentThread().isInterrupted()).isTrue();
        } finally {
            Thread.interrupted();
        }
        assertThat(Duration.ofNanos(System.nanoTime() - started)).isLessThan(Duration.ofSeconds(5));
    }
}

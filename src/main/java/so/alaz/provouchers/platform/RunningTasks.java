package so.alaz.provouchers.platform;

import java.time.Duration;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

/**
 * Async work already scheduled, tracked by its future until that future completes, so the owning plugin
 * can wait for it, for a bounded time, while it disables. Unlike a {@link TaskGate}, it refuses nothing:
 * work tracked while {@link #await} waits is waited for too.
 *
 * <p>Thread-safe: futures are tracked, and complete, on any thread.
 */
public final class RunningTasks {

    private final Set<CompletableFuture<?>> running = ConcurrentHashMap.newKeySet();

    /**
     * Tracks {@code task} until it completes, normally or exceptionally, and returns it. Track it before the
     * work that completes it is scheduled, so a wait that begins in between sees it.
     */
    public <T> CompletableFuture<T> track(CompletableFuture<T> task) {
        running.add(task);
        task.whenComplete((result, failure) -> running.remove(task));
        return task;
    }

    /**
     * Waits up to {@code wait} until no tracked task is running, including tasks tracked during the wait.
     * Returns how many are still running: {@code 0} once all have completed. An interrupt ends the wait early
     * and stays set.
     */
    public int await(Duration wait) {
        long deadline = System.nanoTime() + Math.max(0, wait.toNanos());
        while (true) {
            // A completed task stays in the set until its removal runs on the completing thread.
            running.removeIf(CompletableFuture::isDone);
            CompletableFuture<?>[] snapshot = running.toArray(CompletableFuture<?>[]::new);
            if (snapshot.length == 0) {
                return 0;
            }
            long left = deadline - System.nanoTime();
            if (left <= 0) {
                return unfinished();
            }
            try {
                CompletableFuture.allOf(snapshot).get(left, TimeUnit.NANOSECONDS);
            } catch (ExecutionException ex) {
                // allOf completes only once every task in the snapshot has; a failed task counts as complete.
            } catch (TimeoutException ex) {
                return unfinished();
            } catch (InterruptedException ex) {
                Thread.currentThread().interrupt();
                return unfinished();
            }
        }
    }

    /** How many tracked tasks have not completed. */
    private int unfinished() {
        int count = 0;
        for (CompletableFuture<?> task : running) {
            if (!task.isDone()) {
                count++;
            }
        }
        return count;
    }
}

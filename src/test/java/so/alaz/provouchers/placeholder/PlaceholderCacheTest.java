package so.alaz.provouchers.placeholder;

import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class PlaceholderCacheTest {

    private static final Duration TTL = Duration.ofSeconds(10);

    private final AtomicLong now = new AtomicLong(1_000L);
    private final LogRecords log = new LogRecords();
    private final PlaceholderCache<String> cache = new PlaceholderCache<>(TTL, 2, log.logger, now::get);

    @Test
    void givesNothingUntilTheFirstRefreshCompletesThenItsValue() {
        CompletableFuture<String> pending = new CompletableFuture<>();

        assertThat(cache.get("a", () -> pending)).isNull();
        pending.complete("5");

        assertThat(cache.get("a", () -> CompletableFuture.completedFuture("6"))).isEqualTo("5");
    }

    @Test
    void givesAValueThatCompletesAtOnceOnTheFirstCall() {
        assertThat(cache.get("a", () -> CompletableFuture.completedFuture("5"))).isEqualTo("5");
    }

    @Test
    void startsOneRefreshAtATimeForAKey() {
        AtomicInteger started = new AtomicInteger();
        CompletableFuture<String> pending = new CompletableFuture<>();

        cache.get("a", () -> {
            started.incrementAndGet();
            return pending;
        });
        now.addAndGet(TTL.toNanos() * 3);
        cache.get("a", () -> {
            started.incrementAndGet();
            return pending;
        });

        assertThat(started).hasValue(1);
    }

    @Test
    void refreshesOnlyOnceTheValueIsTheTimeToLiveOld() {
        AtomicInteger started = new AtomicInteger();
        cache.get("a", () -> CompletableFuture.completedFuture("1"));

        now.addAndGet(TTL.toNanos() - 1);
        assertThat(cache.get("a", () -> {
            started.incrementAndGet();
            return CompletableFuture.completedFuture("2");
        })).isEqualTo("1");
        assertThat(started).hasValue(0);

        now.addAndGet(1);
        assertThat(cache.get("a", () -> CompletableFuture.completedFuture("2"))).isEqualTo("2");
    }

    @Test
    void keepsTheLastValueWhenARefreshFailsAndWaitsATimeToLiveBeforeTheNext() {
        cache.get("a", () -> CompletableFuture.completedFuture("1"));
        now.addAndGet(TTL.toNanos());

        assertThat(cache.get("a", () -> CompletableFuture.failedFuture(new IllegalStateException("down"))))
            .isEqualTo("1");
        AtomicInteger started = new AtomicInteger();
        cache.get("a", () -> {
            started.incrementAndGet();
            return CompletableFuture.completedFuture("2");
        });

        assertThat(started).hasValue(0);
        assertThat(log.records).hasSize(1);
        assertThat(log.records.get(0).getThrown()).hasMessage("down");
    }

    @Test
    void treatsAThrowingSupplierOrAMissingFutureAsAFailedRefresh() {
        assertThat(cache.get("a", () -> {
            throw new IllegalStateException("refused");
        })).isNull();
        assertThat(cache.get("b", () -> null)).isNull();

        assertThat(log.records).hasSize(1);
        now.addAndGet(TTL.toNanos());
        assertThat(cache.get("a", () -> CompletableFuture.completedFuture("3"))).isEqualTo("3");
    }

    @Test
    void dropsTheKeyAskedForLongestAgoThatIsNotRefreshing() {
        CompletableFuture<String> pending = new CompletableFuture<>();
        cache.get("a", () -> pending);
        cache.get("b", () -> CompletableFuture.completedFuture("2"));

        cache.get("c", () -> CompletableFuture.completedFuture("3"));

        assertThat(cache.size()).isEqualTo(2);
        assertThat(cache.get("b", () -> new CompletableFuture<>())).isNull();
    }

    @Test
    void keepsNoNewKeyWhileEveryKeptKeyIsRefreshing() {
        cache.get("a", CompletableFuture::new);
        cache.get("b", CompletableFuture::new);
        AtomicInteger started = new AtomicInteger();

        assertThat(cache.get("c", () -> {
            started.incrementAndGet();
            return CompletableFuture.completedFuture("3");
        })).isNull();

        assertThat(started).hasValue(0);
        assertThat(cache.size()).isEqualTo(2);
    }

    @Test
    void forgetAndClearDropKeysAndALateRefreshStoresNothing() {
        CompletableFuture<String> pending = new CompletableFuture<>();
        cache.get("a", () -> pending);
        cache.forget("a");
        pending.complete("late");

        assertThat(cache.size()).isZero();
        assertThat(cache.get("a", CompletableFuture::new)).isNull();

        cache.get("b", () -> CompletableFuture.completedFuture("2"));
        cache.clear();
        assertThat(cache.size()).isZero();
    }

    @Test
    void rejectsABadTimeToLiveOrMaximum() {
        assertThatThrownBy(() -> new PlaceholderCache<String>(Duration.ZERO, 1, log.logger))
            .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new PlaceholderCache<String>(TTL, 0, log.logger))
            .isInstanceOf(IllegalArgumentException.class);
        assertThat(new PlaceholderCache<String>(Duration.ofSeconds(Long.MAX_VALUE), 1, log.logger)
            .get("a", () -> CompletableFuture.completedFuture("1"))).isEqualTo("1");
    }
}

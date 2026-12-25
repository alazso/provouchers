package so.alaz.provouchers.limit;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;

import static org.assertj.core.api.Assertions.assertThat;

/** Every case runs from a clock at zero and from one that passes {@link Long#MAX_VALUE} 50 ms in. */
class RateBudgetTest {

    private static final long MS = 1_000_000L;
    private static final long INTERVAL = 100 * MS;

    private final UUID player = UUID.randomUUID();

    @ParameterizedTest
    @ValueSource(longs = {0L, Long.MAX_VALUE - 50 * MS})
    void admitsTheBurstAtOnceThenOneMoreEachInterval(long start) {
        AtomicLong clock = new AtomicLong(start);
        RateBudget budget = new RateBudget(clock::get);

        for (int i = 0; i < 10; i++) {
            assertThat(budget.tryTake(player, 10, INTERVAL)).as("take %d", i).isTrue();
        }
        assertThat(budget.tryTake(player, 10, INTERVAL)).isFalse();

        clock.addAndGet(99 * MS);
        assertThat(budget.tryTake(player, 10, INTERVAL)).isFalse();
        clock.addAndGet(MS);
        assertThat(budget.tryTake(player, 10, INTERVAL)).isTrue();
        assertThat(budget.tryTake(player, 10, INTERVAL)).isFalse();
    }

    @ParameterizedTest
    @ValueSource(longs = {0L, Long.MAX_VALUE - 50 * MS})
    void aRefusedTakeChangesNothing(long start) {
        AtomicLong clock = new AtomicLong(start);
        RateBudget refused = new RateBudget(clock::get);
        RateBudget untouched = new RateBudget(clock::get);
        for (int i = 0; i < 3; i++) {
            refused.tryTake(player, 3, INTERVAL);
            untouched.tryTake(player, 3, INTERVAL);
        }
        for (int i = 0; i < 50; i++) {
            assertThat(refused.tryTake(player, 3, INTERVAL)).isFalse();
        }

        clock.addAndGet(INTERVAL - 1);
        assertThat(refused.tryTake(player, 3, INTERVAL)).isFalse();
        assertThat(untouched.tryTake(player, 3, INTERVAL)).isFalse();
        clock.addAndGet(1);
        assertThat(refused.tryTake(player, 3, INTERVAL)).isTrue();
        assertThat(untouched.tryTake(player, 3, INTERVAL)).isTrue();
    }

    @ParameterizedTest
    @ValueSource(longs = {0L, Long.MAX_VALUE - 50 * MS})
    void neverRefusesAHeldButtonInOneOrBothHands(long start) {
        AtomicLong clock = new AtomicLong(start);
        RateBudget oneHand = new RateBudget(clock::get);
        RateBudget bothHands = new RateBudget(clock::get);
        int refused = 0;
        for (int i = 0; i < 10_000; i++) {
            refused += oneHand.tryTake(player, 10, INTERVAL) ? 0 : 1;
            refused += bothHands.tryTake(player, 10, INTERVAL) ? 0 : 1;
            refused += bothHands.tryTake(player, 10, INTERVAL) ? 0 : 1;
            clock.addAndGet(200 * MS);
        }
        assertThat(refused).isZero();
    }

    @ParameterizedTest
    @ValueSource(longs = {0L, Long.MAX_VALUE - 50 * MS})
    void letsAboutTenASecondOfATwentyASecondClickerThrough(long start) {
        AtomicLong clock = new AtomicLong(start);
        RateBudget budget = new RateBudget(clock::get);
        int admitted = 0;
        for (int i = 0; i < 200; i++) {
            admitted += budget.tryTake(player, 10, INTERVAL) ? 1 : 0;
            clock.addAndGet(50 * MS);
        }
        assertThat(admitted).isBetween(109, 111);
    }

    @ParameterizedTest
    @ValueSource(longs = {0L, Long.MAX_VALUE - 50 * MS})
    void keepsPlayersIndependent(long start) {
        RateBudget budget = new RateBudget(new AtomicLong(start)::get);
        UUID other = UUID.randomUUID();
        for (int i = 0; i < 5; i++) {
            budget.tryTake(player, 5, INTERVAL);
        }

        assertThat(budget.tryTake(player, 5, INTERVAL)).isFalse();
        assertThat(budget.tryTake(other, 5, INTERVAL)).isTrue();
    }

    @ParameterizedTest
    @ValueSource(longs = {0L, Long.MAX_VALUE - 50 * MS})
    void appliesAChangedBurstOrIntervalAtTheNextCall(long start) {
        AtomicLong clock = new AtomicLong(start);
        RateBudget budget = new RateBudget(clock::get);
        for (int i = 0; i < 2; i++) {
            budget.tryTake(player, 2, INTERVAL);
        }
        assertThat(budget.tryTake(player, 2, INTERVAL)).isFalse();

        assertThat(budget.tryTake(player, 5, INTERVAL)).as("a larger burst").isTrue();
        assertThat(budget.tryTake(player, 5, INTERVAL)).isTrue();
        assertThat(budget.tryTake(player, 5, INTERVAL)).isTrue();
        assertThat(budget.tryTake(player, 5, INTERVAL)).isFalse();

        // Scaled to one every 10 ms, the 5 attempts used leave the instant 50 ms ahead.
        assertThat(budget.tryTake(player, 5, 10 * MS)).as("a shorter interval").isFalse();
        clock.addAndGet(10 * MS - 1);
        assertThat(budget.tryTake(player, 5, 10 * MS)).isFalse();
        clock.addAndGet(1);
        assertThat(budget.tryTake(player, 5, 10 * MS)).isTrue();
    }

    @ParameterizedTest
    @ValueSource(longs = {0L, Long.MAX_VALUE - 50 * MS})
    void keepsTheAttemptsUsedWhenTheIntervalChanges(long start) {
        AtomicLong clock = new AtomicLong(start);
        RateBudget budget = new RateBudget(clock::get);
        long longInterval = 1_000 * MS;
        budget.tryTake(player, 4, INTERVAL);
        budget.tryTake(player, 4, INTERVAL);

        assertThat(budget.tryTake(player, 4, longInterval)).as("a longer interval").isTrue();
        assertThat(budget.tryTake(player, 4, longInterval)).isTrue();
        assertThat(budget.tryTake(player, 4, longInterval)).isFalse();
        assertThat(budget.waitNanos(player, 4, longInterval)).isEqualTo(longInterval);

        assertThat(budget.waitNanos(player, 4, INTERVAL)).as("back to the shorter interval").isEqualTo(INTERVAL);
        assertThat(budget.tryTake(player, 4, INTERVAL)).isFalse();
        clock.addAndGet(INTERVAL);
        assertThat(budget.tryTake(player, 4, INTERVAL)).isTrue();
        assertThat(budget.tryTake(player, 4, INTERVAL)).isFalse();
    }

    @ParameterizedTest
    @ValueSource(longs = {0L, Long.MAX_VALUE - 50 * MS})
    void rescaleCountsTheAttemptsUsedAgainstTheNewIntervalFromThen(long start) {
        AtomicLong clock = new AtomicLong(start);
        RateBudget budget = new RateBudget(clock::get);
        long longInterval = 1_000 * MS;
        budget.tryTake(player, 4, INTERVAL);
        budget.tryTake(player, 4, INTERVAL);
        clock.addAndGet(INTERVAL / 2);

        budget.rescale(4, longInterval);
        clock.addAndGet(longInterval / 2);

        // 1.5 attempts were used at the rescale, and half a long interval gave back 0.5.
        assertThat(budget.tryTake(player, 4, longInterval)).isTrue();
        assertThat(budget.tryTake(player, 4, longInterval)).isTrue();
        assertThat(budget.tryTake(player, 4, longInterval)).isTrue();
        assertThat(budget.tryTake(player, 4, longInterval)).isFalse();
    }

    @ParameterizedTest
    @ValueSource(longs = {0L, Long.MAX_VALUE - 50 * MS})
    void rescaleLeavesAPassedEntryForThePurge(long start) {
        AtomicLong clock = new AtomicLong(start);
        RateBudget budget = new RateBudget(clock::get);
        budget.tryTake(player, 2, INTERVAL);
        clock.addAndGet(INTERVAL);

        budget.rescale(2, 1_000 * MS);

        assertThat(budget.purge()).isEqualTo(1);
    }

    @ParameterizedTest
    @ValueSource(longs = {0L, Long.MAX_VALUE - 50 * MS})
    void rescaleCapsTheScaledInstantAtTheNewBurstTimesTheNewInterval(long start) {
        AtomicLong clock = new AtomicLong(start);
        RateBudget budget = new RateBudget(clock::get);
        long longInterval = 1_000 * MS;
        for (int i = 0; i < 4; i++) {
            budget.tryTake(player, 4, INTERVAL);
        }

        budget.rescale(1, longInterval);
        assertThat(budget.waitNanos(player, 1, longInterval)).isEqualTo(longInterval);
        clock.addAndGet(longInterval - 1);
        assertThat(budget.waitNanos(player, 1, longInterval)).isEqualTo(1);
        clock.addAndGet(1);

        assertThat(budget.waitNanos(player, 1, longInterval)).isZero();
        assertThat(budget.tryTake(player, 1, longInterval)).isTrue();
        assertThat(budget.tryTake(player, 1, longInterval)).isFalse();
    }

    @ParameterizedTest
    @ValueSource(longs = {0L, Long.MAX_VALUE - 50 * MS})
    void capsTheInstantAtTheBurstTimesTheIntervalInEffect(long start) {
        AtomicLong clock = new AtomicLong(start);
        RateBudget budget = new RateBudget(clock::get);
        for (int i = 0; i < 100; i++) {
            budget.tryTake(player, 100, 1_000 * MS);
        }
        assertThat(budget.tryTake(player, 100, 1_000 * MS)).isFalse();

        // Lowered to 2 at once and one every 100 ms: the instant 100 s ahead scales to 10 s, capped at 200 ms.
        assertThat(budget.tryTake(player, 2, INTERVAL)).isFalse();
        clock.addAndGet(INTERVAL - 1);
        assertThat(budget.tryTake(player, 2, INTERVAL)).isFalse();
        clock.addAndGet(1);
        assertThat(budget.tryTake(player, 2, INTERVAL)).isTrue();
        assertThat(budget.tryTake(player, 2, INTERVAL)).isFalse();
    }

    @ParameterizedTest
    @ValueSource(longs = {0L, Long.MAX_VALUE - 50 * MS})
    void purgesOnlyTheEntriesWhoseInstantPassed(long start) {
        AtomicLong clock = new AtomicLong(start);
        RateBudget budget = new RateBudget(clock::get);
        UUID other = UUID.randomUUID();
        assertThat(budget.purge()).isZero();

        budget.tryTake(player, 10, INTERVAL);
        clock.addAndGet(50 * MS);
        budget.tryTake(other, 10, INTERVAL);
        clock.addAndGet(50 * MS);

        assertThat(budget.purge()).isEqualTo(1);
        assertThat(budget.purge()).isZero();
        clock.addAndGet(50 * MS);
        assertThat(budget.purge()).isEqualTo(1);
    }

    @ParameterizedTest
    @ValueSource(longs = {0L, Long.MAX_VALUE - 50 * MS})
    void keepsAnEntryATakeReplacedDuringThePurge(long start) {
        AtomicLong time = new AtomicLong(start);
        RateBudget[] budget = new RateBudget[1];
        boolean[] purging = {false};
        budget[0] = new RateBudget(() -> {
            if (purging[0]) {
                purging[0] = false;
                budget[0].tryTake(player, 10, INTERVAL);
            }
            return time.get();
        });
        budget[0].tryTake(player, 10, INTERVAL);
        time.addAndGet(INTERVAL);

        purging[0] = true;
        assertThat(budget[0].purge()).isZero();

        assertThat(budget[0].tryTake(player, 1, INTERVAL)).as("the replacing take is still charged").isFalse();
    }

    @ParameterizedTest
    @ValueSource(longs = {0L, Long.MAX_VALUE - 50 * MS})
    void waitsOneIntervalOnceTheChargesEmptyTheBudget(long start) {
        AtomicLong clock = new AtomicLong(start);
        RateBudget budget = new RateBudget(clock::get);
        long twoMinutes = 120_000 * MS;
        assertThat(budget.waitNanos(player, 5, twoMinutes)).as("no entry").isZero();

        for (int i = 0; i < 4; i++) {
            assertThat(budget.charge(player, 5, twoMinutes).waitNanos()).as("charge %d", i).isZero();
            assertThat(budget.waitNanos(player, 5, twoMinutes)).isZero();
        }
        assertThat(budget.charge(player, 5, twoMinutes).waitNanos()).isEqualTo(twoMinutes);
        assertThat(budget.waitNanos(player, 5, twoMinutes)).isEqualTo(twoMinutes);

        clock.addAndGet(twoMinutes - MS);
        assertThat(budget.waitNanos(player, 5, twoMinutes)).isEqualTo(MS);
        clock.addAndGet(MS);
        assertThat(budget.waitNanos(player, 5, twoMinutes)).isZero();
    }

    @ParameterizedTest
    @ValueSource(longs = {0L, Long.MAX_VALUE - 50 * MS})
    void waitingChargesNothingAndCreatesNoEntry(long start) {
        AtomicLong clock = new AtomicLong(start);
        RateBudget budget = new RateBudget(clock::get);
        for (int i = 0; i < 100; i++) {
            assertThat(budget.waitNanos(player, 2, INTERVAL)).isZero();
        }
        clock.addAndGet(INTERVAL);
        assertThat(budget.purge()).isZero();

        budget.charge(player, 2, INTERVAL);
        for (int i = 0; i < 100; i++) {
            assertThat(budget.waitNanos(player, 2, INTERVAL)).isZero();
        }
        assertThat(budget.charge(player, 2, INTERVAL).waitNanos()).isEqualTo(INTERVAL);
    }

    @ParameterizedTest
    @ValueSource(longs = {0L, Long.MAX_VALUE - 50 * MS})
    void marksOnlyTheFirstChargeOfARunThatEmptiesTheBudget(long start) {
        AtomicLong clock = new AtomicLong(start);
        RateBudget budget = new RateBudget(clock::get);
        for (int i = 0; i < 2; i++) {
            assertThat(budget.charge(player, 3, INTERVAL).firstInRun()).isFalse();
        }
        RateBudget.Charge emptying = budget.charge(player, 3, INTERVAL);
        assertThat(emptying.firstInRun()).isTrue();
        assertThat(emptying.waitNanos()).isEqualTo(INTERVAL);

        clock.addAndGet(INTERVAL);
        RateBudget.Charge again = budget.charge(player, 3, INTERVAL);
        assertThat(again.waitNanos()).as("empties the budget again").isEqualTo(INTERVAL);
        assertThat(again.firstInRun()).as("in the same run").isFalse();
        assertThat(budget.charge(player, 3, INTERVAL).firstInRun()).as("an empty budget").isFalse();

        clock.addAndGet(3 * INTERVAL);
        for (int i = 0; i < 2; i++) {
            assertThat(budget.charge(player, 3, INTERVAL).firstInRun()).isFalse();
        }
        assertThat(budget.charge(player, 3, INTERVAL).firstInRun()).as("a new run").isTrue();
    }

    @ParameterizedTest
    @ValueSource(longs = {0L, Long.MAX_VALUE - 50 * MS})
    void keepsTheRunOfAPlayerWhoTakesBetweenCharges(long start) {
        AtomicLong clock = new AtomicLong(start);
        RateBudget budget = new RateBudget(clock::get);
        assertThat(budget.charge(player, 1, INTERVAL).firstInRun()).isTrue();
        clock.addAndGet(INTERVAL - 1);
        assertThat(budget.tryTake(player, 2, INTERVAL)).isTrue();

        assertThat(budget.charge(player, 2, INTERVAL).firstInRun()).isFalse();
    }

    @ParameterizedTest
    @ValueSource(longs = {0L, Long.MAX_VALUE - 50 * MS})
    void neverWaitsLongerThanOneIntervalOnAnEmptyBudget(long start) {
        AtomicLong clock = new AtomicLong(start);
        RateBudget budget = new RateBudget(clock::get);
        for (int i = 0; i < 50; i++) {
            assertThat(budget.charge(player, 4, INTERVAL).waitNanos()).isLessThanOrEqualTo(INTERVAL);
        }
        assertThat(budget.waitNanos(player, 4, INTERVAL)).isEqualTo(INTERVAL);

        clock.addAndGet(INTERVAL);
        assertThat(budget.waitNanos(player, 4, INTERVAL)).isZero();
        assertThat(budget.tryTake(player, 4, INTERVAL)).isTrue();
        assertThat(budget.tryTake(player, 4, INTERVAL)).isFalse();
    }

    @ParameterizedTest
    @ValueSource(longs = {0L, Long.MAX_VALUE - 50 * MS})
    void neverWaitsLongerThanALoweredInterval(long start) {
        AtomicLong clock = new AtomicLong(start);
        RateBudget budget = new RateBudget(clock::get);
        long longInterval = 1_000 * MS;
        for (int i = 0; i < 5; i++) {
            budget.charge(player, 5, longInterval);
        }
        assertThat(budget.waitNanos(player, 5, longInterval)).isEqualTo(longInterval);

        assertThat(budget.waitNanos(player, 5, INTERVAL)).as("before the next charge").isEqualTo(INTERVAL);
        clock.addAndGet(INTERVAL / 2);
        assertThat(budget.waitNanos(player, 5, INTERVAL)).isEqualTo(INTERVAL / 2);
        clock.addAndGet(INTERVAL / 2);
        assertThat(budget.waitNanos(player, 5, INTERVAL)).isZero();

        RateBudget.Charge charged = budget.charge(player, 5, INTERVAL);
        assertThat(charged.waitNanos()).as("after the next charge").isEqualTo(INTERVAL);
        assertThat(charged.firstInRun()).isFalse();
        assertThat(budget.waitNanos(player, 5, INTERVAL)).isEqualTo(INTERVAL);
    }

    @ParameterizedTest
    @ValueSource(longs = {0L, Long.MAX_VALUE - 50 * MS})
    void purgesACharge(long start) {
        AtomicLong clock = new AtomicLong(start);
        RateBudget budget = new RateBudget(clock::get);
        for (int i = 0; i < 3; i++) {
            budget.charge(player, 3, INTERVAL);
        }
        clock.addAndGet(3 * INTERVAL - 1);
        assertThat(budget.purge()).isZero();
        clock.addAndGet(1);
        assertThat(budget.purge()).isEqualTo(1);

        assertThat(budget.waitNanos(player, 3, INTERVAL)).isZero();
        assertThat(budget.charge(player, 3, INTERVAL).waitNanos()).isZero();
    }

    @ParameterizedTest
    @ValueSource(longs = {0L, Long.MAX_VALUE - 50 * MS})
    void admitsExactlyTheBurstOfManySimultaneousTakes(long start) throws Exception {
        RateBudget budget = new RateBudget(new AtomicLong(start)::get);
        int threads = 16;
        CyclicBarrier ready = new CyclicBarrier(threads);
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        try {
            List<Future<Boolean>> attempts = new ArrayList<>();
            for (int i = 0; i < threads; i++) {
                attempts.add(pool.submit(() -> {
                    ready.await(30, TimeUnit.SECONDS);
                    return budget.tryTake(player, 10, INTERVAL);
                }));
            }
            int admitted = 0;
            for (Future<Boolean> attempt : attempts) {
                if (attempt.get(30, TimeUnit.SECONDS)) {
                    admitted++;
                }
            }
            assertThat(admitted).isEqualTo(10);
        } finally {
            pool.shutdownNow();
        }
    }
}

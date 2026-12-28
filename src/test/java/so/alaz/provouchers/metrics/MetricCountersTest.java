package so.alaz.provouchers.metrics;

import org.junit.jupiter.api.Test;
import so.alaz.provouchers.migrate.MigrationReport;
import so.alaz.provouchers.reward.RewardType;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class MetricCountersTest {

    @Test
    void freshCountersAreZeroAndHaveNoTopReward() {
        MetricCounters counters = new MetricCounters();
        assertThat(counters.totalRedemptions()).isZero();
        assertThat(counters.voucherRedemptions()).isZero();
        assertThat(counters.codeRedemptions()).isZero();
        assertThat(counters.duplicatesBlocked()).isZero();
        assertThat(counters.conditionDenials()).isZero();
        assertThat(counters.topRewardGranted()).isEqualTo("none");
    }

    @Test
    void totalRedemptionsSumsVoucherAndCode() {
        MetricCounters counters = new MetricCounters();
        counters.recordVoucherRedemption();
        counters.recordVoucherRedemption();
        counters.recordCodeRedemption();
        assertThat(counters.voucherRedemptions()).isEqualTo(2);
        assertThat(counters.codeRedemptions()).isEqualTo(1);
        assertThat(counters.totalRedemptions()).isEqualTo(3);
    }

    @Test
    void blocksAndDenialsCountIndependentlyOfRedemptions() {
        MetricCounters counters = new MetricCounters();
        counters.recordDuplicateBlocked();
        counters.recordConditionDenial();
        counters.recordConditionDenial();
        assertThat(counters.duplicatesBlocked()).isEqualTo(1);
        assertThat(counters.conditionDenials()).isEqualTo(2);
        assertThat(counters.totalRedemptions()).isZero();
    }

    @Test
    void topRewardGrantedIsTheMostFrequentType() {
        MetricCounters counters = new MetricCounters();
        counters.recordRewardGranted(RewardType.ITEM);
        counters.recordRewardGranted(RewardType.ITEM);
        counters.recordRewardGranted(RewardType.ITEM);
        counters.recordRewardGranted(RewardType.CURRENCY);
        counters.recordRewardGranted(RewardType.MESSAGE);
        assertThat(counters.topRewardGranted()).isEqualTo("item");
    }

    @Test
    void topRewardGrantedReportsLowerCaseEnumName() {
        MetricCounters counters = new MetricCounters();
        counters.recordRewardGranted(RewardType.CONSOLE_COMMAND);
        assertThat(counters.topRewardGranted()).isEqualTo("console_command");
    }

    @Test
    void readsAreIdempotentAndDoNotResetCounters() {
        MetricCounters counters = new MetricCounters();
        counters.recordVoucherRedemption();
        assertThat(counters.totalRedemptions()).isEqualTo(1);
        assertThat(counters.totalRedemptions()).isEqualTo(1);
        assertThat(counters.voucherRedemptions()).isEqualTo(1);
    }

    @Test
    void countsPlaceholderRequestsAndKeepsEachNameOnce() {
        MetricCounters counters = new MetricCounters();
        assertThat(counters.placeholderRequests()).isZero();
        assertThat(counters.placeholdersRequested()).isEmpty();
        assertThat(counters.placeholderBackends()).isEmpty();

        counters.recordPlaceholderRequest("uses_left");
        counters.recordPlaceholderRequest("cooldown");
        counters.recordPlaceholderRequest("uses_left");
        counters.placeholderBackends(java.util.List.of("PlaceholderAPI"));

        assertThat(counters.placeholderRequests()).isEqualTo(3);
        assertThat(counters.placeholdersRequested()).containsExactly("cooldown", "uses_left");
        assertThat(counters.placeholderBackends()).containsExactly("PlaceholderAPI");
    }

    @Test
    void countsBundleGives() {
        MetricCounters counters = new MetricCounters();
        assertThat(counters.bundleGives()).isZero();

        counters.recordBundleGive();
        counters.recordBundleGive();

        assertThat(counters.bundleGives()).isEqualTo(2);
    }

    @Test
    void countsRateLimitedAttemptsApartFromRedemptions() {
        MetricCounters counters = new MetricCounters();
        assertThat(counters.rateLimited()).isZero();

        counters.recordRateLimited();
        counters.recordRateLimited();

        assertThat(counters.rateLimited()).isEqualTo(2);
        assertThat(counters.rateLimited()).isEqualTo(2);
        assertThat(counters.totalRedemptions()).isZero();
    }

    @Test
    void countsUnknownCodeLimitsReachedApartFromRedemptions() {
        MetricCounters counters = new MetricCounters();
        assertThat(counters.codeLimitsReached()).isZero();

        counters.recordCodeLimitReached();
        counters.recordCodeLimitReached();
        counters.recordCodeLimitReached();

        assertThat(counters.codeLimitsReached()).isEqualTo(3);
        assertThat(counters.codeLimitsReached()).isEqualTo(3);
        assertThat(counters.rateLimited()).isZero();
        assertThat(counters.totalRedemptions()).isZero();
    }

    @Test
    void countsShopPurchasesAndReportsEachOnceToEachProvider() {
        MetricCounters counters = new MetricCounters();
        CounterMark bStats = new CounterMark(counters::shopPurchases);
        CounterMark fastStats = new CounterMark(counters::shopPurchases);
        assertThat(counters.shopPurchases()).isZero();

        counters.recordShopPurchase();
        counters.recordShopPurchase();

        assertThat(counters.shopPurchases()).isEqualTo(2);
        assertThat(bStats.takeDelta()).isEqualTo(2);
        assertThat(fastStats.peekDelta()).isEqualTo(2);
        fastStats.commit();
        counters.recordShopPurchase();
        assertThat(bStats.takeDelta()).isEqualTo(1);
        assertThat(fastStats.peekDelta()).isEqualTo(1);
        assertThat(counters.totalRedemptions()).isZero();
    }

    @Test
    void countsEachImportRunWithTheDefinitionsItWroteAndHeld() {
        MetricCounters counters = new MetricCounters();
        assertThat(counters.importsRun()).isZero();
        assertThat(counters.definitionsImported()).isZero();
        assertThat(counters.definitionsHeld()).isZero();

        counters.recordImport(new MigrationReport(List.of("voucher daily-kit", "code welcome", "code retired"),
            List.of("code retired"), List.of("voucher taken: a ProVouchers voucher with this id already exists"),
            List.of("held for review: code retired: first reason", "held for review: code retired: second reason")));
        counters.recordImport(new MigrationReport(List.of(), List.of(), List.of(), List.of()));

        assertThat(counters.importsRun()).isEqualTo(2);
        assertThat(counters.definitionsImported()).isEqualTo(3);
        assertThat(counters.definitionsHeld()).isEqualTo(1);
        assertThat(counters.totalRedemptions()).isZero();
        assertThat(counters.codesGenerated()).isZero();
    }
}

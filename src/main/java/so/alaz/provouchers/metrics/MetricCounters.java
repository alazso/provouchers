package so.alaz.provouchers.metrics;

import so.alaz.provouchers.migrate.MigrationReport;
import so.alaz.provouchers.reward.RewardType;

import java.util.EnumMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.LongAdder;

/**
 * Thread-safe runtime activity counters, read by the metrics charts on each submission.
 *
 * <p>Counters are monotonic session totals (reset only on plugin enable) and reads never drain
 * them, since every enabled provider (bStats and FastStats) polls the same chart independently.
 * They are charted with {@link MetricChart#counter}, which gives each provider its own mark and
 * reports the increase since that provider's last report.
 */
public final class MetricCounters {

    private final LongAdder voucherRedemptions = new LongAdder();
    private final LongAdder codeRedemptions = new LongAdder();
    private final LongAdder duplicatesBlocked = new LongAdder();
    private final LongAdder conditionDenials = new LongAdder();
    private final LongAdder stashed = new LongAdder();
    private final LongAdder stashClaims = new LongAdder();
    private final LongAdder stashExpired = new LongAdder();
    private final LongAdder codesGenerated = new LongAdder();
    private final LongAdder bundleGives = new LongAdder();
    private final LongAdder rateLimited = new LongAdder();
    private final LongAdder codeLimitsReached = new LongAdder();
    private final LongAdder shopPurchases = new LongAdder();
    private final LongAdder chanceRolls = new LongAdder();
    private final LongAdder importsRun = new LongAdder();
    private final LongAdder definitionsImported = new LongAdder();
    private final LongAdder definitionsHeld = new LongAdder();
    private final Map<RewardType, LongAdder> rewardsGranted = new EnumMap<>(RewardType.class);
    private final LongAdder placeholderRequests = new LongAdder();
    private final Set<String> placeholdersRequested = ConcurrentHashMap.newKeySet();
    private volatile List<String> placeholderBackends = List.of();

    public MetricCounters() {
        for (RewardType type : RewardType.values()) {
            rewardsGranted.put(type, new LongAdder());
        }
    }

    public void recordVoucherRedemption() {
        voucherRedemptions.increment();
    }

    public void recordCodeRedemption() {
        codeRedemptions.increment();
    }

    public void recordDuplicateBlocked() {
        duplicatesBlocked.increment();
    }

    public void recordConditionDenial() {
        conditionDenials.increment();
    }

    public void recordRewardGranted(RewardType type) {
        LongAdder adder = rewardsGranted.get(type);
        if (adder != null) {
            adder.increment();
        }
    }

    /**
     * Records {@code amount} virtual vouchers queued into a player's Stash: by an admin command, a give to an
     * offline player, a give that did not fit, or the API.
     */
    public void recordStashed(int amount) {
        stashed.add(amount);
    }

    /** Records {@code amount} virtual vouchers claimed from a Stash. */
    public void recordStashClaim(int amount) {
        stashClaims.add(amount);
    }

    /** Records {@code amount} virtual vouchers removed from Stashes by the expiry pruner. */
    public void recordStashExpired(long amount) {
        stashExpired.add(amount);
    }

    /** Records {@code count} codes written by {@code /voucher gencodes}. */
    public void recordCodesGenerated(int count) {
        codesGenerated.add(count);
    }

    /** Records one bundle given to, or stashed for, one player, however many copies of it. */
    public void recordBundleGive() {
        bundleGives.increment();
    }

    /** Records a right-click or {@code /voucher redeem} the redeem rate limit refused. */
    public void recordRateLimited() {
        rateLimited.increment();
    }

    /** Records a player reaching the unknown-code limit of {@code /voucher redeem}, once per run of unknown codes. */
    public void recordCodeLimitReached() {
        codeLimitsReached.increment();
    }

    /** Records one completed voucher shop purchase; a refused or refunded purchase is not recorded. */
    public void recordShopPurchase() {
        shopPurchases.increment();
    }

    /** Records {@code count} reward lines with a chance rolled by one redeem, won or lost. */
    public void recordChanceRolls(int count) {
        chanceRolls.add(count);
    }

    /**
     * Records one {@code /voucher import} run that found its source, whether or not it imported anything: the
     * definitions it wrote, and those of them it held for review.
     */
    public void recordImport(MigrationReport report) {
        importsRun.increment();
        definitionsImported.add(report.imported().size());
        definitionsHeld.add(report.held().size());
    }

    /** Records a request for one of ProVouchers' own placeholders, by its name or prefix. */
    public void recordPlaceholderRequest(String name) {
        placeholderRequests.increment();
        placeholdersRequested.add(name);
    }

    /** Sets the backends ProVouchers' placeholders are registered with, such as {@code PlaceholderAPI}. */
    public void placeholderBackends(List<String> backends) {
        placeholderBackends = List.copyOf(backends);
    }

    public long totalRedemptions() {
        return voucherRedemptions.sum() + codeRedemptions.sum();
    }

    public long voucherRedemptions() {
        return voucherRedemptions.sum();
    }

    public long codeRedemptions() {
        return codeRedemptions.sum();
    }

    public long duplicatesBlocked() {
        return duplicatesBlocked.sum();
    }

    public long conditionDenials() {
        return conditionDenials.sum();
    }

    public long stashed() {
        return stashed.sum();
    }

    public long stashClaims() {
        return stashClaims.sum();
    }

    public long stashExpired() {
        return stashExpired.sum();
    }

    public long codesGenerated() {
        return codesGenerated.sum();
    }

    public long bundleGives() {
        return bundleGives.sum();
    }

    public long rateLimited() {
        return rateLimited.sum();
    }

    public long codeLimitsReached() {
        return codeLimitsReached.sum();
    }

    public long shopPurchases() {
        return shopPurchases.sum();
    }

    public long chanceRolls() {
        return chanceRolls.sum();
    }

    public long placeholderRequests() {
        return placeholderRequests.sum();
    }

    public long importsRun() {
        return importsRun.sum();
    }

    public long definitionsImported() {
        return definitionsImported.sum();
    }

    public long definitionsHeld() {
        return definitionsHeld.sum();
    }

    /** The placeholder names asked for since enable, sorted. */
    public List<String> placeholdersRequested() {
        return placeholdersRequested.stream().sorted().toList();
    }

    /** The backends ProVouchers' placeholders are registered with. */
    public List<String> placeholderBackends() {
        return placeholderBackends;
    }

    /** The reward type granted most often this session, or {@code "none"} before any grant. */
    public String topRewardGranted() {
        RewardType top = null;
        long best = 0L;
        for (Map.Entry<RewardType, LongAdder> entry : rewardsGranted.entrySet()) {
            long value = entry.getValue().sum();
            if (value > best) {
                best = value;
                top = entry.getKey();
            }
        }
        return top == null ? "none" : top.name().toLowerCase(Locale.ROOT);
    }
}

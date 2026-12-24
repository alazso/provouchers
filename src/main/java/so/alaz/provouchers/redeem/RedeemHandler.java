package so.alaz.provouchers.redeem;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.TextDecoration;
import net.kyori.adventure.text.logger.slf4j.ComponentLogger;
import org.bukkit.Bukkit;
import org.bukkit.FireworkEffect;
import org.bukkit.GameMode;
import org.bukkit.entity.Firework;
import org.bukkit.entity.Player;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.PlayerInventory;
import org.bukkit.inventory.meta.FireworkMeta;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataType;
import org.jetbrains.annotations.Nullable;
import so.alaz.provouchers.listener.FireworkGuardListener;
import so.alaz.provouchers.antidupe.ClaimOutcome;
import so.alaz.provouchers.antidupe.DupeDetector;
import so.alaz.provouchers.antidupe.StampStatus;
import so.alaz.provouchers.antidupe.VoucherStamp;
import so.alaz.provouchers.metrics.MetricCounters;
import so.alaz.provouchers.api.event.VoucherCodePreRedeemEvent;
import so.alaz.provouchers.api.event.VoucherCodeRedeemEvent;
import so.alaz.provouchers.api.event.VoucherPreRedeemEvent;
import so.alaz.provouchers.api.event.VoucherRedeemEvent;
import so.alaz.provouchers.reward.RewardLine;
import so.alaz.provouchers.reward.RewardRefs;
import so.alaz.provouchers.reward.RewardSelection;
import so.alaz.provouchers.reward.RewardSet;
import so.alaz.provouchers.storage.VoucherStorage;
import so.alaz.provouchers.storage.VoucherStorage.UseLimit;
import so.alaz.provouchers.storage.VoucherStorage.UseReservation;
import so.alaz.provouchers.voucher.FireworkSpec;
import so.alaz.provouchers.voucher.Voucher;
import so.alaz.provouchers.voucher.VoucherCode;
import so.alaz.provouchers.voucher.VoucherEffects;
import so.alaz.provouchers.voucher.VoucherRegistry;
import so.alaz.provouchers.util.Durations;
import so.alaz.provouchers.util.Expiry;
import so.alaz.provouchers.condition.Condition;
import so.alaz.provouchers.condition.ConditionContext;
import so.alaz.provouchers.condition.ConditionRegistry;
import so.alaz.provouchers.condition.ConditionResult;
import so.alaz.provouchers.condition.Conditions;
import so.alaz.provouchers.config.LiveSettings;
import so.alaz.provouchers.config.RedeemLimits;
import so.alaz.provouchers.cooldown.CooldownService;
import so.alaz.provouchers.cooldown.CooldownTiers;
import so.alaz.provouchers.gui.ConfirmGui;
import so.alaz.provouchers.limit.RedeemLimiter;
import so.alaz.provouchers.metrics.ErrorReports;
import so.alaz.provouchers.locale.Messages;
import so.alaz.provouchers.platform.PendingSettlements;
import so.alaz.provouchers.platform.Scheduler;
import so.alaz.provouchers.platform.Sounds;
import so.alaz.provouchers.platform.TaskGate;
import so.alaz.provouchers.platform.Text;

import java.sql.SQLException;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.OptionalLong;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import java.util.function.Predicate;
import java.util.function.Supplier;

/**
 * The redemption pipeline shared by item vouchers and codes. Synchronous checks
 * (existence, expiry, game mode, cooldown, conditions) run on the caller's thread;
 * persistent checks run on the async scheduler, where use limits are reserved
 * atomically in storage and duplicate stamps are claimed, then control hops back
 * to the player's region to grant rewards.
 *
 * <p>An item voucher stays in the inventory until that hop, where it is located
 * and removed. A redeem that cannot be delivered (the player logged out, or moved
 * the item away) gives back its reserved uses and stamp claim.
 *
 * <p>A stamped item's id enters a {@link ClaimLedger} before its redeem touches
 * storage and leaves once the claim is delivered or given back, so no other click
 * on this server takes an unsettled claim for a duplicate. A claim give-back that
 * fails is retried with backoff, and the item is refused as unverifiable meanwhile.
 *
 * <p>Paper runs neither callback of a hop still scheduled when the plugin disables, and
 * cancels the delayed give-back retries, so each hop and retry is tracked until it starts
 * and {@link #settleForShutdown} settles what is still pending.
 *
 * <p>A {@link RedeemLimiter} limits how fast one player starts redeems: each right-click on a
 * voucher, and each {@code /voucher redeem} the player sent, is charged before any other check,
 * and a refused one does nothing else. The Confirm button of a two-step menu re-enters past that
 * charge. Players with {@code provouchers.bypass.rate-limit} are not limited.
 *
 * <p>The limiter also counts the unknown codes each player sends with {@code /voucher redeem}.
 * While a player is out of them, every code they send is refused with the time left before any
 * other check, the rate limit included, so it is never looked up. Only a code that matches no
 * loaded code counts. Players with {@code provouchers.bypass.code-guessing} are not counted.
 */
public final class RedeemHandler {

    /** Exempts a player from the redeem rate limit. */
    private static final String BYPASS_RATE_LIMIT = "provouchers.bypass.rate-limit";

    /** Exempts a player from the unknown-code limit of {@code /voucher redeem}. */
    private static final String BYPASS_CODE_GUESSING = "provouchers.bypass.code-guessing";

    /**
     * How long an unreleased in-flight redeem blocks its voucher. Must exceed the slowest verification,
     * including waits for a pooled connection.
     */
    private static final long IN_FLIGHT_LIFETIME_SECONDS = 300;

    /**
     * The delays before each retry of a stamp claim give-back that failed. When the last retry fails too,
     * the claim stays in storage and its id in the ledger, with a warning.
     */
    private static final List<Duration> CLAIM_RELEASE_RETRY_DELAYS = List.of(
        Duration.ofSeconds(5), Duration.ofSeconds(30), Duration.ofMinutes(2), Duration.ofMinutes(10));

    /**
     * The raw {@link PlayerInventory} index of the off hand, per its slot contract (0-8 hotbar,
     * 9-35 storage, 36-39 armor, 40 off hand).
     */
    private static final int OFF_HAND_SLOT = 40;

    private final VoucherRegistry registry;
    private final VoucherStamp stamp;
    private final DupeDetector dupeDetector;
    private final VoucherStorage storage;
    private final RewardExecutor rewardExecutor;
    private final Scheduler scheduler;
    private final Text text;
    private final Messages messages;
    private final CooldownService cooldowns;
    private final ConditionRegistry conditions;
    private final MetricCounters counters;
    private final ComponentLogger logger;
    /** The config.yml settings read on every use, so a reload or a ComfiConf save applies them at once. */
    private final Supplier<LiveSettings> settings;
    private final ConfirmationTracker confirmations;
    /**
     * How fast each player starts redeems, by right-click or by their own {@code /voucher redeem}, and how many
     * unknown codes they try.
     */
    private final RedeemLimiter limiter = new RedeemLimiter();
    /** One item redeem at a time per player and voucher, held from the click until it settles. */
    private final InFlightGuard inFlight = new InFlightGuard(IN_FLIGHT_LIFETIME_SECONDS);
    /** The stamp ids of unsettled item redeems, each owned by its redeem's in-flight ticket. */
    private final ClaimLedger ledger = new ClaimLedger();
    /** The duplicates already counted, and the players staff already heard about for each. */
    private final DuplicateReports duplicates = new DuplicateReports();
    /** Admits the async verifications of item and code redeems until the plugin disables. */
    private final TaskGate verifications = new TaskGate();
    /** Verified redeems handed to the player's thread that have neither delivered nor given back yet. */
    private final PendingSettlements handOffs = new PendingSettlements();
    /** Stamp claim give-backs waiting to retry, each given a last attempt if the plugin disables first. */
    private final PendingSettlements claimRetries = new PendingSettlements();
    private final CooldownTiers cooldownTiers;
    /** The menu confirm dialog, used while {@code redeem.confirm-style} is {@code gui}. */
    private final ConfirmGui confirmGui;

    public RedeemHandler(
        VoucherRegistry registry,
        VoucherStamp stamp,
        DupeDetector dupeDetector,
        VoucherStorage storage,
        RewardExecutor rewardExecutor,
        Scheduler scheduler,
        Text text,
        Messages messages,
        CooldownService cooldowns,
        ConditionRegistry conditions,
        MetricCounters counters,
        ComponentLogger logger,
        CooldownTiers cooldownTiers,
        ConfirmGui confirmGui,
        Supplier<LiveSettings> settings
    ) {
        this.registry = registry;
        this.stamp = stamp;
        this.dupeDetector = dupeDetector;
        this.storage = storage;
        this.rewardExecutor = rewardExecutor;
        this.scheduler = scheduler;
        this.text = text;
        this.messages = messages;
        this.cooldowns = cooldowns;
        this.conditions = conditions;
        this.counters = counters;
        this.logger = logger;
        this.cooldownTiers = cooldownTiers;
        this.confirmGui = confirmGui;
        this.settings = settings;
        this.confirmations = new ConfirmationTracker(() -> settings.get().confirmWindowSeconds());
    }

    /**
     * Attempts to redeem the voucher held in {@code hand}. When {@code sneaking} and the
     * voucher allows batch open, the whole stack is redeemed at once. A click the rate limit
     * refuses only shows {@code redeem.too-fast} in the action bar.
     */
    public void redeemHeldVoucher(Player player, EquipmentSlot hand, boolean sneaking) {
        if (!limiter.admitClick(player.getUniqueId(), settings.get().limits(),
                player.hasPermission(BYPASS_RATE_LIMIT))) {
            counters.recordRateLimited();
            player.sendActionBar(text.render(messages.get(player, "redeem.too-fast"), player));
            return;
        }
        redeemHeldVoucher(player, hand, sneaking, OptionalLong.empty());
    }

    /**
     * Counts each player's used redeems and unknown codes against {@code limits} from now on. Call it once new limits
     * are in effect. Safe to call from any thread.
     */
    public void rescaleLimits(RedeemLimits limits) {
        limiter.rescale(limits);
    }

    /**
     * Drops the rate-limit and unknown-code state of players whose budgets are full again. Safe to call from any
     * thread.
     */
    public void purgeLimits() {
        limiter.purge();
    }

    /**
     * {@code confirmation} holds, on the re-entry from the Redeem button of a two-step confirm menu, the
     * {@link ConfirmationTracker} token of the prompt that opened the menu. That re-entry uses the confirmation
     * up and passes the confirmation gate only when the held item is still the menu's voucher and the
     * confirmation is still pending, however long the menu stayed open; otherwise it does nothing and sends no
     * message. A held voucher that is no longer loaded gets the usual reply either way.
     */
    private void redeemHeldVoucher(Player player, EquipmentSlot hand, boolean sneaking, OptionalLong confirmation) {
        ItemStack inHand = player.getInventory().getItem(hand);
        if (inHand == null || inHand.getType().isAir()) {
            return;
        }
        ItemMeta meta = inHand.getItemMeta();
        if (meta == null || !stamp.isVoucher(meta)) {
            return;
        }
        Voucher voucher = registry.getVoucher(stamp.voucherId(meta)).orElse(null);
        if (voucher == null) {
            send(player, messages.get(player, "redeem.not-configured"));
            return;
        }
        if (confirmation.isPresent()
                && !confirmations.confirm(player.getUniqueId(), voucher.id(), confirmation.getAsLong())) {
            return;
        }
        if (voucher.unredeemable()) {
            send(player, messages.get(player, "redeem.unredeemable"));
            return;
        }
        if (!voucher.enabled()) {
            send(player, messages.get(player, "redeem.disabled"));
            return;
        }
        if (voucher.ownerOnly() && !ownsVoucher(player, meta)) {
            send(player, messages.get(player, "redeem.not-owner"));
            return;
        }
        Instant now = Instant.now();
        Long givenAtMillis = stamp.givenAt(meta);
        Instant reference = givenAtMillis != null ? Instant.ofEpochMilli(givenAtMillis) : now;
        if (Expiry.isExpired(Expiry.resolve(voucher.expiry(), reference), now)) {
            send(player, messages.get(player, "redeem.expired"));
            return;
        }
        Instant activeFrom = Expiry.resolveStart(voucher.activeFrom());
        if (activeFrom != null && now.isBefore(activeFrom)) {
            send(player, messages.get(player, "redeem.not-yet-active"));
            return;
        }
        if (!voucherPreChecks(player, voucher, hand, sneaking, confirmation.isPresent())) {
            return;
        }

        if (sneaking && voucher.batchOpen()) {
            openWholeStack(player, hand, inHand, voucher);
            return;
        }

        // Taken on the synchronous path too, so an unstamped copy cannot redeem while a stamped one is
        // being verified.
        InFlightGuard.Ticket ticket = inFlight.acquire(player.getUniqueId(), voucher.id());
        if (ticket == null) {
            return;
        }
        // A stackable voucher's items are not dupe-tracked, also one that still carries a uid, such as an
        // item given while the voucher had stackable: false.
        String uid = voucher.stackable() ? null : stamp.uid(meta);
        if (uid == null && !voucher.hasUseLimits()) {
            // Stackable and unlimited: nothing to verify in storage.
            try {
                consumeOne(player, hand, inHand);
                completeVoucherRedeem(player, voucher, null, false);
            } finally {
                inFlight.release(ticket);
            }
            return;
        }
        int slot = handSlot(player.getInventory(), hand);
        ItemStack original = inHand.asOne();
        Predicate<ItemStack> sameItem = uid != null ? item -> uid.equals(readUid(item)) : original::isSimilar;
        UUID playerId = player.getUniqueId();
        try {
            scheduler.async(() -> {
                if (!verifications.enter()) {
                    // The plugin is disabling and storage is about to close.
                    inFlight.release(ticket);
                    return;
                }
                try {
                    Verdict verdict = verifyHeld(playerId, voucher, uid, ticket);
                    handOff(player,
                        () -> deliverHeld(player, slot, voucher, uid, sameItem, verdict, ticket),
                        () -> abandon(playerId, voucher, verdict.claim(), verdict.reserved(), ticket));
                } finally {
                    verifications.exit();
                }
            });
        } catch (RuntimeException ex) {
            inFlight.release(ticket);
            throw ex;
        }
    }

    /**
     * The async verdict on a single item redeem: the denial message key when a use limit (or storage)
     * refused it, the stamp status when the anti-dupe check refused it, and otherwise the uses reserved
     * and the stamp claim made ({@code null} for an unstamped item), both given back if the item is never
     * delivered.
     */
    private record Verdict(@Nullable String denialKey, @Nullable StampStatus refusal, int reserved,
                           @Nullable Claim claim) {
    }

    /**
     * A stamp claim a redeem made: the item's unique id and the epoch millis it was claimed at, which
     * together with the player identify the claim, so only this redeem can give it back.
     */
    private record Claim(String uid, long claimedAt) {
    }

    /**
     * Verifies a single item redeem (async context). A stamped item's id first enters the claim ledger
     * for {@code ticket}; while another redeem of the same item holds it, this one is refused as
     * unverifiable. Then the use is reserved when the voucher has limits, and the item's stamp is checked
     * and claimed. The use is reserved first so a limit denial never burns the item's id, and it is given
     * back when the stamp is refused.
     *
     * <p>A successful claim keeps its ledger entry until the redeem is delivered or given back. Every
     * refusal ends the entry, except a claim with an unknown outcome, which is given back like an
     * undelivered claim. Never throws: a storage failure becomes a denial or refusal.
     */
    private Verdict verifyHeld(UUID player, Voucher voucher, @Nullable String uid, InFlightGuard.Ticket ticket) {
        if (uid != null && !ledger.begin(uid, ticket)) {
            return new Verdict(null, StampStatus.UNKNOWN, 0, null);
        }
        Reservation reservation = voucher.hasUseLimits()
            ? reserveVoucherUses(player, voucher, 1)
            : new Reservation(0, null);
        if (reservation.denialKey() != null) {
            if (uid != null) {
                ledger.end(uid, ticket);
            }
            return new Verdict(reservation.denialKey(), null, 0, null);
        }
        if (uid == null) {
            return new Verdict(null, null, reservation.reserved(), null);
        }
        StampStatus status = dupeDetector.check(uid);
        if (status == StampStatus.VALID) {
            Claim claim = new Claim(uid, System.currentTimeMillis());
            ClaimOutcome outcome = dupeDetector.claim(uid, player, claim.claimedAt());
            if (outcome == ClaimOutcome.CLAIMED) {
                return new Verdict(null, null, reservation.reserved(), claim);
            }
            // Given back before the reply, so an immediate retry sees the true allowance.
            releaseUses(voucher.useKey(), player, reservation.reserved());
            if (outcome == ClaimOutcome.UNKNOWN) {
                // The claim may have been stored.
                releaseClaim(player, voucher, claim, ticket, 0);
            } else {
                ledger.end(uid, ticket);
            }
            // A lost claim race is unverifiable, not a proven duplicate.
            return new Verdict(null, StampStatus.UNKNOWN, 0, null);
        }
        releaseUses(voucher.useKey(), player, reservation.reserved());
        ledger.end(uid, ticket);
        return new Verdict(null, status, 0, null);
    }

    /**
     * Runs {@code deliver} on the player's region thread, or {@code giveBack} when the player is gone or
     * the plugin is disabling; exactly one of the two runs. When scheduling throws, {@code giveBack} runs
     * on the calling thread (unless a callback already started) before the exception propagates. The
     * hand-off stays tracked until one of them starts, so {@link #settleForShutdown} runs {@code giveBack}
     * for a hop still scheduled when the plugin disables.
     */
    private void handOff(Player player, Runnable deliver, Runnable giveBack) {
        PendingSettlements.Entry pending = handOffs.track(giveBack);
        try {
            scheduler.entity(player,
                () -> {
                    if (pending.start()) {
                        deliver.run();
                    }
                },
                () -> {
                    if (pending.start()) {
                        giveBack.run();
                    }
                });
        } catch (RuntimeException ex) {
            if (pending.start()) {
                giveBack.run();
            }
            throw ex;
        }
    }

    /**
     * The player-thread half of a single item redeem. Replies to a denial or refusal; otherwise locates the
     * verified item (the preferred slot first, then anywhere in the inventory), removes exactly one, and
     * commits the redeem. An item that left the inventory meanwhile is not redeemed, and the reserved use
     * and stamp claim are given back.
     *
     * <p>{@code settle} runs in a finally. Until the item is taken, it gives back whatever the verdict
     * holds, which for a denial or refusal only releases the guard; once the item is taken, it ends the
     * claim's ledger entry and releases the guard. A failing reply or reward never leaks a claim or
     * reserved use, and never gives one back after delivery.
     */
    private void deliverHeld(Player player, int preferredSlot, Voucher voucher, @Nullable String uid,
                             Predicate<ItemStack> sameItem, Verdict verdict, InFlightGuard.Ticket ticket) {
        UUID playerId = player.getUniqueId();
        Runnable settle = () -> abandon(playerId, voucher, verdict.claim(), verdict.reserved(), ticket);
        try {
            if (verdict.denialKey() != null) {
                send(player, messages.get(player, verdict.denialKey()));
                return;
            }
            PlayerInventory inventory = player.getInventory();
            if (verdict.refusal() != null) {
                handleRejectedItem(player, inventory, preferredSlot, voucher, uid, sameItem, verdict.refusal());
                return;
            }
            int slot = locate(inventory, preferredSlot, sameItem);
            if (slot < 0) {
                send(player, messages.get(player, "redeem.verify-failed"));
                return;
            }
            take(inventory, slot, 1);
            settle = () -> {
                if (verdict.claim() != null) {
                    ledger.end(verdict.claim().uid(), ticket);
                }
                inFlight.release(ticket);
            };
            completeVoucherRedeem(player, voucher, uid, false);
        } finally {
            settle.run();
        }
    }

    /**
     * Gives back what an undelivered redeem holds, its stamp claim and reserved uses, then releases its
     * in-flight guard. The storage work runs on the async scheduler, or on the calling thread while the
     * plugin disables, so this may be called from a retired callback on any thread.
     *
     * <p>The guard is released once the first attempt to give the claim back has finished, while the
     * claim's id stays in the ledger until an attempt succeeds. Reserved uses are given back once and never
     * retried, since releasing uses is not idempotent.
     */
    private void abandon(UUID player, Voucher voucher, @Nullable Claim claim, int reserved,
                         InFlightGuard.Ticket ticket) {
        if (claim == null && reserved <= 0) {
            inFlight.release(ticket);
            return;
        }
        try {
            scheduler.asyncOrRun(() -> {
                try {
                    if (claim != null) {
                        releaseClaim(player, voucher, claim, ticket, 0);
                    }
                    releaseUses(voucher.useKey(), player, reserved);
                } finally {
                    inFlight.release(ticket);
                }
            });
        } catch (RuntimeException ex) {
            // An unreturned claim keeps its ledger entry, so the item is refused as unverifiable.
            inFlight.release(ticket);
            throw ex;
        }
    }

    /**
     * One attempt to give back an undelivered stamp claim (async context, or the calling thread while the
     * plugin disables). Success, including finding the claim already gone, ends its ledger entry. A storage
     * failure keeps the entry and schedules the next attempt after the next delay in
     * {@link #CLAIM_RELEASE_RETRY_DELAYS}; the retry stays tracked until it runs, so
     * {@link #settleForShutdown} makes the last attempt when the plugin disables first. When no delay is
     * left or no retry can be scheduled, the entry stays and a warning names the claim.
     */
    private void releaseClaim(UUID player, Voucher voucher, Claim claim, InFlightGuard.Ticket owner,
                              int failedAttempts) {
        if (dupeDetector.release(claim.uid(), player, claim.claimedAt())) {
            ledger.end(claim.uid(), owner);
            return;
        }
        if (failedAttempts < CLAIM_RELEASE_RETRY_DELAYS.size()) {
            Duration delay = CLAIM_RELEASE_RETRY_DELAYS.get(failedAttempts);
            PendingSettlements.Entry retry = claimRetries.track(
                () -> releaseClaimAtShutdown(player, voucher, claim, owner));
            try {
                scheduler.delayedAsync(() -> {
                    if (retry.start()) {
                        releaseClaim(player, voucher, claim, owner, failedAttempts + 1);
                    }
                }, delay);
                return;
            } catch (RuntimeException ex) {
                // Scheduling fails while the plugin disables.
                if (!retry.start()) {
                    return;
                }
            }
        }
        logger.warn("Could not release the anti-dupe claim of voucher '{}' (uid {}) for player {} after {} "
                + "attempt(s). This server refuses that item as unverifiable until it restarts, and "
                + "afterwards it counts as already redeemed unless that uid's row is deleted from "
                + "provouchers_used_vouchers.",
            voucher.id(), claim.uid(), player, failedAttempts + 1);
    }

    /**
     * The last attempt at a stamp claim give-back whose retry was still waiting when the plugin disabled,
     * on the disabling thread. Success ends the claim's ledger entry; a failure leaves the claim in storage
     * and logs a warning naming it.
     */
    private void releaseClaimAtShutdown(UUID player, Voucher voucher, Claim claim, InFlightGuard.Ticket owner) {
        if (dupeDetector.release(claim.uid(), player, claim.claimedAt())) {
            ledger.end(claim.uid(), owner);
            return;
        }
        logger.warn("Could not release the anti-dupe claim of voucher '{}' (uid {}) for player {}, claimed at "
                + "{} (epoch millis), before shutdown. The claim row remains, so after a restart the item counts "
                + "as already redeemed unless that row is deleted from provouchers_used_vouchers.",
            voucher.id(), claim.uid(), player, claim.claimedAt());
    }

    /**
     * Settles the redeems still pending when the plugin disables. Call it from {@code onDisable}, once the
     * plugin is no longer enabled and before storage closes. Stops admitting verifications and waits up to
     * {@code wait} for the running ones, which give back what they hold. Then, on the calling thread, gives
     * back every verified redeem whose hop never ran and makes a last attempt at every claim give-back
     * still waiting to retry. Logs only when something was settled or a verification was still running.
     */
    public void settleForShutdown(Duration wait) {
        int running = verifications.close(wait);
        int gaveBack = handOffs.settleAll(failure -> {
            logger.warn("Could not give back an undelivered redeem during shutdown", failure);
            ErrorReports.report("shutdown.give-back", failure);
        });
        int retried = claimRetries.settleAll(failure -> {
            logger.warn("Could not retry a stamp claim give-back during shutdown", failure);
            ErrorReports.report("shutdown.claim-retry", failure);
        });
        if (running > 0) {
            logger.warn("Gave back {} undelivered redeem(s) and retried {} stamp claim give-back(s) during "
                    + "shutdown, but {} redeem verification(s) were still running after {} ms. Each gives back "
                    + "what it holds when it finishes, which fails once storage has closed.",
                gaveBack, retried, running, wait.toMillis());
        } else if (gaveBack > 0 || retried > 0) {
            logger.info("Gave back {} undelivered redeem(s) and retried {} stamp claim give-back(s) during "
                + "shutdown.", gaveBack, retried);
        }
    }

    /**
     * Uses reserved for an item redeem, and the denial message key for any shortfall ({@code null} when
     * every requested use fit). The reservation is atomic in storage, taken before anything is granted,
     * so concurrent redeems (on this server or another sharing the database) cannot exceed a cap.
     */
    private record Reservation(int reserved, @Nullable String denialKey) {
    }

    /**
     * Reserves up to {@code requested} uses of a limited voucher (async context). A shortfall carries
     * {@code redeem.use-limit} when the player's own cap ran out, else {@code redeem.global-limit}; a
     * storage failure reserves nothing and carries {@code redeem.verify-failed}.
     */
    private Reservation reserveVoucherUses(UUID player, Voucher voucher, int requested) {
        try {
            UseReservation result = storage.reserveUses(voucher.useKey(), player, requested,
                voucher.hasPerPlayerLimit() ? voucher.usesPerPlayer() : VoucherStorage.UNCAPPED,
                voucher.hasGlobalLimit() ? voucher.maxUses() : VoucherStorage.UNCAPPED);
            String denialKey = switch (result.limit()) {
                case NONE -> null;
                case PER_PLAYER -> "redeem.use-limit";
                case GLOBAL -> "redeem.global-limit";
            };
            return new Reservation(result.reserved(), denialKey);
        } catch (SQLException | RuntimeException ex) {
            ErrorReports.report("redeem.reserve", ex);
            return new Reservation(0, "redeem.verify-failed");
        }
    }

    /** Gives back reserved uses (async context). Best-effort: when storage fails, the uses stay counted. */
    private void releaseUses(String key, UUID player, int count) {
        if (count <= 0) {
            return;
        }
        try {
            storage.releaseUses(key, player, count);
        } catch (SQLException | RuntimeException ex) {
            ErrorReports.report("redeem.release-uses", ex);
        }
    }

    /**
     * The synchronous gates a held voucher must pass: game mode, cooldown, conditions, two-step
     * confirmation (skipped when {@code confirmed}), and the cancellable pre-redeem event. Replies to the
     * player on failure.
     */
    private boolean voucherPreChecks(Player player, Voucher voucher, EquipmentSlot hand, boolean sneaking,
                                     boolean confirmed) {
        if (!gameModeAllowed(player)) {
            send(player, messages.get(player, "redeem.wrong-gamemode"));
            return false;
        }
        if (!player.hasPermission("provouchers.bypass.cooldown")) {
            if (voucher.cooldownSeconds() > 0 && !cooldowns.ensureLoaded(player.getUniqueId())) {
                // Refused until the player's stored cooldowns have loaded, since memory could miss one.
                send(player, messages.get(player, "redeem.verify-failed"));
                return false;
            }
            if (cooldowns.isOnCooldown(player.getUniqueId(), voucher.id())) {
                long seconds = cooldowns.remaining(player.getUniqueId(), voucher.id()).toSeconds();
                send(player, messages.get(player, "redeem.cooldown", "seconds", Math.max(1, seconds)));
                return false;
            }
        }
        ConditionResult conditionResult = evaluate(voucher.conditionMaps(), player);
        if (!conditionResult.getPassed()) {
            counters.recordConditionDenial();
            replyFailure(player, conditionResult);
            return false;
        }
        if (voucher.twoStep() && !confirmed) {
            OptionalLong prompt = confirmations.click(player.getUniqueId(), voucher.id());
            if (prompt.isPresent()) {
                if (settings.get().guiConfirm()) {
                    openConfirmMenu(player, voucher, hand, sneaking, prompt.getAsLong());
                } else {
                    send(player, confirmMessage(player, voucher));
                }
                return false;
            }
        }
        return new VoucherPreRedeemEvent(player, voucher).callEvent();
    }

    /**
     * Opens the two-step confirm menu for the prompt {@code token}, unless a click used the prompt up or a newer
     * one replaced it while the menu was being built. The prompt's window starts again as the menu opens, Redeem
     * redeems the held voucher under that prompt, and Cancel clears it.
     */
    private void openConfirmMenu(Player player, Voucher voucher, EquipmentSlot hand, boolean sneaking, long token) {
        UUID playerId = player.getUniqueId();
        confirmGui.open(player, voucher,
            () -> confirmations.restart(playerId, token),
            () -> scheduler.entity(player,
                () -> redeemHeldVoucher(player, hand, sneaking, OptionalLong.of(token))),
            () -> confirmations.cancel(playerId, token));
    }

    /** The two-step confirmation prompt: the voucher's own message if set, else the locale default. */
    private String confirmMessage(Player player, Voucher voucher) {
        long seconds = confirmations.windowSeconds();
        return voucher.confirmMessage() != null
            ? messages.format(player, voucher.confirmMessage(), "voucher", voucher.id(), "seconds", seconds)
            : messages.get(player, "redeem.confirm", "voucher", voucher.id(), "seconds", seconds);
    }

    /**
     * Commits a successful voucher redemption: applies the cooldown, grants the
     * rewards, records the metric, and fires {@link VoucherRedeemEvent}. The
     * {@code uid} is the redeemed item's unique id, or {@code null} for a stackable
     * voucher.
     */
    private void completeVoucherRedeem(Player player, Voucher voucher, @Nullable String uid, boolean quiet) {
        if (voucher.cooldownSeconds() > 0) {
            long effective = (long) Math.ceil(
                voucher.cooldownSeconds() * cooldownTiers.multiplier(player::hasPermission));
            if (effective > 0) {
                cooldowns.apply(player.getUniqueId(), voucher.id(), effective);
            }
        }
        grantRewards(player, voucher, uid, null, quiet);
    }

    /**
     * Grants the rewards, plays the effects unless {@code quiet}, records the metric, and fires
     * {@link VoucherRedeemEvent}. Applies no cooldown or use limit.
     */
    private void grantRewards(Player player, Voucher voucher, @Nullable String uid, @Nullable String arg,
                              boolean quiet) {
        String source = "voucher '" + voucher.id() + "'";
        grant(player, source, voucher.rewards(), voucher.randomRewards(), arg, quiet, voucher.refs());
        if (!quiet) {
            playEffects(player, source, voucher.effects());
        }
        counters.recordVoucherRedemption();
        new VoucherRedeemEvent(player, voucher, uid).callEvent();
    }

    /**
     * Whether {@code player} may claim a virtual copy of {@code voucher} now: it must be enabled and
     * redeemable, its conditions must pass, and the pre-redeem event must not be cancelled. Replies to
     * the player on failure. A claim applies no cooldown, game mode, two-step, or use limit.
     */
    public boolean canClaim(Player player, Voucher voucher) {
        if (voucher.unredeemable()) {
            send(player, messages.get(player, "redeem.unredeemable"));
            return false;
        }
        if (!voucher.enabled()) {
            send(player, messages.get(player, "redeem.disabled"));
            return false;
        }
        ConditionResult conditionResult = evaluate(voucher.conditionMaps(), player);
        if (!conditionResult.getPassed()) {
            counters.recordConditionDenial();
            replyFailure(player, conditionResult);
            return false;
        }
        return new VoucherPreRedeemEvent(player, voucher).callEvent();
    }

    /**
     * Grants {@code amount} virtual copies of {@code voucher}, with effects and messages on the first only. The
     * copies are recorded as claimed before granting starts, because their Stash rows are consumed once it does,
     * so a grant that throws partway still counts all of them.
     */
    public void grantClaim(Player player, Voucher voucher, int amount, @Nullable String arg) {
        counters.recordStashClaim(amount);
        for (int i = 0; i < amount; i++) {
            grantRewards(player, voucher, null, arg, i > 0);
        }
    }

    /**
     * Plays the voucher's or code's optional redeem effects (sound, firework) to the player. Never
     * throws: a failing effect, such as an invalid sound key, is logged against {@code source}.
     */
    private void playEffects(Player player, String source, @Nullable VoucherEffects effects) {
        if (effects == null) {
            return;
        }
        try {
            if (effects.sound() != null && !effects.sound().isBlank()) {
                Sounds.play(player, effects.sound());
            }
            if (effects.firework() != null) {
                spawnFirework(player, effects.firework());
            }
        } catch (RuntimeException ex) {
            logger.warn("Redeem effects of {} failed: {}", source, ex.getMessage());
        }
    }

    /** Spawns the redeem firework at the player, tagged so its damage is cancelled. */
    private void spawnFirework(Player player, FireworkSpec spec) {
        Firework firework = player.getWorld().spawn(player.getLocation(), Firework.class, fw -> {
            FireworkMeta meta = fw.getFireworkMeta();
            FireworkEffect.Builder effect = FireworkEffect.builder()
                .with(spec.type())
                .withColor(spec.colors());
            if (!spec.fade().isEmpty()) {
                effect.withFade(spec.fade());
            }
            meta.addEffect(effect.build());
            meta.setPower(spec.power());
            fw.setFireworkMeta(meta);
            fw.getPersistentDataContainer().set(FireworkGuardListener.EFFECT_FIREWORK,
                PersistentDataType.BYTE, (byte) 1);
        });
        if (spec.power() <= 0) {
            firework.detonate();
        }
    }

    /**
     * Handles a stamped voucher the anti-dupe check refused. A duplicate is reported, then removed (or
     * marked with the warning lore) wherever it now is in the inventory; an unverifiable item is left
     * untouched. A duplicate counts toward {@code dupes_blocked} the first time it is refused, and while
     * {@code anti-dupe.notify.enabled} is on, staff are alerted each time a player presents it until an alert
     * about that player reaches a staff member.
     */
    private void handleRejectedItem(Player player, PlayerInventory inventory, int preferredSlot, Voucher voucher,
                                    @Nullable String uid, Predicate<ItemStack> sameItem, StampStatus status) {
        if (status != StampStatus.DUPLICATE) {
            send(player, messages.get(player, "redeem.verify-failed"));
            return;
        }
        if (uid == null || duplicates.firstCount(uid)) {
            counters.recordDuplicateBlocked();
        }
        send(player, messages.get(player, "redeem.already-redeemed"));
        UUID playerId = player.getUniqueId();
        if (settings.get().notifyEnabled() && (uid == null || duplicates.alertDue(uid, playerId))) {
            boolean heard = alertStaff("staff.duplicate-alert", "player", player.getName(), "voucher", voucher.id(),
                "world", player.getWorld().getName());
            if (heard && uid != null) {
                duplicates.alerted(uid, playerId);
            }
        }
        int slot = locate(inventory, preferredSlot, sameItem);
        if (slot < 0) {
            return;
        }
        if (settings.get().removeOnDiscovery()) {
            take(inventory, slot, 1);
        } else {
            ItemStack duplicate = inventory.getItem(slot);
            applyWarningLore(duplicate);
            inventory.setItem(slot, duplicate);
        }
    }

    /** Appends the duplicate warning lore to a rejected item, once, if enabled. */
    private void applyWarningLore(ItemStack item) {
        if (!settings.get().warningEnabled()) {
            return;
        }
        item.editMeta(meta -> {
            if (stamp.isWarned(meta)) {
                return;
            }
            List<Component> lore = meta.lore();
            List<Component> updated = lore != null ? new ArrayList<>(lore) : new ArrayList<>();
            updated.add(text.render(settings.get().warningText()).decoration(TextDecoration.ITALIC, false));
            meta.lore(updated);
            stamp.setWarned(meta);
        });
    }

    /**
     * Attempts to redeem a typeable code by its literal input and optional argument.
     *
     * @param selfSent whether the player sent the command, outside a {@code player-command:} reward line; only such
     *     an attempt is charged to the rate limit and to the unknown-code limit. One the unknown-code limit holds
     *     only answers {@code code.too-many-unknown}, and one the rate limit refuses only answers
     *     {@code redeem.too-fast}.
     */
    public void redeemCode(Player player, String input, @Nullable String argument, boolean selfSent) {
        RedeemLimits limits = settings.get().limits();
        boolean guessBypass = !selfSent || player.hasPermission(BYPASS_CODE_GUESSING);
        if (selfSent) {
            RedeemLimiter.CodeCheck check = limiter.beforeCode(player.getUniqueId(), limits,
                player.hasPermission(BYPASS_RATE_LIMIT), guessBypass);
            if (check.gate() == RedeemLimiter.Gate.WAIT) {
                send(player, messages.get(player, "code.too-many-unknown",
                    "time", Durations.countdown(check.timeLeft())));
                return;
            }
            if (check.gate() == RedeemLimiter.Gate.TOO_FAST) {
                counters.recordRateLimited();
                send(player, messages.get(player, "redeem.too-fast"));
                return;
            }
        }
        VoucherCode code = registry.findCode(input);
        if (code == null) {
            send(player, messages.get(player, "code.unknown"));
            if (!guessBypass) {
                recordUnknownCode(player, limits);
            }
            return;
        }
        if (!code.enabled()) {
            send(player, messages.get(player, "code.disabled"));
            return;
        }
        Instant now = Instant.now();
        if (Expiry.isExpired(Expiry.resolve(code.expiry(), now), now)) {
            send(player, messages.get(player, "code.expired"));
            return;
        }
        Instant codeActiveFrom = Expiry.resolveStart(code.activeFrom());
        if (codeActiveFrom != null && now.isBefore(codeActiveFrom)) {
            send(player, messages.get(player, "code.not-yet-active"));
            return;
        }
        String typed = argument == null || argument.isBlank() ? null : argument.strip();
        String argumentDenial = argumentDenial(code, typed);
        if (argumentDenial != null) {
            send(player, messages.get(player, argumentDenial));
            return;
        }
        if (!gameModeAllowed(player)) {
            send(player, messages.get(player, "code.wrong-gamemode"));
            return;
        }
        ConditionResult conditionResult = evaluate(code.conditionMaps(), player);
        if (!conditionResult.getPassed()) {
            counters.recordConditionDenial();
            replyFailure(player, conditionResult);
            return;
        }
        if (!new VoucherCodePreRedeemEvent(player, code, typed).callEvent()) {
            return;
        }
        UUID playerId = player.getUniqueId();
        scheduler.async(() -> {
            if (!verifications.enter()) {
                return;   // the plugin is disabling and storage is about to close
            }
            try {
                String denialKey;
                try {
                    // One atomic reservation against both caps, so two players cannot share the last use.
                    UseReservation reservation = storage.reserveUses(code.code(), playerId, 1,
                        code.usesPerPlayer(), code.hasGlobalLimit() ? code.maxUses() : VoucherStorage.UNCAPPED);
                    denialKey = reservation.reserved() > 0 ? null
                        : reservation.limit() == UseLimit.PER_PLAYER ? "code.already-redeemed"
                        : "code.global-limit";
                } catch (SQLException | RuntimeException ex) {
                    ErrorReports.report("code.reserve", ex);
                    denialKey = "code.verify-failed";
                }
                if (denialKey != null) {
                    String denial = denialKey;
                    scheduler.entity(player, () -> send(player, messages.get(player, denial)));
                    return;
                }
                String source = "code '" + code.code() + "'";
                handOff(player, () -> {
                    grant(player, source, code.rewards(), code.randomRewards(), typed, false, code.refs());
                    playEffects(player, source, code.effects());
                    counters.recordCodeRedemption();
                    new VoucherCodeRedeemEvent(player, code, typed).callEvent();
                    send(player, messages.get(player, "code.redeemed"));
                }, () -> scheduler.asyncOrRun(() -> releaseUses(code.code(), playerId, 1)));
            } finally {
                verifications.exit();
            }
        });
    }

    /**
     * Charges an unknown code to the player's unknown-code budget. When that leaves a wait, the player is told the
     * time left; when it is the first code in its run to empty the budget, it is also counted, logged once and,
     * while {@code redeem.code-guessing.notify-staff} is on, sent to staff. The typed code is never logged.
     */
    private void recordUnknownCode(Player player, RedeemLimits limits) {
        RedeemLimiter.UnknownCode recorded = limiter.unknownCode(player.getUniqueId(), limits);
        if (!recorded.timeLeft().isPositive()) {
            return;
        }
        String time = Durations.countdown(recorded.timeLeft());
        send(player, messages.get(player, "code.too-many-unknown", "time", time));
        if (!recorded.limitReached()) {
            return;
        }
        counters.recordCodeLimitReached();
        String per = Durations.countdown(limits.per());
        logger.info("{} reached the limit of {} unknown codes per {} on /voucher redeem and must wait {}.",
            player.getName(), limits.unknownCodes(), per, time);
        if (limits.notifyStaff()) {
            alertStaff("staff.code-guessing", "player", player.getName(), "count", limits.unknownCodes(),
                "per", per, "time", time);
        }
    }

    /**
     * The message key that refuses {@code typed}, the argument a player typed after {@code code} with surrounding
     * whitespace removed and {@code null} for none, or {@code null} when the code takes it. A code with
     * {@code has-argument: true} needs an argument, and one its rewards can take; any other code takes none.
     */
    static @Nullable String argumentDenial(VoucherCode code, @Nullable String typed) {
        if (!code.hasArgument()) {
            return typed == null ? null : "code.argument-not-accepted";
        }
        if (typed == null) {
            return "code.argument-required";
        }
        return RewardExecutor.acceptsArgument(typed, code.rewards(), code.randomRewards(), code.discordWebhooks())
            ? null : "code.invalid-argument";
    }

    private void grant(Player player, String source, List<RewardLine> always, List<RewardSet> random,
                       @Nullable String argument, boolean quiet, RewardRefs refs) {
        ThreadLocalRandom rng = ThreadLocalRandom.current();
        List<RewardLine> gathered = RewardSelection.gather(always, random, rng);
        int chanced = (int) gathered.stream().filter(RewardLine::hasChance).count();
        if (chanced > 0) {
            counters.recordChanceRolls(chanced);
        }
        List<RewardLine> granted = RewardSelection.roll(gathered, rng);
        for (RewardLine line : granted) {
            counters.recordRewardGranted(line.type());
        }
        rewardExecutor.execute(player, source, granted, argument, quiet, refs);
    }

    private ConditionResult evaluate(List<java.util.Map<String, Object>> conditionMaps, Player player) {
        if (conditionMaps.isEmpty()) {
            return ConditionResult.pass();
        }
        List<Condition> built = conditions.buildFromMaps(conditionMaps);
        return Conditions.testAll(built, ConditionContext.of(player, messages));
    }

    private void consumeOne(Player player, EquipmentSlot hand, ItemStack inHand) {
        int amount = inHand.getAmount();
        if (amount <= 1) {
            player.getInventory().setItem(hand, null);
        } else {
            inHand.setAmount(amount - 1);
            player.getInventory().setItem(hand, inHand);
        }
    }

    /** The raw inventory index of {@code hand}'s slot. */
    private static int handSlot(PlayerInventory inventory, EquipmentSlot hand) {
        return hand == EquipmentSlot.OFF_HAND ? OFF_HAND_SLOT : inventory.getHeldItemSlot();
    }

    /**
     * The inventory index of a stack that {@code matches}, checking {@code preferredSlot} first and then
     * every slot, or {@code -1} when no slot holds one.
     */
    private static int locate(PlayerInventory inventory, int preferredSlot, Predicate<ItemStack> matches) {
        if (holdsMatch(inventory, preferredSlot, matches)) {
            return preferredSlot;
        }
        for (int slot = 0; slot < inventory.getSize(); slot++) {
            if (slot != preferredSlot && holdsMatch(inventory, slot, matches)) {
                return slot;
            }
        }
        return -1;
    }

    private static boolean holdsMatch(PlayerInventory inventory, int slot, Predicate<ItemStack> matches) {
        ItemStack item = inventory.getItem(slot);
        return item != null && !item.getType().isAir() && matches.test(item);
    }

    /** Removes {@code amount} items from the stack in {@code slot}, emptying the slot when none remain. */
    private static void take(PlayerInventory inventory, int slot, int amount) {
        ItemStack stack = inventory.getItem(slot);
        if (stack == null) {
            return;
        }
        if (stack.getAmount() <= amount) {
            inventory.setItem(slot, null);
        } else {
            stack.setAmount(stack.getAmount() - amount);
            inventory.setItem(slot, stack);
        }
    }

    /**
     * Redeems every item in a stack at once. Only reached for batch-open vouchers,
     * which are validated to be stackable (no per-item id) with no cooldown. With use
     * limits configured, as many uses as the limits allow are reserved first and the
     * stack is left in the hand until the reservation is back on the player's thread.
     */
    private void openWholeStack(Player player, EquipmentSlot hand, ItemStack inHand, Voucher voucher) {
        int count = inHand.getAmount();
        if (!voucher.hasUseLimits()) {
            player.getInventory().setItem(hand, null);
            redeemBatch(player, voucher, count);
            return;
        }
        InFlightGuard.Ticket ticket = inFlight.acquire(player.getUniqueId(), voucher.id());
        if (ticket == null) {
            return;
        }
        int slot = handSlot(player.getInventory(), hand);
        ItemStack original = inHand.asOne();
        UUID playerId = player.getUniqueId();
        try {
            scheduler.async(() -> {
                if (!verifications.enter()) {
                    // The plugin is disabling and storage is about to close.
                    inFlight.release(ticket);
                    return;
                }
                try {
                    Reservation reservation = reserveVoucherUses(playerId, voucher, count);
                    handOff(player,
                        () -> openReserved(player, slot, voucher, original, reservation, ticket),
                        () -> abandon(playerId, voucher, null, reservation.reserved(), ticket));
                } finally {
                    verifications.exit();
                }
            });
        } catch (RuntimeException ex) {
            inFlight.release(ticket);
            throw ex;
        }
    }

    /**
     * The player-thread half of a limited batch open: redeems as many reserved uses as the matching stack
     * still in the redeeming hand's slot covers, taking exactly that many items, gives back any reserved
     * use left over, and replies to a shortfall. Items the limits did not cover stay in the stack.
     *
     * <p>A reserved use counts as unused until its item is taken. The unused ones are given back, and the
     * guard released, in a finally, so a failing reward or reply cannot leak them.
     */
    private void openReserved(Player player, int slot, Voucher voucher, ItemStack original,
                              Reservation reservation, InFlightGuard.Ticket ticket) {
        int unused = reservation.reserved();
        try {
            PlayerInventory inventory = player.getInventory();
            // Re-read: the stack may have been moved, split, or topped up since the click.
            ItemStack held = inventory.getItem(slot);
            int present = held != null && held.isSimilar(original) ? held.getAmount() : 0;
            int opened = Math.min(reservation.reserved(), present);
            if (opened > 0) {
                take(inventory, slot, opened);
                unused -= opened;
                redeemBatch(player, voucher, opened);
            }
            if (reservation.denialKey() != null) {
                send(player, messages.get(player, reservation.denialKey()));
            } else if (opened == 0) {
                send(player, messages.get(player, "redeem.verify-failed"));
            }
        } finally {
            abandon(player.getUniqueId(), voucher, null, unused, ticket);
        }
    }

    private void redeemBatch(Player player, Voucher voucher, int count) {
        for (int i = 0; i < count; i++) {
            completeVoucherRedeem(player, voucher, null, settings.get().batchQuiet());
        }
        send(player, messages.get(player, "redeem.opened", "count", count, "voucher", voucher.id()));
    }

    /**
     * Sends the message {@code key} to every online player with {@code provouchers.notify}.
     *
     * @return whether at least one player received it
     */
    private boolean alertStaff(String key, Object... placeholders) {
        boolean heard = false;
        for (Player online : Bukkit.getOnlinePlayers()) {
            if (online.hasPermission("provouchers.notify")) {
                online.sendMessage(text.render(messages.get(online, key, placeholders), online));
                heard = true;
            }
        }
        return heard;
    }

    private boolean ownsVoucher(Player player, ItemMeta meta) {
        if (player.hasPermission("provouchers.bypass.owner")) {
            return true;
        }
        String owner = stamp.owner(meta);
        return owner == null || owner.equals(player.getUniqueId().toString());
    }

    private static boolean gameModeAllowed(Player player) {
        if (player.hasPermission("provouchers.bypass.gamemode")) {
            return true;
        }
        GameMode mode = player.getGameMode();
        return mode == GameMode.SURVIVAL || mode == GameMode.ADVENTURE;
    }

    @Nullable
    private String readUid(ItemStack item) {
        ItemMeta meta = item.getItemMeta();
        return meta == null ? null : stamp.uid(meta);
    }

    private void replyFailure(Player player, ConditionResult result) {
        Component message = result.getMessage();
        if (message != null) {
            player.sendMessage(message);
        } else {
            send(player, messages.get(player, "redeem.requirements-not-met"));
        }
    }

    private void send(Player player, String miniMessage) {
        text.send(player, miniMessage);
    }
}

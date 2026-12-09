package so.alaz.provouchers.give;

import net.kyori.adventure.text.logger.slf4j.ComponentLogger;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.jetbrains.annotations.Nullable;
import so.alaz.provouchers.metrics.ErrorReports;
import so.alaz.provouchers.stash.StashService;
import so.alaz.provouchers.stash.StashSource;
import so.alaz.provouchers.voucher.Voucher;
import so.alaz.provouchers.voucher.VoucherItemFactory;
import so.alaz.provouchers.platform.Items;
import so.alaz.provouchers.platform.PendingSettlements;
import so.alaz.provouchers.platform.Scheduler;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicReferenceArray;
import java.util.function.BooleanSupplier;
import java.util.stream.Collectors;

/**
 * Builds and hands out voucher items for the command, the public API service, and the preview GUI, and
 * delivers items a caller built itself through {@link #deliverNow}. Overflow that does not fit the
 * inventory drops at the player's feet as {@link Items#drop} does, or is queued in the Stash as virtual
 * vouchers when {@link #overflowPolicy} routes it there.
 *
 * <p>A target who logs out before the items reach them gets the whole amount queued in their Stash
 * whenever the Stash is enabled, whatever the overflow policy. With the Stash disabled, the undelivered
 * amount is logged.
 */
public final class VoucherGiveService {

    /**
     * Some copies of one voucher for one give.
     *
     * @param amount the copies, at least 1
     */
    public record Grant(Voucher voucher, int amount) {
    }

    /** Builds the items of one grant; the future may complete on another thread. */
    @FunctionalInterface
    interface ItemSource {
        CompletableFuture<List<ItemStack>> create(Voucher voucher, int amount, Player target);
    }

    /** Queues virtual vouchers in a player's Stash. */
    @FunctionalInterface
    interface StashSink {
        void stash(UUID player, String voucherId, int amount, StashSource source);
    }

    /** A grant with its built items. */
    private record Built(Grant grant, List<ItemStack> items) {
    }

    private final ItemSource items;
    private final Scheduler scheduler;
    private final ComponentLogger logger;
    /** Gives with a grant built or still building that have neither been delivered nor handled as undelivered. */
    private final PendingSettlements deliveries = new PendingSettlements();
    @Nullable private StashSink stash;
    private BooleanSupplier overflowToStash = () -> false;

    public VoucherGiveService(VoucherItemFactory factory, Scheduler scheduler, ComponentLogger logger) {
        this(factory::createItems, scheduler, logger);
    }

    VoucherGiveService(ItemSource items, Scheduler scheduler, ComponentLogger logger) {
        this.items = items;
        this.scheduler = scheduler;
        this.logger = logger;
    }

    /**
     * Configures overflow: {@code stashService} receives the leftovers when {@code overflowToStash}
     * reports {@code true} at delivery time. The supplier is read at most once per give, at its first leftover.
     */
    public void overflowPolicy(StashService stashService, BooleanSupplier overflowToStash) {
        overflowPolicy((player, voucherId, amount, source) ->
            stashService.stash(player, voucherId, amount, null, source), overflowToStash);
    }

    void overflowPolicy(StashSink stash, BooleanSupplier overflowToStash) {
        this.stash = stash;
        this.overflowToStash = overflowToStash;
    }

    /**
     * Gives {@code amount} of {@code voucher} to {@code target}, stashing or dropping any overflow. If the
     * target logs out or the plugin disables first, the whole amount is stashed or logged; a give that
     * fails is logged too.
     */
    public void give(Player target, Voucher voucher, int amount) {
        give(target, List.of(new Grant(voucher, amount)));
    }

    /**
     * Gives every grant to {@code target} in one delivery: the grants go into the inventory in order, and each
     * one's overflow is stashed or dropped as {@link #give(Player, Voucher, int)} handles it. A grant whose items
     * fail to build before the give settles is logged and left out. If the target logs out or the plugin disables
     * first, every other grant is stashed or logged: a built one at the amount of its items, and one still building
     * when the plugin disables at the amount it asked for, whatever its build does afterwards.
     */
    public void give(Player target, List<Grant> grants) {
        List<Grant> requested = List.copyOf(grants);
        if (requested.isEmpty()) {
            return;
        }
        // Per grant: null while building, the built items once built, empty once its build failed or the settlement
        // took it at its requested amount. Whichever of the build and the settlement sets a slot first owns it.
        AtomicReferenceArray<Optional<Built>> outcomes = new AtomicReferenceArray<>(requested.size());
        // Exactly one of the hop's two callbacks, the shutdown settlement, or a give with no grant built handles it.
        PendingSettlements.Entry pending = deliveries.track(() ->
            undelivered(target, undeliveredGrants(requested, outcomes), "the plugin disabled before delivery"));
        List<CompletableFuture<Built>> building = new ArrayList<>(requested.size());
        for (int i = 0; i < requested.size(); i++) {
            Grant grant = requested.get(i);
            int index = i;
            CompletableFuture<List<ItemStack>> built;
            try {
                built = items.create(grant.voucher(), grant.amount(), target);
            } catch (Throwable ex) {
                built = CompletableFuture.failedFuture(ex);
            }
            building.add(built.handle((stacks, error) -> {
                if (error != null) {
                    if (outcomes.compareAndSet(index, null, Optional.empty())) {
                        logger.warn("Failed to give {} to {}", describe(List.of(grant)), target.getName(), error);
                    } else {
                        logger.warn("Building {} for {} failed after shutdown settled the give",
                            describe(List.of(grant)), target.getName(), error);
                    }
                    return null;
                }
                Built result = new Built(grant, stacks);
                return outcomes.compareAndSet(index, null, Optional.of(result)) ? result : null;
            }));
        }
        CompletableFuture.allOf(building.toArray(CompletableFuture[]::new))
            .thenRun(() -> {
                List<Built> ready = new ArrayList<>(building.size());
                for (CompletableFuture<Built> future : building) {
                    Built built = future.join();
                    if (built != null) {
                        ready.add(built);
                    }
                }
                if (ready.isEmpty()) {
                    pending.start();
                    return;
                }
                scheduler.entity(target,
                    () -> {
                        if (pending.start()) {
                            deliver(target, ready);
                        }
                    },
                    () -> {
                        if (pending.start()) {
                            // Runs inline when the target is gone or the plugin is disabled; undelivered has logged
                            // each grant it could not stash, so the failure is only reported here.
                            try {
                                undelivered(target, undeliveredGrants(requested, outcomes),
                                    "they logged out or the plugin disabled before delivery");
                            } catch (RuntimeException ex) {
                                ErrorReports.report("give.undelivered", ex);
                            }
                        }
                    });
            })
            .exceptionally(error -> {
                logger.warn("Failed to give {} to {}", describe(requested), target.getName(), error);
                return null;
            });
    }

    /**
     * Settles every give with a grant built or still building whose hop to the target never ran. Call it from
     * {@code onDisable}, once the plugin is no longer enabled and before the Stash settles and storage
     * closes. Each give is handled on the calling thread as if its target had logged out: queued in the
     * Stash when that is enabled, and otherwise logged.
     */
    public void settleForShutdown() {
        int settled = deliveries.settleAll(failure -> {
            logger.warn("Could not settle an undelivered give during shutdown", failure);
            ErrorReports.report("shutdown.give", failure);
        });
        if (settled > 0) {
            logger.info("Settled {} give(s) that had not reached their target during shutdown.", settled);
        }
    }

    /**
     * Adds {@code items}, already built for {@code voucher}, to {@code target}'s inventory at once, with no hop.
     * Whatever does not fit is stashed or dropped as {@link #give(Player, Voucher, int)} handles overflow. Must
     * run on the target's region thread.
     *
     * @throws RuntimeException when adding the items or handling what did not fit fails; items added before the
     *     failure stay in the inventory
     */
    public void deliverNow(Player target, Voucher voucher, List<ItemStack> items) {
        List<ItemStack> stacks = List.copyOf(items);
        deliver(target, List.of(new Built(new Grant(voucher, count(stacks)), stacks)));
    }

    /** Runs on the target's region thread. The overflow policy is read once, at the first leftover. */
    private void deliver(Player target, List<Built> ready) {
        StashSink sink = stash;
        Boolean toStash = null;
        RuntimeException failure = null;
        for (Built built : ready) {
            try {
                Map<Integer, ItemStack> leftovers =
                    target.getInventory().addItem(built.items().toArray(ItemStack[]::new));
                if (leftovers.isEmpty()) {
                    continue;
                }
                if (toStash == null) {
                    toStash = sink != null && overflowToStash.getAsBoolean();
                }
                if (toStash) {
                    sink.stash(target.getUniqueId(), built.grant().voucher().id(), count(leftovers.values()),
                        StashSource.OVERFLOW);
                } else {
                    for (ItemStack leftover : leftovers.values()) {
                        int notDropped = Items.drop(target, leftover);
                        if (notDropped > 0) {
                            logger.warn("{} of '{}' for {} did not fit and were not dropped: at most {} stacks drop "
                                + "at once", notDropped, built.grant().voucher().id(), target.getName(),
                                Items.MAX_DROPPED_STACKS);
                        }
                    }
                }
            } catch (RuntimeException ex) {
                failure = first(failure, ex);
            }
        }
        if (failure != null) {
            throw failure;
        }
    }

    /**
     * Runs instead of {@link #deliver} when the target logged out or the plugin disabled first. It may run
     * off the region thread, so it touches neither the world nor an inventory: the amount of each grant is
     * queued in the Stash when that is enabled, and otherwise logged with {@code reason}. A grant whose stash fails is
     * logged, the others are still stashed, and the first failure is rethrown.
     */
    private void undelivered(Player target, List<Grant> grants, String reason) {
        StashSink sink = stash;
        RuntimeException failure = null;
        for (Grant grant : grants) {
            int count = grant.amount();
            if (count < 1) {
                continue;
            }
            String voucherId = grant.voucher().id();
            try {
                if (sink != null) {
                    sink.stash(target.getUniqueId(), voucherId, count, StashSource.OFFLINE_GIVE);
                } else {
                    logger.warn("Could not give {}x voucher '{}' to {}: {} and the Stash is disabled",
                        count, voucherId, target.getName(), reason);
                }
            } catch (RuntimeException ex) {
                logger.warn("Could not stash {}x voucher '{}' for {}", count, voucherId, target.getName(), ex);
                failure = first(failure, ex);
            }
        }
        if (failure != null) {
            throw failure;
        }
    }

    /**
     * The grants of a give that did not reach its target: a built grant at the amount of its built items, a grant
     * still building at its requested amount, and none for a grant whose build failed. A grant still building is
     * claimed here, so its build no longer delivers it or reports it as a failed give.
     */
    private static List<Grant> undeliveredGrants(List<Grant> requested,
                                                 AtomicReferenceArray<Optional<Built>> outcomes) {
        List<Grant> grants = new ArrayList<>(requested.size());
        for (int i = 0; i < requested.size(); i++) {
            if (outcomes.compareAndSet(i, null, Optional.empty())) {
                grants.add(requested.get(i));
            } else {
                outcomes.get(i).ifPresent(built ->
                    grants.add(new Grant(built.grant().voucher(), count(built.items()))));
            }
        }
        return grants;
    }

    /** The total amount of {@code stacks}. */
    static int count(Iterable<ItemStack> stacks) {
        int count = 0;
        for (ItemStack stack : stacks) {
            count += stack.getAmount();
        }
        return count;
    }

    private static RuntimeException first(@Nullable RuntimeException earlier, RuntimeException next) {
        if (earlier == null) {
            return next;
        }
        earlier.addSuppressed(next);
        return earlier;
    }

    private static String describe(List<Grant> grants) {
        return grants.stream()
            .map(grant -> grant.amount() + "x voucher '" + grant.voucher().id() + "'")
            .collect(Collectors.joining(", "));
    }
}

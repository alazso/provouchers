package so.alaz.provouchers.shop;

import net.kyori.adventure.text.logger.slf4j.ComponentLogger;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.PlayerInventory;
import org.jetbrains.annotations.Nullable;
import so.alaz.provouchers.config.LiveSettings;
import so.alaz.provouchers.give.VoucherGiveService;
import so.alaz.provouchers.hook.EconomyHook;
import so.alaz.provouchers.hook.HookRegistry;
import so.alaz.provouchers.locale.Messages;
import so.alaz.provouchers.metrics.ErrorReports;
import so.alaz.provouchers.metrics.MetricCounters;
import so.alaz.provouchers.platform.InventoryFit;
import so.alaz.provouchers.platform.Scheduler;
import so.alaz.provouchers.platform.Text;
import so.alaz.provouchers.redeem.InFlightGuard;
import so.alaz.provouchers.util.Expiry;
import so.alaz.provouchers.voucher.Voucher;
import so.alaz.provouchers.voucher.VoucherItemFactory;
import so.alaz.provouchers.voucher.VoucherRegistry;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.function.Function;
import java.util.function.Supplier;

/**
 * Sells vouchers through the server economy at the prices of {@code shop.listings}.
 *
 * <p>A purchase is settled in one task on the buyer's region thread: the listing and its voucher are checked again,
 * the price must still round to the charge the menu showed, the items must fit the inventory, the economy must
 * confirm the balance and then the withdrawal, and only then are the items added. A delivery that fails after the
 * payment is refunded. A withdrawal that throws is neither refunded nor retried, since whether money moved is unknown.
 * Every economy call runs on the buyer's region thread.
 *
 * <p>Each player has one purchase in progress at a time. Purchases, refunds and unknown outcomes are logged.
 */
public final class ShopService {

    /** The guard key of a purchase; one per player, whatever the listing. */
    private static final String GUARD_KEY = "shop";

    /** How long a purchase holds the guard when it is never released. */
    private static final long GUARD_SECONDS = 30;

    /** The storage slots of a player inventory, as {@code PlayerInventory.getStorageContents} returns them. */
    static final int STORAGE_SLOTS = 36;

    /** Builds the items of one purchase; the future may complete on another thread. */
    @FunctionalInterface
    interface ItemSource {
        CompletableFuture<List<ItemStack>> create(Voucher voucher, int amount, Player buyer);
    }

    /** Whether built items fit an inventory. */
    enum Room {
        /** They fit it as it is. */
        FITS,
        /** They fit it once it is empty. */
        FULL,
        /** They do not fit it even empty. */
        NEVER
    }

    /** Whether items fit the buyer's inventory. Runs on the buyer's region thread. */
    @FunctionalInterface
    interface Fit {
        Room room(Player buyer, List<ItemStack> items);
    }

    /** Adds built items to the buyer's inventory at once. Runs on the buyer's region thread. */
    @FunctionalInterface
    interface Delivery {
        void deliver(Player buyer, Voucher voucher, List<ItemStack> items);
    }

    /** Sends the message under {@code key}, with placeholders as alternating name and value. */
    @FunctionalInterface
    interface Feedback {
        void send(Player player, String key, Object... placeholders);
    }

    /** Runs {@code task} on the player's region thread, or {@code retired} when it cannot run. */
    @FunctionalInterface
    interface Hop {
        void entity(Player player, Runnable task, Runnable retired);
    }

    /** One purchase from the click that confirmed it until it settles. */
    private record Purchase(Player buyer, ShopListing listing, Voucher voucher, BigDecimal shownCharge,
                            Runnable onBought, InFlightGuard.Ticket ticket) {
    }

    private final ItemSource items;
    private final Fit fit;
    private final Delivery delivery;
    /** The economy available now, or {@code null}; looked up on every call. */
    private final Supplier<EconomyHook> economies;
    private final Function<String, Optional<Voucher>> vouchers;
    private final Supplier<ShopSettings> settings;
    private final Runnable purchaseCounter;
    private final Feedback feedback;
    private final Hop hop;
    private final ComponentLogger logger;
    private final InFlightGuard inFlight = new InFlightGuard(GUARD_SECONDS);

    public ShopService(VoucherRegistry registry, HookRegistry hooks, VoucherItemFactory factory,
                       VoucherGiveService gives, Scheduler scheduler, Supplier<LiveSettings> settings,
                       MetricCounters counters, Text text, Messages messages, ComponentLogger logger) {
        this(factory::createItems, ShopService::room, gives::deliverNow, () -> hooks.get(EconomyHook.class),
            registry::getVoucher, () -> settings.get().shop(), counters::recordShopPurchase,
            (player, key, placeholders) -> text.send(player, messages.get(player, key, placeholders)),
            scheduler::entity, logger);
    }

    ShopService(ItemSource items, Fit fit, Delivery delivery, Supplier<EconomyHook> economies,
                Function<String, Optional<Voucher>> vouchers, Supplier<ShopSettings> settings,
                Runnable purchaseCounter, Feedback feedback, Hop hop, ComponentLogger logger) {
        this.items = items;
        this.fit = fit;
        this.delivery = delivery;
        this.economies = economies;
        this.vouchers = vouchers;
        this.settings = settings;
        this.purchaseCounter = purchaseCounter;
        this.feedback = feedback;
        this.hop = hop;
        this.logger = logger;
    }

    /**
     * Buys {@code confirmed} for {@code buyer} at {@code shownCharge}, the charge a menu showed for it next to
     * {@code shown}, and runs {@code onBought} on the buyer's region thread once the vouchers are delivered. Call it
     * on the buyer's region thread.
     *
     * <p>Does nothing while another purchase of the buyer is in progress. Otherwise the buyer is told why whenever
     * the purchase is refused or fails, and nothing is charged unless the vouchers fit the inventory.
     */
    public void buy(Player buyer, ShopListing confirmed, Voucher shown, BigDecimal shownCharge, Runnable onBought) {
        InFlightGuard.Ticket ticket = inFlight.acquire(buyer.getUniqueId(), GUARD_KEY);
        if (ticket == null) {
            return;
        }
        boolean handedOff = false;
        try {
            if (economies.get() == null) {
                feedback.send(buyer, "shop.no-economy");
                return;
            }
            if (!stillOffered(buyer, confirmed, shown)) {
                return;
            }
            Purchase purchase = new Purchase(buyer, confirmed, shown, shownCharge, onBought, ticket);
            CompletableFuture<List<ItemStack>> built;
            try {
                built = items.create(shown, confirmed.amount(), buyer);
            } catch (Throwable ex) {
                built = CompletableFuture.failedFuture(ex);
            }
            built.handle((stacks, error) -> {
                if (error != null) {
                    buildFailed(purchase, error);
                } else {
                    // Nothing is charged before settle runs, so a purchase that never reaches the buyer only frees
                    // the guard.
                    hop.entity(buyer, () -> settle(purchase, stacks), () -> inFlight.release(ticket));
                }
                return null;
            }).exceptionally(error -> {
                inFlight.release(ticket);
                logger.warn("Shop: the purchase of listing '{}' by {} failed", confirmed.key(), buyer.getName(),
                    error);
                return null;
            });
            handedOff = true;
        } finally {
            if (!handedOff) {
                inFlight.release(ticket);
            }
        }
    }

    /**
     * Whether {@code confirmed}, as a menu showed it next to {@code shown}, is still on sale to {@code buyer}
     * unchanged. Sends {@code shop.unavailable} when the listing is gone, its voucher is not loaded or not sellable,
     * or the buyer lacks its permission, and otherwise {@code shop.changed} when the listing or its voucher is no
     * longer equal to the one shown.
     */
    public boolean stillOffered(Player buyer, ShopListing confirmed, Voucher shown) {
        ShopListing live = settings.get().listing(confirmed.key()).orElse(null);
        Voucher voucher = live == null ? null : vouchers.apply(live.voucherId()).orElse(null);
        if (live == null || !shows(buyer, live, voucher, Instant.now())) {
            feedback.send(buyer, "shop.unavailable");
            return false;
        }
        if (!live.equals(confirmed) || !shown.equals(voucher)) {
            feedback.send(buyer, "shop.changed");
            return false;
        }
        return true;
    }

    /**
     * Whether {@code listing} is on sale to {@code viewer} at {@code now}: its voucher is loaded and
     * {@link #sellable}, and the viewer has the listing's permission when it has one.
     *
     * @param voucher the listing's voucher, or {@code null} when none with its id is loaded
     */
    public boolean shows(Player viewer, ShopListing listing, @Nullable Voucher voucher, Instant now) {
        if (voucher == null || !sellable(voucher, now)) {
            return false;
        }
        String permission = listing.permission();
        return permission == null || viewer.hasPermission(permission);
    }

    /**
     * Whether {@code voucher} can be sold at {@code now}: it is enabled and its expiry, read as an absolute moment, has
     * not passed. A relative expiry counts from the purchase and never stops a sale, nor does an {@code active-from}.
     */
    static boolean sellable(Voucher voucher, Instant now) {
        return voucher.enabled() && !Expiry.isExpired(Expiry.resolve(voucher.expiry(), now), now);
    }

    /**
     * Whether one purchase of {@code listing} gives more copies of a {@code stackable: false} {@code voucher}, one
     * storage slot per copy, than an empty player inventory holds. Copies of an item that does not stack can also
     * never fit; that shows only once the items are built.
     */
    static boolean neverFits(ShopListing listing, Voucher voucher) {
        return !voucher.stackable() && listing.amount() > STORAGE_SLOTS;
    }

    /**
     * The shop's state for {@code /voucher doctor}, as MiniMessage: the number of valid listings, the listings whose
     * voucher is not loaded, disabled or expired, the listings whose price rounds to zero at {@code economy}'s
     * scale, the listings of a {@code stackable: false} voucher that give more copies than an inventory holds, and a
     * note when no economy is available.
     *
     * @param economy the economy available now, or {@code null}
     */
    public static String status(ShopSettings settings, Function<String, Optional<Voucher>> vouchers,
                                @Nullable EconomyHook economy, Instant now) {
        List<String> notLoaded = new ArrayList<>();
        List<String> belowSmallest = new ArrayList<>();
        List<String> tooMany = new ArrayList<>();
        int scale = economy == null ? 0 : economy.scale();
        for (ShopListing listing : settings.listings()) {
            Voucher voucher = vouchers.apply(listing.voucherId()).orElse(null);
            if (voucher == null || !sellable(voucher, now)) {
                notLoaded.add(listing.key());
            } else if (neverFits(listing, voucher)) {
                tooMany.add(listing.key());
            }
            if (economy != null && ShopPrices.charge(listing.price(), scale) == null) {
                belowSmallest.add(listing.key());
            }
        }
        StringBuilder line = new StringBuilder("<white>").append(settings.listings().size()).append(" listing(s)");
        if (!notLoaded.isEmpty()) {
            line.append(" <yellow>(not loaded: ").append(String.join(", ", notLoaded)).append(')');
        }
        if (!belowSmallest.isEmpty()) {
            line.append(" <yellow>(below the economy's smallest amount: ").append(String.join(", ", belowSmallest))
                .append(')');
        }
        if (!tooMany.isEmpty()) {
            line.append(" <yellow>(more copies than an inventory holds: ").append(String.join(", ", tooMany))
                .append(')');
        }
        if (economy == null) {
            line.append(" <red>(no economy: purchases refused)");
        }
        return line.toString();
    }

    private static Room room(Player buyer, List<ItemStack> items) {
        PlayerInventory inventory = buyer.getInventory();
        return room(inventory.getStorageContents(), inventory.getMaxStackSize(), items);
    }

    /**
     * Whether {@code items} fit {@code storage}, added as {@link InventoryFit#fits} adds them, or would fit the same
     * number of empty slots, or never fit.
     */
    static Room room(@Nullable ItemStack[] storage, int inventoryMax, List<ItemStack> items) {
        if (InventoryFit.fits(storage, inventoryMax, items)) {
            return Room.FITS;
        }
        return InventoryFit.fits(new ItemStack[storage.length], inventoryMax, items) ? Room.FULL : Room.NEVER;
    }

    /** Runs on the thread that completed the build; nothing was charged. */
    private void buildFailed(Purchase purchase, Throwable error) {
        inFlight.release(purchase.ticket());
        Player buyer = purchase.buyer();
        logger.warn("Shop: building {}x '{}' (listing '{}') for {} failed, so nothing was charged",
            purchase.listing().amount(), purchase.voucher().id(), purchase.listing().key(), buyer.getName(), error);
        ErrorReports.report("shop.build", error);
        hop.entity(buyer, () -> feedback.send(buyer, "shop.unavailable"), () -> {
        });
    }

    /** Runs on the buyer's region thread. The fit check, the payment and the delivery share this one task. */
    private void settle(Purchase purchase, List<ItemStack> stacks) {
        try {
            charge(purchase, stacks);
        } finally {
            inFlight.release(purchase.ticket());
        }
    }

    private void charge(Purchase purchase, List<ItemStack> stacks) {
        Player buyer = purchase.buyer();
        ShopListing listing = purchase.listing();
        if (!stillOffered(buyer, listing, purchase.voucher())) {
            return;
        }
        EconomyHook economy = economies.get();
        if (economy == null) {
            feedback.send(buyer, "shop.no-economy");
            return;
        }
        int scale = economy.scale();
        BigDecimal charge = ShopPrices.charge(listing.price(), scale);
        if (charge == null) {
            logger.warn("Shop: listing '{}' costs {}, which an economy with {} decimal place(s) cannot charge, since "
                + "it rounds to zero or is too large to charge exactly; the purchase was refused",
                listing.key(), listing.price().toPlainString(), scale);
            feedback.send(buyer, "shop.unavailable");
            return;
        }
        if (charge.compareTo(purchase.shownCharge()) != 0) {
            feedback.send(buyer, "shop.changed");
            return;
        }
        Room room = fit.room(buyer, stacks);
        if (room == Room.NEVER) {
            logger.warn("Shop: listing '{}' gives {} copies of '{}', more than an empty inventory holds, since a "
                + "stackable: false voucher or an item that does not stack takes one slot per copy, so it never "
                + "fits; the purchase was refused", listing.key(), listing.amount(), purchase.voucher().id());
            feedback.send(buyer, "shop.unavailable");
            return;
        }
        if (room != Room.FITS) {
            feedback.send(buyer, "shop.no-room");
            return;
        }
        double amount = charge.doubleValue();
        String price = ShopPrices.display(economy.format(amount), charge);
        boolean affordable;
        try {
            affordable = economy.has(buyer, amount);
        } catch (Throwable ex) {
            logger.warn("Shop: checking whether {} ({}) can pay {} for listing '{}' failed, so nothing was charged",
                buyer.getName(), buyer.getUniqueId(), charge.toPlainString(), listing.key(), ex);
            ErrorReports.report("shop.economy", ex);
            feedback.send(buyer, "shop.payment-failed");
            return;
        }
        if (!affordable) {
            feedback.send(buyer, "shop.not-enough-money", "price", price);
            return;
        }
        boolean paid;
        try {
            paid = economy.withdraw(buyer, amount);
        } catch (Throwable ex) {
            logger.warn("Shop: the payment of {} by {} ({}) for listing '{}' threw, so whether money moved is unknown; "
                + "nothing was delivered or refunded", charge.toPlainString(), buyer.getName(), buyer.getUniqueId(),
                listing.key(), ex);
            ErrorReports.report("shop.withdraw", ex);
            feedback.send(buyer, "shop.payment-unconfirmed");
            return;
        }
        if (!paid) {
            feedback.send(buyer, "shop.payment-failed");
            return;
        }
        try {
            delivery.deliver(buyer, purchase.voucher(), stacks);
        } catch (Throwable ex) {
            refund(purchase, economy, charge, price, ex);
            return;
        }
        bought(purchase, charge, price);
    }

    /** Pays {@code charge} back after the delivery failed with {@code failure}. */
    private void refund(Purchase purchase, EconomyHook economy, BigDecimal charge, String price, Throwable failure) {
        Player buyer = purchase.buyer();
        ShopListing listing = purchase.listing();
        boolean refunded;
        Throwable refundFailure = null;
        try {
            refunded = economy.deposit(buyer, charge.doubleValue());
        } catch (Throwable ex) {
            refunded = false;
            refundFailure = ex;
        }
        String name = buyer.getName();
        UUID id = buyer.getUniqueId();
        if (refunded) {
            logger.warn("Shop: delivering {}x '{}' (listing '{}') to {} ({}) failed after the payment of {}, so the "
                + "payment was refunded", listing.amount(), purchase.voucher().id(), listing.key(), name, id,
                charge.toPlainString(), failure);
            feedback.send(buyer, "shop.refunded", "price", price);
            return;
        }
        if (refundFailure != null) {
            failure.addSuppressed(refundFailure);
        }
        logger.error("Shop: delivering {}x '{}' (listing '{}') to {} ({}) failed after the payment of {}, and the "
            + "refund {}; the player has neither the money nor the vouchers", listing.amount(),
            purchase.voucher().id(), listing.key(), name, id, charge.toPlainString(),
            refundFailure != null ? "threw" : "was refused", failure);
        ErrorReports.report("shop.refund", refundFailure != null ? refundFailure : failure);
        feedback.send(buyer, "shop.refund-failed");
    }

    /** Records a delivered purchase. A failure here is logged and never refunds the purchase. */
    private void bought(Purchase purchase, BigDecimal charge, String price) {
        Player buyer = purchase.buyer();
        ShopListing listing = purchase.listing();
        String voucherId = purchase.voucher().id();
        try {
            purchaseCounter.run();
            logger.info("Shop: {} ({}) bought {}x '{}' (listing '{}') for {}", buyer.getName(), buyer.getUniqueId(),
                listing.amount(), voucherId, listing.key(), charge.toPlainString());
            feedback.send(buyer, "shop.bought", "amount", listing.amount(), "voucher", voucherId, "price", price);
            purchase.onBought().run();
        } catch (Throwable ex) {
            logger.warn("Shop: {} ({}) bought {}x '{}' (listing '{}'), but a step after the delivery failed; the "
                + "purchase stands", buyer.getName(), buyer.getUniqueId(), listing.amount(), voucherId,
                listing.key(), ex);
        }
    }
}

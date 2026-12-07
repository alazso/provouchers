package so.alaz.provouchers.shop;

import net.kyori.adventure.text.logger.slf4j.ComponentLogger;
import org.bukkit.OfflinePlayer;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.jetbrains.annotations.Nullable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import so.alaz.provouchers.config.VoucherParser;
import so.alaz.provouchers.hook.EconomyHook;
import so.alaz.provouchers.metrics.ErrorReports;
import so.alaz.provouchers.platform.FakeItem;
import so.alaz.provouchers.voucher.Voucher;

import java.lang.reflect.Proxy;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;

/** Purchases through {@link ShopService}: the checks before the payment, the payment, delivery and refunds. */
class ShopServiceTest {

    private static final UUID BUYER_ID = UUID.fromString("00000000-0000-0000-0000-000000000001");
    private static final BigDecimal HUNDRED = new BigDecimal("100.00");

    /** One task handed to the buyer's region thread while hops are queued. */
    private record Pending(Runnable task, Runnable retired) {
    }

    /** Economy calls, deliveries and builds, in order. */
    private final List<String> calls = new ArrayList<>();
    /** Messages sent to the buyer, as key and placeholders. */
    private final List<String> sent = new ArrayList<>();
    private final List<String> logs = new ArrayList<>();
    private final List<String> reports = new ArrayList<>();
    private final List<Pending> pending = new ArrayList<>();
    private final Map<String, Voucher> loaded = new HashMap<>();
    private final Set<String> permissions = new HashSet<>();
    private final AtomicInteger purchases = new AtomicInteger();
    private final AtomicInteger boughtCallbacks = new AtomicInteger();

    private ShopSettings settings = settings(listing("crate", "100", 1, null));
    private @Nullable FakeEconomy economy = new FakeEconomy();
    private boolean queueHops;
    private ShopService.Room room = ShopService.Room.FITS;
    private @Nullable RuntimeException deliveryFailure;
    private @Nullable RuntimeException boughtMessageFailure;
    private @Nullable CompletableFuture<List<ItemStack>> build;
    private @Nullable RuntimeException buildThrows;

    private final Player buyer = buyer();
    private final ShopService service = new ShopService(this::items, (target, stacks) -> room, this::deliver,
        () -> economy, id -> Optional.ofNullable(loaded.get(id)), () -> settings, purchases::incrementAndGet,
        this::feedback, this::hop, logger());

    @BeforeEach
    void captureReports() {
        ErrorReports.install((source, error) -> reports.add(source));
        loaded.put("crate", voucher("crate", ""));
    }

    @AfterEach
    void stopReports() {
        ErrorReports.clear();
    }

    @Test
    void buildsChecksPaysAndDeliversInThatOrder() {
        buyCrate();

        assertThat(calls).containsExactly("build crate x1", "has 100.0", "withdraw 100.0", "deliver crate [crate x1]");
        assertThat(purchases).hasValue(1);
        assertThat(boughtCallbacks).hasValue(1);
        assertThat(sent).containsExactly("shop.bought [amount, 1, voucher, crate, price, 100.00]");
        assertThat(logs).containsExactly("info Shop: {} ({}) bought {}x '{}' (listing '{}') for {} "
            + "[Steve, " + BUYER_ID + ", 1, crate, crate, 100.00]");
        assertThat(reports).isEmpty();
        assertReleased();
    }

    @Test
    void showsTheEconomysOwnTextForThePrice() {
        economy.formatted = "§a$100.00";
        economy.has = false;

        buyCrate();

        assertThat(sent).containsExactly("shop.not-enough-money [price, <green>$100.00]");
    }

    @Test
    void refusesWithoutAnEconomyAtTheClick() {
        economy = null;

        buyCrate();

        assertThat(calls).isEmpty();
        assertThat(sent).containsExactly("shop.no-economy");
        assertReleased();
    }

    @Test
    void refusesWhenTheEconomyIsGoneByTheTimeThePurchaseSettles() {
        queueHops = true;
        buyCrate();
        economy = null;
        runPending();

        assertThat(calls).containsExactly("build crate x1");
        assertThat(sent).containsExactly("shop.no-economy");
        assertReleased();
    }

    @Test
    void aVoucherDisabledByAReloadIsUnavailableRatherThanChanged() {
        Voucher shown = loaded.get("crate");
        loaded.put("crate", voucher("crate", "enabled: false\n"));

        service.buy(buyer, listing("crate", "100", 1, null), shown, HUNDRED, boughtCallbacks::incrementAndGet);

        assertThat(sent).containsExactly("shop.unavailable");
        assertThat(calls).isEmpty();
        assertReleased();
    }

    @Test
    void aVoucherThatExpiresOrIsUnloadedBetweenTheClickAndTheHopIsUnavailable() {
        queueHops = true;
        buyCrate();
        loaded.put("crate", voucher("crate", "expiry: \"2020-01-01T00:00:00Z\"\n"));
        runPending();

        loaded.put("crate", voucher("crate", ""));
        buyCrate();
        loaded.remove("crate");
        runPending();

        assertThat(calls).containsExactly("build crate x1", "build crate x1");
        assertThat(sent).containsExactly("shop.unavailable", "shop.unavailable");
        assertReleased();
    }

    @Test
    void aRemovedListingOrARevokedPermissionIsUnavailable() {
        queueHops = true;
        buyCrate();
        settings = settings();
        runPending();

        settings = settings(listing("crate", "100", 1, "shop.crate"));
        permissions.add("shop.crate");
        service.buy(buyer, listing("crate", "100", 1, "shop.crate"), loaded.get("crate"), HUNDRED,
            boughtCallbacks::incrementAndGet);
        permissions.clear();
        runPending();

        assertThat(sent).containsExactly("shop.unavailable", "shop.unavailable");
        assertThat(calls).doesNotContain("withdraw 100.0");
    }

    @Test
    void anEditedPriceAmountOrPermissionIsAChangedOffer() {
        permissions.add("shop.crate");
        queueHops = true;
        for (ShopListing edited : List.of(listing("crate", "120", 1, null), listing("crate", "100", 2, null),
            listing("crate", "100", 1, "shop.crate"))) {
            buyCrate();
            settings = settings(edited);
            runPending();
            settings = settings(listing("crate", "100", 1, null));
        }

        assertThat(sent).containsExactly("shop.changed", "shop.changed", "shop.changed");
        assertThat(calls).doesNotContain("withdraw 100.0");
        assertReleased();
    }

    @Test
    void aVoucherReplacedByADifferentDefinitionIsAChangedOffer() {
        queueHops = true;
        buyCrate();
        loaded.put("crate", voucher("crate", "display-name: \"<red>Other crate\"\n"));
        runPending();

        assertThat(sent).containsExactly("shop.changed");
        assertThat(calls).doesNotContain("withdraw 100.0");
    }

    @Test
    void aVoucherParsedAgainFromTheSameDefinitionStillSells() {
        queueHops = true;
        buyCrate();
        loaded.put("crate", voucher("crate", ""));
        runPending();

        assertThat(calls).contains("withdraw 100.0");
        assertThat(sent).first().asString().startsWith("shop.bought");
    }

    @Test
    void refusesWhenTheEconomysScaleChangedTheChargeSinceTheMenuShowedIt() {
        settings = settings(listing("crate", "12.5", 1, null));
        queueHops = true;
        service.buy(buyer, listing("crate", "12.5", 1, null), loaded.get("crate"), new BigDecimal("12.50"),
            boughtCallbacks::incrementAndGet);
        economy.scale = 0;
        runPending();

        assertThat(sent).containsExactly("shop.changed");
        assertThat(calls).containsExactly("build crate x1");
        assertReleased();
    }

    @Test
    void refusesAPriceThatRoundsToZeroAtTheEconomysScaleWhenItSettles() {
        settings = settings(listing("crate", "0.004", 1, null));
        economy.scale = 4;
        queueHops = true;
        service.buy(buyer, listing("crate", "0.004", 1, null), loaded.get("crate"), new BigDecimal("0.0040"),
            boughtCallbacks::incrementAndGet);
        economy.scale = 2;
        runPending();

        assertThat(sent).containsExactly("shop.unavailable");
        assertThat(calls).containsExactly("build crate x1");
        assertThat(logs).singleElement().asString().startsWith("warn Shop: listing '{}' costs {}")
            .endsWith("[crate, 0.004, 2]");
        assertReleased();
    }

    @Test
    void checksNothingWithTheEconomyWhenTheVouchersDoNotFit() {
        room = ShopService.Room.FULL;

        buyCrate();

        assertThat(calls).containsExactly("build crate x1");
        assertThat(sent).containsExactly("shop.no-room");
        assertReleased();
    }

    @Test
    void chargesNothingWhenTheFitCheckGivesNoAnswer() {
        room = null;

        buyCrate();

        assertThat(calls).containsExactly("build crate x1");
        assertThat(sent).containsExactly("shop.no-room");
        assertReleased();
    }

    @Test
    void refusesAListingThatNeverFitsAsUnavailableAndLogsIt() {
        ShopListing big = listing("crate", "100", 50, null);
        settings = settings(big);
        room = ShopService.Room.NEVER;

        service.buy(buyer, big, loaded.get("crate"), HUNDRED, boughtCallbacks::incrementAndGet);

        assertThat(calls).containsExactly("build crate x50");
        assertThat(sent).containsExactly("shop.unavailable");
        assertThat(logs).singleElement().asString().startsWith("warn Shop: listing '{}' gives {} copies of '{}'")
            .endsWith("[crate, 50, crate]");
        assertReleased();
    }

    @Test
    void tellsWhetherBuiltItemsFitNowOnceTheInventoryIsEmptyOrNever() {
        ItemStack[] empty = new ItemStack[ShopService.STORAGE_SLOTS];
        ItemStack[] full = new ItemStack[ShopService.STORAGE_SLOTS];
        Arrays.setAll(full, slot -> new FakeItem("dirt", 64, 64));
        List<ItemStack> unstackable = new ArrayList<>();
        for (int copy = 0; copy < ShopService.STORAGE_SLOTS; copy++) {
            unstackable.add(new FakeItem("crate " + copy, 1, 64));
        }

        assertThat(ShopService.room(empty, 99, unstackable)).isEqualTo(ShopService.Room.FITS);
        assertThat(ShopService.room(full, 99, unstackable)).isEqualTo(ShopService.Room.FULL);
        unstackable.add(new FakeItem("crate " + ShopService.STORAGE_SLOTS, 1, 64));
        assertThat(ShopService.room(empty, 99, unstackable)).isEqualTo(ShopService.Room.NEVER);
        assertThat(ShopService.room(empty, 99, List.of(new FakeItem("book", 36, 1))))
            .isEqualTo(ShopService.Room.FITS);
        assertThat(ShopService.room(full, 99, List.of(new FakeItem("book", 36, 1))))
            .isEqualTo(ShopService.Room.FULL);
        assertThat(ShopService.room(empty, 99, List.of(new FakeItem("book", 37, 1))))
            .isEqualTo(ShopService.Room.NEVER);
    }

    @Test
    void refusesABuyerWhoCannotAffordIt() {
        economy.has = false;

        buyCrate();

        assertThat(calls).containsExactly("build crate x1", "has 100.0");
        assertThat(sent).containsExactly("shop.not-enough-money [price, 100.00]");
        assertThat(boughtCallbacks).hasValue(0);
        assertReleased();
    }

    @Test
    void aBalanceCheckThatThrowsChargesNothingAndIsReported() {
        economy.hasFailure = new IllegalStateException("economy offline");

        buyCrate();

        assertThat(calls).containsExactly("build crate x1", "has 100.0");
        assertThat(sent).containsExactly("shop.payment-failed");
        assertThat(reports).containsExactly("shop.economy");
        assertReleased();
    }

    @Test
    void aRefusedWithdrawalDeliversNothing() {
        economy.withdraw = false;

        buyCrate();

        assertThat(calls).containsExactly("build crate x1", "has 100.0", "withdraw 100.0");
        assertThat(sent).containsExactly("shop.payment-failed");
        assertThat(purchases).hasValue(0);
        assertReleased();
    }

    @Test
    void aWithdrawalThatThrowsIsNeitherDeliveredNorRefunded() {
        economy.withdrawFailure = new IllegalStateException("timed out");

        buyCrate();

        assertThat(calls).containsExactly("build crate x1", "has 100.0", "withdraw 100.0");
        assertThat(sent).containsExactly("shop.payment-unconfirmed");
        assertThat(reports).containsExactly("shop.withdraw");
        assertThat(logs).singleElement().asString().contains("whether money moved is unknown");
        assertReleased();
    }

    @Test
    void refundsTheSameChargeWhenTheDeliveryFails() {
        deliveryFailure = new IllegalStateException("inventory failed");

        buyCrate();

        assertThat(calls).containsExactly("build crate x1", "has 100.0", "withdraw 100.0", "deliver crate [crate x1]",
            "deposit 100.0");
        assertThat(sent).containsExactly("shop.refunded [price, 100.00]");
        assertThat(logs).singleElement().asString().startsWith("warn ").contains("so the payment was refunded");
        assertThat(reports).isEmpty();
        assertThat(purchases).hasValue(0);
        assertThat(boughtCallbacks).hasValue(0);
        assertReleased();
    }

    @Test
    void reportsARefusedRefund() {
        deliveryFailure = new IllegalStateException("inventory failed");
        economy.deposit = false;

        buyCrate();

        assertThat(calls).endsWith("deposit 100.0");
        assertThat(sent).containsExactly("shop.refund-failed");
        assertThat(logs).singleElement().asString().startsWith("error ").contains("was refused");
        assertThat(reports).containsExactly("shop.refund");
        assertReleased();
    }

    @Test
    void reportsARefundThatThrows() {
        deliveryFailure = new IllegalStateException("inventory failed");
        economy.depositFailure = new IllegalStateException("economy offline");

        buyCrate();

        assertThat(calls).endsWith("deposit 100.0");
        assertThat(sent).containsExactly("shop.refund-failed");
        assertThat(logs).singleElement().asString().startsWith("error ").contains("threw");
        assertThat(deliveryFailure.getSuppressed()).containsExactly(economy.depositFailure);
        assertThat(reports).containsExactly("shop.refund");
        assertReleased();
    }

    @Test
    void aFailureAfterTheDeliveryKeepsThePurchase() {
        boughtMessageFailure = new IllegalStateException("message failed");

        buyCrate();

        assertThat(calls).containsExactly("build crate x1", "has 100.0", "withdraw 100.0", "deliver crate [crate x1]");
        assertThat(purchases).hasValue(1);
        assertThat(boughtCallbacks).hasValue(0);
        assertThat(logs).last().asString().startsWith("warn ").contains("the purchase stands");
        assertReleased();
    }

    @Test
    void aSecondBuyWhileTheFirstIsPendingDoesNothing() {
        queueHops = true;
        buyCrate();
        buyCrate();

        assertThat(calls).containsExactly("build crate x1");
        assertThat(sent).isEmpty();
        assertThat(pending).hasSize(1);
        runPending();
        assertThat(calls).contains("withdraw 100.0");
    }

    @Test
    void aBuyerWhoLeavesBeforeTheHopIsNotChargedAndCanBuyLater() {
        queueHops = true;
        buyCrate();
        pending.removeFirst().retired().run();

        assertThat(calls).containsExactly("build crate x1");
        assertThat(sent).isEmpty();
        queueHops = false;
        buyCrate();
        assertThat(calls).contains("withdraw 100.0");
    }

    @Test
    void aBuildThatFailsChargesNothing() {
        build = CompletableFuture.failedFuture(new IllegalStateException("skull lookup failed"));

        buyCrate();

        assertThat(calls).isEmpty();
        assertThat(sent).containsExactly("shop.unavailable");
        assertThat(reports).containsExactly("shop.build");
        assertThat(logs).singleElement().asString().contains("so nothing was charged");
        assertReleased();
    }

    @Test
    void aBuildThatThrowsChargesNothing() {
        buildThrows = new IllegalStateException("custom item hook failed");

        buyCrate();

        assertThat(calls).isEmpty();
        assertThat(sent).containsExactly("shop.unavailable");
        assertThat(reports).containsExactly("shop.build");
        assertReleased();
    }

    @Test
    void aBuildThatCompletesLaterSettlesThen() {
        build = new CompletableFuture<>();

        buyCrate();
        assertThat(calls).isEmpty();
        build.complete(List.of(stack("crate", 1)));

        assertThat(calls).containsExactly("has 100.0", "withdraw 100.0", "deliver crate [crate x1]");
        assertReleased();
    }

    @Test
    void aFailingHopReleasesTheGuard() {
        ShopService failing = new ShopService(this::items, (target, stacks) -> ShopService.Room.FITS, this::deliver,
            () -> economy, id -> Optional.ofNullable(loaded.get(id)), () -> settings, purchases::incrementAndGet,
            this::feedback, (player, task, retired) -> {
                throw new IllegalStateException("scheduler failed");
            }, logger());

        failing.buy(buyer, listing("crate", "100", 1, null), loaded.get("crate"), HUNDRED, () -> {
        });

        assertThat(logs).singleElement().asString().startsWith("warn Shop: the purchase of listing");
        assertThat(calls).containsExactly("build crate x1");
        logs.clear();
        failing.buy(buyer, listing("crate", "100", 1, null), loaded.get("crate"), HUNDRED, () -> {
        });
        assertThat(calls).containsExactly("build crate x1", "build crate x1");
    }

    @Test
    void anAbsoluteExpiryInThePastHidesTheListingButARelativeExpiryAndALaterStartDoNot() {
        Instant now = Instant.parse("2026-06-01T00:00:00Z");
        ShopListing crate = listing("crate", "100", 1, null);

        assertThat(service.shows(buyer, crate, voucher("crate", "expiry: \"2026-01-01T00:00:00Z\"\n"), now))
            .isFalse();
        assertThat(service.shows(buyer, crate, voucher("crate", "expiry: \"2027-01-01T00:00:00Z\"\n"), now)).isTrue();
        assertThat(service.shows(buyer, crate, voucher("crate", "expiry: 30d\n"), now)).isTrue();
        assertThat(service.shows(buyer, crate, voucher("crate", "active-from: \"2027-01-01T00:00:00Z\"\n"), now))
            .isTrue();
        assertThat(service.shows(buyer, crate, voucher("crate", "enabled: false\n"), now)).isFalse();
        assertThat(service.shows(buyer, crate, null, now)).isFalse();
    }

    @Test
    void showsAListingWithAPermissionOnlyToPlayersWhoHaveIt() {
        ShopListing gated = listing("crate", "100", 1, "shop.crate");
        Instant now = Instant.now();

        assertThat(service.shows(buyer, gated, loaded.get("crate"), now)).isFalse();
        permissions.add("shop.crate");
        assertThat(service.shows(buyer, gated, loaded.get("crate"), now)).isTrue();
    }

    @Test
    void stillOfferedSendsNothingForAnUnchangedListing() {
        assertThat(service.stillOffered(buyer, listing("crate", "100", 1, null), loaded.get("crate"))).isTrue();
        assertThat(sent).isEmpty();
    }

    @Test
    void describesTheShopForTheDoctor() {
        Instant now = Instant.now();
        ShopSettings shop = settings(listing("crate", "100", 1, null), listing("gone", "5", 1, null),
            listing("dust", "0.004", 1, null));
        FakeEconomy whole = new FakeEconomy();
        whole.scale = 2;

        assertThat(ShopService.status(shop, id -> Optional.ofNullable(loaded.get(id)), whole, now))
            .isEqualTo("<white>3 listing(s) <yellow>(not loaded: gone, dust) "
                + "<yellow>(below the economy's smallest amount: dust)");
        loaded.put("gone", voucher("gone", ""));
        loaded.put("dust", voucher("dust", ""));
        assertThat(ShopService.status(shop, id -> Optional.ofNullable(loaded.get(id)), null, now))
            .isEqualTo("<white>3 listing(s) <red>(no economy: purchases refused)");
        assertThat(ShopService.status(settings(), id -> Optional.empty(), whole, now))
            .isEqualTo("<white>0 listing(s)");
    }

    @Test
    void namesListingsThatGiveMoreCopiesThanAnInventoryHoldsInTheDoctor() {
        Instant now = Instant.now();
        loaded.put("rank", voucher("rank", "stackable: false\n"));
        ShopSettings shop = settings(new ShopListing("rank_x36", "rank", BigDecimal.ONE, 36, null),
            new ShopListing("rank_x37", "rank", BigDecimal.ONE, 37, null),
            new ShopListing("crate_x64", "crate", BigDecimal.ONE, 64, null),
            new ShopListing("gone_x40", "gone", BigDecimal.ONE, 40, null));

        assertThat(ShopService.status(shop, id -> Optional.ofNullable(loaded.get(id)), new FakeEconomy(), now))
            .isEqualTo("<white>4 listing(s) <yellow>(not loaded: gone_x40) "
                + "<yellow>(more copies than an inventory holds: rank_x37)");
    }

    private void buyCrate() {
        service.buy(buyer, listing("crate", "100", 1, null), loaded.get("crate"), HUNDRED,
            boughtCallbacks::incrementAndGet);
    }

    private void runPending() {
        while (!pending.isEmpty()) {
            pending.removeFirst().task().run();
        }
    }

    /** A later buy builds again only once the guard is free. */
    private void assertReleased() {
        queueHops = true;
        int before = calls.size();
        settings = settings(listing("crate", "100", 1, null));
        if (economy == null) {
            economy = new FakeEconomy();
        }
        loaded.put("crate", voucher("crate", ""));
        build = null;
        buildThrows = null;
        buyCrate();
        assertThat(calls.subList(before, calls.size())).containsExactly("build crate x1");
        pending.clear();
    }

    private CompletableFuture<List<ItemStack>> items(Voucher voucher, int amount, Player target) {
        if (buildThrows != null) {
            throw buildThrows;
        }
        if (build != null) {
            return build;
        }
        calls.add("build " + voucher.id() + " x" + amount);
        return CompletableFuture.completedFuture(List.of(stack(voucher.id(), amount)));
    }

    private void deliver(Player target, Voucher voucher, List<ItemStack> stacks) {
        calls.add("deliver " + voucher.id() + " " + stacks);
        if (deliveryFailure != null) {
            throw deliveryFailure;
        }
    }

    private void feedback(Player player, String key, Object... placeholders) {
        if (key.equals("shop.bought") && boughtMessageFailure != null) {
            throw boughtMessageFailure;
        }
        sent.add(placeholders.length == 0 ? key : key + " " + Arrays.toString(placeholders));
    }

    private void hop(Player player, Runnable task, Runnable retired) {
        if (queueHops) {
            pending.add(new Pending(task, retired));
        } else {
            task.run();
        }
    }

    private static ShopListing listing(String key, String price, int amount, @Nullable String permission) {
        return new ShopListing(key, key, new BigDecimal(price).stripTrailingZeros(), amount, permission);
    }

    private static ShopSettings settings(ShopListing... listings) {
        return new ShopSettings(ShopSettings.DEFAULT_TITLE, 6, List.of(listings), List.of());
    }

    private static Voucher voucher(String id, String extra) {
        try {
            YamlConfiguration yaml = new YamlConfiguration();
            yaml.loadFromString("display-name: \"<gold>Crate\"\nlore:\n  - \"<gray>A crate key\"\n"
                + "item:\n  material: PAPER\n" + extra);
            return VoucherParser.parseVoucher(yaml, id);
        } catch (Exception ex) {
            throw new IllegalStateException(ex);
        }
    }

    private static ItemStack stack(String label, int amount) {
        return new ItemStack() {
            @Override
            public int getAmount() {
                return amount;
            }

            @Override
            public boolean equals(Object other) {
                return this == other;
            }

            @Override
            public int hashCode() {
                return System.identityHashCode(this);
            }

            @Override
            public String toString() {
                return label + " x" + amount;
            }
        };
    }

    /** An economy that records each call and answers as its fields say. */
    private final class FakeEconomy implements EconomyHook {

        private int scale = 2;
        private @Nullable String formatted;
        private boolean has = true;
        private boolean withdraw = true;
        private boolean deposit = true;
        private @Nullable RuntimeException hasFailure;
        private @Nullable RuntimeException withdrawFailure;
        private @Nullable RuntimeException depositFailure;

        @Override
        public String name() {
            return "Fake";
        }

        @Override
        public boolean isAvailable() {
            return true;
        }

        @Override
        public boolean has(OfflinePlayer player, double amount) {
            calls.add("has " + amount);
            if (hasFailure != null) {
                throw hasFailure;
            }
            return has;
        }

        @Override
        public boolean withdraw(OfflinePlayer player, double amount) {
            calls.add("withdraw " + amount);
            if (withdrawFailure != null) {
                throw withdrawFailure;
            }
            return withdraw;
        }

        @Override
        public boolean deposit(OfflinePlayer player, double amount) {
            calls.add("deposit " + amount);
            if (depositFailure != null) {
                throw depositFailure;
            }
            return deposit;
        }

        @Override
        public int scale() {
            return scale;
        }

        @Override
        public @Nullable String format(double amount) {
            return formatted;
        }
    }

    private Player buyer() {
        return proxy(Player.class, (method, args) -> switch (method) {
            case "getUniqueId" -> BUYER_ID;
            case "getName" -> "Steve";
            case "hasPermission" -> permissions.contains((String) args[0]);
            default -> throw new UnsupportedOperationException(method);
        });
    }

    private ComponentLogger logger() {
        return proxy(ComponentLogger.class, (method, args) -> {
            if (!method.equals("warn") && !method.equals("info") && !method.equals("error")) {
                throw new UnsupportedOperationException(method);
            }
            List<Object> values = new ArrayList<>();
            for (int i = 1; i < args.length; i++) {
                List<Object> given = args[i] instanceof Object[] array ? Arrays.asList(array) : List.of(args[i]);
                for (Object value : given) {
                    if (!(value instanceof Throwable)) {
                        values.add(value);
                    }
                }
            }
            logs.add(method + " " + args[0] + (values.isEmpty() ? "" : " " + values));
            return null;
        });
    }

    @FunctionalInterface
    private interface Handler {
        Object handle(String method, Object[] args) throws Throwable;
    }

    private static <T> T proxy(Class<T> type, Handler handler) {
        return type.cast(Proxy.newProxyInstance(type.getClassLoader(), new Class<?>[] {type},
            (self, method, args) -> switch (method.getName()) {
                case "equals" -> self == args[0];
                case "hashCode" -> System.identityHashCode(self);
                case "toString" -> type.getSimpleName();
                default -> handler.handle(method.getName(), args == null ? new Object[0] : args);
            }));
    }
}

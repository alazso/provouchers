package so.alaz.provouchers.give;

import io.papermc.paper.threadedregions.scheduler.EntityScheduler;
import io.papermc.paper.threadedregions.scheduler.ScheduledTask;
import net.kyori.adventure.text.logger.slf4j.ComponentLogger;
import org.bukkit.World;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.PlayerInventory;
import org.bukkit.plugin.Plugin;
import org.junit.jupiter.api.Test;
import so.alaz.provouchers.config.VoucherParser;
import so.alaz.provouchers.metrics.MetricCounters;
import so.alaz.provouchers.platform.Scheduler;
import so.alaz.provouchers.reward.RewardResolutionException;
import so.alaz.provouchers.stash.StashSource;
import so.alaz.provouchers.voucher.Voucher;
import so.alaz.provouchers.voucher.VoucherBundle;
import so.alaz.provouchers.voucher.VoucherRegistry;

import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Delivery, overflow, logout and shutdown handling of {@link VoucherGiveService}, single and multi-grant. */
class VoucherGiveServiceTest {

    private static final UUID PLAYER_ID = UUID.fromString("00000000-0000-0000-0000-000000000001");

    /** One {@code EntityScheduler.run} call: the task and the retired callback Paper would run. */
    private record Hop(Consumer<ScheduledTask> task, Runnable retired) {
        void deliver() {
            task.accept(null);
        }
    }

    private final AtomicBoolean enabled = new AtomicBoolean(true);
    private final AtomicBoolean removed = new AtomicBoolean(false);
    private final List<Hop> hops = new ArrayList<>();
    /** Inventory adds, drops and stashes, in order. */
    private final List<String> calls = new ArrayList<>();
    private final List<String> logs = new ArrayList<>();
    private final AtomicInteger overflowReads = new AtomicInteger();
    private int room = Integer.MAX_VALUE;

    private final Player player = player();
    private final Map<String, Voucher> vouchers = new HashMap<>();
    /** Builds the test completes itself, by voucher id; {@link #items} returns these instead of building at once. */
    private final Map<String, CompletableFuture<List<ItemStack>>> pending = new HashMap<>();
    private final VoucherGiveService service = new VoucherGiveService(this::items, new Scheduler(plugin()), logger());

    private CompletableFuture<List<ItemStack>> items(Voucher voucher, int amount, Player target) {
        String id = voucher.id();
        if (id.equals("throws")) {
            throw new IllegalStateException("custom item hook failed");
        }
        if (id.equals("errors")) {
            throw new NoClassDefFoundError("com/example/ItemHook");
        }
        if (id.equals("fails")) {
            return CompletableFuture.failedFuture(new IllegalStateException("skull lookup failed"));
        }
        CompletableFuture<List<ItemStack>> later = pending.get(id);
        if (later != null) {
            return later;
        }
        return CompletableFuture.completedFuture(stacks(id, amount));
    }

    /** Items for a voucher id: one stack, or for a {@code single_*} id one item per copy. */
    private static List<ItemStack> stacks(String id, int amount) {
        if (!id.startsWith("single_")) {
            return List.of(stack(id, amount));
        }
        List<ItemStack> singles = new ArrayList<>();
        for (int i = 0; i < amount; i++) {
            singles.add(stack(id, 1));
        }
        return singles;
    }

    private Voucher voucher(String id) {
        return vouchers.computeIfAbsent(id, key -> {
            try {
                YamlConfiguration yaml = new YamlConfiguration();
                yaml.loadFromString("item:\n  material: PAPER\n");
                return VoucherParser.parseVoucher(yaml, key);
            } catch (Exception ex) {
                throw new IllegalStateException(ex);
            }
        });
    }

    private VoucherGiveService.Grant grant(String id, int amount) {
        return new VoucherGiveService.Grant(voucher(id), amount);
    }

    private void stashOverflow(boolean toStash) {
        service.overflowPolicy((target, voucherId, amount, source) -> {
            assertThat(target).isEqualTo(PLAYER_ID);
            calls.add("stash " + voucherId + " " + amount + " " + source);
        }, () -> {
            overflowReads.incrementAndGet();
            return toStash;
        });
    }

    @Test
    void aGiveThatFitsAddsItsItemsInOneHop() {
        stashOverflow(true);

        service.give(player, voucher("crate"), 3);

        assertThat(hops).hasSize(1);
        assertThat(calls).isEmpty();
        hops.getFirst().deliver();
        assertThat(calls).containsExactly("add crate x3");
        assertThat(overflowReads).hasValue(0);
    }

    @Test
    void stashesTheExactRemainderThatDoesNotFitWhenOverflowGoesToTheStash() {
        stashOverflow(true);
        room = 2;

        service.give(player, voucher("crate"), 5);
        hops.getFirst().deliver();

        assertThat(calls).containsExactly("add crate x5", "stash crate 3 OVERFLOW");
        assertThat(overflowReads).hasValue(1);
    }

    @Test
    void dropsTheRemainderWhenOverflowDropsOrNoStashIsSet() {
        stashOverflow(false);
        room = 2;
        service.give(player, voucher("crate"), 5);
        hops.getFirst().deliver();

        VoucherGiveService noStash = new VoucherGiveService(this::items, new Scheduler(plugin()), logger());
        noStash.give(player, voucher("key"), 4);
        hops.getLast().deliver();

        assertThat(calls).containsExactly("add crate x5", "drop crate x3", "add key x4", "drop key x4");
    }

    @Test
    void stashesTheWholeAmountWhenTheTargetLogsOutBeforeDelivery() {
        stashOverflow(false);

        service.give(player, voucher("crate"), 5);
        Hop hop = hops.getFirst();
        hop.retired().run();
        hop.deliver();

        assertThat(calls).containsExactly("stash crate 5 OFFLINE_GIVE");
    }

    @Test
    void logsTheWholeAmountWhenTheTargetLogsOutAndNoStashIsSet() {
        service.give(player, voucher("crate"), 5);
        hops.getFirst().retired().run();

        assertThat(calls).isEmpty();
        assertThat(logs).containsExactly("warn Could not give {}x voucher '{}' to {}: {} and the Stash is disabled"
            + " [5, crate, Steve, they logged out or the plugin disabled before delivery]");
    }

    @Test
    void settlesAGiveWhoseHopNeverRanDuringShutdownAndThenIgnoresTheHop() {
        stashOverflow(true);
        service.give(player, voucher("crate"), 5);

        enabled.set(false);
        service.settleForShutdown();
        hops.getFirst().deliver();
        hops.getFirst().retired().run();

        assertThat(calls).containsExactly("stash crate 5 OFFLINE_GIVE");
        assertThat(logs).containsExactly("info Settled {} give(s) that had not reached their target during"
            + " shutdown. [1]");
    }

    @Test
    void handlesTheGiveAsUndeliveredWhenThePluginIsDisabledOrTheTargetIsGone() {
        stashOverflow(true);
        enabled.set(false);
        service.give(player, voucher("crate"), 2);
        enabled.set(true);
        removed.set(true);
        service.give(player, voucher("key"), 3);

        assertThat(calls).containsExactly("stash crate 2 OFFLINE_GIVE", "stash key 3 OFFLINE_GIVE");
        service.settleForShutdown();
        assertThat(calls).hasSize(2);
    }

    @Test
    void deliversEveryGrantInOneHopInOrderAndStashesEachOverflowByVoucher() {
        stashOverflow(true);
        room = 5;

        service.give(player, List.of(grant("crate", 3), grant("single_key", 4), grant("gem", 2)));

        assertThat(hops).hasSize(1);
        hops.getFirst().deliver();
        assertThat(calls).containsExactly(
            "add crate x3",
            "add single_key x1, single_key x1, single_key x1, single_key x1",
            "stash single_key 2 OVERFLOW",
            "add gem x2",
            "stash gem 2 OVERFLOW");
        assertThat(overflowReads).hasValue(1);
    }

    @Test
    void dropsEachGrantsOverflowWhenOverflowDrops() {
        stashOverflow(false);
        room = 4;

        service.give(player, List.of(grant("crate", 3), grant("single_key", 3)));
        hops.getFirst().deliver();

        assertThat(calls).containsExactly(
            "add crate x3",
            "add single_key x1, single_key x1, single_key x1",
            "drop single_key x1",
            "drop single_key x1");
    }

    @Test
    void stashesEveryGrantWhenAMultiGrantGiveIsUndelivered() {
        stashOverflow(true);
        service.give(player, List.of(grant("crate", 3), grant("single_key", 4)));
        hops.getFirst().retired().run();

        service.give(player, List.of(grant("gem", 1), grant("crate", 2)));
        enabled.set(false);
        service.settleForShutdown();

        assertThat(calls).containsExactly(
            "stash crate 3 OFFLINE_GIVE",
            "stash single_key 4 OFFLINE_GIVE",
            "stash gem 1 OFFLINE_GIVE",
            "stash crate 2 OFFLINE_GIVE");
    }

    @Test
    void leavesOutAGrantWhoseItemsFailToBuildAndDeliversTheOthers() {
        stashOverflow(true);

        service.give(player, List.of(grant("crate", 1), grant("throws", 2), grant("fails", 3), grant("gem", 4)));

        assertThat(hops).hasSize(1);
        hops.getFirst().deliver();
        assertThat(calls).containsExactly("add crate x1", "add gem x4");
        assertThat(logs).containsExactly(
            "warn Failed to give {} to {} [2x voucher 'throws', Steve, java.lang.IllegalStateException: custom item"
                + " hook failed]",
            "warn Failed to give {} to {} [3x voucher 'fails', Steve, java.lang.IllegalStateException: skull lookup"
                + " failed]");
    }

    @Test
    void makesNoHopAndSettlesNothingWhenEveryGrantFailsToBuild() {
        stashOverflow(true);
        service.give(player, voucher("fails"), 1);
        service.give(player, List.of(grant("throws", 1), grant("fails", 2)));
        service.give(player, List.of());

        enabled.set(false);
        service.settleForShutdown();

        assertThat(hops).isEmpty();
        assertThat(calls).isEmpty();
        assertThat(logs).hasSize(3);
    }

    @Test
    void settlesEveryGrantAtItsAmountWhenThePluginDisablesWhileItemsAreBuilding() {
        stashOverflow(true);
        CompletableFuture<List<ItemStack>> skull = new CompletableFuture<>();
        pending.put("skull", skull);
        service.give(player, List.of(grant("crate", 3), grant("skull", 2)));

        enabled.set(false);
        service.settleForShutdown();
        skull.complete(stacks("skull", 2));

        assertThat(calls).containsExactly("stash crate 3 OFFLINE_GIVE", "stash skull 2 OFFLINE_GIVE");
        assertThat(hops).isEmpty();
    }

    @Test
    void logsAnErrorFromABuildAndLeavesNothingToSettle() {
        stashOverflow(true);
        service.give(player, voucher("errors"), 2);
        service.give(player, List.of(grant("errors", 1), grant("crate", 3)));

        enabled.set(false);
        service.settleForShutdown();
        hops.getFirst().deliver();

        assertThat(hops).hasSize(1);
        assertThat(calls).containsExactly("stash crate 3 OFFLINE_GIVE");
        assertThat(logs).containsExactly(
            "warn Failed to give {} to {} [2x voucher 'errors', Steve, java.lang.NoClassDefFoundError:"
                + " com/example/ItemHook]",
            "warn Failed to give {} to {} [1x voucher 'errors', Steve, java.lang.NoClassDefFoundError:"
                + " com/example/ItemHook]",
            "info Settled {} give(s) that had not reached their target during shutdown. [1]");
    }

    @Test
    void leavesOutAFailedGrantWhenThePluginDisablesWhileOthersAreBuilding() {
        stashOverflow(true);
        CompletableFuture<List<ItemStack>> skull = new CompletableFuture<>();
        pending.put("skull", skull);
        service.give(player, List.of(grant("single_crate", 3), grant("fails", 2), grant("skull", 4)));

        enabled.set(false);
        service.settleForShutdown();
        skull.complete(stacks("skull", 4));

        assertThat(calls).containsExactly("stash single_crate 3 OFFLINE_GIVE", "stash skull 4 OFFLINE_GIVE");
        assertThat(hops).isEmpty();
    }

    @Test
    void doesNotReportAGrantAsAFailedGiveWhenItsBuildFailsAfterShutdownStashedIt() {
        stashOverflow(true);
        CompletableFuture<List<ItemStack>> skull = new CompletableFuture<>();
        pending.put("skull", skull);
        service.give(player, List.of(grant("crate", 1), grant("skull", 2)));

        enabled.set(false);
        service.settleForShutdown();
        skull.completeExceptionally(new IllegalStateException("skull lookup failed"));

        assertThat(calls).containsExactly("stash crate 1 OFFLINE_GIVE", "stash skull 2 OFFLINE_GIVE");
        assertThat(hops).isEmpty();
        assertThat(logs).containsExactly(
            "info Settled {} give(s) that had not reached their target during shutdown. [1]",
            "warn Building {} for {} failed after shutdown settled the give [2x voucher 'skull', Steve,"
                + " java.lang.IllegalStateException: skull lookup failed]");
    }

    @Test
    void settlesOnlyTheBuiltGrantsOnceEveryBuildHasFinished() {
        stashOverflow(true);

        service.give(player, List.of(grant("crate", 3), grant("fails", 2), grant("single_key", 2)));
        enabled.set(false);
        service.settleForShutdown();
        hops.getFirst().deliver();

        assertThat(calls).containsExactly("stash crate 3 OFFLINE_GIVE", "stash single_key 2 OFFLINE_GIVE");
    }

    @Test
    void hopsOnceEveryGrantIsBuiltWhenSomeFinishLater() {
        stashOverflow(true);
        CompletableFuture<List<ItemStack>> skull = new CompletableFuture<>();
        pending.put("skull", skull);

        service.give(player, List.of(grant("crate", 1), grant("skull", 2)));
        assertThat(hops).isEmpty();

        skull.complete(stacks("skull", 2));
        assertThat(hops).hasSize(1);
        hops.getFirst().deliver();
        assertThat(calls).containsExactly("add crate x1", "add skull x2");
    }

    @Test
    void deliversTheOtherGrantsWhenOneAddFailsAndRethrowsTheFailure() {
        stashOverflow(true);

        service.give(player, List.of(grant("boom", 1), grant("crate", 2)));

        assertThatThrownBy(() -> hops.getFirst().deliver()).hasMessage("inventory failed");
        assertThat(calls).containsExactly("add crate x2");
    }

    @Test
    void logsTheGrantWhoseStashFailsAndStashesTheOthersWhenTheTargetLogsOut() {
        service.overflowPolicy((target, voucherId, amount, source) -> {
            if (voucherId.equals("crate")) {
                throw new IllegalStateException("storage failed");
            }
            calls.add("stash " + voucherId + " " + amount + " " + source);
        }, () -> true);

        service.give(player, List.of(grant("crate", 1), grant("gem", 2)));
        hops.getFirst().retired().run();
        removed.set(true);
        service.give(player, List.of(grant("crate", 3), grant("fails", 1), grant("gem", 4)));

        assertThat(calls).containsExactly("stash gem 2 OFFLINE_GIVE", "stash gem 4 OFFLINE_GIVE");
        assertThat(logs).containsExactly(
            "warn Could not stash {}x voucher '{}' for {} [1, crate, Steve, java.lang.IllegalStateException:"
                + " storage failed]",
            "warn Failed to give {} to {} [1x voucher 'fails', Steve, java.lang.IllegalStateException: skull lookup"
                + " failed]",
            "warn Could not stash {}x voucher '{}' for {} [3, crate, Steve, java.lang.IllegalStateException:"
                + " storage failed]");
    }

    @Test
    void deliverNowAddsTheItemsWithoutAHop() {
        stashOverflow(true);

        service.deliverNow(player, voucher("crate"), stacks("crate", 3));
        service.deliverNow(player, voucher("single_key"), stacks("single_key", 2));

        assertThat(hops).isEmpty();
        assertThat(calls).containsExactly("add crate x3", "add single_key x1, single_key x1");
        assertThat(overflowReads).hasValue(0);
    }

    @Test
    void deliverNowStashesTheRemainderAsOverflowWhenThePolicySaysStash() {
        stashOverflow(true);
        room = 1;

        service.deliverNow(player, voucher("single_key"), stacks("single_key", 4));

        assertThat(calls).containsExactly("add single_key x1, single_key x1, single_key x1, single_key x1",
            "stash single_key 3 OVERFLOW");
        assertThat(overflowReads).hasValue(1);
    }

    @Test
    void deliverNowDropsTheRemainderWhenThePolicySaysDropOrNoStashIsSet() {
        stashOverflow(false);
        room = 2;
        service.deliverNow(player, voucher("crate"), stacks("crate", 5));

        VoucherGiveService noStash = new VoucherGiveService(this::items, new Scheduler(plugin()), logger());
        noStash.deliverNow(player, voucher("key"), stacks("key", 4));

        assertThat(calls).containsExactly("add crate x5", "drop crate x3", "add key x4", "drop key x4");
        assertThat(overflowReads).hasValue(1);
    }

    @Test
    void deliverNowReadsThePolicyOncePerDelivery() {
        stashOverflow(true);
        room = 0;

        service.deliverNow(player, voucher("crate"), stacks("crate", 2));
        service.deliverNow(player, voucher("gem"), stacks("gem", 1));

        assertThat(calls).containsExactly("add crate x2", "stash crate 2 OVERFLOW", "add gem x1",
            "stash gem 1 OVERFLOW");
        assertThat(overflowReads).hasValue(2);
    }

    @Test
    void deliverNowRethrowsAFailingAddOrAFailingStash() {
        stashOverflow(true);
        assertThatThrownBy(() -> service.deliverNow(player, voucher("boom"), stacks("boom", 1)))
            .isInstanceOf(IllegalStateException.class)
            .hasMessage("inventory failed");

        service.overflowPolicy((target, voucherId, amount, source) -> {
            throw new IllegalStateException("storage failed");
        }, () -> true);
        room = 1;
        assertThatThrownBy(() -> service.deliverNow(player, voucher("crate"), stacks("crate", 3)))
            .hasMessage("storage failed");

        assertThat(calls).containsExactly("add crate x3");
        assertThat(hops).isEmpty();
    }

    @Test
    void bundleServiceGivesAPlanInOneDeliveryAndCountsOneBundleGivePerPlayer() {
        stashOverflow(true);
        VoucherRegistry registry = new VoucherRegistry();
        registry.register(voucher("crate"));
        registry.register(voucher("gem"));
        MetricCounters counters = new MetricCounters();
        BundleService bundles = new BundleService(registry, service, counters);
        VoucherBundle starter = new VoucherBundle("starter", null, true,
            List.of(new VoucherBundle.Entry("crate", 2), new VoucherBundle.Entry("gone", 1),
                new VoucherBundle.Entry("gem", 1)));
        VoucherBundle empty = new VoucherBundle("empty", null, true, List.of(new VoucherBundle.Entry("gone", 1)));

        bundles.give(player, bundles.plan(starter, 3));
        bundles.give(player, bundles.plan(empty, 1));

        assertThat(hops).hasSize(1);
        hops.getFirst().deliver();
        assertThat(calls).containsExactly("add crate x6", "add gem x3");
        assertThat(counters.bundleGives()).isEqualTo(1);
    }

    @Test
    void bundleServiceGivesOrStashesABundleWholeOrNotAtAll() {
        stashOverflow(true);
        MetricCounters counters = new MetricCounters();
        BundleService bundles = new BundleService(bundleRegistry(), service, counters);
        VoucherGiveService.StashSink sink = (target, voucherId, amount, source) ->
            calls.add("stash " + voucherId + " " + amount + " " + source);

        assertThat(bundles.giveWhole(player, "STARTER", 2)).isTrue();
        assertThat(bundles.stashWhole(sink, PLAYER_ID, "starter", 1, StashSource.API)).isTrue();
        assertThat(bundles.giveWhole(player, "starter", 0)).isFalse();
        assertThat(bundles.giveWhole(player, "starter", 2305)).isFalse();
        assertThat(bundles.giveWhole(player, null, 1)).isFalse();
        assertThat(bundles.giveWhole(player, "missing", 1)).isFalse();
        assertThat(bundles.giveWhole(player, "off", 1)).isFalse();
        assertThat(bundles.giveWhole(player, "partial", 1)).isFalse();
        assertThat(bundles.stashWhole(sink, PLAYER_ID, "partial", 1, StashSource.API)).isFalse();
        assertThat(bundles.giveWhole(player, "big", 2)).isFalse();

        assertThat(hops).hasSize(1);
        hops.getFirst().deliver();
        assertThat(calls).containsExactly("stash crate 2 API", "stash gem 1 API", "add crate x4", "add gem x2");
        assertThat(counters.bundleGives()).isEqualTo(2);
    }

    @Test
    void bundleServiceGivesWhatCanBeGivenOfABundleAndSaysWhatWasLeftOut() {
        stashOverflow(true);
        MetricCounters counters = new MetricCounters();
        BundleService bundles = new BundleService(bundleRegistry(), service, counters);

        assertThat(bundles.giveAvailable(player, "partial", 1)).containsExactly(
            "bundle 'partial' lists vouchers that are not loaded, which were left out: gone, lost");
        assertThat(bundles.giveAvailable(player, "big", 2)).containsExactly(
            "bundle 'big' given 2 times would give more than 2304 of crate, gem at once, which were left out");
        assertThat(bundles.giveAvailable(player, "starter", 1)).isEmpty();
        assertThatThrownBy(() -> bundles.giveAvailable(player, "missing", 1))
            .isInstanceOf(RewardResolutionException.class).hasMessage("no bundle 'missing' is loaded");
        assertThatThrownBy(() -> bundles.giveAvailable(player, "off", 1))
            .isInstanceOf(RewardResolutionException.class).hasMessage("bundle 'off' is disabled");
        assertThatThrownBy(() -> bundles.giveAvailable(player, "starter", 0))
            .isInstanceOf(RewardResolutionException.class).hasMessage("the bundle amount must be at least 1, was 0");

        assertThat(hops).hasSize(2);
        hops.forEach(Hop::deliver);
        assertThat(calls).containsExactly("add gem x3", "add crate x2", "add gem x1");
        assertThat(counters.bundleGives()).isEqualTo(2);
    }

    /**
     * Loads {@code crate} and {@code gem} and the bundles {@code starter} (both), {@code partial} (gem and two
     * vouchers that are not loaded), {@code big} (two entries over the cap when given twice), and {@code off}.
     */
    private VoucherRegistry bundleRegistry() {
        VoucherRegistry registry = new VoucherRegistry();
        registry.register(voucher("crate"));
        registry.register(voucher("gem"));
        registry.register(new VoucherBundle("starter", null, true,
            List.of(new VoucherBundle.Entry("crate", 2), new VoucherBundle.Entry("gem", 1))));
        registry.register(new VoucherBundle("partial", null, true, List.of(new VoucherBundle.Entry("gone", 1),
            new VoucherBundle.Entry("gem", 3), new VoucherBundle.Entry("lost", 2))));
        registry.register(new VoucherBundle("big", null, true, List.of(new VoucherBundle.Entry("crate", 2000),
            new VoucherBundle.Entry("gem", 1500))));
        registry.register(new VoucherBundle("off", null, false, List.of(new VoucherBundle.Entry("crate", 1))));
        return registry;
    }

    @Test
    void countsTheAmountsOfStacks() {
        assertThat(VoucherGiveService.count(List.of())).isZero();
        assertThat(VoucherGiveService.count(List.of(stack("a", 3), stack("a", 1), stack("b", 64)))).isEqualTo(68);
    }

    private static ItemStack stack(String label, int amount) {
        return new ItemStack() {
            private int count = amount;

            @Override
            public int getAmount() {
                return count;
            }

            @Override
            public void setAmount(int value) {
                count = value;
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
                return label + " x" + count;
            }
        };
    }

    private Plugin plugin() {
        return proxy(Plugin.class, (method, args) -> switch (method) {
            case "isEnabled" -> enabled.get();
            case "getName" -> "ProVouchers";
            default -> throw new UnsupportedOperationException(method);
        });
    }

    private Player player() {
        PlayerInventory inventory = proxy(PlayerInventory.class, (method, args) -> {
            if (!method.equals("addItem")) {
                throw new UnsupportedOperationException(method);
            }
            ItemStack[] added = (ItemStack[]) args[0];
            if (Arrays.stream(added).anyMatch(stack -> stack.toString().startsWith("boom"))) {
                throw new IllegalStateException("inventory failed");
            }
            calls.add("add " + Arrays.stream(added).map(Object::toString).collect(Collectors.joining(", ")));
            HashMap<Integer, ItemStack> leftovers = new HashMap<>();
            for (int i = 0; i < added.length; i++) {
                int fits = Math.min(room, added[i].getAmount());
                room -= fits;
                if (fits < added[i].getAmount()) {
                    added[i].setAmount(added[i].getAmount() - fits);
                    leftovers.put(i, added[i]);
                }
            }
            return leftovers;
        });
        World world = proxy(World.class, (method, args) -> {
            if (!method.equals("dropItemNaturally") || args.length != 2) {
                throw new UnsupportedOperationException(method);
            }
            calls.add("drop " + args[1]);
            return null;
        });
        EntityScheduler scheduler = proxy(EntityScheduler.class, (method, args) -> {
            if (!method.equals("run")) {
                throw new UnsupportedOperationException(method);
            }
            if (removed.get()) {
                return null;
            }
            @SuppressWarnings("unchecked")
            Consumer<ScheduledTask> task = (Consumer<ScheduledTask>) args[1];
            hops.add(new Hop(task, (Runnable) args[2]));
            return proxy(ScheduledTask.class, (name, ignored) -> {
                throw new UnsupportedOperationException(name);
            });
        });
        return proxy(Player.class, (method, args) -> switch (method) {
            case "getUniqueId" -> PLAYER_ID;
            case "getName" -> "Steve";
            case "getInventory" -> inventory;
            case "getWorld" -> world;
            case "getLocation" -> null;
            case "getScheduler" -> scheduler;
            default -> throw new UnsupportedOperationException(method);
        });
    }

    private ComponentLogger logger() {
        return proxy(ComponentLogger.class, (method, args) -> {
            if (!method.equals("warn") && !method.equals("info")) {
                throw new UnsupportedOperationException(method);
            }
            List<Object> values = new ArrayList<>();
            for (int i = 1; i < args.length; i++) {
                if (args[i] instanceof Object[] array) {
                    values.addAll(Arrays.asList(array));
                } else {
                    values.add(args[i]);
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

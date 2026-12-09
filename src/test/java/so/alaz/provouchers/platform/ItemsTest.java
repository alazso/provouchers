package so.alaz.provouchers.platform;

import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.PlayerInventory;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/** Overflow splitting and dropping of {@link Items}. */
class ItemsTest {

    private final Location feet = new Location(null, 0, 64, 0);
    /** Inventory adds and drops, in order. */
    private final List<String> calls = new ArrayList<>();
    private int room;

    @Test
    void anItemWithinItsMaxStackSizeIsReturnedAloneAndAsIs() {
        FakeItem full = new FakeItem("diamond", 64, 64);
        FakeItem sword = new FakeItem("sword", 1, 1);

        assertThat(Items.splitToMaxStacks(full)).containsExactly(full);
        assertThat(Items.splitToMaxStacks(sword)).containsExactly(sword);
    }

    @Test
    void aLargerItemIsSplitIntoFullStacksThenTheRemainderAndIsNotChanged() {
        FakeItem diamonds = new FakeItem("diamond", 200, 64);

        List<ItemStack> stacks = Items.splitToMaxStacks(diamonds);

        assertThat(stacks).extracting(Object::toString)
            .containsExactly("diamond x64", "diamond x64", "diamond x64", "diamond x8");
        assertThat(stacks).doesNotContain(diamonds);
        assertThat(diamonds.getAmount()).isEqualTo(200);
        assertThat(Items.splitToMaxStacks(new FakeItem("pearl", 32, 16))).extracting(Object::toString)
            .containsExactly("pearl x16", "pearl x16");
        assertThat(Items.splitToMaxStacks(new FakeItem("gem", 100, 99))).extracting(Object::toString)
            .containsExactly("gem x99", "gem x1");
        assertThat(Items.splitToMaxStacks(new FakeItem("sword", 3, 1))).extracting(Object::toString)
            .containsExactly("sword x1", "sword x1", "sword x1");
    }

    @Test
    void aMaxStackSizeBelowOneCountsAsOne() {
        assertThat(Items.splitToMaxStacks(new FakeItem("odd", 2, 0))).extracting(Object::toString)
            .containsExactly("odd x1", "odd x1");
    }

    @Test
    void giveOrDropDropsWhatDoesNotFitAtTheFeetInStacksOfAtMostTheMaxStackSize() {
        Player player = player();
        room = 10;
        Items.giveOrDrop(player, new FakeItem("diamond", 140, 64));
        Items.giveOrDrop(player, new FakeItem("pearl", 5, 16));
        room = 20;
        Items.giveOrDrop(player, new FakeItem("gold", 20, 64));

        assertThat(calls).containsExactly("add diamond x140", "drop diamond x64", "drop diamond x64",
            "drop diamond x2", "add pearl x5", "drop pearl x5", "add gold x20");
    }

    @Test
    void giveOrDropReturnsHowManyItemsWereNeitherAddedNorDropped() {
        Player player = player();
        room = 10;

        assertThat(Items.giveOrDrop(player, new FakeItem("diamond", 140, 64))).isZero();
        assertThat(Items.giveOrDrop(player, new FakeItem("sword", Items.MAX_DROPPED_STACKS + 7, 1))).isEqualTo(7);
        assertThat(calls.stream().filter(call -> call.startsWith("drop sword"))).hasSize(Items.MAX_DROPPED_STACKS);
    }

    @Test
    void splitsIntoAtMostTheMostStacksOneDropSpawns() {
        List<ItemStack> stacks = Items.splitToMaxStacks(new FakeItem("stone", Integer.MAX_VALUE, 1));

        assertThat(stacks).hasSize(Items.MAX_DROPPED_STACKS).allSatisfy(stack -> assertThat(stack.getAmount()).isOne());
    }

    /** A player whose inventory takes {@link #room} more items in all and whose world records each drop. */
    private Player player() {
        PlayerInventory inventory = proxy(PlayerInventory.class, (method, args) -> {
            if (!method.equals("addItem")) {
                throw new UnsupportedOperationException(method);
            }
            ItemStack[] added = (ItemStack[]) args[0];
            HashMap<Integer, ItemStack> leftovers = new HashMap<>();
            for (int i = 0; i < added.length; i++) {
                calls.add("add " + added[i]);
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
            if (!method.equals("dropItemNaturally") || args.length != 2 || args[0] != feet) {
                throw new UnsupportedOperationException(method);
            }
            calls.add("drop " + args[1]);
            return null;
        });
        return proxy(Player.class, (method, args) -> switch (method) {
            case "getInventory" -> inventory;
            case "getWorld" -> world;
            case "getLocation" -> feet;
            default -> throw new UnsupportedOperationException(method);
        });
    }

    @FunctionalInterface
    private interface Handler {
        Object handle(String method, Object[] args);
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

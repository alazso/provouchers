package so.alaz.provouchers.platform;

import org.bukkit.inventory.ItemStack;
import org.jetbrains.annotations.Nullable;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class InventoryFitTest {

    /** The number of storage slots in a player inventory: the hotbar and the three rows above it. */
    private static final int STORAGE_SLOTS = 36;

    @Test
    void theFitCheckFollowsAddItem() {
        ItemStack[] empty = new ItemStack[STORAGE_SLOTS];
        ItemStack[] partial = new ItemStack[STORAGE_SLOTS];
        Arrays.setAll(partial, slot -> item("dirt", 64));
        partial[3] = item("diamond", 60);
        partial[7] = item("diamond", 63);
        partial[9] = item("air", 0);

        assertThat(InventoryFit.fits(empty, 99, List.of(item("diamond", 36 * 64)))).isTrue();
        assertThat(InventoryFit.fits(empty, 99, List.of(item("diamond", 36 * 64 + 1)))).isFalse();
        assertThat(InventoryFit.fits(empty, 16, List.of(item("diamond", 36 * 16 + 1)))).isFalse();
        assertThat(InventoryFit.fits(partial, 99, List.of(item("diamond", 5 + 64)))).isTrue();
        assertThat(InventoryFit.fits(partial, 99, List.of(item("diamond", 5 + 65)))).isFalse();
        assertThat(InventoryFit.fits(partial, 99, List.of(item("sword", 1, 1), item("sword", 1, 1)))).isFalse();
        assertThat(InventoryFit.fits(partial, 99, List.of(item("sword", 1, 1)))).isTrue();
    }

    @Test
    void onlySimilarPartialStacksTakeMore() {
        ItemStack[] storage = new ItemStack[STORAGE_SLOTS];
        Arrays.setAll(storage, slot -> item("dirt", 10));
        storage[20] = item("diamond", 60);

        assertThat(InventoryFit.fits(storage, 99, List.of(item("diamond", 4)))).isTrue();
        assertThat(InventoryFit.fits(storage, 99, List.of(item("diamond", 5)))).isFalse();
        assertThat(InventoryFit.fits(storage, 99, List.of(item("dirt", 35 * 54)))).isTrue();
        assertThat(InventoryFit.fits(storage, 99, List.of(item("dirt", 35 * 54 + 1)))).isFalse();
    }

    @Test
    void aLaterStackFillsWhatAnEarlierStackLeftFreeInItsSlot() {
        ItemStack[] storage = new ItemStack[STORAGE_SLOTS];
        Arrays.setAll(storage, slot -> item("dirt", 64));
        storage[5] = null;

        assertThat(InventoryFit.fits(storage, 99, List.of(item("diamond", 32), item("diamond", 32)))).isTrue();
        assertThat(InventoryFit.fits(storage, 99, List.of(item("diamond", 32), item("diamond", 33)))).isFalse();
        assertThat(InventoryFit.fits(storage, 99, List.of(item("diamond", 1), item("sword", 1, 1)))).isFalse();
        assertThat(InventoryFit.fits(storage, 16, List.of(item("diamond", 8), item("diamond", 8)))).isTrue();
        assertThat(InventoryFit.fits(storage, 16, List.of(item("diamond", 8), item("diamond", 9)))).isFalse();
    }

    @Test
    void theStorageAndTheStacksAreNotChanged() {
        ItemStack[] storage = new ItemStack[STORAGE_SLOTS];
        storage[0] = item("diamond", 60);
        storage[1] = item("air", 0);
        ItemStack[] before = storage.clone();
        ItemStack added = item("diamond", 70);

        assertThat(InventoryFit.fits(storage, 99, List.of(added))).isTrue();

        assertThat(storage).containsExactly(before);
        assertThat(storage[0].getAmount()).isEqualTo(60);
        assertThat(storage[1].getAmount()).isZero();
        assertThat(added.getAmount()).isEqualTo(70);
    }

    @Test
    void anEmptyInventoryFitsAndAFullOneOfOtherItemsDoesNot() {
        ItemStack[] full = new ItemStack[STORAGE_SLOTS];
        Arrays.setAll(full, slot -> item("dirt", 64));

        assertThat(InventoryFit.fits(new ItemStack[STORAGE_SLOTS], 99, List.of(item("voucher", 1)))).isTrue();
        assertThat(InventoryFit.fits(full, 99, List.of(item("voucher", 1)))).isFalse();
        assertThat(InventoryFit.fits(full, 99, List.of())).isTrue();
    }

    @Test
    void nonStackableSinglesNeedOneFreeSlotEach() {
        ItemStack[] storage = withFreeSlots(3);

        assertThat(InventoryFit.fits(storage, 99, singles("sword", 3))).isTrue();
        assertThat(InventoryFit.fits(storage, 99, singles("sword", 4))).isFalse();
    }

    @Test
    void anOversizedStackSplitsAcrossSlotsAtTheItemsMaximum() {
        ItemStack pearls = item("pearl", 64, 16);

        assertThat(InventoryFit.fits(withFreeSlots(4), 99, List.of(pearls))).isTrue();
        assertThat(InventoryFit.fits(withFreeSlots(3), 99, List.of(pearls))).isFalse();
    }

    @Test
    void anInventoryMaximumBelowTheItemsCapsEachSlot() {
        assertThat(InventoryFit.fits(withFreeSlots(2), 64, List.of(item("diamond", 128)))).isTrue();
        assertThat(InventoryFit.fits(withFreeSlots(2), 32, List.of(item("diamond", 64)))).isTrue();
        assertThat(InventoryFit.fits(withFreeSlots(2), 32, List.of(item("diamond", 65)))).isFalse();
    }

    @Test
    void nullAirAndZeroAmountSlotsAreFree() {
        ItemStack[] storage = new ItemStack[STORAGE_SLOTS];
        Arrays.setAll(storage, slot -> item("dirt", 64));
        storage[0] = null;
        storage[10] = item("air", 0);
        storage[20] = item("diamond", 0);

        assertThat(InventoryFit.fits(storage, 99, singles("sword", 3))).isTrue();
        assertThat(InventoryFit.fits(storage, 99, singles("sword", 4))).isFalse();
    }

    /** Storage slots full of dirt except for the first {@code free} slots. */
    private static ItemStack[] withFreeSlots(int free) {
        ItemStack[] storage = new ItemStack[STORAGE_SLOTS];
        Arrays.setAll(storage, slot -> slot < free ? null : item("dirt", 64));
        return storage;
    }

    private static List<ItemStack> singles(String type, int count) {
        List<ItemStack> stacks = new ArrayList<>(count);
        for (int i = 0; i < count; i++) {
            stacks.add(item(type, 1, 1));
        }
        return stacks;
    }

    private static ItemStack item(String type, int amount) {
        return item(type, amount, 64);
    }

    private static ItemStack item(String type, int amount, int maxStack) {
        return new FakeItem(type, amount, maxStack);
    }

    /**
     * An item stand-in that needs no server. Two items are similar when they have the same type, whatever their
     * amounts. An {@code air} item, or any item with an amount of 0 or less, is empty. An item is equal only to
     * itself.
     */
    private static final class FakeItem extends ItemStack {

        private final String type;
        private final int maxStack;
        private int amount;

        FakeItem(String type, int amount, int maxStack) {
            this.type = type;
            this.amount = amount;
            this.maxStack = maxStack;
        }

        @Override
        public int getAmount() {
            return amount;
        }

        @Override
        public void setAmount(int value) {
            amount = value;
        }

        @Override
        public int getMaxStackSize() {
            return maxStack;
        }

        @Override
        public boolean isEmpty() {
            return type.equals("air") || amount <= 0;
        }

        @Override
        public boolean isSimilar(@Nullable ItemStack other) {
            return other instanceof FakeItem item && item.type.equals(type);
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
            return type + " x" + amount;
        }
    }
}

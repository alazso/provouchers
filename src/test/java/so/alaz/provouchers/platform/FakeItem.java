package so.alaz.provouchers.platform;

import org.bukkit.inventory.ItemStack;
import org.jetbrains.annotations.Nullable;

/**
 * An item stand-in that needs no server. Two items are similar when they have the same type, whatever their amounts.
 * An {@code air} item, or any item with an amount of 0 or less, is empty. An item is equal only to itself, and a
 * clone is a new item of the same type, amount and maximum stack size.
 */
public final class FakeItem extends ItemStack {

    private final String type;
    private final int maxStack;
    private int amount;

    public FakeItem(String type, int amount, int maxStack) {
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
    public FakeItem clone() {
        return new FakeItem(type, amount, maxStack);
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

package so.alaz.provouchers.platform;

import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;

import java.util.ArrayList;
import java.util.List;

/** Inventory delivery and overflow drops shared by item rewards and voucher gives. */
public final class Items {

    /** The most item entities one {@link #drop} spawns: the largest voucher give, one item each. */
    public static final int MAX_DROPPED_STACKS = 2304;

    private Items() {
    }

    /**
     * Adds the item to the player's inventory and drops whatever does not fit at their feet, as {@link #drop}
     * does, and returns how many items were neither added nor dropped. Must run on the player's region thread.
     */
    public static int giveOrDrop(Player player, ItemStack item) {
        int notDropped = 0;
        for (ItemStack leftover : player.getInventory().addItem(item).values()) {
            notDropped += drop(player, leftover);
        }
        return notDropped;
    }

    /**
     * Drops {@code item} at the player's feet as the stacks of {@link #splitToMaxStacks}, one item entity each, and
     * returns how many items were not dropped because they lie beyond the first {@link #MAX_DROPPED_STACKS}
     * stacks. An item entity holding more than 99 items is not saved with its chunk, so it is deleted when the
     * chunk unloads. Must run on the player's region thread.
     */
    public static int drop(Player player, ItemStack item) {
        World world = player.getWorld();
        Location feet = player.getLocation();
        int dropped = 0;
        for (ItemStack stack : splitToMaxStacks(item)) {
            world.dropItemNaturally(feet, stack);
            dropped += stack.getAmount();
        }
        return item.getAmount() - dropped;
    }

    /**
     * Splits {@code item} into at most {@link #MAX_DROPPED_STACKS} stacks of at most its maximum stack size, where
     * a maximum below 1 counts as 1: full stacks first, then the remainder. An item within that size is returned
     * alone and as is. A larger one is returned as copies and is not changed; items beyond the last stack are left
     * out.
     */
    public static List<ItemStack> splitToMaxStacks(ItemStack item) {
        int max = Math.max(1, item.getMaxStackSize());
        int amount = item.getAmount();
        if (amount <= max) {
            return List.of(item);
        }
        int count = (int) Math.min(MAX_DROPPED_STACKS, ((long) amount + max - 1) / max);
        List<ItemStack> stacks = new ArrayList<>(count);
        long left = amount;
        for (int i = 0; i < count; i++) {
            int size = (int) Math.min(left, max);
            stacks.add(item.asQuantity(size));
            left -= size;
        }
        return stacks;
    }
}

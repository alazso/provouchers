package so.alaz.provouchers.gui;

import org.bukkit.Location;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.inventory.ClickType;
import org.bukkit.event.inventory.InventoryAction;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryCloseEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.event.inventory.InventoryType;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.InventoryView;
import org.bukkit.inventory.ItemStack;
import org.jetbrains.annotations.Nullable;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Proxy;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The cancelling of clicks and drags in menu views by {@link GuiListener}, at both of its priorities. An inventory
 * without a location fails a holder lookup that would take a block snapshot, and a block inventory fails any
 * holder lookup, since Paper reads that holder from the world.
 */
class GuiListenerTest {

    /** Slots 0 to 26 of a view are its top inventory and 27 to 62 the player's own inventory below it. */
    private static final int TOP_SIZE = 27;
    private static final int OWN_SLOT = 40;
    private static final ItemStack ITEM = new ItemStack() {
    };

    private final GuiListener listener = new GuiListener(new GuiManager(null));
    private final Inventory own = inventory(null, 36);
    private final InventoryView menu = view(inventory(new GuiHolder(), TOP_SIZE));
    private final InventoryView chest = view(block(TOP_SIZE));
    private final InventoryView custom = view(inventory(null, TOP_SIZE));

    @Test
    void cancelsAClickInAMenuViewAgainAfterAnotherPluginUncancelledIt() {
        InventoryClickEvent click = click(menu, OWN_SLOT);

        listener.onClick(click);
        assertThat(click.isCancelled()).isTrue();
        click.setCancelled(false);
        listener.onClickLate(click);

        assertThat(click.isCancelled()).isTrue();
    }

    @Test
    void leavesAClickOutsideMenusAsItIs() {
        for (InventoryView view : List.of(chest, custom)) {
            InventoryClickEvent click = click(view, 3);

            listener.onClick(click);
            listener.onClickLate(click);

            assertThat(click.isCancelled()).isFalse();
        }
    }

    @Test
    void cancelsADragIntoAMenuAgainAfterAnotherPluginUncancelledIt() {
        InventoryDragEvent drag = drag(menu, 5, OWN_SLOT);

        listener.onDrag(drag);
        assertThat(drag.isCancelled()).isTrue();
        drag.setCancelled(false);
        listener.onDragLate(drag);

        assertThat(drag.isCancelled()).isTrue();
    }

    @Test
    void leavesADragOnlyIntoThePlayersOwnInventoryOrOutsideMenusAsItIs() {
        InventoryDragEvent below = drag(menu, 30, OWN_SLOT);
        InventoryDragEvent elsewhere = drag(chest, 5);

        for (InventoryDragEvent drag : List.of(below, elsewhere)) {
            listener.onDrag(drag);
            listener.onDragLate(drag);
        }

        assertThat(below.isCancelled()).isFalse();
        assertThat(elsewhere.isCancelled()).isFalse();
    }

    @Test
    void closingAMenuReadsItsHolderWithoutASnapshotAndClosingABlockInventoryLeavesItsHolderUnread() {
        Player player = proxy(Player.class, (method, args) -> switch (method) {
            case "getUniqueId" -> UUID.randomUUID();
            default -> throw new UnsupportedOperationException(method);
        });
        GuiHolder holder = new GuiHolder();
        holder.session = new GuiSession(player, PaginatedGui.builder(1).content(List.of()).build(),
            new GuiManager(null));

        listener.onClose(new InventoryCloseEvent(view(inventory(holder, TOP_SIZE))));
        listener.onClose(new InventoryCloseEvent(chest));
        listener.onClose(new InventoryCloseEvent(custom));
    }

    @Test
    void theRepeatedCancelsListenAtHighest() throws NoSuchMethodException {
        assertThat(priority("onClick", InventoryClickEvent.class)).isEqualTo(EventPriority.NORMAL);
        assertThat(priority("onDrag", InventoryDragEvent.class)).isEqualTo(EventPriority.NORMAL);
        assertThat(priority("onClickLate", InventoryClickEvent.class)).isEqualTo(EventPriority.HIGHEST);
        assertThat(priority("onDragLate", InventoryDragEvent.class)).isEqualTo(EventPriority.HIGHEST);
    }

    private static EventPriority priority(String method, Class<?> event) throws NoSuchMethodException {
        return GuiListener.class.getMethod(method, event).getAnnotation(EventHandler.class).priority();
    }

    private static InventoryClickEvent click(InventoryView view, int rawSlot) {
        return new InventoryClickEvent(view, InventoryType.SlotType.CONTAINER, rawSlot, ClickType.LEFT,
            InventoryAction.PICKUP_ALL);
    }

    private static InventoryDragEvent drag(InventoryView view, int... rawSlots) {
        Map<Integer, ItemStack> slots = new HashMap<>();
        for (int slot : rawSlots) {
            slots.put(slot, ITEM);
        }
        return new InventoryDragEvent(view, null, ITEM, false, slots);
    }

    private InventoryView view(Inventory top) {
        return proxy(InventoryView.class, (method, args) -> switch (method) {
            case "getTopInventory" -> top;
            case "getBottomInventory" -> own;
            case "getInventory" -> (int) args[0] < top.getSize() ? top : own;
            case "convertSlot" -> args[0];
            default -> throw new UnsupportedOperationException(method);
        });
    }

    private static Inventory inventory(@Nullable InventoryHolder holder, int size) {
        return proxy(Inventory.class, (method, args) -> switch (method) {
            case "getLocation" -> null;
            case "getHolder" -> {
                if (args.length != 1 || (boolean) args[0]) {
                    throw new AssertionError("the holder was read with a block snapshot");
                }
                yield holder;
            }
            case "getSize" -> size;
            default -> throw new UnsupportedOperationException(method);
        });
    }

    /** A container placed in the world, such as a chest. */
    private static Inventory block(int size) {
        Location location = new Location(null, 0, 64, 0);
        return proxy(Inventory.class, (method, args) -> switch (method) {
            case "getLocation" -> location;
            case "getHolder" -> throw new AssertionError("the holder of a block inventory was read");
            case "getSize" -> size;
            default -> throw new UnsupportedOperationException(method);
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

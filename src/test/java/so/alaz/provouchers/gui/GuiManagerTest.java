package so.alaz.provouchers.gui;

import org.bukkit.Location;
import org.bukkit.entity.Player;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.InventoryView;
import org.junit.jupiter.api.Test;

import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Proxy;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Whether {@link GuiManager#isOpen} sees a session's menu as the inventory its viewer has open, and which menus
 * {@link GuiManager#show} tracks.
 */
class GuiManagerTest {

    private static final Gui GUI = PaginatedGui.builder(1).content(List.of()).build();

    private final GuiManager manager = new GuiManager(null);
    private final UUID viewerId = UUID.randomUUID();
    private InventoryHolder topHolder;
    /** The location of the viewer's top inventory, set when it is a block container. */
    private Location topLocation;
    /** Whether the viewer's {@code openInventory} takes effect, or another plugin cancels it. */
    private boolean opens = true;
    private int closes;
    private final GuiSession session = new GuiSession(viewer(), GUI, manager);

    @Test
    void isOpenWhileItsMenuIsTheTopInventory() {
        topHolder = holderOf(session);

        assertThat(manager.isOpen(session)).isTrue();
    }

    @Test
    void isNotOpenOnceAnotherMenuIsOpen() {
        topHolder = holderOf(new GuiSession(viewer(), GUI, manager));

        assertThat(manager.isOpen(session)).isFalse();
    }

    @Test
    void isNotOpenOnceAnInventoryOfAnotherHolderIsOpen() {
        topHolder = proxy(InventoryHolder.class, (proxy, method, args) -> null);

        assertThat(manager.isOpen(session)).isFalse();
    }

    @Test
    void isNotOpenWhenTheTopInventoryHasNoHolder() {
        topHolder = null;

        assertThat(manager.isOpen(session)).isFalse();
    }

    @Test
    void isNotOpenWhileABlockInventoryIsOpenAndLeavesItsHolderUnread() {
        topLocation = new Location(null, 0, 64, 0);

        assertThat(manager.isOpen(session)).isFalse();
    }

    @Test
    void tracksAMenuThatOpened() {
        manager.show(session, menu(session));

        assertThat(manager.isOpen(session)).isTrue();
        manager.closeAll();
        assertThat(closes).isEqualTo(1);
    }

    @Test
    void dropsAMenuWhoseOpeningAnotherPluginCancelled() {
        opens = false;

        manager.show(session, menu(session));

        assertThat(manager.isOpen(session)).isFalse();
        manager.closeAll();
        assertThat(closes).isZero();
    }

    private static GuiHolder holderOf(GuiSession owner) {
        GuiHolder holder = new GuiHolder();
        holder.session = owner;
        return holder;
    }

    private static Inventory menu(GuiSession owner) {
        GuiHolder holder = holderOf(owner);
        return proxy(Inventory.class,
            (proxy, method, args) -> method.getName().equals("getHolder") ? holder : null);
    }

    private Player viewer() {
        Inventory top = proxy(Inventory.class, (proxy, method, args) -> switch (method.getName()) {
            case "getLocation" -> topLocation;
            case "getHolder" -> {
                if (topLocation != null) {
                    throw new AssertionError("the holder of a block inventory was read");
                }
                yield topHolder;
            }
            default -> null;
        });
        InventoryView view = proxy(InventoryView.class,
            (proxy, method, args) -> method.getName().equals("getTopInventory") ? top : null);
        return proxy(Player.class, (proxy, method, args) -> switch (method.getName()) {
            case "getOpenInventory" -> view;
            case "getUniqueId" -> viewerId;
            case "openInventory" -> {
                if (opens && args[0] instanceof Inventory opened) {
                    topHolder = opened.getHolder(false);
                }
                yield null;
            }
            case "closeInventory" -> {
                closes++;
                yield null;
            }
            default -> null;
        });
    }

    private static <T> T proxy(Class<T> type, InvocationHandler handler) {
        return type.cast(Proxy.newProxyInstance(type.getClassLoader(), new Class<?>[] {type}, handler));
    }
}

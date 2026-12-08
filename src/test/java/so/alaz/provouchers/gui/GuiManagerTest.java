package so.alaz.provouchers.gui;

import org.bukkit.entity.Player;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryView;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Proxy;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/** Whether {@link GuiManager#isOpen} sees a session's menu as the inventory its viewer has open. */
class GuiManagerTest {

    private static final Gui GUI = PaginatedGui.builder(1).content(List.of()).build();

    private final GuiManager manager = new GuiManager(null);
    private final Inventory menu = proxy(Inventory.class, (proxy, method, args) -> null);
    private final Inventory chest = proxy(Inventory.class, (proxy, method, args) -> null);
    private Inventory top = menu;
    private final GuiSession session = new GuiSession(viewer(), GUI, manager);

    @Test
    void isOpenWhileItsMenuIsTheTopInventory() {
        session.inventory = menu;

        assertThat(manager.isOpen(session)).isTrue();
    }

    @Test
    void isNotOpenOnceTheViewerHasAnotherInventoryOpen() {
        session.inventory = menu;
        top = chest;

        assertThat(manager.isOpen(session)).isFalse();
    }

    @Test
    void isNotOpenBeforeItsInventoryIsMade() {
        assertThat(manager.isOpen(session)).isFalse();
    }

    private Player viewer() {
        InventoryView view = proxy(InventoryView.class,
            (proxy, method, args) -> method.getName().equals("getTopInventory") ? top : null);
        return proxy(Player.class,
            (proxy, method, args) -> method.getName().equals("getOpenInventory") ? view : null);
    }

    private static <T> T proxy(Class<T> type, java.lang.reflect.InvocationHandler handler) {
        return type.cast(Proxy.newProxyInstance(type.getClassLoader(), new Class<?>[] {type}, handler));
    }
}

package so.alaz.provouchers.gui;

import org.bukkit.entity.Player;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.InventoryView;
import org.junit.jupiter.api.Test;

import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Proxy;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/** Whether {@link GuiManager#isOpen} sees a session's menu as the inventory its viewer has open. */
class GuiManagerTest {

    private static final Gui GUI = PaginatedGui.builder(1).content(List.of()).build();

    private final GuiManager manager = new GuiManager(null);
    private InventoryHolder topHolder;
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

    private static GuiHolder holderOf(GuiSession owner) {
        GuiHolder holder = new GuiHolder();
        holder.session = owner;
        return holder;
    }

    private Player viewer() {
        Inventory top = proxy(Inventory.class,
            (proxy, method, args) -> method.getName().equals("getHolder") ? topHolder : null);
        InventoryView view = proxy(InventoryView.class,
            (proxy, method, args) -> method.getName().equals("getTopInventory") ? top : null);
        return proxy(Player.class,
            (proxy, method, args) -> method.getName().equals("getOpenInventory") ? view : null);
    }

    private static <T> T proxy(Class<T> type, InvocationHandler handler) {
        return type.cast(Proxy.newProxyInstance(type.getClassLoader(), new Class<?>[] {type}, handler));
    }
}

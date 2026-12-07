package so.alaz.provouchers.gui;

import org.bukkit.entity.Player;
import org.bukkit.event.inventory.ClickType;
import org.bukkit.inventory.ItemStack;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Proxy;
import java.util.Collections;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/** The page {@link PaginatedGui} draws and the page its navigation steps from. */
class PaginatedGuiTest {

    private static final ItemStack ITEM = new ItemStack() {
    };
    private static final int PREVIOUS = 9;
    private static final int NEXT = 17;

    /** Two rows: nine content slots over the navigation row, so ten buttons make two pages. */
    private final PaginatedGui gui = PaginatedGui.builder(2)
        .content(Collections.nCopies(10, Button.display(ITEM)))
        .navigation(PREVIOUS, NEXT, ITEM, ITEM)
        .build();
    private final GuiSession session = new GuiSession(player(), gui, new GuiManager(null));

    @Test
    void drawsTheLastPageForAPagePastItAndKeepsThatPage() {
        session.setPage(5);

        Map<Integer, Button> drawn = gui.render(session);

        assertThat(session.page()).isEqualTo(1);
        assertThat(drawn).containsKey(PREVIOUS).doesNotContainKey(NEXT);
    }

    @Test
    void previousGoesBackOnTheFirstClickAfterReopeningPastTheLastPage() {
        session.setPage(5);

        gui.render(session).get(PREVIOUS).onClick().handle(new GuiClick(session, ClickType.LEFT));

        assertThat(session.page()).isZero();
    }

    @Test
    void drawsTheFirstPageForANegativePage() {
        session.setPage(-3);

        Map<Integer, Button> drawn = gui.render(session);

        assertThat(session.page()).isZero();
        assertThat(drawn).containsKey(NEXT).doesNotContainKey(PREVIOUS);
    }

    private static Player player() {
        return (Player) Proxy.newProxyInstance(Player.class.getClassLoader(), new Class<?>[] {Player.class},
            (proxy, method, args) -> null);
    }
}

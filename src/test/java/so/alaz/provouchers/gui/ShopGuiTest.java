package so.alaz.provouchers.gui;

import org.bukkit.event.inventory.ClickType;
import org.junit.jupiter.api.Test;

import java.util.EnumSet;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

class ShopGuiTest {

    private static final Set<ClickType> ACCEPTED =
        EnumSet.of(ClickType.LEFT, ClickType.SHIFT_LEFT, ClickType.RIGHT, ClickType.SHIFT_RIGHT);

    @Test
    void actsOnLeftAndRightClicksWithOrWithoutShift() {
        for (ClickType type : ACCEPTED) {
            assertThat(ShopGui.acceptsClick(type)).as(type.name()).isTrue();
        }
    }

    @Test
    void ignoresEveryOtherClick() {
        for (ClickType type : new ClickType[] {ClickType.NUMBER_KEY, ClickType.DROP, ClickType.CONTROL_DROP,
            ClickType.DOUBLE_CLICK, ClickType.MIDDLE, ClickType.CREATIVE}) {
            assertThat(ShopGui.acceptsClick(type)).as(type.name()).isFalse();
        }
        for (ClickType type : ClickType.values()) {
            assertThat(ShopGui.acceptsClick(type)).as(type.name()).isEqualTo(ACCEPTED.contains(type));
        }
    }
}

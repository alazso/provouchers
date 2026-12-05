package so.alaz.provouchers.hook;

import org.bukkit.OfflinePlayer;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class EconomyHookTest {

    @Test
    void theScaleOfFractionalDigitsIsAtMostFourAndTwoWhenNoneAreReported() {
        assertThat(EconomyHook.scaleOf(-1)).isEqualTo(2);
        assertThat(EconomyHook.scaleOf(Integer.MIN_VALUE)).isEqualTo(2);
        assertThat(EconomyHook.scaleOf(0)).isZero();
        assertThat(EconomyHook.scaleOf(2)).isEqualTo(2);
        assertThat(EconomyHook.scaleOf(4)).isEqualTo(4);
        assertThat(EconomyHook.scaleOf(6)).isEqualTo(4);
    }

    @Test
    void anEconomyThatSaysNothingHasTwoDecimalPlacesAndNoText() {
        EconomyHook economy = new EconomyHook() {
            @Override
            public boolean has(OfflinePlayer player, double amount) {
                return false;
            }

            @Override
            public boolean withdraw(OfflinePlayer player, double amount) {
                return false;
            }

            @Override
            public boolean deposit(OfflinePlayer player, double amount) {
                return false;
            }

            @Override
            public String name() {
                return "Test";
            }

            @Override
            public boolean isAvailable() {
                return true;
            }
        };

        assertThat(economy.scale()).isEqualTo(2);
        assertThat(economy.format(10.5)).isNull();
    }
}

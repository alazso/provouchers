package so.alaz.provouchers.shop;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.minimessage.MiniMessage;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;

import static org.assertj.core.api.Assertions.assertThat;

class ShopPricesTest {

    private static final BigDecimal TEN = new BigDecimal("10.00");

    @Test
    void roundsThePriceHalfEvenToTheScale() {
        assertThat(ShopPrices.charge(BigDecimal.valueOf(9.995), 2)).isEqualTo(new BigDecimal("10.00"));
        assertThat(ShopPrices.charge(BigDecimal.valueOf(9.985), 2)).isEqualTo(new BigDecimal("9.98"));
        assertThat(ShopPrices.charge(BigDecimal.valueOf(12.5), 0)).isEqualTo(new BigDecimal("12"));
        assertThat(ShopPrices.charge(BigDecimal.valueOf(13.5), 0)).isEqualTo(new BigDecimal("14"));
        assertThat(ShopPrices.charge(BigDecimal.valueOf(100), 2)).isEqualTo(new BigDecimal("100.00"));
        assertThat(ShopPrices.charge(new BigDecimal("0.0001"), 4)).isEqualTo(new BigDecimal("0.0001"));
    }

    @Test
    void limitsTheScaleAsAnEconomysFractionalDigitsAreLimited() {
        assertThat(ShopPrices.charge(new BigDecimal("1.234567"), 6)).isEqualTo(new BigDecimal("1.2346"));
        assertThat(ShopPrices.charge(new BigDecimal("1.235"), -1)).isEqualTo(new BigDecimal("1.24"));
    }

    @Test
    void refusesAChargeThatIsNotAboveZero() {
        assertThat(ShopPrices.charge(BigDecimal.valueOf(0.004), 2)).isNull();
        assertThat(ShopPrices.charge(BigDecimal.valueOf(0.005), 2)).isNull();
        assertThat(ShopPrices.charge(BigDecimal.valueOf(0.4), 0)).isNull();
        assertThat(ShopPrices.charge(BigDecimal.ZERO, 2)).isNull();
        assertThat(ShopPrices.charge(BigDecimal.valueOf(-5), 2)).isNull();
    }

    @Test
    void refusesAChargeThatIsNotExactlyADouble() {
        assertThat(ShopPrices.charge(new BigDecimal("123456789012345.6789"), 4)).isNull();
        assertThat(ShopPrices.charge(new BigDecimal("1e400"), 2)).isNull();
        assertThat(ShopPrices.charge(new BigDecimal("12345678901.23"), 2)).isEqualTo(new BigDecimal("12345678901.23"));
    }

    @Test
    void showsThePlainChargeWhenTheEconomyGivesNoText() {
        assertThat(ShopPrices.display(null, TEN)).isEqualTo("10.00");
        assertThat(ShopPrices.display("", TEN)).isEqualTo("10.00");
        assertThat(ShopPrices.display("   ", TEN)).isEqualTo("10.00");
        assertThat(ShopPrices.display(null, new BigDecimal("12"))).isEqualTo("12");
    }

    @Test
    void keepsTheEconomysLegacyColourAsAMiniMessageTag() {
        String shown = ShopPrices.display("§a$10.00", TEN);

        assertThat(shown).isEqualTo("<green>$10.00");
        Component parsed = MiniMessage.miniMessage().deserialize(shown).compact();
        assertThat(plain(parsed)).isEqualTo("$10.00");
        assertThat(parsed.color()).isEqualTo(NamedTextColor.GREEN);
    }

    @Test
    void escapesTextMiniMessageWouldReadAsATag() {
        assertThat(ShopPrices.display("<10", TEN)).isEqualTo("\\<10");
        assertThat(plain(MiniMessage.miniMessage().deserialize(ShopPrices.display("<10", TEN)))).isEqualTo("<10");
        assertThat(plain(MiniMessage.miniMessage().deserialize(ShopPrices.display("<red>5 coins", TEN))))
            .isEqualTo("<red>5 coins");
        assertThat(ShopPrices.display("10 coins", TEN)).isEqualTo("10 coins");
    }

    private static String plain(Component component) {
        return PlainTextComponentSerializer.plainText().serialize(component);
    }
}

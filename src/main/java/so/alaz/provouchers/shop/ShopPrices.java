package so.alaz.provouchers.shop;

import net.kyori.adventure.text.minimessage.MiniMessage;
import net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer;
import org.jetbrains.annotations.Nullable;
import so.alaz.provouchers.hook.EconomyHook;

import java.math.BigDecimal;
import java.math.RoundingMode;

/** Turns an owner's price into the amount an economy is charged, and into the text that shows it. */
public final class ShopPrices {

    private ShopPrices() {
    }

    /**
     * The amount charged for {@code price} in an economy that keeps {@code scale} decimal places: the price rounded
     * half-even to that scale. The scale is first limited as {@link EconomyHook#scaleOf} limits fractional digits,
     * so it is at most 4, and a negative scale reads as 2.
     *
     * @return the charge, or {@code null} when it is not above zero, or when it is not exactly a {@code double},
     *     the type the economy takes amounts as
     */
    public static @Nullable BigDecimal charge(BigDecimal price, int scale) {
        BigDecimal charge = price.setScale(EconomyHook.scaleOf(scale), RoundingMode.HALF_EVEN);
        if (charge.signum() <= 0) {
            return null;
        }
        double amount = charge.doubleValue();
        if (!Double.isFinite(amount) || BigDecimal.valueOf(amount).compareTo(charge) != 0) {
            return null;
        }
        return charge;
    }

    /**
     * The MiniMessage text that shows {@code charge}: the economy's own text for it with its legacy colour codes
     * turned into MiniMessage tags and every other {@code <} escaped, or {@code charge} as a plain number when the
     * economy's text is {@code null} or blank.
     *
     * @param economyText the economy's text for {@code charge}, such as {@link EconomyHook#format(double)} gives
     */
    public static String display(@Nullable String economyText, BigDecimal charge) {
        if (economyText == null || economyText.isBlank()) {
            return charge.toPlainString();
        }
        return MiniMessage.miniMessage().serialize(LegacyComponentSerializer.legacySection().deserialize(economyText));
    }
}

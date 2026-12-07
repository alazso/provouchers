package so.alaz.provouchers.shop;

import org.jetbrains.annotations.Nullable;

import java.math.BigDecimal;

/**
 * One offer of the voucher shop, as the owner wrote it under {@code shop.listings} in config.yml.
 *
 * @param key the listing's name, its key under {@code shop.listings}
 * @param voucherId the id of the voucher it sells
 * @param price what one purchase costs, above zero, with trailing zeros stripped
 * @param amount the copies of the voucher one purchase gives, from 1 to 64
 * @param permission the permission a player needs to see and buy it, or {@code null} for none
 */
public record ShopListing(String key, String voucherId, BigDecimal price, int amount, @Nullable String permission) {
}

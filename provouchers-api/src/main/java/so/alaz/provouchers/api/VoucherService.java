package so.alaz.provouchers.api;

import org.bukkit.entity.Player;
import org.jetbrains.annotations.ApiStatus;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * The ProVouchers API entry point. Obtain it from Bukkit's services manager once
 * ProVouchers has enabled:
 *
 * <pre>{@code
 * VoucherService vouchers = getServer().getServicesManager().load(VoucherService.class);
 * if (vouchers != null) {
 *     vouchers.give(player, "crate_key", 1);
 * }
 * }</pre>
 *
 * <p>To react to redemptions, listen for the events in {@code so.alaz.provouchers.api.event}.
 */
@ApiStatus.AvailableSince("0.4.0")
@ApiStatus.NonExtendable
public interface VoucherService {

    /** The voucher with this id, if loaded. */
    Optional<Voucher> getVoucher(String id);

    /** All loaded voucher ids, sorted. */
    List<String> voucherIds();

    /** The code matching this typed input (honouring case-sensitivity), if loaded. */
    Optional<VoucherCode> getCode(String input);

    /** The number of loaded vouchers. */
    int voucherCount();

    /** The number of loaded codes. */
    int codeCount();

    /**
     * Gives {@code amount} copies of a voucher to {@code player}. Item creation and
     * delivery happen asynchronously and Folia-safely.
     *
     * @return {@code false} if no voucher with that id is loaded
     */
    boolean give(Player player, String voucherId, int amount);

    /**
     * Queues {@code amount} copies of a voucher in a player's Stash, claimable later through the
     * Stash GUI. Works whether the player is online or offline. The queueing is asynchronous.
     *
     * @return {@code false} if {@code player} is null, {@code amount} is below 1, or no voucher with
     *     that id is loaded
     * @since 1.4.0
     */
    @ApiStatus.AvailableSince("1.4.0")
    boolean stash(UUID player, String voucherId, int amount);

    /**
     * All loaded voucher bundle ids, sorted. A bundle is a named list of vouchers, each with an amount,
     * one file in the {@code bundles} folder.
     *
     * @since 1.7.0
     */
    @ApiStatus.AvailableSince("1.7.0")
    List<String> bundleIds();

    /**
     * Gives a bundle {@code times} over to {@code player} in one delivery, as {@code /voucher bundle give}
     * does: each voucher it lists, at its amount in the bundle times {@code times}. What does not fit the
     * inventory follows the server's {@code stash.overflow} setting. Item creation and delivery happen
     * asynchronously and Folia-safely.
     *
     * @return {@code false}, giving nothing, if {@code times} is below 1, no enabled bundle with that id
     *     is loaded, or the bundle lists a voucher that is not loaded or would give more than 2304 copies
     *     of one voucher
     * @since 1.7.0
     */
    @ApiStatus.AvailableSince("1.7.0")
    boolean giveBundle(Player player, String bundleId, int times);

    /**
     * Queues a bundle {@code times} over in a player's Stash: each voucher it lists, at its amount in the
     * bundle times {@code times}, claimable later through the Stash GUI. Works whether the player is online
     * or offline. The queueing is asynchronous.
     *
     * @return {@code false}, stashing nothing, if {@code player} is null or {@link #giveBundle} would
     *     return {@code false} for the same bundle and {@code times}
     * @since 1.7.0
     */
    @ApiStatus.AvailableSince("1.7.0")
    boolean stashBundle(UUID player, String bundleId, int times);
}

package so.alaz.provouchers.service;

import org.bukkit.entity.Player;
import so.alaz.provouchers.api.Voucher;
import so.alaz.provouchers.api.VoucherCode;
import so.alaz.provouchers.api.VoucherService;
import so.alaz.provouchers.give.BundleService;
import so.alaz.provouchers.give.VoucherGiveService;
import so.alaz.provouchers.stash.StashService;
import so.alaz.provouchers.stash.StashSource;
import so.alaz.provouchers.voucher.VoucherRegistry;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * The {@link VoucherService} implementation registered with Bukkit's services manager. It exposes the
 * registry, and gives and stashes through {@link VoucherGiveService}, {@link BundleService} and
 * {@link StashService}, the same async, Folia-safe paths the commands use.
 */
public final class VoucherServiceImpl implements VoucherService {

    private final VoucherRegistry registry;
    private final VoucherGiveService giveService;
    private final StashService stashService;
    private final BundleService bundles;

    public VoucherServiceImpl(VoucherRegistry registry, VoucherGiveService giveService,
                              StashService stashService, BundleService bundles) {
        this.registry = registry;
        this.giveService = giveService;
        this.stashService = stashService;
        this.bundles = bundles;
    }

    @Override
    public Optional<Voucher> getVoucher(String id) {
        return registry.getVoucher(id).map(voucher -> (Voucher) voucher);
    }

    @Override
    public List<String> voucherIds() {
        return registry.voucherIds();
    }

    @Override
    public Optional<VoucherCode> getCode(String input) {
        return Optional.<VoucherCode>ofNullable(registry.findCode(input));
    }

    @Override
    public int voucherCount() {
        return registry.voucherCount();
    }

    @Override
    public int codeCount() {
        return registry.codeCount();
    }

    @Override
    public boolean give(Player player, String voucherId, int amount) {
        so.alaz.provouchers.voucher.Voucher voucher = registry.getVoucher(voucherId).orElse(null);
        if (voucher == null) {
            return false;
        }
        giveService.give(player, voucher, amount);
        return true;
    }

    @Override
    public boolean stash(UUID player, String voucherId, int amount) {
        if (player == null || amount < 1) {
            return false;
        }
        so.alaz.provouchers.voucher.Voucher voucher = registry.getVoucher(voucherId).orElse(null);
        if (voucher == null) {
            return false;
        }
        stashService.stash(player, voucher.id(), amount, null, StashSource.API);
        return true;
    }

    @Override
    public List<String> bundleIds() {
        return registry.bundleIds();
    }

    @Override
    public boolean giveBundle(Player player, String bundleId, int times) {
        return bundles.giveWhole(player, bundleId, times);
    }

    @Override
    public boolean stashBundle(UUID player, String bundleId, int times) {
        return player != null && bundles.stashWhole(stashService, player, bundleId, times, StashSource.API);
    }
}


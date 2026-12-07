package so.alaz.provouchers.placeholder;

import org.jetbrains.annotations.Nullable;
import so.alaz.provouchers.util.Durations;
import so.alaz.provouchers.voucher.Voucher;

import java.time.Duration;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;
import java.util.function.BiFunction;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.logging.Logger;

/**
 * ProVouchers' own placeholders, under the identifier {@value #IDENTIFIER}. {@code <id>} is a voucher id, matched in
 * any letter case.
 *
 * <ul>
 *   <li>{@code cooldown_<id>}: the time left on the player's cooldown, such as {@code 2h 14m}, or the
 *       {@code placeholder.ready} text when there is none. Online players only.</li>
 *   <li>{@code cooldown_seconds_<id>}: the whole seconds left, {@code 0} when there is none. Online players
 *       only.</li>
 *   <li>{@code uses_<id>}: the player's recorded uses of a voucher with a use limit.</li>
 *   <li>{@code uses_left_<id>}: the uses the player has left under {@code uses-per-player}, or the
 *       {@code placeholder.unlimited} text when the voucher has no per-player limit.</li>
 *   <li>{@code stash}: the cards waiting in the player's Stash; only while the Stash is enabled.</li>
 *   <li>{@code total_<id>}: the uses of a voucher with a use limit by all players.</li>
 *   <li>{@code total_left_<id>}: the uses left under {@code max-uses}, or the {@code placeholder.unlimited} text
 *       when the voucher has no overall limit.</li>
 * </ul>
 *
 * <p>An unknown voucher id gives no value, and so do {@code uses_<id>} and {@code total_<id>} for a voucher without
 * a use limit, since only those uses are recorded. A count is read from storage off the asking thread. A request
 * gets the last value read, and starts a new read when that value is {@link #TIME_TO_LIVE} old or more, so a count
 * asked for often lags a redeem by about that long, while one asked for rarely can be older on its first request.
 * While a count is first loading, while storage is not ready, and while a player's cooldowns are loading, the
 * placeholder gives an empty text. The player-dependent
 * counts are offline placeholders as well as player ones, so PlaceholderAPI answers them for offline players too.
 *
 * <p>Thread-safe: handlers may run on any thread.
 */
public final class VoucherPlaceholders {

    /** The identifier every placeholder starts with. */
    public static final String IDENTIFIER = "provouchers";

    /** How long a count read from storage is used before it is read again. */
    public static final Duration TIME_TO_LIVE = Duration.ofSeconds(10);

    /** The most counts each cache keeps. */
    public static final int MAXIMUM_ENTRIES = 10_000;

    /** The names a request can reach, as {@code placeholders_requested} reports them. */
    public static final List<String> NAMES = List.of("cooldown", "cooldown_seconds", "uses", "uses_left", "stash",
        "total", "total_left");

    /** In-memory cooldowns of online players. */
    public interface Cooldowns {

        /** Whether the player's stored cooldowns are loaded. */
        boolean isLoaded(UUID player);

        /** The time left on the player's cooldown for the voucher, or zero. */
        Duration remaining(UUID player, String voucherId);
    }

    /** The storage reads behind the counts. Each read blocks, so it runs on the executor. */
    public interface Counts {

        /** Whether storage is open, so a read can succeed. */
        boolean ready();

        /** The player's recorded uses of a use key. */
        long uses(String useKey, UUID player) throws Exception;

        /** The recorded uses of a use key by all players. */
        long total(String useKey) throws Exception;

        /** The cards waiting in the player's Stash. */
        int stash(UUID player) throws Exception;
    }

    private record PlayerUses(UUID player, String useKey) {
    }

    private final Function<String, Optional<Voucher>> vouchers;
    private final Cooldowns cooldowns;
    private final Counts counts;
    private final Executor async;
    private final BiFunction<@Nullable Locale, String, String> text;
    private final Consumer<String> requested;
    private final boolean stashEnabled;
    private final PlaceholderCache<PlayerUses> uses;
    private final PlaceholderCache<String> totals;
    private final PlaceholderCache<UUID> stashes;

    /**
     * @param vouchers looks a voucher up by id in any letter case
     * @param cooldowns the cooldowns of online players
     * @param counts the storage reads behind the counts
     * @param async runs a storage read off the asking thread; it may throw while the plugin disables
     * @param text gives a lang message by locale ({@code null} for the default) and key
     * @param requested is told the name of each placeholder asked for, from {@link #NAMES}; {@code cooldown_seconds},
     *     {@code uses_left} and {@code total_left} only when the rest names a voucher, since PlaceholderAPI otherwise
     *     asks the shorter prefix, which is told instead
     * @param stashEnabled whether the {@code stash} placeholder exists
     * @param logger receives the warnings about a failed read or handler
     */
    public VoucherPlaceholders(Function<String, Optional<Voucher>> vouchers, Cooldowns cooldowns, Counts counts,
                               Executor async, BiFunction<@Nullable Locale, String, String> text,
                               Consumer<String> requested, boolean stashEnabled, Logger logger) {
        this.vouchers = Objects.requireNonNull(vouchers, "vouchers");
        this.cooldowns = Objects.requireNonNull(cooldowns, "cooldowns");
        this.counts = Objects.requireNonNull(counts, "counts");
        this.async = Objects.requireNonNull(async, "async");
        this.text = Objects.requireNonNull(text, "text");
        this.requested = Objects.requireNonNull(requested, "requested");
        this.stashEnabled = stashEnabled;
        this.uses = new PlaceholderCache<>(TIME_TO_LIVE, MAXIMUM_ENTRIES, logger);
        this.totals = new PlaceholderCache<>(TIME_TO_LIVE, MAXIMUM_ENTRIES, logger);
        this.stashes = new PlaceholderCache<>(TIME_TO_LIVE, MAXIMUM_ENTRIES, logger);
    }

    /** Every placeholder, ready to register. */
    public PlaceholderSet placeholders(Logger logger) {
        PlaceholderSet.Builder set = PlaceholderSet.builder(IDENTIFIER)
            .playerPrefix("cooldown", this::cooldown)
            .playerPrefix("cooldown_seconds", this::cooldownSeconds)
            .offlinePrefix("uses", this::uses)
            .playerPrefix("uses", this::uses)
            .offlinePrefix("uses_left", this::usesLeft)
            .playerPrefix("uses_left", this::usesLeft)
            .globalPrefix("total", this::total)
            .globalPrefix("total_left", this::totalLeft);
        if (stashEnabled) {
            set.offline("stash", this::stash).player("stash", this::stash);
        }
        return set.build(logger);
    }

    /** Drops the cached Stash count of a player who quit. */
    public void forget(UUID player) {
        stashes.forget(player);
    }

    /** Drops every cached count. */
    public void clear() {
        uses.clear();
        totals.clear();
        stashes.clear();
    }

    private @Nullable String cooldown(PlaceholderSet.Viewer viewer, String id) {
        requested.accept("cooldown");
        Voucher voucher = vouchers.apply(id).orElse(null);
        if (voucher == null) {
            return null;
        }
        if (!cooldowns.isLoaded(viewer.id())) {
            return "";
        }
        Duration left = cooldowns.remaining(viewer.id(), voucher.id());
        return Durations.ceilSeconds(left) == 0 ? text.apply(viewer.locale(), "placeholder.ready")
            : Durations.countdown(left);
    }

    private @Nullable String cooldownSeconds(PlaceholderSet.Viewer viewer, String id) {
        Voucher voucher = vouchers.apply(id).orElse(null);
        if (voucher == null) {
            return null;
        }
        requested.accept("cooldown_seconds");
        if (!cooldowns.isLoaded(viewer.id())) {
            return "";
        }
        return Long.toString(Durations.ceilSeconds(cooldowns.remaining(viewer.id(), voucher.id())));
    }

    private @Nullable String uses(PlaceholderSet.Viewer viewer, String id) {
        requested.accept("uses");
        Voucher voucher = vouchers.apply(id).orElse(null);
        if (voucher == null || !voucher.hasUseLimits()) {
            return null;
        }
        String used = playerUses(viewer.id(), voucher);
        return used == null ? "" : used;
    }

    private @Nullable String usesLeft(PlaceholderSet.Viewer viewer, String id) {
        Voucher voucher = vouchers.apply(id).orElse(null);
        if (voucher == null) {
            return null;
        }
        requested.accept("uses_left");
        if (!voucher.hasPerPlayerLimit()) {
            return text.apply(viewer.locale(), "placeholder.unlimited");
        }
        String used = playerUses(viewer.id(), voucher);
        return used == null ? "" : Long.toString(Math.max(0L, voucher.usesPerPlayer() - Long.parseLong(used)));
    }

    private @Nullable String stash(PlaceholderSet.Viewer viewer) {
        requested.accept("stash");
        UUID player = viewer.id();
        String cards = counts.ready() ? stashes.get(player, () -> read(() -> counts.stash(player))) : null;
        return cards == null ? "" : cards;
    }

    private @Nullable String total(String id) {
        requested.accept("total");
        Voucher voucher = vouchers.apply(id).orElse(null);
        if (voucher == null || !voucher.hasUseLimits()) {
            return null;
        }
        String used = totalUses(voucher);
        return used == null ? "" : used;
    }

    private @Nullable String totalLeft(String id) {
        Voucher voucher = vouchers.apply(id).orElse(null);
        if (voucher == null) {
            return null;
        }
        requested.accept("total_left");
        if (!voucher.hasGlobalLimit()) {
            return text.apply(null, "placeholder.unlimited");
        }
        String used = totalUses(voucher);
        return used == null ? "" : Long.toString(Math.max(0L, voucher.maxUses() - Long.parseLong(used)));
    }

    private @Nullable String playerUses(UUID player, Voucher voucher) {
        if (!counts.ready()) {
            return null;
        }
        String useKey = voucher.useKey();
        return uses.get(new PlayerUses(player, useKey), () -> read(() -> counts.uses(useKey, player)));
    }

    private @Nullable String totalUses(Voucher voucher) {
        if (!counts.ready()) {
            return null;
        }
        String useKey = voucher.useKey();
        return totals.get(useKey, () -> read(() -> counts.total(useKey)));
    }

    /** One blocking read that gives a number. */
    @FunctionalInterface
    private interface Read {
        long run() throws Exception;
    }

    /** Starts {@code read} on the executor; an executor that refuses the task throws here. */
    private CompletableFuture<@Nullable String> read(Read read) {
        CompletableFuture<@Nullable String> future = new CompletableFuture<>();
        async.execute(() -> {
            try {
                future.complete(Long.toString(read.run()));
            } catch (Exception | LinkageError failure) {
                future.completeExceptionally(failure);
            }
        });
        return future;
    }
}

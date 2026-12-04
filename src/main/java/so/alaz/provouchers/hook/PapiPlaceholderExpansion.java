package so.alaz.provouchers.hook;

import me.clip.placeholderapi.expansion.PlaceholderExpansion;
import org.bukkit.OfflinePlayer;
import org.bukkit.entity.Player;
import org.jetbrains.annotations.Nullable;
import so.alaz.provouchers.placeholder.PlaceholderSet;

/**
 * Registers a {@link PlaceholderSet} with PlaceholderAPI. Only {@link PlaceholderHooks} loads this class, after it
 * found PlaceholderAPI enabled.
 */
final class PapiPlaceholderExpansion extends PlaceholderExpansion {

    private final PlaceholderSet placeholders;
    private final String author;
    private final String version;

    private PapiPlaceholderExpansion(PlaceholderSet placeholders, String author, String version) {
        this.placeholders = placeholders;
        this.author = author;
        this.version = version;
    }

    /**
     * Registers the placeholders, replacing any expansion with the same identifier, and returns the action that
     * unregisters them, or {@code null} when PlaceholderAPI refused them. Runs on the server thread.
     */
    static @Nullable Runnable register(PlaceholderSet placeholders, String author, String version) {
        PapiPlaceholderExpansion expansion = new PapiPlaceholderExpansion(placeholders, author, version);
        if (!expansion.register()) {
            return null;
        }
        return () -> {
            if (expansion.holdsIdentifier()) {
                expansion.unregister();
            }
        };
    }

    // PlaceholderAPI unregisters whichever expansion holds the identifier, and isRegistered() compares identifier,
    // author and version, so only this exact instance is checked for.
    private boolean holdsIdentifier() {
        return getPlaceholderAPI().getLocalExpansionManager().getExpansion(getIdentifier()) == this;
    }

    @Override
    public String getIdentifier() {
        return placeholders.identifier();
    }

    @Override
    public String getAuthor() {
        return author;
    }

    @Override
    public String getVersion() {
        return version;
    }

    @Override
    public boolean persist() {
        return true;
    }

    @Override
    public @Nullable String onRequest(@Nullable OfflinePlayer player, String params) {
        return placeholders.papi(player == null ? null : player.getUniqueId(), () -> {
            Player online = player == null ? null : player.getPlayer();
            return online == null ? null : new PlaceholderSet.Viewer(online.getUniqueId(), online.locale());
        }, params);
    }
}

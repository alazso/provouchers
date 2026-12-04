package so.alaz.provouchers.hook;

import io.github.miniplaceholders.api.Expansion;
import io.github.miniplaceholders.api.MiniPlaceholders;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.minimessage.tag.Tag;
import net.kyori.adventure.text.minimessage.tag.resolver.ArgumentQueue;
import org.bukkit.entity.Player;
import org.jetbrains.annotations.Nullable;
import so.alaz.provouchers.placeholder.PlaceholderSet;

/**
 * Registers a {@link PlaceholderSet} with MiniPlaceholders. Only {@link PlaceholderHooks} loads this class, after it
 * found MiniPlaceholders enabled.
 */
final class MiniPlaceholderExpansion {

    private MiniPlaceholderExpansion() {
    }

    /**
     * Registers the global and player placeholders and returns the action that unregisters them. MiniPlaceholders
     * throws when it refuses them, such as for an identifier another expansion already uses. Runs on the server
     * thread.
     */
    static Runnable register(PlaceholderSet placeholders, String author, String version) {
        Expansion.Builder builder = Expansion.builder(placeholders.identifier()).author(author).version(version);
        for (String tag : placeholders.globalTags()) {
            builder.globalPlaceholder(tag, (queue, context) -> textTag(placeholders.global(tag, rest(queue))));
        }
        for (String tag : placeholders.playerTags()) {
            builder.audiencePlaceholder(Player.class, tag, (player, queue, context) -> textTag(placeholders.player(
                new PlaceholderSet.Viewer(player.getUniqueId(), player.locale()), tag, rest(queue))));
        }
        Expansion expansion = builder.build();
        expansion.register();
        // MiniPlaceholders throws when an expansion that is not registered is unregistered, and its registered() and
        // unregister() match any expansion of the same name, so the action first looks for this exact instance.
        return () -> {
            if (MiniPlaceholders.expansionsAvailable().stream().anyMatch(registered -> registered == expansion)) {
                expansion.unregister();
            }
        };
    }

    /** The arguments of the tag joined with {@code :}, or {@code null} when it has none. */
    private static @Nullable String rest(ArgumentQueue queue) {
        if (!queue.hasNext()) {
            return null;
        }
        StringBuilder rest = new StringBuilder(queue.pop().value());
        while (queue.hasNext()) {
            rest.append(':').append(queue.pop().value());
        }
        return rest.toString();
    }

    // Inserted as a text component, so markup in the value is shown as written.
    private static @Nullable Tag textTag(@Nullable String value) {
        return value == null ? null : Tag.inserting(Component.text(value));
    }
}

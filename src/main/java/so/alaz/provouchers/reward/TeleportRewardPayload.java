package so.alaz.provouchers.reward;

import org.jetbrains.annotations.Nullable;

import java.util.List;
import java.util.Locale;
import java.util.function.UnaryOperator;

/**
 * The parsed payload of a {@code teleport} reward, in one of four forms:
 *
 * <ul>
 *   <li>{@code <world> <x> <y> <z>}, keeping the player's facing, or {@code <world> <x> <y> <z> <yaw> <pitch>};</li>
 *   <li>{@code @<name>}, a location from the file's {@code locations:} map;</li>
 *   <li>{@code spawn}, the spawn point of the server's main world;</li>
 *   <li>{@code spawn <world>}, the spawn point of that world.</li>
 * </ul>
 *
 * <p>A world, a name or a number may be a placeholder such as {@code %arg%} or {@code %random:-500-500%}: a part
 * that holds {@code %} or <code>{</code> is accepted as written and checked once the placeholders are replaced, when
 * the reward runs. {@link #withPlaceholders} replaces them in each part on its own, so a value cannot change the
 * form or move a number to another place. Literal numbers must be plain decimals, and a pitch must be between -90
 * and 90. A world is named as Bukkit names it, such as {@code world_nether}, or by its key, such as
 * {@code minecraft:the_nether}, and is not checked against the loaded worlds, since a world can be loaded after the
 * voucher files.
 *
 * @param kind which form the payload has
 * @param target the location's name in lower case for {@link Kind#NAMED}, the world for {@link Kind#SPAWN} or
 *     {@link Kind#COORDINATES}, or {@code null} for the main world's spawn
 * @param numbers x, y and z, then optionally yaw and pitch, as written, for {@link Kind#COORDINATES}; otherwise
 *     empty
 */
public record TeleportRewardPayload(Kind kind, @Nullable String target, List<String> numbers) {

    /** The form of a teleport payload. */
    public enum Kind {
        /** A world and coordinates. */
        COORDINATES,
        /** A location from the {@code locations:} map. */
        NAMED,
        /** A world's spawn point. */
        SPAWN
    }

    private static final List<String> PLACES = List.of("x", "y", "z", "yaw", "pitch");

    public TeleportRewardPayload {
        numbers = List.copyOf(numbers);
    }

    /**
     * Parses a teleport payload.
     *
     * @throws IllegalArgumentException if it has none of the four forms, or a literal part is not valid
     */
    public static TeleportRewardPayload parse(String payload) {
        String trimmed = payload.trim();
        List<String> parts = trimmed.isEmpty() ? List.of() : List.of(trimmed.split("\\s+"));
        String first = parts.isEmpty() ? "" : parts.getFirst();
        if (parts.size() == 1 && first.startsWith("@")) {
            String name = first.substring(1);
            if (name.isEmpty()) {
                throw new IllegalArgumentException("teleport reward '@' is missing the location's name");
            }
            return new TeleportRewardPayload(Kind.NAMED, name.toLowerCase(Locale.ROOT), List.of());
        }
        if ((parts.size() == 1 || parts.size() == 2) && first.equalsIgnoreCase("spawn")) {
            return new TeleportRewardPayload(Kind.SPAWN, parts.size() == 2 ? parts.get(1) : null, List.of());
        }
        if (parts.size() == 4 || parts.size() == 6) {
            List<String> numbers = parts.subList(1, parts.size());
            for (int i = 0; i < numbers.size(); i++) {
                if (!isPlaceholder(numbers.get(i))) {
                    LocationSpec.number(PLACES.get(i), numbers.get(i));
                }
            }
            return new TeleportRewardPayload(Kind.COORDINATES, first, numbers);
        }
        throw new IllegalArgumentException("teleport reward '" + trimmed + "' is not '<world> <x> <y> <z> [<yaw>"
            + " <pitch>]', '@<name>', 'spawn' or 'spawn <world>'");
    }

    /**
     * This payload with {@code substitute} applied to the world or name and to each number on its own. Parts without
     * a placeholder stay as they are, and the name of a {@link Kind#NAMED} payload is lower-cased again.
     *
     * @throws IllegalArgumentException if a part with a placeholder becomes empty or holds whitespace
     */
    public TeleportRewardPayload withPlaceholders(UnaryOperator<String> substitute) {
        String replaced = target == null ? null : replace(target, substitute);
        if (kind == Kind.NAMED && replaced != null) {
            replaced = replaced.toLowerCase(Locale.ROOT);
        }
        return new TeleportRewardPayload(kind, replaced,
            numbers.stream().map(number -> replace(number, substitute)).toList());
    }

    private static String replace(String part, UnaryOperator<String> substitute) {
        if (!isPlaceholder(part)) {
            return part;
        }
        String value = substitute.apply(part);
        if (value.isEmpty() || value.chars().anyMatch(Character::isWhitespace)) {
            throw new IllegalArgumentException("'" + part + "' became '" + value + "', which is not one word");
        }
        return value;
    }

    /** Whether a name in this payload still has to be looked up, because it holds a placeholder. */
    public boolean namesAPlaceholder() {
        return target != null && isPlaceholder(target);
    }

    /**
     * The coordinates of a {@link Kind#COORDINATES} payload.
     *
     * @throws IllegalArgumentException if this is another form, or a part is not a valid number, such as a
     *     placeholder that was not replaced
     */
    public LocationSpec location() {
        if (kind != Kind.COORDINATES || target == null) {
            throw new IllegalArgumentException("a " + kind.name().toLowerCase(Locale.ROOT)
                + " teleport has no coordinates");
        }
        return LocationSpec.of(target, numbers);
    }

    private static boolean isPlaceholder(String part) {
        return part.indexOf('%') >= 0 || part.indexOf('{') >= 0;
    }
}

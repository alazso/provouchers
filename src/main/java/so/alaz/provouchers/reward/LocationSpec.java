package so.alaz.provouchers.reward;

import org.jetbrains.annotations.Nullable;

import java.util.List;
import java.util.regex.Pattern;

/**
 * A place to teleport to: a world, by name, and coordinates. The world is kept as a name and looked up when the
 * teleport runs, since a world can be loaded after the voucher files or unloaded later. A missing yaw or pitch
 * keeps the player's own.
 *
 * @param world the world's Bukkit name, such as {@code world_nether}, or its key, such as
 *     {@code minecraft:the_nether}
 * @param x the x coordinate
 * @param y the y coordinate
 * @param z the z coordinate
 * @param yaw the yaw in degrees, or {@code null} to keep the player's
 * @param pitch the pitch in degrees, from -90 to 90, or {@code null} to keep the player's
 */
public record LocationSpec(String world, double x, double y, double z, @Nullable Float yaw, @Nullable Float pitch) {

    /** A plain decimal number: digits with an optional sign and fraction, with no exponent or suffix. */
    private static final Pattern NUMBER = Pattern.compile("-?(\\d+(\\.\\d*)?|\\.\\d+)");

    public LocationSpec {
        if (world == null || world.isBlank() || world.chars().anyMatch(Character::isWhitespace)) {
            throw new IllegalArgumentException("a location needs a world name without spaces");
        }
        requireFinite("x", x);
        requireFinite("y", y);
        requireFinite("z", z);
        if (yaw != null) {
            requireFinite("yaw", yaw);
        }
        if (pitch != null) {
            requirePitch(pitch);
        }
    }

    /**
     * Parses {@code "<world> <x> <y> <z> [<yaw> <pitch>]"}.
     *
     * @throws IllegalArgumentException if the text has another number of parts or a part is not a valid number
     */
    public static LocationSpec parse(String text) {
        List<String> parts = List.of(text.trim().split("\\s+"));
        if (parts.size() != 4 && parts.size() != 6) {
            throw new IllegalArgumentException("location '" + text.trim()
                + "' is not '<world> <x> <y> <z>' or '<world> <x> <y> <z> <yaw> <pitch>'");
        }
        return of(parts.getFirst(), parts.subList(1, parts.size()));
    }

    /**
     * Builds a location from a world and three or five number texts: x, y and z, then optionally yaw and pitch.
     *
     * @throws IllegalArgumentException if a text is not a valid number for its place
     */
    public static LocationSpec of(String world, List<String> numbers) {
        if (numbers.size() != 3 && numbers.size() != 5) {
            throw new IllegalArgumentException("a location needs x, y and z, and optionally yaw and pitch");
        }
        double x = number("x", numbers.get(0));
        double y = number("y", numbers.get(1));
        double z = number("z", numbers.get(2));
        Float yaw = numbers.size() == 5 ? (float) number("yaw", numbers.get(3)) : null;
        Float pitch = numbers.size() == 5 ? (float) number("pitch", numbers.get(4)) : null;
        return new LocationSpec(world, x, y, z, yaw, pitch);
    }

    /**
     * Reads one number text for its place, as {@link #of} does.
     *
     * @param place {@code x}, {@code y}, {@code z}, {@code yaw} or {@code pitch}
     * @throws IllegalArgumentException if it is not a valid number for that place
     */
    public static double number(String place, String text) {
        if (!NUMBER.matcher(text).matches()) {
            throw new IllegalArgumentException(place + " '" + text + "' is not a number");
        }
        double value = Double.parseDouble(text);
        requireFinite(place, value);
        if (place.equals("pitch")) {
            requirePitch(value);
        }
        return value;
    }

    private static void requireFinite(String place, double value) {
        if (!Double.isFinite(value)) {
            throw new IllegalArgumentException(place + " must be a finite number");
        }
    }

    private static void requirePitch(double pitch) {
        if (!Double.isFinite(pitch) || pitch < -90 || pitch > 90) {
            throw new IllegalArgumentException("pitch must be between -90 and 90, was " + pitch);
        }
    }
}

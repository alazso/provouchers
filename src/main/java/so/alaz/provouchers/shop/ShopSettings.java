package so.alaz.provouchers.shop;

import org.bukkit.configuration.ConfigurationSection;
import org.jetbrains.annotations.Nullable;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * The live settings of the voucher shop under {@code shop} in config.yml: the menu's title and height and the
 * listings, in file order. A listing that breaks a rule is left out and described in {@link #problems()}.
 *
 * @param title the menu title, as MiniMessage
 * @param rows the configured menu height; the menu shows at least 3 and at most 6 rows
 * @param listings the valid listings, in file order
 * @param problems one line per listing left out, or for a {@code shop.listings} that is not a section, each naming
 *     its path in config.yml
 */
public record ShopSettings(String title, int rows, List<ShopListing> listings, List<String> problems) {

    /** The menu title when config.yml has none. */
    public static final String DEFAULT_TITLE = "<gradient:#FFD700:#FF8A00>Voucher Shop";

    /** The menu height when config.yml has none. */
    public static final int DEFAULT_ROWS = 6;

    /** The smallest price, the smallest amount an economy that keeps 4 decimal places can charge. */
    static final BigDecimal MIN_PRICE = new BigDecimal("0.0001");

    /** The most copies one purchase gives. */
    static final int MAX_AMOUNT = 64;

    private static final Pattern KEY = Pattern.compile("[A-Za-z0-9_-]{1,64}");

    /** The settings a listing's section may hold. */
    private static final Set<String> SETTINGS = Set.of("voucher", "price", "amount", "permission");

    private static final String LISTINGS = "shop.listings";

    public ShopSettings {
        listings = List.copyOf(listings);
        problems = List.copyOf(problems);
    }

    /**
     * Reads the shop settings from a loaded config.yml, falling back to the defaults for a missing title or height.
     *
     * <p>{@code shop.listings} is a section that maps each listing's name to a section of its settings. A listing is
     * left out, with a problem, when its name is not 1 to 64 letters, digits, {@code _} and {@code -}, when its value
     * is not a section, when its {@code price} is not a YAML number of at least 0.0001, or when its {@code amount}
     * is not a whole number from 1 to 64. A missing or blank {@code voucher} sells the voucher named like the
     * listing, a missing {@code amount} is 1, and a blank {@code permission} is none.
     *
     * <p>A listing whose name has a dot loads nested in a section named like the part before the dot, as does a
     * listing indented under another. Such a listing is left out, with a problem naming its full path. The section
     * around it stays a listing, checked by the rules above, when it holds settings of its own. A listing written
     * after one whose name starts with its name and a dot replaces that one as Bukkit loads the file, so only the
     * later one is read.
     */
    public static ShopSettings from(ConfigurationSection root) {
        String title = root.getString("shop.title", DEFAULT_TITLE);
        int rows = root.getInt("shop.rows", DEFAULT_ROWS);
        List<ShopListing> listings = new ArrayList<>();
        List<String> problems = new ArrayList<>();
        Object stored = root.get(LISTINGS);
        if (stored instanceof ConfigurationSection section) {
            for (String key : section.getKeys(false)) {
                ShopListing listing = listing(key, section.get(key), problems);
                if (listing != null) {
                    listings.add(listing);
                }
            }
        } else if (stored != null && !(stored instanceof List<?> list && list.isEmpty())) {
            problems.add(problem(LISTINGS, "write each listing as its name followed by a section of its settings, "
                + "not as a list or a single value; no listing is loaded"));
        }
        return new ShopSettings(title == null ? DEFAULT_TITLE : title, rows, listings, problems);
    }

    /** The listing named {@code key}, matched exactly. */
    public Optional<ShopListing> listing(String key) {
        for (ShopListing listing : listings) {
            if (listing.key().equals(key)) {
                return Optional.of(listing);
            }
        }
        return Optional.empty();
    }

    private static @Nullable ShopListing listing(String key, @Nullable Object value, List<String> problems) {
        String path = LISTINGS + "." + key;
        if (!(value instanceof ConfigurationSection section)) {
            problems.add(problem(path, "write the listing as a section holding its price and other settings, not "
                + "as a single value; the listing is skipped"));
            return null;
        }
        if (nestedListings(path, section, problems) && !holdsSettings(section)) {
            return null;
        }
        if (!KEY.matcher(key).matches()) {
            problems.add(problem(path, "a listing name must be 1 to 64 letters, digits, _ and -; the listing is "
                + "skipped"));
            return null;
        }
        BigDecimal price = price(section.get("price"));
        if (price == null) {
            problems.add(problem(path, "price must be a number of at least 0.0001; the listing is skipped"));
            return null;
        }
        Integer amount = amount(section.get("amount"));
        if (amount == null) {
            problems.add(problem(path, "amount must be a whole number from 1 to " + MAX_AMOUNT
                + "; the listing is skipped"));
            return null;
        }
        String voucher = section.getString("voucher", "");
        String voucherId = voucher == null || voucher.isBlank() ? key : voucher.strip();
        String permission = section.getString("permission", "");
        return new ShopListing(key, voucherId, price, amount,
            permission == null || permission.isBlank() ? null : permission.strip());
    }

    /**
     * Adds a problem for each listing found nested in {@code section}, the listing's section at {@code path}, and
     * returns whether {@code section} holds any section other than a setting's. Bukkit loads a name with a dot as one
     * section nested in another at each dot, which reads the same as a listing indented under another, so each
     * problem names the nested listing's full path. A nested section holding only sections is not reported itself;
     * the listings inside it are.
     */
    private static boolean nestedListings(String path, ConfigurationSection section, List<String> problems) {
        boolean found = false;
        for (String key : section.getKeys(false)) {
            if (SETTINGS.contains(key) || !(section.get(key) instanceof ConfigurationSection nested)) {
                continue;
            }
            found = true;
            String nestedPath = path + "." + key;
            if (holdsSettings(nested)) {
                problems.add(problem(nestedPath, "a listing name cannot contain a dot, and a listing cannot be "
                    + "indented under another listing; the listing is skipped"));
            }
            nestedListings(nestedPath, nested, problems);
        }
        return found;
    }

    /**
     * Whether {@code section} is written as a listing: it is empty, names a setting, or holds a value that is not a
     * section.
     */
    private static boolean holdsSettings(ConfigurationSection section) {
        Set<String> keys = section.getKeys(false);
        if (keys.isEmpty()) {
            return true;
        }
        for (String key : keys) {
            if (SETTINGS.contains(key) || !(section.get(key) instanceof ConfigurationSection)) {
                return true;
            }
        }
        return false;
    }

    /** A YAML number of at least {@link #MIN_PRICE} as a price with trailing zeros stripped, or {@code null}. */
    private static @Nullable BigDecimal price(@Nullable Object value) {
        if (!(value instanceof Number number)) {
            return null;
        }
        double price = number.doubleValue();
        if (!Double.isFinite(price)) {
            return null;
        }
        BigDecimal decimal = BigDecimal.valueOf(price);
        return decimal.compareTo(MIN_PRICE) < 0 ? null : decimal.stripTrailingZeros();
    }

    /** A whole YAML number from 1 to {@link #MAX_AMOUNT}, 1 for none, or {@code null} for anything else. */
    private static @Nullable Integer amount(@Nullable Object value) {
        if (value == null) {
            return 1;
        }
        if (!(value instanceof Number number)) {
            return null;
        }
        double amount = number.doubleValue();
        if (amount != Math.rint(amount) || amount < 1 || amount > MAX_AMOUNT) {
            return null;
        }
        return (int) amount;
    }

    private static String problem(String path, String text) {
        return "config.yml " + path + ": " + text;
    }
}

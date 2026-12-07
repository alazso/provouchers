package so.alaz.provouchers.placeholder;

import org.jetbrains.annotations.Nullable;
import so.alaz.provouchers.platform.ThrowLog;

import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;
import java.util.function.BiFunction;
import java.util.function.Function;
import java.util.function.Supplier;
import java.util.logging.Logger;

/**
 * A plugin's own placeholders under one identifier, and the rules PlaceholderAPI and MiniPlaceholders resolve them
 * by. With the identifier {@code provouchers}, the name {@code stash} is {@code %provouchers_stash%} in
 * PlaceholderAPI and {@code <provouchers_stash>} in MiniPlaceholders.
 *
 * <p>A name holds only the lower case letters a to z, the digits, {@code _} and {@code -}. A handler that returns
 * {@code null} gives no value: PlaceholderAPI then leaves the placeholder as written, and MiniPlaceholders leaves the
 * tag unresolved. A handler that throws a {@link RuntimeException} gives no value either, and the failure is logged
 * as {@link ThrowLog} does, per placeholder. Offline placeholders are resolved by PlaceholderAPI only.
 *
 * <p>A prefix placeholder answers every name that starts with its prefix and a {@code _}, and its handler takes the
 * rest of the name: with the prefix {@code uses}, {@code %provouchers_uses_starter%} gives the handler
 * {@code starter}. In PlaceholderAPI a global placeholder of the whole name answers first, then an offline one, then
 * a player one, then the prefixes that fit, longest first: a shorter prefix is asked when every longer one gives no
 * value. With the prefixes {@code uses} and {@code uses_left}, {@code %provouchers_uses_left_kit%} asks
 * {@code uses_left} with the rest {@code kit}, and {@code uses} with the rest {@code left_kit} only when the first
 * gives no value.
 * Among the prefix placeholders of one prefix, the global one answers first, then the offline one, then the player
 * one. The rest is passed in the case it was typed in, and is empty for {@code %provouchers_uses_%}. In
 * MiniPlaceholders the prefix is the tag and the rest is its argument, {@code <provouchers_uses:starter>}, with
 * several arguments joined by {@code :}; the tag without an argument goes to the placeholder of that whole name, when
 * there is one, and otherwise gives no value. The rest is text a player may have typed, so a handler treats it as
 * untrusted.
 *
 * <p>Immutable once built, and every method may be called from any thread. Handlers run on the thread that asks, so
 * they must be thread-safe.
 */
public final class PlaceholderSet {

    /**
     * The player a placeholder is resolved for: their id, and their client language while they are online. These are
     * the only player facts a handler reads, so it runs on any thread.
     *
     * @param id the player's unique id
     * @param locale the player's client language, or {@code null} while they are offline
     */
    public record Viewer(UUID id, @Nullable Locale locale) {

        public Viewer {
            Objects.requireNonNull(id, "id");
        }
    }

    private final String identifier;
    private final Map<String, Function<Viewer, @Nullable String>> players;
    private final Map<String, Function<Viewer, @Nullable String>> offline;
    private final Map<String, Supplier<@Nullable String>> globals;
    private final Map<String, BiFunction<Viewer, String, @Nullable String>> playerPrefixes;
    private final Map<String, BiFunction<Viewer, String, @Nullable String>> offlinePrefixes;
    private final Map<String, Function<String, @Nullable String>> globalPrefixes;
    private final List<String> prefixesLongestFirst;

    private PlaceholderSet(Builder builder, Logger logger) {
        this.identifier = builder.identifier;
        ThrowLog failures = new ThrowLog(logger);
        Map<String, Function<Viewer, @Nullable String>> playerHandlers = new LinkedHashMap<>();
        builder.players.forEach((name, handler) -> playerHandlers.put(name,
            viewer -> guarded(failures, name, () -> handler.apply(viewer))));
        Map<String, Function<Viewer, @Nullable String>> offlineHandlers = new LinkedHashMap<>();
        builder.offline.forEach((name, handler) -> offlineHandlers.put(name,
            viewer -> guarded(failures, name, () -> handler.apply(viewer))));
        Map<String, Supplier<@Nullable String>> globalHandlers = new LinkedHashMap<>();
        builder.globals.forEach((name, handler) -> globalHandlers.put(name,
            () -> guarded(failures, name, handler)));
        Map<String, BiFunction<Viewer, String, @Nullable String>> playerPrefixHandlers = new LinkedHashMap<>();
        builder.playerPrefixes.forEach((prefix, handler) -> playerPrefixHandlers.put(prefix,
            (viewer, rest) -> guarded(failures, prefix + "_*", () -> handler.apply(viewer, rest))));
        Map<String, BiFunction<Viewer, String, @Nullable String>> offlinePrefixHandlers = new LinkedHashMap<>();
        builder.offlinePrefixes.forEach((prefix, handler) -> offlinePrefixHandlers.put(prefix,
            (viewer, rest) -> guarded(failures, prefix + "_*", () -> handler.apply(viewer, rest))));
        Map<String, Function<String, @Nullable String>> globalPrefixHandlers = new LinkedHashMap<>();
        builder.globalPrefixes.forEach((prefix, handler) -> globalPrefixHandlers.put(prefix,
            rest -> guarded(failures, prefix + "_*", () -> handler.apply(rest))));
        this.players = Map.copyOf(playerHandlers);
        this.offline = Map.copyOf(offlineHandlers);
        this.globals = Map.copyOf(globalHandlers);
        this.playerPrefixes = Map.copyOf(playerPrefixHandlers);
        this.offlinePrefixes = Map.copyOf(offlinePrefixHandlers);
        this.globalPrefixes = Map.copyOf(globalPrefixHandlers);
        TreeSet<String> prefixes = new TreeSet<>(
            Comparator.comparingInt(String::length).reversed().thenComparing(Comparator.naturalOrder()));
        prefixes.addAll(playerPrefixes.keySet());
        prefixes.addAll(offlinePrefixes.keySet());
        prefixes.addAll(globalPrefixes.keySet());
        this.prefixesLongestFirst = List.copyOf(prefixes);
    }

    /**
     * Starts an empty set under {@code identifier}, kept in lower case.
     *
     * @throws IllegalArgumentException if {@code identifier} is empty or holds a character other than the letters
     *     {@code a} to {@code z} in either case, the digits and {@code -}
     */
    public static Builder builder(String identifier) {
        return new Builder(identifier);
    }

    /** The identifier every placeholder starts with, in lower case. */
    public String identifier() {
        return identifier;
    }

    /**
     * Resolves a PlaceholderAPI request, as the class description states.
     *
     * @param player the player the request is for, or {@code null} when it has none
     * @param online gives the player while they are online, or {@code null}; asked only when a handler needs it
     * @param params the text after {@code <identifier>_}
     * @return the value, or {@code null} for no value
     */
    public @Nullable String papi(@Nullable UUID player, Supplier<@Nullable Viewer> online, String params) {
        Supplier<@Nullable String> global = globals.get(params);
        if (global != null) {
            return global.get();
        }
        Function<Viewer, @Nullable String> anyPlayer = offline.get(params);
        if (anyPlayer != null) {
            return player == null ? null : anyPlayer.apply(anyViewer(player, online));
        }
        Function<Viewer, @Nullable String> handler = players.get(params);
        if (handler != null) {
            Viewer viewer = player == null ? null : online.get();
            return viewer == null ? null : handler.apply(viewer);
        }
        for (String prefix : prefixesLongestFirst) {
            int end = prefix.length();
            if (params.length() > end && params.charAt(end) == '_' && params.startsWith(prefix)) {
                String value = prefixed(player, online, prefix, params.substring(end + 1));
                if (value != null) {
                    return value;
                }
            }
        }
        return null;
    }

    private @Nullable String prefixed(@Nullable UUID player, Supplier<@Nullable Viewer> online, String prefix,
                                      String rest) {
        Function<String, @Nullable String> global = globalPrefixes.get(prefix);
        if (global != null) {
            return global.apply(rest);
        }
        BiFunction<Viewer, String, @Nullable String> anyPlayer = offlinePrefixes.get(prefix);
        if (anyPlayer != null) {
            return player == null ? null : anyPlayer.apply(anyViewer(player, online), rest);
        }
        BiFunction<Viewer, String, @Nullable String> handler = playerPrefixes.get(prefix);
        Viewer viewer = handler == null || player == null ? null : online.get();
        return viewer == null ? null : handler.apply(viewer, rest);
    }

    private static Viewer anyViewer(UUID player, Supplier<@Nullable Viewer> online) {
        Viewer viewer = online.get();
        return viewer != null ? viewer : new Viewer(player, null);
    }

    /** The MiniPlaceholders global tags: every global name and global prefix, each once. */
    public Set<String> globalTags() {
        return union(globals.keySet(), globalPrefixes.keySet());
    }

    /** The MiniPlaceholders player tags: every player name and player prefix, each once. */
    public Set<String> playerTags() {
        return union(players.keySet(), playerPrefixes.keySet());
    }

    /**
     * Resolves a MiniPlaceholders global tag, as the class description states.
     *
     * @param tag one of {@link #globalTags()}
     * @param rest the tag's arguments joined with {@code :}, or {@code null} when it has none
     * @return the value, or {@code null} for no value
     */
    public @Nullable String global(String tag, @Nullable String rest) {
        Function<String, @Nullable String> prefix = globalPrefixes.get(tag);
        if (prefix != null && rest != null) {
            return prefix.apply(rest);
        }
        Supplier<@Nullable String> exact = globals.get(tag);
        return exact == null ? null : exact.get();
    }

    /**
     * Resolves a MiniPlaceholders player tag for an online player, as the class description states.
     *
     * @param tag one of {@link #playerTags()}
     * @param rest the tag's arguments joined with {@code :}, or {@code null} when it has none
     * @return the value, or {@code null} for no value
     */
    public @Nullable String player(Viewer viewer, String tag, @Nullable String rest) {
        BiFunction<Viewer, String, @Nullable String> prefix = playerPrefixes.get(tag);
        if (prefix != null && rest != null) {
            return prefix.apply(viewer, rest);
        }
        Function<Viewer, @Nullable String> exact = players.get(tag);
        return exact == null ? null : exact.apply(viewer);
    }

    private static Set<String> union(Set<String> names, Set<String> prefixes) {
        Set<String> all = new LinkedHashSet<>(new TreeSet<>(names));
        all.addAll(new TreeSet<>(prefixes));
        return Set.copyOf(all);
    }

    private @Nullable String guarded(ThrowLog failures, String name, Supplier<@Nullable String> handler) {
        try {
            return handler.get();
        } catch (RuntimeException failure) {
            String placeholder = identifier + "_" + name;
            failures.warn(placeholder, "The placeholder " + placeholder + " failed, so it gives no value ("
                + failure + ").", failure);
            return null;
        }
    }

    /** Collects the placeholders of a {@link PlaceholderSet}. Not thread-safe. */
    public static final class Builder {

        private final String identifier;
        private final Map<String, Function<Viewer, @Nullable String>> players = new LinkedHashMap<>();
        private final Map<String, Function<Viewer, @Nullable String>> offline = new LinkedHashMap<>();
        private final Map<String, Supplier<@Nullable String>> globals = new LinkedHashMap<>();
        private final Map<String, BiFunction<Viewer, String, @Nullable String>> playerPrefixes =
            new LinkedHashMap<>();
        private final Map<String, BiFunction<Viewer, String, @Nullable String>> offlinePrefixes =
            new LinkedHashMap<>();
        private final Map<String, Function<String, @Nullable String>> globalPrefixes = new LinkedHashMap<>();

        private Builder(String identifier) {
            Objects.requireNonNull(identifier, "identifier");
            if (identifier.isEmpty() || !identifier.chars().allMatch(Builder::identifierChar)) {
                throw new IllegalArgumentException("invalid identifier '" + identifier + "': expected one or more of"
                    + " the letters a to z in either case, the digits and '-'");
            }
            this.identifier = identifier.toLowerCase(Locale.ROOT);
        }

        /** Adds a placeholder for an online player. A later one of the same kind and name replaces it. */
        public Builder player(String name, Function<Viewer, @Nullable String> handler) {
            players.put(checked("name", name), Objects.requireNonNull(handler, "handler"));
            return this;
        }

        /**
         * Adds a placeholder for a player who may be offline, resolved by PlaceholderAPI only. The viewer's locale is
         * {@code null} while the player is offline. A later one of the same kind and name replaces it.
         */
        public Builder offline(String name, Function<Viewer, @Nullable String> handler) {
            offline.put(checked("name", name), Objects.requireNonNull(handler, "handler"));
            return this;
        }

        /** Adds a placeholder with no player. A later one of the same kind and name replaces it. */
        public Builder global(String name, Supplier<@Nullable String> handler) {
            globals.put(checked("name", name), Objects.requireNonNull(handler, "handler"));
            return this;
        }

        /** Adds a prefix placeholder for an online player. A later one of the same kind and prefix replaces it. */
        public Builder playerPrefix(String prefix, BiFunction<Viewer, String, @Nullable String> handler) {
            playerPrefixes.put(checkedPrefix(prefix), Objects.requireNonNull(handler, "handler"));
            return this;
        }

        /**
         * Adds a prefix placeholder for a player who may be offline, resolved by PlaceholderAPI only. A later one of
         * the same kind and prefix replaces it.
         */
        public Builder offlinePrefix(String prefix, BiFunction<Viewer, String, @Nullable String> handler) {
            offlinePrefixes.put(checkedPrefix(prefix), Objects.requireNonNull(handler, "handler"));
            return this;
        }

        /** Adds a prefix placeholder with no player. A later one of the same kind and prefix replaces it. */
        public Builder globalPrefix(String prefix, Function<String, @Nullable String> handler) {
            globalPrefixes.put(checkedPrefix(prefix), Objects.requireNonNull(handler, "handler"));
            return this;
        }

        /**
         * Builds the set. A handler that throws is logged to {@code logger}.
         *
         * @param logger receives the warning about a handler that failed
         */
        public PlaceholderSet build(Logger logger) {
            return new PlaceholderSet(this, Objects.requireNonNull(logger, "logger"));
        }

        private static boolean identifierChar(int c) {
            return (c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z') || (c >= '0' && c <= '9') || c == '-';
        }

        private static String checkedPrefix(String prefix) {
            checked("prefix", prefix);
            if (prefix.endsWith("_")) {
                throw new IllegalArgumentException("invalid placeholder prefix '" + prefix + "': expected no '_' at"
                    + " the end, since the '_' between the prefix and the rest of the name is added");
            }
            return prefix;
        }

        private static String checked(String kind, String name) {
            Objects.requireNonNull(name, kind);
            if (name.isEmpty() || !name.chars().allMatch(Builder::nameChar)) {
                throw new IllegalArgumentException("invalid placeholder " + kind + " '" + name + "': expected one or"
                    + " more of the letters a to z in lower case, the digits, '_' and '-'");
            }
            return name;
        }

        private static boolean nameChar(int c) {
            return (c >= 'a' && c <= 'z') || (c >= '0' && c <= '9') || c == '_' || c == '-';
        }
    }
}

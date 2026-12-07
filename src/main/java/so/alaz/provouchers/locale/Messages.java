package so.alaz.provouchers.locale;

import org.bukkit.configuration.InvalidConfigurationException;
import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.jetbrains.annotations.Nullable;
import so.alaz.provouchers.config.ConfigFile;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Resolves plugin messages from language files.
 *
 * <p>The bundled {@code lang/en.yml} is the final fallback: any key a translation omits resolves to
 * English. Server owners add {@code lang/<code>.yml} files in the data folder. When {@code per-player}
 * is on, a message is served in the viewer's Minecraft client language if a matching file exists, else
 * the configured default; console and other viewer-less output always use the default.
 *
 * <p>{@link #get} returns a MiniMessage string with {@code {prefix}} and message placeholders
 * substituted; the caller renders it for the viewer, so PlaceholderAPI applies.
 */
public final class Messages {

    private final File langDir;
    private final String defaultLocale;
    private final boolean perPlayer;

    /** Flattened bundled English (classpath), the always-present fallback. */
    private final Map<String, String> bundled;

    /** locale code (lower case) to its flattened key/template map; replaced wholesale on reload. */
    private volatile Map<String, Map<String, String>> languages = Map.of();

    /** The problems {@link #reload} gave when the lang files were loaded on creation. */
    private final List<String> startupProblems;

    /** Loads every {@code lang/<code>.yml} as {@link #reload} does; {@link #startupProblems} gives its problems. */
    public Messages(File dataFolder, String defaultLocale, boolean perPlayer) {
        this.langDir = new File(dataFolder, "lang");
        this.defaultLocale = normalizeLocale(defaultLocale);
        this.perPlayer = perPlayer;
        this.bundled = loadBundled();
        this.startupProblems = reload();
    }

    /** A configured language code as it is matched against the {@code lang/} files: lower-cased, blank as en. */
    public static String normalizeLocale(@Nullable String value) {
        return value == null || value.isBlank() ? "en" : value.toLowerCase(Locale.ROOT);
    }

    /** The language in use, lower-cased, as it was read at startup. */
    public String defaultLocale() {
        return defaultLocale;
    }

    /** Whether each player is served their own client language, as it was read at startup. */
    public boolean perPlayer() {
        return perPlayer;
    }

    /**
     * Reloads every {@code lang/<code>.yml} from disk. A file that cannot be read or is not valid YAML leaves its
     * language with the messages it had before, or without a file of its own when it had none, so its keys resolve
     * as they did.
     *
     * @return one line for each such file, naming it as {@code lang/<name>} and saying why it failed, with the line
     *     and column of a YAML error; empty when every file loaded
     */
    public List<String> reload() {
        Map<String, Map<String, String>> previous = languages;
        Map<String, Map<String, String>> loaded = new HashMap<>();
        List<String> problems = new ArrayList<>();
        for (File file : ConfigFile.yamlFiles(langDir)) {
            String name = file.getName();
            String code = name.substring(0, name.length() - ".yml".length()).toLowerCase(Locale.ROOT);
            YamlConfiguration yaml = new YamlConfiguration();
            try {
                yaml.load(file);
            } catch (IOException | InvalidConfigurationException | RuntimeException | StackOverflowError ex) {
                problems.add(ConfigFile.describe("lang/" + name, file, ex));
                Map<String, String> kept = previous.get(code);
                if (kept != null) {
                    loaded.putIfAbsent(code, kept);
                }
                continue;
            }
            loaded.put(code, flatten(yaml));
        }
        this.languages = loaded;
        return List.copyOf(problems);
    }

    /**
     * The lines {@link #reload} returned for the lang files that failed to load when this instance was created, for
     * the startup log.
     */
    public List<String> startupProblems() {
        return startupProblems;
    }

    /** The locale codes that have a loaded lang file (English is always available as a fallback). */
    public java.util.Set<String> loadedLanguages() {
        return java.util.Set.copyOf(languages.keySet());
    }

    /**
     * The message for {@code key}, in {@code viewer}'s language, with {@code {prefix}} and the given
     * {@code placeholders} (alternating name, value) filled in. Never null; an unknown key returns a
     * visible {@code <red>missing:key} marker.
     */
    public String get(@Nullable Player viewer, String key, Object... placeholders) {
        return getForLocale(viewer == null ? null : viewer.locale(), key, placeholders);
    }

    /**
     * Like {@link #get}, but resolves by {@code locale}, or the default language when it is {@code null}. Safe on any
     * thread.
     */
    public String getForLocale(@Nullable Locale locale, String key, Object... placeholders) {
        List<Map<String, String>> chain = resolutionChain(locale);
        String template = lookup(chain, key);
        if (template == null) {
            return "<red>missing:" + key;
        }
        return applyPrefix(chain, template, placeholders);
    }

    /**
     * Substitutes {@code {prefix}} (in the viewer's language) and placeholders into an arbitrary
     * template, such as a per-voucher message given inline.
     */
    public String format(@Nullable Player viewer, String template, Object... placeholders) {
        List<Map<String, String>> chain = resolutionChain(viewer == null ? null : viewer.locale());
        return applyPrefix(chain, template, placeholders);
    }

    private static String applyPrefix(List<Map<String, String>> chain, String template, Object... placeholders) {
        String prefix = lookup(chain, "prefix");
        String out = template.replace("{prefix}", prefix == null ? "" : prefix);
        return fill(out, placeholders);
    }

    /** Substitutes {@code {name}} placeholders from alternating name/value pairs. No prefix handling. */
    public static String fill(String template, Object... placeholders) {
        String out = template;
        for (int i = 0; i + 1 < placeholders.length; i += 2) {
            out = out.replace("{" + placeholders[i] + "}", String.valueOf(placeholders[i + 1]));
        }
        return out;
    }

    /** Maps to look in, most specific first, always ending at the bundled English fallback. */
    private List<Map<String, String>> resolutionChain(@Nullable Locale locale) {
        List<Map<String, String>> chain = new ArrayList<>(3);
        Map<String, Map<String, String>> langs = languages;
        if (perPlayer && locale != null) {
            Map<String, String> exact = langs.get(locale.toString().toLowerCase(Locale.ROOT).replace('-', '_'));
            if (exact != null) {
                chain.add(exact);
            }
            Map<String, String> language = langs.get(locale.getLanguage().toLowerCase(Locale.ROOT));
            if (language != null && language != exact) {
                chain.add(language);
            }
        }
        Map<String, String> def = langs.get(defaultLocale);
        if (def != null && !chain.contains(def)) {
            chain.add(def);
        }
        chain.add(bundled);
        return chain;
    }

    @Nullable
    private static String lookup(List<Map<String, String>> chain, String key) {
        for (Map<String, String> map : chain) {
            String value = map.get(key);
            if (value != null) {
                return value;
            }
        }
        return null;
    }

    private Map<String, String> loadBundled() {
        try (InputStream in = getClass().getResourceAsStream("/lang/en.yml")) {
            if (in == null) {
                return Map.of();
            }
            return flatten(YamlConfiguration.loadConfiguration(
                new InputStreamReader(in, StandardCharsets.UTF_8)));
        } catch (IOException ex) {
            return Map.of();
        }
    }

    /** Flattens a YAML tree to dotted leaf keys ({@code command.give.success}) mapped to their strings. */
    private static Map<String, String> flatten(FileConfiguration config) {
        Map<String, String> flat = new HashMap<>();
        for (String key : config.getKeys(true)) {
            if (config.isString(key)) {
                flat.put(key, config.getString(key));
            }
        }
        return flat;
    }
}

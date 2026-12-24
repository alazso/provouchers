package so.alaz.provouchers.locale;

import org.bukkit.configuration.InvalidConfigurationException;
import org.bukkit.configuration.file.YamlConfiguration;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;

/** The bundled translations against the bundled English, which every missing key falls back to. */
class BundledLanguagesTest {

    private static final Path LANG = Path.of("src", "main", "resources", "lang");

    private static final Pattern PLACEHOLDER = Pattern.compile("\\{[A-Za-z0-9_-]+}");

    @Test
    void everyTranslationHasEveryEnglishKeyWithTheSamePlaceholders() throws IOException {
        YamlConfiguration english = load(LANG.resolve("en.yml"));
        List<Path> translations = translations();
        assertThat(translations).extracting(path -> path.getFileName().toString())
            .containsExactlyInAnyOrder("da.yml", "de.yml", "es.yml", "fr.yml", "nl.yml", "pl.yml");

        List<String> mismatches = new ArrayList<>();
        for (Path file : translations) {
            YamlConfiguration translation = load(file);
            for (String key : english.getKeys(true)) {
                if (english.isConfigurationSection(key)) {
                    continue;
                }
                if (!translation.contains(key, true) || translation.isConfigurationSection(key)) {
                    mismatches.add(file.getFileName() + ": " + key + " is missing");
                    continue;
                }
                Set<String> expected = placeholders(english.get(key));
                Set<String> actual = placeholders(translation.get(key));
                if (!expected.equals(actual)) {
                    mismatches.add(file.getFileName() + ": " + key + " has " + actual + " instead of " + expected);
                }
            }
        }
        assertThat(mismatches).isEmpty();
    }

    @Test
    void everyLanguageHasTheRateLimitMessage() throws IOException {
        List<Path> files = new ArrayList<>(translations());
        files.add(LANG.resolve("en.yml"));
        for (Path file : files) {
            assertThat(load(file).getString("redeem.too-fast")).as(file.getFileName().toString())
                .isNotBlank().doesNotContain("{");
        }
    }

    @Test
    void everyLanguageHasTheUnknownCodeMessages() throws IOException {
        List<Path> files = new ArrayList<>(translations());
        files.add(LANG.resolve("en.yml"));
        for (Path file : files) {
            YamlConfiguration lang = load(file);
            assertThat(placeholders(lang.getString("code.too-many-unknown"))).as(file.getFileName().toString())
                .containsExactly("{time}");
            assertThat(placeholders(lang.getString("staff.code-guessing"))).as(file.getFileName().toString())
                .containsExactlyInAnyOrder("{player}", "{count}", "{per}", "{time}");
        }
    }

    @Test
    void everyLanguageHasTheStashArrowsAndTheConfirmMenu() throws IOException {
        List<Path> files = new ArrayList<>(translations());
        files.add(LANG.resolve("en.yml"));
        for (Path file : files) {
            YamlConfiguration lang = load(file);
            for (String key : List.of("stash.previous", "stash.next", "redeem.confirm-menu.redeem",
                    "redeem.confirm-menu.redeem-lore", "redeem.confirm-menu.cancel",
                    "redeem.confirm-menu.cancel-lore")) {
                assertThat(lang.getString(key)).as(file.getFileName() + ": " + key).isNotBlank().doesNotContain("{");
            }
            assertThat(placeholders(lang.getString("redeem.confirm-menu.title"))).as(file.getFileName().toString())
                .containsExactly("{voucher}");
        }
    }

    @Test
    void everyLanguageHasTheRewardPreviewTexts() throws IOException {
        List<Path> files = new ArrayList<>(translations());
        files.add(LANG.resolve("en.yml"));
        for (Path file : files) {
            YamlConfiguration lang = load(file);
            String name = file.getFileName().toString();
            assertThat(placeholders(lang.getString("reward-preview.line"))).as(name).containsExactly("{reward}");
            assertThat(placeholders(lang.getString("reward-preview.chance"))).as(name)
                .containsExactlyInAnyOrder("{reward}", "{chance}");
            assertThat(placeholders(lang.getString("reward-preview.random-set"))).as(name)
                .containsExactlyInAnyOrder("{percent}", "{rewards}");
            assertThat(placeholders(lang.getString("reward-preview.item"))).as(name)
                .containsExactlyInAnyOrder("{amount}", "{item}");
            for (String key : List.of("reward-preview.heading", "reward-preview.none")) {
                assertThat(lang.getString(key)).as(name + ": " + key).isNotBlank().doesNotContain("{");
            }
        }
    }

    private static List<Path> translations() throws IOException {
        try (Stream<Path> listing = Files.list(LANG)) {
            return listing.filter(path -> path.getFileName().toString().endsWith(".yml"))
                .filter(path -> !path.getFileName().toString().equals("en.yml"))
                .sorted().toList();
        }
    }

    private static YamlConfiguration load(Path file) throws IOException {
        YamlConfiguration lang = new YamlConfiguration();
        try {
            lang.load(file.toFile());
        } catch (InvalidConfigurationException e) {
            throw new AssertionError(file.getFileName() + " is not valid YAML: " + e.getMessage(), e);
        }
        return lang;
    }

    private static Set<String> placeholders(Object value) {
        Set<String> found = new TreeSet<>();
        Matcher matcher = PLACEHOLDER.matcher(String.valueOf(value));
        while (matcher.find()) {
            found.add(matcher.group());
        }
        return found;
    }
}

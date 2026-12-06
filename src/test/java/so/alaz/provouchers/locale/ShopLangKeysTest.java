package so.alaz.provouchers.locale;

import org.bukkit.configuration.InvalidConfigurationException;
import org.bukkit.configuration.file.YamlConfiguration;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;

class ShopLangKeysTest {

    private static final Path LANG = Path.of("src", "main", "resources", "lang");

    @Test
    void everyShopMessageIsTranslatedInEveryBundledLanguage() throws IOException {
        YamlConfiguration english = load(LANG.resolve("en.yml"));
        List<String> keys = new ArrayList<>();
        for (String key : english.getKeys(true)) {
            if ((key.startsWith("shop.") || key.startsWith("command.shop.")) && english.isString(key)) {
                keys.add(key);
            }
        }
        assertThat(keys).contains("shop.bought", "shop.confirm.title", "shop.lore.price",
            "command.shop.players-only");

        List<Path> files;
        try (Stream<Path> listing = Files.list(LANG)) {
            files = listing.filter(path -> path.getFileName().toString().endsWith(".yml")).sorted().toList();
        }
        assertThat(files).hasSize(7);

        List<String> missing = new ArrayList<>();
        for (Path file : files) {
            YamlConfiguration lang = load(file);
            for (String key : keys) {
                if (!lang.isString(key)) {
                    missing.add(file.getFileName() + ": " + key);
                }
            }
        }
        assertThat(missing).isEmpty();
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
}

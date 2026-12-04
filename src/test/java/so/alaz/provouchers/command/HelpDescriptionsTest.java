package so.alaz.provouchers.command;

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

class HelpDescriptionsTest {

    private static final Path LANG = Path.of("src", "main", "resources", "lang");

    @Test
    void everyHelpLineHasADescriptionInEveryBundledLanguage() throws IOException {
        List<Path> files;
        try (Stream<Path> listing = Files.list(LANG)) {
            files = listing.filter(path -> path.getFileName().toString().endsWith(".yml")).sorted().toList();
        }
        assertThat(files).extracting(path -> path.getFileName().toString()).contains("en.yml");

        List<String> missing = new ArrayList<>();
        for (Path file : files) {
            YamlConfiguration lang = new YamlConfiguration();
            try {
                lang.load(file.toFile());
            } catch (InvalidConfigurationException e) {
                throw new AssertionError(file.getFileName() + " is not valid YAML: " + e.getMessage(), e);
            }
            for (String name : VoucherCommand.helpNames()) {
                String key = "command.help.descriptions." + name;
                if (!lang.isString(key)) {
                    missing.add(file.getFileName() + ": " + key);
                }
            }
        }
        assertThat(missing).isEmpty();
    }
}

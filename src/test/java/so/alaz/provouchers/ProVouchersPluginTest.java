package so.alaz.provouchers;

import org.bukkit.configuration.file.YamlConfiguration;
import org.junit.jupiter.api.Test;

import java.nio.file.Path;

import static org.assertj.core.api.Assertions.assertThat;

class ProVouchersPluginTest {

    @Test
    void buildsAndRunsOnJava25OrNewer() {
        assertThat(Runtime.version().feature()).isGreaterThanOrEqualTo(25);
    }

    @Test
    void grantsTheShopToEveryPlayerByDefault() throws Exception {
        YamlConfiguration meta = new YamlConfiguration();
        meta.load(Path.of("src", "main", "resources", "paper-plugin.yml").toFile());

        assertThat(meta.isConfigurationSection("permissions.provouchers.shop")).isTrue();
        assertThat(meta.get("permissions.provouchers.shop.default")).isEqualTo(true);
        assertThat(meta.getString("permissions.provouchers.shop.description")).isNotBlank();
    }
}

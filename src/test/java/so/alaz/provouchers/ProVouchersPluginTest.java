package so.alaz.provouchers;

import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.InvalidConfigurationException;
import org.bukkit.configuration.file.YamlConfiguration;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;

class ProVouchersPluginTest {

    private static final Set<String> EVERY_PLAYER =
        Set.of("provouchers.redeem", "provouchers.stash", "provouchers.shop");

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

    @Test
    void grantsRedeemAndTheStashToEveryPlayerAndTheRestToOps() throws Exception {
        ConfigurationSection permissions = permissions();

        for (String node : permissions.getKeys(false)) {
            Object expected = EVERY_PLAYER.contains(node) ? Boolean.TRUE : "op";
            assertThat(permissions.get(node + "/default")).as(node).isEqualTo(expected);
            assertThat(permissions.getString(node + "/description")).as(node).isNotBlank();
        }
    }

    @Test
    void declaresEveryPermissionTheCodeChecks() throws Exception {
        Set<String> checked = new TreeSet<>();
        Pattern literal = Pattern.compile("\"(provouchers\\.[a-z.-]+)\"");
        try (Stream<Path> sources = Files.walk(Path.of("src", "main", "java"))) {
            for (Path source : sources.filter(path -> path.toString().endsWith(".java")).toList()) {
                Matcher matcher = literal.matcher(Files.readString(source));
                while (matcher.find()) {
                    checked.add(matcher.group(1));
                }
            }
        }
        checked.remove("provouchers.cooldown.");

        assertThat(checked).hasSizeGreaterThan(15);
        assertThat(permissions().getKeys(false)).containsAll(checked);
    }

    @Test
    void wildcardsGrantTheirNodesWithoutOverlapping() throws Exception {
        ConfigurationSection permissions = permissions();
        Set<String> nodes = new TreeSet<>(permissions.getKeys(false));
        nodes.remove("provouchers.*");
        nodes.remove("provouchers.bypass.*");
        Set<String> bypass = new TreeSet<>(nodes);
        bypass.removeIf(node -> !node.startsWith("provouchers.bypass."));
        Set<String> top = new TreeSet<>(nodes);
        top.removeAll(bypass);

        assertThat(permissions.getConfigurationSection("provouchers.bypass.*/children").getValues(false))
            .containsOnlyKeys(bypass)
            .allSatisfy((node, value) -> assertThat(value).as(node).isEqualTo(Boolean.TRUE));
        assertThat(permissions.getConfigurationSection("provouchers.*/children").getValues(false))
            .containsOnlyKeys(top)
            .allSatisfy((node, value) -> assertThat(value).as(node).isEqualTo(Boolean.TRUE));
    }

    private static ConfigurationSection permissions() throws IOException, InvalidConfigurationException {
        YamlConfiguration meta = new YamlConfiguration();
        meta.options().pathSeparator('/');
        meta.load(Path.of("src", "main", "resources", "paper-plugin.yml").toFile());
        return meta.getConfigurationSection("permissions");
    }
}

package so.alaz.provouchers.config;

import org.bukkit.configuration.file.YamlConfiguration;
import org.junit.jupiter.api.Test;
import so.alaz.provouchers.shop.ShopListing;
import so.alaz.provouchers.shop.ShopSettings;

import java.io.InputStream;
import java.io.InputStreamReader;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class LiveSettingsTest {

    private static YamlConfiguration parse(String yaml) {
        return YamlConfiguration.loadConfiguration(new java.io.StringReader(yaml));
    }

    @Test
    void readsTheShippedDefaults() throws Exception {
        try (InputStream in = LiveSettingsTest.class.getResourceAsStream("/config.yml")) {
            assertThat(in).isNotNull();
            YamlConfiguration shipped = YamlConfiguration.loadConfiguration(
                new InputStreamReader(in, StandardCharsets.UTF_8));
            LiveSettings settings = LiveSettings.from(shipped);
            assertThat(settings.removeOnDiscovery()).isTrue();
            assertThat(settings.warningEnabled()).isFalse();
            assertThat(settings.notifyEnabled()).isTrue();
            assertThat(settings.batchQuiet()).isTrue();
            assertThat(settings.confirmWindowSeconds()).isEqualTo(5);
            assertThat(settings.guiConfirm()).isFalse();
            assertThat(settings.leftClickPreview()).isFalse();
            assertThat(settings.blockEntityUse()).isTrue();
            assertThat(settings.stashRows()).isEqualTo(6);
            assertThat(settings.stashTitle()).contains("Your Stash");
            assertThat(settings.limits()).isEqualTo(RedeemLimits.DEFAULTS);
            assertThat(settings.shop())
                .isEqualTo(new ShopSettings(ShopSettings.DEFAULT_TITLE, 6, List.of(), List.of()));
        }
    }

    @Test
    void readsEditedValues() {
        LiveSettings settings = LiveSettings.from(parse("""
            anti-dupe:
              remove-on-discovery: false
              warning:
                enabled: true
                text: "<gold>copied"
              notify:
                enabled: false
            redeem:
              left-click-preview: true
              block-entity-use: false
              batch-open-quiet: false
              confirm-window-seconds: 30
              confirm-style: gui
              rate-limit:
                enabled: false
                burst: 20
                per-second: 4
              code-guessing:
                enabled: false
                unknown-codes: 8
                per: 30m
                notify-staff: false
            stash:
              title: "<red>Rewards"
              rows: 3
            shop:
              title: "<green>Market"
              rows: 4
              listings:
                crate:
                  price: 250
            """));
        assertThat(settings).isEqualTo(new LiveSettings(false, true, "<gold>copied", false, false, 30, true, true,
            false, "<red>Rewards", 3, new RedeemLimits(false, 20, 4, false, 8, Duration.ofMinutes(30), false),
            new ShopSettings("<green>Market", 4,
                List.of(new ShopListing("crate", "crate", BigDecimal.valueOf(250.0).stripTrailingZeros(), 1, null)),
                List.of())));
    }

    @Test
    void fallsBackToTheDefaultsOnAFileFromAnOlderVersion() {
        LiveSettings settings = LiveSettings.from(parse("storage:\n  backend: sqlite\n"));
        assertThat(settings.removeOnDiscovery()).isTrue();
        assertThat(settings.warningText()).isEqualTo("<red>This item has been duplicated");
        assertThat(settings.confirmWindowSeconds()).isEqualTo(5);
        assertThat(settings.stashRows()).isEqualTo(6);
        assertThat(settings.limits()).isEqualTo(RedeemLimits.DEFAULTS);
        assertThat(settings.shop().title()).isEqualTo(ShopSettings.DEFAULT_TITLE);
        assertThat(settings.shop().rows()).isEqualTo(6);
        assertThat(settings.shop().listings()).isEmpty();
    }

    @Test
    void reportsTheRedeemLimitsItReplaced() {
        List<String> problems = new ArrayList<>();
        String yaml = "redeem:\n  rate-limit:\n    burst: 500\n  code-guessing:\n    per: \"10\"\n";
        LiveSettings settings = LiveSettings.from(parse(yaml), problems::add);

        assertThat(settings.limits().burst()).isEqualTo(100);
        assertThat(settings.limits().per()).isEqualTo(Duration.ofMinutes(10));
        assertThat(problems).containsExactly(
            "config.yml redeem.rate-limit.burst: 500 is not between 1 and 100; using 100.",
            "config.yml redeem.code-guessing.per: \"10\" is not a number followed by s, m, h or d; using 10m.");
        assertThat(LiveSettings.from(parse(yaml)).limits().burst()).isEqualTo(100);
    }

    @Test
    void readsTheConfirmStyleCaseInsensitively() {
        assertThat(LiveSettings.from(parse("redeem:\n  confirm-style: GUI\n")).guiConfirm()).isTrue();
        assertThat(LiveSettings.from(parse("redeem:\n  confirm-style: chat\n")).guiConfirm()).isFalse();
    }
}

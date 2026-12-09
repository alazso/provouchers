package so.alaz.provouchers.comficonf;

import com.comficonf.api.ConfigValues;
import com.comficonf.api.bukkit.SectionMapper;
import com.comficonf.api.schema.ApplyMode;
import com.comficonf.api.schema.ConfigField;
import com.comficonf.api.schema.ConfigSchema;
import org.bukkit.configuration.file.YamlConfiguration;
import org.junit.jupiter.api.Test;
import so.alaz.provouchers.config.RedeemLimits;
import so.alaz.provouchers.config.Yaml;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** The schema of config.yml against the shipped file and the file of the first release. */
class ConfigYmlMappingTest {

    private static final SectionMapper MAPPER = ConfigYmlSchema.mapper();

    /** config.yml as ProVouchers 0.1.0 shipped it; servers that started on it can still have this file. */
    static final String CONFIG_0_1_0 = """
        # ProVouchers configuration.

        storage:
          # Backend: sqlite | mysql | mariadb | postgres
          # SQLite is file-based and needs no extra setup; the others connect to a server.
          backend: sqlite
          # The settings below are used only by the networked backends.
          host: localhost
          port: 5432
          database: provouchers
          username: provouchers
          password: ""
          pool-size: 10

        anti-dupe:
          # When a duplicate voucher is detected on redeem, remove the item instead of
          # returning it to the player.
          remove-on-discovery: true
        """;

    static byte[] shippedConfig() throws IOException {
        try (InputStream in = ConfigYmlMappingTest.class.getResourceAsStream("/config.yml")) {
            assertThat(in).isNotNull();
            return in.readAllBytes();
        }
    }

    @Test
    void buildsTheSchema() {
        assertThat(MAPPER.schema().fieldCount()).isBetween(1, ConfigSchema.MAX_FIELDS);
    }

    @Test
    void marksTheSettingsReadOnEveryUseAsLive() {
        List<String> live = new ArrayList<>();
        collectLive(MAPPER.schema().fields(), "", live);
        assertThat(live).containsExactlyInAnyOrder(
            "anti-dupe.remove-on-discovery",
            "anti-dupe.warning.enabled",
            "anti-dupe.warning.text",
            "anti-dupe.notify.enabled",
            "redeem.left-click-preview",
            "redeem.block-entity-use",
            "redeem.batch-open-quiet",
            "redeem.confirm-window-seconds",
            "redeem.confirm-style",
            "redeem.rate-limit.enabled",
            "redeem.rate-limit.burst",
            "redeem.rate-limit.per-second",
            "redeem.code-guessing.enabled",
            "redeem.code-guessing.unknown-codes",
            "redeem.code-guessing.per",
            "redeem.code-guessing.notify-staff",
            "stash.title",
            "stash.rows",
            "stash.overflow",
            "shop.title",
            "shop.rows",
            "shop.listings.id",
            "shop.listings.voucher",
            "shop.listings.price",
            "shop.listings.amount",
            "shop.listings.permission");
    }

    @Test
    void readsTheShippedFileAndAcceptsIt() throws Exception {
        ConfigValues values = MAPPER.read(Yaml.parse(shippedConfig(), "config.yml"));
        assertThat(values.getString("storage.backend")).isEqualTo("sqlite");
        assertThat(values.getStringList("command-aliases")).containsExactly("vouchers");
        assertThat(values.getLong("stash.rows")).isEqualTo(6L);
        assertThat(values.get("storage.password")).isNull();
        assertThat(values.get("stash.expire-after")).isNull();
        assertThat(values.getString("storage.ssl-mode")).isEqualTo("prefer");
        assertThat(values.getBoolean("shop.enabled")).isFalse();
        assertThat(values.getStringList("shop.command-aliases")).containsExactly("vshop");
        assertThat(values.getLong("shop.rows")).isEqualTo(6L);
        assertThat(values.get("shop.listings")).isNull();
        assertThat(SchemaConformance.problems(MAPPER.schema(), values)).isEmpty();
        assertThat(MAPPER.validate(values).isValid()).isTrue();
        assertThat(SchemaConformance.problems(MAPPER.schema(), values.with("storage.ssl-mode", "verify")))
            .containsExactly("storage.ssl-mode: not one of the choices");
    }

    @Test
    void acceptsTheFileOfTheFirstRelease() throws Exception {
        ConfigValues values = MAPPER.read(Yaml.parse(CONFIG_0_1_0.getBytes(StandardCharsets.UTF_8), "config.yml"));
        assertThat(values.get("locale.default")).isNull();
        assertThat(values.get("stash.enabled")).isNull();
        assertThat(values.get("storage.ssl-mode")).isNull();
        assertThat(SchemaConformance.problems(MAPPER.schema(), values)).isEmpty();
    }

    @Test
    void allowsZeroForTheBackendsDefaultPortAndEveryTcpPort() throws Exception {
        ConfigValues values = MAPPER.read(Yaml.parse(shippedConfig(), "config.yml"));
        assertThat(values.getLong("storage.port")).isZero();

        assertThat(SchemaConformance.problems(MAPPER.schema(), values.with("storage.port", 1L))).isEmpty();
        assertThat(SchemaConformance.problems(MAPPER.schema(), values.with("storage.port", 65535L))).isEmpty();
        assertThat(SchemaConformance.problems(MAPPER.schema(), values.with("storage.port", -1L)))
            .containsExactly("storage.port: out of range");
        assertThat(SchemaConformance.problems(MAPPER.schema(), values.with("storage.port", 65536L)))
            .containsExactly("storage.port: out of range");
    }

    @Test
    void allowsTheStashLifetimeFormThePluginReads() throws Exception {
        ConfigValues values = MAPPER.read(Yaml.parse(shippedConfig(), "config.yml"));

        assertThat(SchemaConformance.problems(MAPPER.schema(), values.with("stash.expire-after", "30d"))).isEmpty();
        assertThat(SchemaConformance.problems(MAPPER.schema(), values.with("stash.expire-after", "999999999D")))
            .isEmpty();
        assertThat(SchemaConformance.problems(MAPPER.schema(), values.with("stash.expire-after", "07d"))).isEmpty();
        assertThat(SchemaConformance.problems(MAPPER.schema(), values.with("stash.expire-after", "0d"))).isEmpty();
        assertThat(SchemaConformance.problems(MAPPER.schema(), values.with("stash.expire-after", "1w")))
            .containsExactly("stash.expire-after: does not match the pattern");
    }

    @Test
    void allowsTheRateLimitRangeThePluginReads() throws Exception {
        ConfigValues values = MAPPER.read(Yaml.parse(shippedConfig(), "config.yml"));
        assertThat(values.get("redeem.rate-limit.enabled")).isEqualTo(true);
        assertThat(values.getLong("redeem.rate-limit.burst")).isEqualTo(RedeemLimits.DEFAULTS.burst());
        assertThat(values.getLong("redeem.rate-limit.per-second")).isEqualTo(RedeemLimits.DEFAULTS.perSecond());

        assertThat(SchemaConformance.problems(MAPPER.schema(), values
            .with("redeem.rate-limit.burst", (long) RedeemLimits.MIN_RATE)
            .with("redeem.rate-limit.per-second", (long) RedeemLimits.MAX_RATE))).isEmpty();
        assertThat(SchemaConformance.problems(MAPPER.schema(), values
            .with("redeem.rate-limit.burst", 0L)
            .with("redeem.rate-limit.per-second", 101L)))
            .containsExactly("redeem.rate-limit.burst: out of range", "redeem.rate-limit.per-second: out of range");
    }

    @Test
    void allowsTheUnknownCodeValuesThePluginReads() throws Exception {
        ConfigValues values = MAPPER.read(Yaml.parse(shippedConfig(), "config.yml"));
        assertThat(values.get("redeem.code-guessing.enabled")).isEqualTo(true);
        assertThat(values.getLong("redeem.code-guessing.unknown-codes"))
            .isEqualTo(RedeemLimits.DEFAULTS.unknownCodes());
        assertThat(RedeemLimits.parsePer(values.getString("redeem.code-guessing.per")))
            .isEqualTo(RedeemLimits.DEFAULTS.per());
        assertThat(values.get("redeem.code-guessing.notify-staff")).isEqualTo(true);

        assertThat(SchemaConformance.problems(MAPPER.schema(), values
            .with("redeem.code-guessing.unknown-codes", (long) RedeemLimits.MIN_UNKNOWN_CODES)
            .with("redeem.code-guessing.per", "1D"))).isEmpty();
        assertThat(SchemaConformance.problems(MAPPER.schema(), values
            .with("redeem.code-guessing.unknown-codes", (long) RedeemLimits.MAX_UNKNOWN_CODES)
            .with("redeem.code-guessing.per", "999999999s"))).isEmpty();
        assertThat(SchemaConformance.problems(MAPPER.schema(), values
            .with("redeem.code-guessing.unknown-codes", 51L)
            .with("redeem.code-guessing.per", "0s")))
            .containsExactly("redeem.code-guessing.unknown-codes: out of range",
                "redeem.code-guessing.per: does not match the pattern");
    }

    @Test
    void appliesTheDefaultRedeemLimitsToTheFileOfTheFirstRelease() throws Exception {
        List<String> problems = new ArrayList<>();
        RedeemLimits limits = RedeemLimits.from(Yaml.parse(CONFIG_0_1_0.getBytes(StandardCharsets.UTF_8),
            "config.yml"), problems::add);

        assertThat(limits).isEqualTo(RedeemLimits.DEFAULTS);
        assertThat(problems).isEmpty();
    }

    @Test
    void roundTripsTheShippedFileWithoutChangingTheValues() throws Exception {
        assertRoundTrip(shippedConfig());
    }

    @Test
    void roundTripsTheFileOfTheFirstReleaseWithoutAddingKeys() throws Exception {
        YamlConfiguration yaml = assertRoundTrip(CONFIG_0_1_0.getBytes(StandardCharsets.UTF_8));
        assertThat(yaml.getKeys(false)).containsExactly("storage", "anti-dupe");
        assertThat(yaml.getConfigurationSection("anti-dupe").getKeys(false)).containsExactly("remove-on-discovery");
    }

    @Test
    void readsKeyedListingsInFileOrderWithTheirKeysAsIds() throws Exception {
        ConfigValues values = MAPPER.read(Yaml.parse(listings(), "config.yml"));

        assertThat(values.get("shop.listings")).isEqualTo(List.of(
            listing("crate_x10", "crate", 900.5, 10L, "myserver.shop.crate"),
            listing("crate", null, 100.0, null, null)));
        assertThat(SchemaConformance.problems(MAPPER.schema(), values)).isEmpty();
        assertThat(MAPPER.validate(values).isValid()).isTrue();
    }

    @Test
    void roundTripsKeyedListingsAndKeepsAnUndeclaredKeyInsideOne() throws Exception {
        YamlConfiguration yaml = assertRoundTrip(listings());

        assertThat(yaml.getConfigurationSection("shop.listings").getKeys(false)).containsExactly("crate_x10", "crate");
        assertThat(yaml.getString("shop.listings.crate.note")).isEqualTo("kept");
        assertThat(yaml.contains("shop.listings.crate.id")).isFalse();
    }

    @Test
    void writesAnEditedListingUnderItsKeyAndKeepsItsUndeclaredKey() throws Exception {
        YamlConfiguration yaml = Yaml.parse(listings(), "config.yml");
        ConfigValues values = MAPPER.read(yaml).with("shop.listings[1].price", 150.0);

        MAPPER.write(values, yaml);

        assertThat(yaml.getDouble("shop.listings.crate.price")).isEqualTo(150.0);
        assertThat(yaml.getString("shop.listings.crate.note")).isEqualTo("kept");
        assertThat(MAPPER.read(Yaml.parse(yaml.saveToString().getBytes(StandardCharsets.UTF_8), "config.yml")))
            .isEqualTo(values);
    }

    @Test
    void cannotReadAListingWrittenAsASingleValue() {
        byte[] scalar = """
            shop:
              listings:
                crate: 100
            """.getBytes(StandardCharsets.UTF_8);

        assertThatThrownBy(() -> MAPPER.read(Yaml.parse(scalar, "config.yml")))
            .isInstanceOf(IllegalStateException.class).hasMessageContaining("shop.listings.crate");
    }

    @Test
    void reportsAListingPricedBelowTheSmallestAmountOrWithAnInvalidName() throws Exception {
        ConfigValues values = MAPPER.read(Yaml.parse(listings(), "config.yml"));

        assertThat(SchemaConformance.problems(MAPPER.schema(), values.with("shop.listings[1].price", 0.0)))
            .containsExactly("shop.listings[1].price: out of range");
        assertThat(SchemaConformance.problems(MAPPER.schema(), values.with("shop.listings[0].id", "crate x10")))
            .containsExactly("shop.listings[0].id: does not match the pattern");
        assertThat(SchemaConformance.problems(MAPPER.schema(), values.with("shop.listings[0].id", "crate")))
            .containsExactly("shop.listings[1]: duplicate id");
        assertThat(SchemaConformance.problems(MAPPER.schema(), values.with("shop.listings[1].price", null)))
            .containsExactly("shop.listings[1].price: required");
    }

    /** The 0.1.0 config.yml with two keyed shop listings, the second holding a key the schema does not declare. */
    private static byte[] listings() {
        return (CONFIG_0_1_0 + """

            shop:
              enabled: true
              listings:
                # Ten copies.
                crate_x10:
                  voucher: crate
                  amount: 10
                  price: 900.5
                  permission: myserver.shop.crate
                crate:
                  price: 100
                  note: kept
            """).getBytes(StandardCharsets.UTF_8);
    }

    private static Map<String, Object> listing(String id, String voucher, double price, Long amount,
                                               String permission) {
        Map<String, Object> listing = new LinkedHashMap<>();
        listing.put("id", id);
        listing.put("voucher", voucher);
        listing.put("price", price);
        listing.put("amount", amount);
        listing.put("permission", permission);
        return listing;
    }

    private static YamlConfiguration assertRoundTrip(byte[] content) throws Exception {
        YamlConfiguration yaml = Yaml.parse(content, "config.yml");
        String before = yaml.saveToString();
        ConfigValues values = MAPPER.read(yaml);
        MAPPER.write(values, yaml);
        assertThat(yaml.saveToString()).isEqualTo(before);
        assertThat(MAPPER.read(Yaml.parse(yaml.saveToString().getBytes(StandardCharsets.UTF_8), "config.yml")))
            .isEqualTo(values);
        return yaml;
    }

    private static void collectLive(List<ConfigField> fields, String parent, List<String> live) {
        for (ConfigField field : fields) {
            String path = parent.isEmpty() ? field.key() : parent + "." + field.key();
            if (!field.fields().isEmpty()) {
                collectLive(field.fields(), path, live);
            } else if (field.applyMode() == ApplyMode.LIVE) {
                live.add(path);
            }
        }
    }
}

package so.alaz.provouchers.shop;

import org.bukkit.configuration.file.YamlConfiguration;
import org.junit.jupiter.api.Test;

import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.StringReader;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class ShopSettingsTest {

    private static YamlConfiguration parse(String yaml) {
        return YamlConfiguration.loadConfiguration(new StringReader(yaml));
    }

    /** Reads {@code listings}, indented as the entries under {@code shop.listings}. */
    private static ShopSettings listings(String listings) {
        return ShopSettings.from(parse("shop:\n  listings:\n" + listings.indent(4)));
    }

    private static ShopListing listing(String key, String voucher, String price, int amount, String permission) {
        return new ShopListing(key, voucher, new BigDecimal(price).stripTrailingZeros(), amount, permission);
    }

    @Test
    void theShippedConfigSellsNothing() throws Exception {
        try (InputStream in = ShopSettingsTest.class.getResourceAsStream("/config.yml")) {
            assertThat(in).isNotNull();
            ShopSettings shipped = ShopSettings.from(YamlConfiguration.loadConfiguration(
                new InputStreamReader(in, StandardCharsets.UTF_8)));

            assertThat(shipped.listings()).isEmpty();
            assertThat(shipped.problems()).isEmpty();
            assertThat(shipped.title()).isEqualTo(ShopSettings.DEFAULT_TITLE);
            assertThat(shipped.rows()).isEqualTo(6);
        }
    }

    @Test
    void fallsBackToTheDefaultTitleAndHeightWithoutAShopSection() {
        ShopSettings settings = ShopSettings.from(parse(""));

        assertThat(settings).isEqualTo(new ShopSettings(ShopSettings.DEFAULT_TITLE, ShopSettings.DEFAULT_ROWS,
            List.of(), List.of()));
    }

    @Test
    void readsTheTitleAndHeight() {
        ShopSettings settings = ShopSettings.from(parse("shop:\n  title: \"<green>Market\"\n  rows: 4\n"));

        assertThat(settings.title()).isEqualTo("<green>Market");
        assertThat(settings.rows()).isEqualTo(4);
    }

    @Test
    void keepsTheListingsInFileOrder() {
        ShopSettings settings = listings("""
            zeta:
              price: 1
            alpha:
              price: 2
            mid:
              price: 3
            """);

        assertThat(settings.listings()).extracting(ShopListing::key).containsExactly("zeta", "alpha", "mid");
        assertThat(settings.problems()).isEmpty();
    }

    @Test
    void sellsTheVoucherNamedLikeTheListingWhenNoneOrABlankOneIsGiven() {
        ShopSettings settings = listings("""
            crate:
              price: 10
            key:
              voucher: "  "
              price: 10
            bundle:
              voucher: " crate "
              price: 10
            """);

        assertThat(settings.listings()).extracting(ShopListing::voucherId).containsExactly("crate", "key", "crate");
    }

    @Test
    void oneCopyPerPurchaseWhenNoAmountIsGiven() {
        assertThat(listings("crate:\n  price: 10\n").listings()).singleElement()
            .isEqualTo(listing("crate", "crate", "10", 1, null));
        assertThat(listings("crate:\n  price: 10\n  amount: 64\n").listings()).singleElement()
            .extracting(ShopListing::amount).isEqualTo(64);
    }

    @Test
    void readsWholeAndDecimalPricesAlike() {
        ShopSettings settings = listings("""
            whole:
              price: 250
            decimal:
              price: 12.5
            tiny:
              price: 0.0001
            """);

        assertThat(settings.listings()).extracting(ShopListing::price)
            .containsExactly(new BigDecimal("250").stripTrailingZeros(), new BigDecimal("12.5"),
                new BigDecimal("0.0001"));
        assertThat(listings("crate:\n  price: 100\n").listings())
            .isEqualTo(listings("crate:\n  price: 100.0\n").listings());
    }

    @Test
    void skipsAListingWithoutAPriceOfAtLeastTheSmallestAmount() {
        ShopSettings settings = listings("""
            zero:
              price: 0
            negative:
              price: -5
            quoted:
              price: "100"
            unset:
              price: set-me
            missing:
              voucher: crate
            nan:
              price: .nan
            below:
              price: 0.00009
            """);

        assertThat(settings.listings()).isEmpty();
        assertThat(settings.problems()).containsExactly(
            priceProblem("zero"), priceProblem("negative"), priceProblem("quoted"), priceProblem("unset"),
            priceProblem("missing"), priceProblem("nan"), priceProblem("below"));
    }

    private static String priceProblem(String key) {
        return "config.yml shop.listings." + key + ": price must be a number of at least 0.0001; the listing is "
            + "skipped";
    }

    @Test
    void skipsAListingWithAnAmountOutsideOneTo64() {
        ShopSettings settings = listings("""
            none:
              price: 1
              amount: 0
            many:
              price: 1
              amount: 65
            half:
              price: 1
              amount: 1.5
            text:
              price: 1
              amount: "2"
            fine:
              price: 1
              amount: 2.0
            """);

        assertThat(settings.listings()).singleElement().isEqualTo(listing("fine", "fine", "1", 2, null));
        assertThat(settings.problems()).hasSize(4).allSatisfy(problem -> assertThat(problem)
            .endsWith(": amount must be a whole number from 1 to 64; the listing is skipped"));
        assertThat(settings.problems().getFirst()).startsWith("config.yml shop.listings.none: ");
    }

    @Test
    void skipsAListingWhoseNameIsNotLettersDigitsUnderscoresAndHyphens() {
        ShopSettings settings = listings("""
            "my crate":
              price: 1
            "crate.big":
              price: 1
            Crate_x-10:
              price: 1
            """);

        assertThat(settings.listings()).extracting(ShopListing::key).containsExactly("Crate_x-10");
        assertThat(settings.problems()).containsExactly(
            "config.yml shop.listings.my crate: a listing name must be 1 to 64 letters, digits, _ and -; the "
                + "listing is skipped",
            nestedProblem("crate.big"));
    }

    private static String nestedProblem(String name) {
        return "config.yml shop.listings." + name + ": a listing name cannot contain a dot, and a listing cannot be "
            + "indented under another listing; the listing is skipped";
    }

    @Test
    void keepsAListingNextToOneWhoseNameExtendsItWithADot() {
        ShopSettings settings = listings("""
            crate:
              price: 100
            crate.x10:
              voucher: crate
              amount: 10
              price: 900
            """);

        assertThat(settings.listings()).containsExactly(listing("crate", "crate", "100", 1, null));
        assertThat(settings.problems()).containsExactly(nestedProblem("crate.x10"));
    }

    @Test
    void namesTheFullPathOfANameWithSeveralDots() {
        ShopSettings settings = listings("""
            crate.x10.big:
              price: 1
            crate.x10.empty: {}
            key:
              price: 5
            """);

        assertThat(settings.listings()).extracting(ShopListing::key).containsExactly("key");
        assertThat(settings.problems()).containsExactly(nestedProblem("crate.x10.big"),
            nestedProblem("crate.x10.empty"));
    }

    @Test
    void skipsAListingIndentedUnderAnother() {
        ShopSettings settings = listings("""
            crate:
              voucher: crate
              key:
                price: 5
            """);

        assertThat(settings.listings()).isEmpty();
        assertThat(settings.problems()).containsExactly(nestedProblem("crate.key"), priceProblem("crate"));
    }

    @Test
    void reportsASettingWrittenAsASectionUnderThatSetting() {
        ShopSettings settings = listings("""
            crate:
              price:
                value: 100
            """);

        assertThat(settings.problems()).containsExactly(priceProblem("crate"));
    }

    @Test
    void skipsAListingWrittenAsASingleValue() {
        ShopSettings settings = listings("""
            crate: 100
            key:
              price: 5
            """);

        assertThat(settings.listings()).extracting(ShopListing::key).containsExactly("key");
        assertThat(settings.problems()).containsExactly("config.yml shop.listings.crate: write the listing as a "
            + "section holding its price and other settings, not as a single value; the listing is skipped");
    }

    @Test
    void loadsNothingFromListingsWrittenAsAList() {
        ShopSettings list = ShopSettings.from(parse("shop:\n  listings:\n    - crate\n    - key\n"));

        assertThat(list.listings()).isEmpty();
        assertThat(list.problems()).containsExactly("config.yml shop.listings: write each listing as its name "
            + "followed by a section of its settings, not as a list or a single value; no listing is loaded");
        assertThat(ShopSettings.from(parse("shop:\n  listings: 5\n")).problems()).hasSize(1);
        ShopSettings empty = ShopSettings.from(parse("shop:\n  listings: []\n"));
        assertThat(empty.listings()).isEmpty();
        assertThat(empty.problems()).isEmpty();
        assertThat(ShopSettings.from(parse("shop:\n  listings: {}\n")).problems()).isEmpty();
    }

    @Test
    void readsABlankPermissionAsNone() {
        ShopSettings settings = listings("""
            open:
              price: 1
              permission: " "
            gated:
              price: 1
              permission: " myserver.shop.gated "
            """);

        assertThat(settings.listings()).extracting(ShopListing::permission)
            .containsExactly(null, "myserver.shop.gated");
    }

    @Test
    void findsAListingByItsExactName() {
        ShopSettings settings = listings("crate:\n  price: 1\n");

        assertThat(settings.listing("crate")).contains(listing("crate", "crate", "1", 1, null));
        assertThat(settings.listing("Crate")).isEmpty();
        assertThat(settings.listing("key")).isEmpty();
    }

    @Test
    void keepsTwoListingsOfOneVoucher() {
        ShopSettings settings = listings("""
            crate:
              price: 100
            crate_x10:
              voucher: crate
              amount: 10
              price: 900
            """);

        assertThat(settings.listings()).containsExactly(listing("crate", "crate", "100", 1, null),
            listing("crate_x10", "crate", "900", 10, null));
    }

    @Test
    void cannotBeChangedThroughTheListsItWasBuiltFrom() {
        List<ShopListing> listings = new ArrayList<>(List.of(listing("crate", "crate", "1", 1, null)));
        ShopSettings settings = new ShopSettings("t", 6, listings, List.of());
        listings.clear();

        assertThat(settings.listings()).hasSize(1);
    }
}

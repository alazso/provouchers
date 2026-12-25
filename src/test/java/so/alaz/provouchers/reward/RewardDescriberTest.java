package so.alaz.provouchers.reward;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import so.alaz.provouchers.locale.Messages;

import java.math.BigDecimal;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class RewardDescriberTest {

    /** The wording of the bundled en.yml. */
    private static RewardDescriber.Wording EN;

    @BeforeAll
    static void loadEnglish(@TempDir Path dir) {
        Messages messages = new Messages(dir.toFile(), "en", false);
        EN = (key, placeholders) -> messages.getForLocale(null, "reward-preview." + key, placeholders);
    }

    @Test
    void followsALineWithAChanceWithIt() {
        assertThat(RewardDescriber.describeAll(List.of(
            new RewardLine(RewardType.ITEM, "DIAMOND 3", 50),
            new RewardLine(RewardType.ITEM, "EMERALD", 0.5),
            new RewardLine(RewardType.ITEM, "GOLD_INGOT", 12.25),
            new RewardLine(RewardType.CONSOLE_COMMAND, "say hi", 10),
            new RewardLine(RewardType.ITEM, "IRON_INGOT")), EN))
            .containsExactly("3x Diamond (50% chance)", "1x Emerald (0.5% chance)", "1x Gold Ingot (12.25% chance)",
                "1x Iron Ingot");
        assertThat(RewardDescriber.describeRandom(List.of(
            new RewardSet(1, List.of(new RewardLine(RewardType.ITEM, "DIAMOND"),
                new RewardLine(RewardType.ITEM, "EMERALD", 25)))), EN))
            .containsExactly("100%: 1x Diamond + 1x Emerald (25% chance)");
        assertThat(RewardDescriber.describeRandom(List.of(
            new RewardSet(1, List.of(new RewardLine(RewardType.CONSOLE_COMMAND, "say a", 50))),
            new RewardSet(1, List.of(new RewardLine(RewardType.CONSOLE_COMMAND, "say b", 50),
                new RewardLine(RewardType.MESSAGE, "hi")))), EN))
            .containsExactly("50%: a possible reward", "50%: a reward");
    }

    @Test
    void describesItemWithLiteralAmount() {
        assertThat(RewardDescriber.describe(new RewardLine(RewardType.ITEM, "DIAMOND 5"), EN)).isEqualTo("5x Diamond");
    }

    @Test
    void titleCasesMultiWordMaterials() {
        assertThat(RewardDescriber.describe(new RewardLine(RewardType.ITEM, "GOLD_INGOT 2"), EN))
            .isEqualTo("2x Gold Ingot");
    }

    @Test
    void itemDefaultsToOne() {
        assertThat(RewardDescriber.describe(new RewardLine(RewardType.ITEM, "EMERALD"), EN)).isEqualTo("1x Emerald");
    }

    @Test
    void tokenAmountShownAsRange() {
        assertThat(RewardDescriber.describe(new RewardLine(RewardType.ITEM, "GOLD_INGOT %random:1-3%"), EN))
            .isEqualTo("1-3x Gold Ingot");
        assertThat(RewardDescriber.describe(new RewardLine(RewardType.ITEM, "GOLD_INGOT {random:1-3}"), EN))
            .isEqualTo("1-3x Gold Ingot");
    }

    @Test
    void serializedItemShownGenerically() {
        assertThat(RewardDescriber.describe(new RewardLine(RewardType.ITEM, "serialized:abc 1"), EN))
            .isEqualTo("1x a custom item");
    }

    @Test
    void providerItemShownAsWritten() {
        assertThat(RewardDescriber.describe(new RewardLine(RewardType.ITEM, "itemsadder:pack:wings 1"), EN))
            .isEqualTo("1x itemsadder:pack:wings");
    }

    @Test
    void currencyGiveIsLootTakeIsNot() {
        assertThat(RewardDescriber.describe(new RewardLine(RewardType.CURRENCY, "give 250"), EN))
            .isEqualTo("250 currency");
        assertThat(RewardDescriber.describe(new RewardLine(RewardType.CURRENCY, "take 100"), EN)).isNull();
    }

    @Test
    void groupAddIsLootRemoveIsNot() {
        assertThat(RewardDescriber.describe(new RewardLine(RewardType.GROUP, "add vip"), EN)).isEqualTo("vip rank");
        assertThat(RewardDescriber.describe(new RewardLine(RewardType.GROUP, "add vip 7d"), EN))
            .isEqualTo("vip rank (temporary)");
        assertThat(RewardDescriber.describe(new RewardLine(RewardType.GROUP, "remove vip"), EN)).isNull();
    }

    @Test
    void cosmeticAndCommandRewardsAreNotLoot() {
        assertThat(RewardDescriber.describe(new RewardLine(RewardType.MESSAGE, "hi"), EN)).isNull();
        assertThat(RewardDescriber.describe(new RewardLine(RewardType.CONSOLE_COMMAND, "say hi"), EN)).isNull();
        assertThat(RewardDescriber.describe(new RewardLine(RewardType.SOUND, "minecraft:x"), EN)).isNull();
        assertThat(RewardDescriber.describe(new RewardLine(RewardType.TELEPORT, "spawn"), EN)).isNull();
    }

    @Test
    void describesVouchersAndBundles() {
        assertThat(RewardDescriber.describe(new RewardLine(RewardType.VOUCHER, "crate_key 3"), EN))
            .isEqualTo("3x Crate Key voucher");
        assertThat(RewardDescriber.describe(new RewardLine(RewardType.BUNDLE, "starter"), EN))
            .isEqualTo("1x Starter bundle");
        assertThat(RewardDescriber.describe(new RewardLine(RewardType.BUNDLE, "starter %random:1-2%"), EN))
            .isEqualTo("1-2x Starter bundle");
    }

    @Test
    void describesAnEffectAsTheGameNamesIt() {
        assertThat(RewardDescriber.describe(new RewardLine(RewardType.POTION_EFFECT, "speed 30s 2"), EN))
            .isEqualTo("Speed II (30s)");
        assertThat(RewardDescriber.describe(
            new RewardLine(RewardType.POTION_EFFECT, "minecraft:NIGHT_VISION infinite"), EN))
            .isEqualTo("Night Vision (infinite)");
        assertThat(RewardDescriber.describe(new RewardLine(RewardType.POTION_EFFECT, "haste 2M 10 hide-icon"), EN))
            .isEqualTo("Haste X (2m)");
        assertThat(RewardDescriber.describe(new RewardLine(RewardType.POTION_EFFECT, "strength 1h 11"), EN))
            .isEqualTo("Strength 11 (1h)");
        assertThat(RewardDescriber.describe(new RewardLine(RewardType.POTION_EFFECT, "regeneration"), EN))
            .isEqualTo("Regeneration (30s)");
        assertThat(RewardDescriber.describe(new RewardLine(RewardType.POTION_EFFECT, "speed 30s 01"), EN))
            .isEqualTo("Speed (30s)");
        assertThat(RewardDescriber.describe(new RewardLine(RewardType.POTION_EFFECT, "speed 30s 02"), EN))
            .isEqualTo("Speed II (30s)");
    }

    @Test
    void describesAnInstantEffectWithoutADuration() {
        assertThat(RewardDescriber.describe(new RewardLine(RewardType.POTION_EFFECT, "instant_health 1s 2"), EN))
            .isEqualTo("Instant Health II");
    }

    @Test
    void describesAnEffectPlaceholderAsARange() {
        assertThat(RewardDescriber.describe(
            new RewardLine(RewardType.POTION_EFFECT, "jump_boost %random:10-30:j%s %random:1-3%"), EN))
            .isEqualTo("Jump Boost 1-3 (10-30s)");
        assertThat(RewardDescriber.describe(new RewardLine(RewardType.POTION_EFFECT, "%arg%"), EN))
            .isEqualTo("%arg% (30s)");
    }

    @Test
    void describeAllFiltersNonLoot() {
        List<RewardLine> rewards = List.of(
            new RewardLine(RewardType.MESSAGE, "hi"),
            new RewardLine(RewardType.ITEM, "DIAMOND 3"),
            new RewardLine(RewardType.CONSOLE_COMMAND, "say hi"));
        assertThat(RewardDescriber.describeAll(rewards, EN)).containsExactly("3x Diamond");
    }

    @Test
    void describeRandomPrefixesChances() {
        List<RewardSet> sets = List.of(
            new RewardSet(70, List.of(new RewardLine(RewardType.ITEM, "GOLD_INGOT 1"))),
            new RewardSet(30, List.of(
                new RewardLine(RewardType.ITEM, "EMERALD 1"),
                new RewardLine(RewardType.BROADCAST, "x"))));
        assertThat(RewardDescriber.describeRandom(sets, EN)).containsExactly("70%: 1x Gold Ingot", "30%: 1x Emerald");
    }

    @Test
    void describeRandomShowsARareSetAndTheSetItLeavesWithTwoDigits() {
        List<RewardSet> sets = List.of(
            new RewardSet(1, List.of(new RewardLine(RewardType.ITEM, "DRAGON_EGG 1"))),
            new RewardSet(300, List.of(new RewardLine(RewardType.ITEM, "DIAMOND 1"))));
        assertThat(RewardDescriber.describeRandom(sets, EN))
            .containsExactly("0.33%: 1x Dragon Egg", "99.67%: 1x Diamond");
        List<RewardSet> sevenIn4000 = List.of(
            new RewardSet(7, List.of(new RewardLine(RewardType.ITEM, "DRAGON_EGG 1"))),
            new RewardSet(3993, List.of(new RewardLine(RewardType.ITEM, "DIAMOND 1"))));
        assertThat(RewardDescriber.describeRandom(sevenIn4000, EN))
            .containsExactly("0.18%: 1x Dragon Egg", "99.82%: 1x Diamond");
    }

    @ParameterizedTest
    @CsvSource({"100, 100", "0, 0", "70, 70", "33.333, 33", "1, 1", "99, 99", "1.4, 1", "98.6, 99", "0.5, 0.5",
        "0.75, 0.75", "0.996, 1", "0.49, 0.49", "0.0012345, 0.0012", "99.49, 99.49", "99.5, 99.5", "99.25, 99.25",
        "99.004, 99", "99.9991, 99.9991", "0.175, 0.18", "99.825, 99.82", "0.00001, 0.0001", "1E-298, 0.0001",
        "99.99999, 99.9999", "-1, 0", "150, 100"})
    void showsAShareAsAWholePercentExceptBelowOneAndAboveNinetyNine(String percent, String shown) {
        assertThat(RewardDescriber.share(new BigDecimal(percent))).isEqualTo(shown);
    }

    @Test
    void randomSetWithNoLootShowsGeneric() {
        List<RewardSet> sets = List.of(new RewardSet(1, List.of(new RewardLine(RewardType.CONSOLE_COMMAND, "say hi"))));
        assertThat(RewardDescriber.describeRandom(sets, EN)).containsExactly("100%: a reward");
    }

    @Test
    void takesEveryPhraseFromTheWording() {
        Map<String, String> words = Map.ofEntries(
            Map.entry("item", "{item} x{amount}"), Map.entry("custom-item", "special"),
            Map.entry("currency", "{amount} Gems"), Map.entry("xp-points", "{amount} points"),
            Map.entry("xp-levels", "{amount} lv"), Map.entry("rank", "rank {group}"),
            Map.entry("rank-temporary", "rank {group} for a while"), Map.entry("effect", "{effect} for {duration}"),
            Map.entry("effect-infinite", "ever"), Map.entry("voucher", "voucher {voucher} x{amount}"),
            Map.entry("bundle", "bundle {bundle} x{amount}"), Map.entry("chance", "{reward} at {chance}"),
            Map.entry("random-set", "{rewards} ({percent})"), Map.entry("random-separator", " & "),
            Map.entry("any-reward", "something"), Map.entry("possible-reward", "maybe something"));
        RewardDescriber.Wording custom = (key, placeholders) -> Messages.fill(words.get(key), placeholders);

        assertThat(RewardDescriber.describeAll(List.of(
            new RewardLine(RewardType.ITEM, "DIAMOND 3"),
            new RewardLine(RewardType.ITEM, "serialized:abc 2"),
            new RewardLine(RewardType.CURRENCY, "give 500", 50),
            new RewardLine(RewardType.XP, "30 levels"),
            new RewardLine(RewardType.XP, "500"),
            new RewardLine(RewardType.GROUP, "add vip"),
            new RewardLine(RewardType.GROUP, "add vip 7d"),
            new RewardLine(RewardType.POTION_EFFECT, "speed 2m 2"),
            new RewardLine(RewardType.POTION_EFFECT, "night_vision infinite"),
            new RewardLine(RewardType.VOUCHER, "crate_key 3"),
            new RewardLine(RewardType.BUNDLE, "starter")), custom))
            .containsExactly("Diamond x3", "special x2", "500 Gems at 50", "30 lv", "500 points", "rank vip",
                "rank vip for a while", "Speed II for 2m", "Night Vision for ever", "voucher Crate Key x3",
                "bundle Starter x1");
        assertThat(RewardDescriber.describeRandom(List.of(
            new RewardSet(3, List.of(new RewardLine(RewardType.ITEM, "DIAMOND"),
                new RewardLine(RewardType.ITEM, "EMERALD"))),
            new RewardSet(1, List.of(new RewardLine(RewardType.MESSAGE, "hi"))),
            new RewardSet(1, List.of(new RewardLine(RewardType.MESSAGE, "hi", 50)))), custom))
            .containsExactly("Diamond x1 & Emerald x1 (60)", "something (20)", "maybe something (20)");
    }

    @Test
    void escapesTheValuesTakenFromARewardLine() {
        assertThat(RewardDescriber.describe(new RewardLine(RewardType.GROUP, "add <red>vip"), EN))
            .isEqualTo("\\<red>vip rank");
        assertThat(RewardDescriber.describe(new RewardLine(RewardType.ITEM, "oraxen:<b>gem 2"), EN))
            .isEqualTo("2x oraxen:\\<b>gem");
    }

    @Test
    void fillsAValueThatLooksLikeAPlaceholderLast() {
        assertThat(RewardDescriber.describe(new RewardLine(RewardType.GROUP, "add {group}"), EN))
            .isEqualTo("{group} rank");
        assertThat(RewardDescriber.describeAll(List.of(new RewardLine(RewardType.GROUP, "add {chance}", 50)), EN))
            .containsExactly("{chance} rank (50% chance)");
    }

    @Test
    void describesOnlyLoot() {
        assertThat(List.of(
            new RewardLine(RewardType.ITEM, "DIAMOND"),
            new RewardLine(RewardType.CURRENCY, "give 5"),
            new RewardLine(RewardType.XP, "5"),
            new RewardLine(RewardType.GROUP, "add vip"),
            new RewardLine(RewardType.POTION_EFFECT, "speed 10s"),
            new RewardLine(RewardType.VOUCHER, "crate"),
            new RewardLine(RewardType.BUNDLE, "starter")))
            .allMatch(RewardDescriber::describes);
        assertThat(List.of(
            new RewardLine(RewardType.CONSOLE_COMMAND, "say hi"),
            new RewardLine(RewardType.MESSAGE, "hi"),
            new RewardLine(RewardType.CURRENCY, "take 5"),
            new RewardLine(RewardType.GROUP, "remove vip")))
            .noneMatch(RewardDescriber::describes);
    }
}

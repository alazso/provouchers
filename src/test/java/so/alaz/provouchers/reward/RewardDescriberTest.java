package so.alaz.provouchers.reward;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class RewardDescriberTest {

    @Test
    void followsALineWithAChanceWithIt() {
        assertThat(RewardDescriber.describeAll(List.of(
            new RewardLine(RewardType.ITEM, "DIAMOND 3", 50),
            new RewardLine(RewardType.ITEM, "EMERALD", 0.5),
            new RewardLine(RewardType.ITEM, "GOLD_INGOT", 12.25),
            new RewardLine(RewardType.CONSOLE_COMMAND, "say hi", 10),
            new RewardLine(RewardType.ITEM, "IRON_INGOT"))))
            .containsExactly("3x Diamond (50% chance)", "1x Emerald (0.5% chance)", "1x Gold Ingot (12.25% chance)",
                "1x Iron Ingot");
        assertThat(RewardDescriber.describeRandom(List.of(
            new RewardSet(1, List.of(new RewardLine(RewardType.ITEM, "DIAMOND"),
                new RewardLine(RewardType.ITEM, "EMERALD", 25))))))
            .containsExactly("100%: 1x Diamond + 1x Emerald (25% chance)");
        assertThat(RewardDescriber.describeRandom(List.of(
            new RewardSet(1, List.of(new RewardLine(RewardType.CONSOLE_COMMAND, "say a", 50))),
            new RewardSet(1, List.of(new RewardLine(RewardType.CONSOLE_COMMAND, "say b", 50),
                new RewardLine(RewardType.MESSAGE, "hi"))))))
            .containsExactly("50%: a possible reward", "50%: a reward");
    }

    @Test
    void describesItemWithLiteralAmount() {
        assertThat(RewardDescriber.describe(new RewardLine(RewardType.ITEM, "DIAMOND 5"))).isEqualTo("5x Diamond");
    }

    @Test
    void titleCasesMultiWordMaterials() {
        assertThat(RewardDescriber.describe(new RewardLine(RewardType.ITEM, "GOLD_INGOT 2"))).isEqualTo("2x Gold Ingot");
    }

    @Test
    void itemDefaultsToOne() {
        assertThat(RewardDescriber.describe(new RewardLine(RewardType.ITEM, "EMERALD"))).isEqualTo("1x Emerald");
    }

    @Test
    void tokenAmountShownAsRange() {
        assertThat(RewardDescriber.describe(new RewardLine(RewardType.ITEM, "GOLD_INGOT %random:1-3%")))
            .isEqualTo("1-3x Gold Ingot");
        assertThat(RewardDescriber.describe(new RewardLine(RewardType.ITEM, "GOLD_INGOT {random:1-3}")))
            .isEqualTo("1-3x Gold Ingot");
    }

    @Test
    void serializedItemShownGenerically() {
        assertThat(RewardDescriber.describe(new RewardLine(RewardType.ITEM, "serialized:abc 1")))
            .isEqualTo("1x a custom item");
    }

    @Test
    void providerItemShownAsWritten() {
        assertThat(RewardDescriber.describe(new RewardLine(RewardType.ITEM, "itemsadder:pack:wings 1")))
            .isEqualTo("1x itemsadder:pack:wings");
    }

    @Test
    void currencyGiveIsLootTakeIsNot() {
        assertThat(RewardDescriber.describe(new RewardLine(RewardType.CURRENCY, "give 250"))).isEqualTo("250 currency");
        assertThat(RewardDescriber.describe(new RewardLine(RewardType.CURRENCY, "take 100"))).isNull();
    }

    @Test
    void groupAddIsLootRemoveIsNot() {
        assertThat(RewardDescriber.describe(new RewardLine(RewardType.GROUP, "add vip"))).isEqualTo("vip rank");
        assertThat(RewardDescriber.describe(new RewardLine(RewardType.GROUP, "add vip 7d")))
            .isEqualTo("vip rank (temporary)");
        assertThat(RewardDescriber.describe(new RewardLine(RewardType.GROUP, "remove vip"))).isNull();
    }

    @Test
    void cosmeticAndCommandRewardsAreNotLoot() {
        assertThat(RewardDescriber.describe(new RewardLine(RewardType.MESSAGE, "hi"))).isNull();
        assertThat(RewardDescriber.describe(new RewardLine(RewardType.CONSOLE_COMMAND, "say hi"))).isNull();
        assertThat(RewardDescriber.describe(new RewardLine(RewardType.SOUND, "minecraft:x"))).isNull();
        assertThat(RewardDescriber.describe(new RewardLine(RewardType.TELEPORT, "spawn"))).isNull();
    }

    @Test
    void describesVouchersAndBundles() {
        assertThat(RewardDescriber.describe(new RewardLine(RewardType.VOUCHER, "crate_key 3")))
            .isEqualTo("3x Crate Key voucher");
        assertThat(RewardDescriber.describe(new RewardLine(RewardType.BUNDLE, "starter")))
            .isEqualTo("1x Starter bundle");
        assertThat(RewardDescriber.describe(new RewardLine(RewardType.BUNDLE, "starter %random:1-2%")))
            .isEqualTo("1-2x Starter bundle");
    }

    @Test
    void describesAnEffectAsTheGameNamesIt() {
        assertThat(RewardDescriber.describe(new RewardLine(RewardType.POTION_EFFECT, "speed 30s 2")))
            .isEqualTo("Speed II (30s)");
        assertThat(RewardDescriber.describe(new RewardLine(RewardType.POTION_EFFECT, "minecraft:NIGHT_VISION infinite")))
            .isEqualTo("Night Vision (infinite)");
        assertThat(RewardDescriber.describe(new RewardLine(RewardType.POTION_EFFECT, "haste 2M 10 hide-icon")))
            .isEqualTo("Haste X (2m)");
        assertThat(RewardDescriber.describe(new RewardLine(RewardType.POTION_EFFECT, "strength 1h 11")))
            .isEqualTo("Strength 11 (1h)");
        assertThat(RewardDescriber.describe(new RewardLine(RewardType.POTION_EFFECT, "regeneration")))
            .isEqualTo("Regeneration (30s)");
        assertThat(RewardDescriber.describe(new RewardLine(RewardType.POTION_EFFECT, "speed 30s 01")))
            .isEqualTo("Speed (30s)");
        assertThat(RewardDescriber.describe(new RewardLine(RewardType.POTION_EFFECT, "speed 30s 02")))
            .isEqualTo("Speed II (30s)");
    }

    @Test
    void describesAnInstantEffectWithoutADuration() {
        assertThat(RewardDescriber.describe(new RewardLine(RewardType.POTION_EFFECT, "instant_health 1s 2")))
            .isEqualTo("Instant Health II");
    }

    @Test
    void describesAnEffectPlaceholderAsARange() {
        assertThat(RewardDescriber.describe(
            new RewardLine(RewardType.POTION_EFFECT, "jump_boost %random:10-30:j%s %random:1-3%")))
            .isEqualTo("Jump Boost 1-3 (10-30s)");
        assertThat(RewardDescriber.describe(new RewardLine(RewardType.POTION_EFFECT, "%arg%")))
            .isEqualTo("%arg% (30s)");
    }

    @Test
    void describeAllFiltersNonLoot() {
        List<RewardLine> rewards = List.of(
            new RewardLine(RewardType.MESSAGE, "hi"),
            new RewardLine(RewardType.ITEM, "DIAMOND 3"),
            new RewardLine(RewardType.CONSOLE_COMMAND, "say hi"));
        assertThat(RewardDescriber.describeAll(rewards)).containsExactly("3x Diamond");
    }

    @Test
    void describeRandomPrefixesChances() {
        List<RewardSet> sets = List.of(
            new RewardSet(70, List.of(new RewardLine(RewardType.ITEM, "GOLD_INGOT 1"))),
            new RewardSet(30, List.of(
                new RewardLine(RewardType.ITEM, "EMERALD 1"),
                new RewardLine(RewardType.BROADCAST, "x"))));
        assertThat(RewardDescriber.describeRandom(sets)).containsExactly("70%: 1x Gold Ingot", "30%: 1x Emerald");
    }

    @Test
    void randomSetWithNoLootShowsGeneric() {
        List<RewardSet> sets = List.of(new RewardSet(1, List.of(new RewardLine(RewardType.CONSOLE_COMMAND, "say hi"))));
        assertThat(RewardDescriber.describeRandom(sets)).containsExactly("100%: a reward");
    }
}

package so.alaz.provouchers.reward;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class RewardLineParserTest {

    @Test
    void readsALeadingChance() {
        RewardLine reward = RewardLineParser.parse("50% item: DIAMOND 3");
        assertThat(reward).isEqualTo(new RewardLine(RewardType.ITEM, "DIAMOND 3", 50));
        assertThat(reward.hasChance()).isTrue();

        assertThat(RewardLineParser.parse("  0.5%   command: say hi"))
            .isEqualTo(new RewardLine(RewardType.CONSOLE_COMMAND, "say hi", 0.5));
        assertThat(RewardLineParser.parse("25% heal")).isEqualTo(new RewardLine(RewardType.HEAL, "full", 25));
        assertThat(RewardLineParser.parse("10% ia: wings 2").payload()).isEqualTo("itemsadder:wings 2");
        assertThat(RewardLineParser.parse("10% message: line one\nline two").payload())
            .isEqualTo("line one\nline two");
    }

    @Test
    void aLineWithoutAChanceOrAtOneHundredPercentAlwaysRuns() {
        assertThat(RewardLineParser.parse("item: DIAMOND").chance()).isEqualTo(RewardLine.ALWAYS);
        assertThat(RewardLineParser.parse("item: DIAMOND").hasChance()).isFalse();
        assertThat(RewardLineParser.parse("100% item: DIAMOND").hasChance()).isFalse();
        assertThat(RewardLineParser.parse("heal: 50%")).isEqualTo(new RewardLine(RewardType.HEAL, "50%"));
    }

    @Test
    void rejectsAChanceOutsideItsRange() {
        assertThatThrownBy(() -> RewardLineParser.parse("0% item: DIAMOND"))
            .isInstanceOf(IllegalArgumentException.class)
            .hasMessageContaining("Reward chance 0% in '0% item: DIAMOND' must be above 0% and at most 100%");
        assertThatThrownBy(() -> RewardLineParser.parse("100.5% item: DIAMOND"))
            .hasMessageContaining("must be above 0% and at most 100%");
        assertThatThrownBy(() -> RewardLineParser.parse("150% item: DIAMOND"))
            .hasMessageContaining("must be above 0% and at most 100%");
        assertThatThrownBy(() -> RewardLineParser.parse("-5% item: DIAMOND"))
            .hasMessageContaining("Reward chance -5% in '-5% item: DIAMOND' must be above 0% and at most 100%");
    }

    @Test
    void namesTheChanceFormForAMisplacedChance() {
        for (String line : List.of("50%: item: DIAMOND", "50 % item: DIAMOND", "0,5% item: DIAMOND",
                "50%item: DIAMOND", "50%heal", "50 % heal", ".5% item: DIAMOND", "5.% item: DIAMOND",
                "+5% item: DIAMOND", "1e2% item: DIAMOND", "-5%heal")) {
            assertThatThrownBy(() -> RewardLineParser.parse(line))
                .as(line)
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("a digit on each side of any dot")
                .hasMessageContaining("such as 50% item: diamond or 0.5% item: diamond");
        }
    }

    @Test
    void stillValidatesThePayloadAfterAChance() {
        assertThatThrownBy(() -> RewardLineParser.parse("50% item: NOT_A_MATERIAL"))
            .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> RewardLineParser.parse("50% warp: spawn"))
            .hasMessageContaining("Unknown reward type 'warp'");
    }

    @Test
    void parsesKnownTypesAndTrimsOneLeadingSpace() {
        RewardLine reward = RewardLineParser.parse("command: give %player% diamond 1");
        assertThat(reward.type()).isEqualTo(RewardType.CONSOLE_COMMAND);
        assertThat(reward.payload()).isEqualTo("give %player% diamond 1");
    }

    @Test
    void mapsAliasesToTypes() {
        assertThat(RewardLineParser.parse("p-command: spawn").type()).isEqualTo(RewardType.PLAYER_COMMAND);
        assertThat(RewardLineParser.parse("announce: hi").type()).isEqualTo(RewardType.BROADCAST);
        assertThat(RewardLineParser.parse("msg: hi").type()).isEqualTo(RewardType.MESSAGE);
        assertThat(RewardLineParser.parse("action-bar: hi").type()).isEqualTo(RewardType.ACTIONBAR);
    }

    @Test
    void keepsColonsInsidePayload() {
        RewardLine reward = RewardLineParser.parse("message: <red>10:00 left");
        assertThat(reward.payload()).isEqualTo("<red>10:00 left");
    }

    @Test
    void parsesGenericItemReward() {
        RewardLine reward = RewardLineParser.parse("item: DIAMOND 5");
        assertThat(reward.type()).isEqualTo(RewardType.ITEM);
        assertThat(reward.payload()).isEqualTo("DIAMOND 5");
    }

    @Test
    void parsesProviderItemReward() {
        RewardLine reward = RewardLineParser.parse("item: itemsadder:ax_wings_pack:phoenix_wings");
        assertThat(reward.type()).isEqualTo(RewardType.ITEM);
        assertThat(reward.payload()).isEqualTo("itemsadder:ax_wings_pack:phoenix_wings");
    }

    @Test
    void foldsProviderKeywordIntoReference() {
        RewardLine fromItemsAdder = RewardLineParser.parse("itemsadder: ax_wings_pack:phoenix_wings");
        assertThat(fromItemsAdder.type()).isEqualTo(RewardType.ITEM);
        assertThat(fromItemsAdder.payload()).isEqualTo("itemsadder:ax_wings_pack:phoenix_wings");

        RewardLine fromAlias = RewardLineParser.parse("ia: ax_wings_pack:phoenix_wings 3");
        assertThat(fromAlias.payload()).isEqualTo("itemsadder:ax_wings_pack:phoenix_wings 3");

        RewardLine fromOraxen = RewardLineParser.parse("oraxen: cool_sword");
        assertThat(fromOraxen.payload()).isEqualTo("oraxen:cool_sword");
    }

    @Test
    void rejectsItemRewardWithUnknownMaterial() {
        assertThatThrownBy(() -> RewardLineParser.parse("item: DIMAOND"))
            .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void rejectsItemRewardWithBadAmount() {
        assertThatThrownBy(() -> RewardLineParser.parse("item: DIAMOND lots"))
            .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void parsesCurrencyReward() {
        RewardLine give = RewardLineParser.parse("currency: give 250");
        assertThat(give.type()).isEqualTo(RewardType.CURRENCY);
        assertThat(give.payload()).isEqualTo("give 250");
        assertThat(RewardLineParser.parse("economy: 100").type()).isEqualTo(RewardType.CURRENCY);
    }

    @Test
    void rejectsCurrencyRewardWithBadAmount() {
        assertThatThrownBy(() -> RewardLineParser.parse("currency: give lots"))
            .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void parsesGroupAndPermissionRewards() {
        assertThat(RewardLineParser.parse("group: add vip 7d").type()).isEqualTo(RewardType.GROUP);
        assertThat(RewardLineParser.parse("rank: remove vip").type()).isEqualTo(RewardType.GROUP);
        assertThat(RewardLineParser.parse("permission: add some.node").type())
            .isEqualTo(RewardType.PERMISSION);
        assertThat(RewardLineParser.parse("perm: set some.node false").type())
            .isEqualTo(RewardType.PERMISSION);
    }

    @Test
    void rejectsMalformedGroupAndPermissionRewards() {
        assertThatThrownBy(() -> RewardLineParser.parse("group: add vip soon"))
            .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> RewardLineParser.parse("permission: set some.node maybe"))
            .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void parsesDiscordReward() {
        RewardLine named = RewardLineParser.parse("discord: @announce %player% won!");
        assertThat(named.type()).isEqualTo(RewardType.DISCORD);
        assertThat(named.payload()).isEqualTo("@announce %player% won!");
        assertThat(RewardLineParser.parse("discord: @rare-drop").type()).isEqualTo(RewardType.DISCORD);
        assertThat(RewardLineParser.parse(
            "discord: https://discord.com/api/webhooks/1/tok hi").type()).isEqualTo(RewardType.DISCORD);
    }

    @Test
    void rejectsDiscordRewardWithNonWebhookUrl() {
        assertThatThrownBy(() -> RewardLineParser.parse("discord: https://evil.example.com/hook hi"))
            .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void rejectsMissingSeparator() {
        assertThatThrownBy(() -> RewardLineParser.parse("give diamond"))
            .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void parsesHealAndFeedWithTheirAliases() {
        assertThat(RewardLineParser.parse("heal: 6").type()).isEqualTo(RewardType.HEAL);
        assertThat(RewardLineParser.parse("health: 50%").type()).isEqualTo(RewardType.HEAL);
        assertThat(RewardLineParser.parse("feed: 6 4").type()).isEqualTo(RewardType.FEED);
        assertThat(RewardLineParser.parse("food: full").type()).isEqualTo(RewardType.FEED);
        assertThat(RewardLineParser.parse("hunger: 2").type()).isEqualTo(RewardType.FEED);
    }

    @Test
    void givesAKeywordAloneOrWithNoValueItsDefaultValue() {
        assertThat(RewardLineParser.parse("heal")).isEqualTo(new RewardLine(RewardType.HEAL, "full"));
        assertThat(RewardLineParser.parse(" Feed ")).isEqualTo(new RewardLine(RewardType.FEED, "full"));
        assertThat(RewardLineParser.parse("heal:")).isEqualTo(new RewardLine(RewardType.HEAL, "full"));
        assertThat(RewardLineParser.parse("food:   ")).isEqualTo(new RewardLine(RewardType.FEED, "full"));
        assertThatThrownBy(() -> RewardLineParser.parse("message"))
            .isInstanceOf(IllegalArgumentException.class)
            .hasMessageContaining("separator");
    }

    @Test
    void rejectsABadHealOrFeedValueAtLoad() {
        assertThatThrownBy(() -> RewardLineParser.parse("heal: lots")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> RewardLineParser.parse("feed: 50%")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> RewardLineParser.parse("heal: 0%")).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void parsesARepairWithItsAliasAndDefault() {
        assertThat(RewardLineParser.parse("repair")).isEqualTo(new RewardLine(RewardType.REPAIR, "held"));
        assertThat(RewardLineParser.parse("fix:")).isEqualTo(new RewardLine(RewardType.REPAIR, "held"));
        assertThat(RewardLineParser.parse("repair: armor 25%"))
            .isEqualTo(new RewardLine(RewardType.REPAIR, "armor 25%"));
        assertThatThrownBy(() -> RewardLineParser.parse("repair: chest"))
            .isInstanceOf(IllegalArgumentException.class)
            .hasMessageContaining("unknown repair target");
    }

    @Test
    void parsesAnEffectWithItsAliases() {
        assertThat(RewardLineParser.parse("effect: speed 2m 2"))
            .isEqualTo(new RewardLine(RewardType.POTION_EFFECT, "speed 2m 2"));
        assertThat(RewardLineParser.parse("potion-effect: minecraft:night_vision infinite"))
            .isEqualTo(new RewardLine(RewardType.POTION_EFFECT, "minecraft:night_vision infinite"));
        assertThat(RewardLineParser.parse("Potion: haste").type()).isEqualTo(RewardType.POTION_EFFECT);
    }

    @Test
    void rejectsABadEffectValueAtLoad() {
        assertThatThrownBy(() -> RewardLineParser.parse("effect: speed 30 1"))
            .isInstanceOf(IllegalArgumentException.class)
            .hasMessageContaining("needs a unit");
        assertThatThrownBy(() -> RewardLineParser.parse("effect:"))
            .isInstanceOf(IllegalArgumentException.class)
            .hasMessage("effect reward is missing an effect");
        assertThatThrownBy(() -> RewardLineParser.parse("effect"))
            .isInstanceOf(IllegalArgumentException.class)
            .hasMessageContaining("separator");
    }

    @Test
    void rejectsUnknownType() {
        assertThatThrownBy(() -> RewardLineParser.parse("not-a-reward: spawn"))
            .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void parsesATeleportWithItsAliasAndChecksIt() {
        assertThat(RewardLineParser.parse("teleport: world 100.5 64 -200.5"))
            .isEqualTo(new RewardLine(RewardType.TELEPORT, "world 100.5 64 -200.5"));
        assertThat(RewardLineParser.parse("tp: @arena")).isEqualTo(new RewardLine(RewardType.TELEPORT, "@arena"));
        assertThatThrownBy(() -> RewardLineParser.parse("teleport")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> RewardLineParser.parse("teleport: world 1 2"))
            .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void parsesVoucherAndBundleRewardsAndChecksTheirAmounts() {
        assertThat(RewardLineParser.parse("voucher: crate_key 3"))
            .isEqualTo(new RewardLine(RewardType.VOUCHER, "crate_key 3"));
        assertThat(RewardLineParser.parse("bundle: starter")).isEqualTo(new RewardLine(RewardType.BUNDLE, "starter"));
        assertThat(RewardLineParser.parse("bundle: starter %random:1-2%"))
            .isEqualTo(new RewardLine(RewardType.BUNDLE, "starter %random:1-2%"));
        assertThat(GiveRewardPayload.parse("crate_key", "voucher"))
            .isEqualTo(new GiveRewardPayload("voucher", "crate_key", "1"));
        assertThat(GiveRewardPayload.parse(" crate_key  2304 ", "voucher").resolveAmount()).isEqualTo(2304);
        assertThatThrownBy(() -> RewardLineParser.parse("voucher"))
            .hasMessageContaining("missing a '<type>: <value>' separator");
        assertThatThrownBy(() -> RewardLineParser.parse("voucher: "))
            .hasMessage("voucher reward is missing a voucher id");
        assertThatThrownBy(() -> RewardLineParser.parse("bundle: starter 2 3"))
            .hasMessage("bundle reward 'starter 2 3' must be a bundle id and an optional amount, such as starter 2");
        for (String amount : List.of("0", "2305", "-1", "1.5", "two", "99999999999")) {
            assertThatThrownBy(() -> RewardLineParser.parse("voucher: crate_key " + amount))
                .as(amount)
                .hasMessage("voucher reward amount '" + amount + "' is not a whole number from 1 to 2304");
        }
        assertThatThrownBy(() -> new GiveRewardPayload("bundle", "starter", "0").resolveAmount())
            .hasMessage("bundle reward amount '0' is not a whole number from 1 to 2304");
    }

    @Test
    void replacesTheIdAndAmountPlaceholdersOneWordEach() {
        GiveRewardPayload kit = GiveRewardPayload.parse("kit_%arg% %amount%", "bundle");

        assertThat(kit.withPlaceholders(raw -> raw.replace("%arg%", "warrior").replace("%amount%", "2")))
            .isEqualTo(new GiveRewardPayload("bundle", "kit_warrior", "2"));
        assertThat(GiveRewardPayload.parse("crate_key 3", "voucher").withPlaceholders(raw -> "changed"))
            .isEqualTo(new GiveRewardPayload("voucher", "crate_key", "3"));
        assertThatThrownBy(() -> GiveRewardPayload.parse("kit_%arg%", "bundle")
            .withPlaceholders(raw -> raw.replace("%arg%", "warrior 2304")))
            .hasMessage("'kit_%arg%' became 'kit_warrior 2304', which is not one word");
        assertThatThrownBy(() -> GiveRewardPayload.parse("%arg% 3", "voucher")
            .withPlaceholders(raw -> raw.replace("%arg%", "")))
            .hasMessage("'%arg%' became '', which is not one word");
    }

    @Test
    void aWarpLineSaysToRunTheWarpPluginsCommand() {
        assertThatThrownBy(() -> RewardLineParser.parse("warp: arena"))
            .isInstanceOf(IllegalArgumentException.class)
            .hasMessage("Unknown reward type 'warp' in 'warp: arena'; run the warp plugin's command instead, such as"
                + " command: warp <name> %player%");
    }

    @Test
    void parseOrNullSwallowsErrors() {
        assertThat(RewardLineParser.parseOrNull("bogus line")).isNull();
        assertThat(RewardLineParser.parseOrNull("sound: minecraft:entity.player.levelup")).isNotNull();
    }

    @Test
    void unknownKeywordResolvesToNull() {
        assertThat(RewardType.fromKeyword("nope")).isNull();
    }
}

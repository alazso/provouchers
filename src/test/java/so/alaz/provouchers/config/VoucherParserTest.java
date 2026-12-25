package so.alaz.provouchers.config;

import org.bukkit.configuration.file.YamlConfiguration;
import org.junit.jupiter.api.Test;
import so.alaz.provouchers.reward.LocationSpec;
import so.alaz.provouchers.reward.RewardLine;
import so.alaz.provouchers.reward.RewardType;
import so.alaz.provouchers.voucher.Voucher;
import so.alaz.provouchers.voucher.VoucherBundle;
import so.alaz.provouchers.voucher.VoucherCode;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.catchThrowable;

class VoucherParserTest {

    private static YamlConfiguration yaml(String content) throws Exception {
        YamlConfiguration config = new YamlConfiguration();
        config.loadFromString(content);
        return config;
    }

    @Test
    void parsesAFullVoucher() throws Exception {
        YamlConfiguration config = yaml("""
            display-name: "<gold>Crate Key"
            item:
              material: TRIPWIRE_HOOK
              custom-model-data: 42
              glow: true
            lore:
              - "<gray>line one"
            owner-only: true
            cooldown: 30
            has-argument: true
            conditions:
              - type: permission
                value: "provouchers.use.key"
            rewards:
              - "command: give %player% diamond 1"
              - "message: <green>done"
            random-rewards:
              - weight: 80
                rewards:
                  - "command: give %player% gold_ingot 1"
              - weight: 20
                rewards:
                  - "broadcast: <gold>rare!"
            """);

        Voucher voucher = VoucherParser.parseVoucher(config, "key");

        assertThat(voucher.id()).isEqualTo("key");
        assertThat(voucher.displayName()).isEqualTo("<gold>Crate Key");
        assertThat(voucher.item().material()).isEqualTo("TRIPWIRE_HOOK");
        assertThat(voucher.item().customModelData()).isEqualTo(42);
        assertThat(voucher.item().glow()).isTrue();
        assertThat(voucher.lore()).containsExactly("<gray>line one");
        assertThat(voucher.ownerOnly()).isTrue();
        assertThat(voucher.cooldownSeconds()).isEqualTo(30);
        assertThat(voucher.hasArgument()).isTrue();
        assertThat(voucher.conditionMaps()).hasSize(1);
        assertThat(voucher.conditionMaps().get(0)).containsEntry("type", "permission");
        assertThat(voucher.rewards()).hasSize(2);
        assertThat(voucher.rewards().get(0).type()).isEqualTo(RewardType.CONSOLE_COMMAND);
        assertThat(voucher.randomRewards()).hasSize(2);
        assertThat(voucher.randomRewards().get(0).weight()).isEqualTo(80.0);
    }

    @Test
    void readsAChanceOnRewardLinesAndRandomSetLines() throws Exception {
        Voucher voucher = VoucherParser.parseVoucher(yaml("""
            item:
              material: PAPER
            rewards:
              - "message: hi"
              - "50% item: DIAMOND 3"
            random-rewards:
              - weight: 1
                rewards:
                  - "0.5% teleport: spawn"
            """), "lucky");

        assertThat(voucher.rewards()).containsExactly(new RewardLine(RewardType.MESSAGE, "hi"),
            new RewardLine(RewardType.ITEM, "DIAMOND 3", 50));
        assertThat(voucher.randomRewards().get(0).rewards())
            .containsExactly(new RewardLine(RewardType.TELEPORT, "spawn", 0.5));
    }

    @Test
    void failsAFileWithAChanceOutsideItsRange() throws Exception {
        YamlConfiguration config = yaml("item:\n  material: PAPER\nrewards:\n  - \"0% item: DIAMOND\"\n");
        assertThatThrownBy(() -> VoucherParser.parseVoucher(config, "bad"))
            .isInstanceOf(VoucherParseException.class)
            .hasMessageContaining("voucher 'bad': Reward chance 0% in '0% item: DIAMOND' must be above 0% and at most"
                + " 100%");
    }

    @Test
    void failsARandomSetWhoseWeightIsNotAPositiveNumber() throws Exception {
        for (String weight : List.of(".inf", ".nan", "1e999", "0", "-2")) {
            YamlConfiguration config = yaml("""
                item:
                  material: PAPER
                random-rewards:
                  - weight: %s
                    rewards:
                      - "item: DIAMOND 1"
                  - rewards:
                      - "item: EMERALD 1"
                """.formatted(weight));
            assertThatThrownBy(() -> VoucherParser.parseVoucher(config, "bad"))
                .as(weight)
                .isInstanceOf(VoucherParseException.class)
                .hasMessageContaining("random-rewards[1].weight must be a positive finite number");
        }
        YamlConfiguration tooLarge = yaml("""
            item:
              material: PAPER
            random-rewards:
              - weight: 1e308
                rewards:
                  - "item: DIAMOND 1"
              - weight: 1e308
                rewards:
                  - "item: EMERALD 1"
            """);
        assertThatThrownBy(() -> VoucherParser.parseVoucher(tooLarge, "bad"))
            .isInstanceOf(VoucherParseException.class)
            .hasMessageContaining("the random-rewards weights add up to a number too large to hold");
    }

    @Test
    void defaultsApplyWhenKeysOmitted() throws Exception {
        Voucher voucher = VoucherParser.parseVoucher(yaml("item:\n  material: PAPER\n"), "plain");
        assertThat(voucher.displayName()).isNull();
        assertThat(voucher.cooldownSeconds()).isZero();
        assertThat(voucher.expiry()).isNull();
        assertThat(voucher.hasRewards()).isFalse();
        assertThat(voucher.stackable()).isTrue();
    }

    @Test
    void stackableCanBeDisabledForAntiDupe() throws Exception {
        Voucher antiDupe = VoucherParser.parseVoucher(
            yaml("item:\n  material: PAPER\nstackable: false\n"), "guarded");
        assertThat(antiDupe.stackable()).isFalse();
    }

    @Test
    void batchOpenParsesWhenStackableAndNoCooldown() throws Exception {
        Voucher voucher = VoucherParser.parseVoucher(
            yaml("item:\n  material: PAPER\nbatch-open: true\n"), "crate");
        assertThat(voucher.batchOpen()).isTrue();
    }

    @Test
    void batchOpenRejectedWithCooldown() throws Exception {
        YamlConfiguration config = yaml("item:\n  material: PAPER\nbatch-open: true\ncooldown: 30\n");
        assertThatThrownBy(() -> VoucherParser.parseVoucher(config, "bad"))
            .isInstanceOf(VoucherParseException.class)
            .hasMessageContaining("cooldown");
    }

    @Test
    void batchOpenRejectedWhenNotStackable() throws Exception {
        YamlConfiguration config = yaml("item:\n  material: PAPER\nbatch-open: true\nstackable: false\n");
        assertThatThrownBy(() -> VoucherParser.parseVoucher(config, "bad"))
            .isInstanceOf(VoucherParseException.class)
            .hasMessageContaining("stackable");
    }

    @Test
    void parsesDefinedItemsAndRefs() throws Exception {
        YamlConfiguration config = yaml("""
            item:
              material: PAPER
            items:
              vip_sword:
                material: DIAMOND_SWORD
                name: "<gold>Excalibur"
                lore:
                  - "<gray>Legendary"
                glow: true
            rewards:
              - "item: @vip_sword 2"
            """);
        Voucher voucher = VoucherParser.parseVoucher(config, "kit");
        assertThat(voucher.definedItems()).containsKey("vip_sword");
        assertThat(voucher.definedItems().get("vip_sword").displayName()).isEqualTo("<gold>Excalibur");
        assertThat(voucher.definedItems().get("vip_sword").item().glow()).isTrue();
    }

    @Test
    void undefinedItemRefIsRejected() throws Exception {
        YamlConfiguration config = yaml("""
            item:
              material: PAPER
            rewards:
              - "item: @missing 1"
            """);
        assertThatThrownBy(() -> VoucherParser.parseVoucher(config, "bad"))
            .isInstanceOf(VoucherParseException.class)
            .hasMessageContaining("missing");
    }

    @Test
    void parsesEnchantments() throws Exception {
        YamlConfiguration config = yaml("item:\n  material: DIAMOND_SWORD\n  enchantments:\n"
            + "    sharpness: 5\n    Unbreaking: 3\n");
        Voucher voucher = VoucherParser.parseVoucher(config, "ench");
        assertThat(voucher.item().enchantments())
            .containsEntry("sharpness", 5).containsEntry("unbreaking", 3);
    }

    @Test
    void rejectsNonPositiveEnchantmentLevel() throws Exception {
        YamlConfiguration config = yaml("item:\n  material: PAPER\n  enchantments:\n    sharpness: 0\n");
        assertThatThrownBy(() -> VoucherParser.parseVoucher(config, "bad"))
            .isInstanceOf(VoucherParseException.class).hasMessageContaining("level");
    }

    @Test
    void parsesDamageUnbreakableAndTrim() throws Exception {
        YamlConfiguration config = yaml("""
            item:
              material: DIAMOND_CHESTPLATE
              damage: 50
              unbreakable: true
              trim:
                material: Quartz
                pattern: Sentry
            """);
        Voucher voucher = VoucherParser.parseVoucher(config, "armor");
        assertThat(voucher.item().damage()).isEqualTo(50);
        assertThat(voucher.item().unbreakable()).isTrue();
        assertThat(voucher.item().trim()).isEqualTo(new so.alaz.provouchers.voucher.ItemTrim("quartz", "sentry"));
    }

    @Test
    void incompleteTrimIsRejected() throws Exception {
        YamlConfiguration config = yaml("item:\n  material: DIAMOND_HELMET\n  trim:\n    material: quartz\n");
        assertThatThrownBy(() -> VoucherParser.parseVoucher(config, "bad"))
            .isInstanceOf(VoucherParseException.class).hasMessageContaining("trim");
    }

    @Test
    void parsesAndValidatesItemColor() throws Exception {
        assertThat(VoucherParser.parseVoucher(
            yaml("item:\n  material: LEATHER_CHESTPLATE\n  color: \"255,100,0\"\n"), "c").item().color())
            .isEqualTo("255,100,0");
        assertThat(VoucherParser.parseVoucher(
            yaml("item:\n  material: LEATHER_BOOTS\n  color: RED\n"), "c").item().color()).isEqualTo("RED");
        assertThatThrownBy(() -> VoucherParser.parseVoucher(
            yaml("item:\n  material: PAPER\n  color: \"notacolor\"\n"), "bad"))
            .isInstanceOf(VoucherParseException.class).hasMessageContaining("color");
    }

    @Test
    void parsesItemModelAndHideTooltip() throws Exception {
        YamlConfiguration config = yaml("item:\n  material: PAPER\n"
            + "  item-model: \"minecraft:emerald\"\n  hide-tooltip: true\n");
        Voucher voucher = VoucherParser.parseVoucher(config, "model");
        assertThat(voucher.item().itemModel()).isEqualTo("minecraft:emerald");
        assertThat(voucher.item().hideTooltip()).isTrue();
    }

    @Test
    void rejectsMalformedItemModelKey() throws Exception {
        YamlConfiguration config = yaml("item:\n  material: PAPER\n  item-model: \"NOT A KEY!\"\n");
        assertThatThrownBy(() -> VoucherParser.parseVoucher(config, "bad"))
            .isInstanceOf(VoucherParseException.class).hasMessageContaining("item-model");
    }

    @Test
    void parsesUseLimits() throws Exception {
        YamlConfiguration config = yaml("item:\n  material: PAPER\nmax-uses: 100\nuses-per-player: 2\n");
        Voucher voucher = VoucherParser.parseVoucher(config, "limited");
        assertThat(voucher.maxUses()).isEqualTo(100);
        assertThat(voucher.usesPerPlayer()).isEqualTo(2);
        assertThat(voucher.hasUseLimits()).isTrue();
        Voucher unlimited = VoucherParser.parseVoucher(yaml("item:\n  material: PAPER\n"), "free");
        assertThat(unlimited.hasUseLimits()).isFalse();
    }

    @Test
    void longIdWithUseLimitsIsRejected() throws Exception {
        String longId = "a".repeat(57);
        YamlConfiguration config = yaml("item:\n  material: PAPER\nmax-uses: 5\n");
        assertThatThrownBy(() -> VoucherParser.parseVoucher(config, longId))
            .isInstanceOf(VoucherParseException.class)
            .hasMessageContaining("56");
        assertThat(VoucherParser.parseVoucher(yaml("item:\n  material: PAPER\n"), longId).id())
            .isEqualTo(longId);
    }

    @Test
    void zeroUseLimitIsRejected() throws Exception {
        YamlConfiguration config = yaml("item:\n  material: PAPER\nmax-uses: 0\n");
        assertThatThrownBy(() -> VoucherParser.parseVoucher(config, "bad"))
            .isInstanceOf(VoucherParseException.class)
            .hasMessageContaining("max-uses");
    }

    @Test
    void parsesAbsoluteActiveFrom() throws Exception {
        YamlConfiguration config = yaml("item:\n  material: PAPER\nactive-from: \"2026-07-01\"\n");
        assertThat(VoucherParser.parseVoucher(config, "event").activeFrom()).isEqualTo("2026-07-01");
    }

    @Test
    void relativeActiveFromIsRejected() throws Exception {
        YamlConfiguration config = yaml("item:\n  material: PAPER\nactive-from: \"30d\"\n");
        assertThatThrownBy(() -> VoucherParser.parseVoucher(config, "bad"))
            .isInstanceOf(VoucherParseException.class)
            .hasMessageContaining("active-from");
    }

    @Test
    void parsesSoulboundShorthandAndToggles() throws Exception {
        Voucher all = VoucherParser.parseVoucher(yaml("item:\n  material: PAPER\nsoulbound: true\n"), "sb");
        assertThat(all.soulbound()).isEqualTo(new so.alaz.provouchers.voucher.SoulboundSpec(true, true, true));
        Voucher partial = VoucherParser.parseVoucher(yaml("""
            item:
              material: PAPER
            soulbound:
              block-drop: false
            """), "sb2");
        assertThat(partial.soulbound().blockDrop()).isFalse();
        assertThat(partial.soulbound().blockContainers()).isTrue();
        assertThat(VoucherParser.parseVoucher(yaml("item:\n  material: PAPER\nsoulbound: false\n"), "sb3")
            .soulbound()).isNull();
    }

    @Test
    void parsesEffectsBlock() throws Exception {
        YamlConfiguration config = yaml("""
            item:
              material: PAPER
            effects:
              sound: "minecraft:entity.player.levelup 1 1"
            """);
        Voucher voucher = VoucherParser.parseVoucher(config, "fx");
        assertThat(voucher.effects()).isNotNull();
        assertThat(voucher.effects().sound()).isEqualTo("minecraft:entity.player.levelup 1 1");
    }

    @Test
    void noEffectsBlockMeansNullEffects() throws Exception {
        Voucher voucher = VoucherParser.parseVoucher(yaml("item:\n  material: PAPER\n"), "plain");
        assertThat(voucher.effects()).isNull();
    }

    @Test
    void upperCaseEffectsSoundKeyLoads() throws Exception {
        YamlConfiguration config = yaml("""
            item:
              material: PAPER
            effects:
              sound: "minecraft:ENTITY.PLAYER.LEVELUP 1 1"
            """);
        assertThat(VoucherParser.parseVoucher(config, "fx").effects().sound())
            .isEqualTo("minecraft:ENTITY.PLAYER.LEVELUP 1 1");
    }

    @Test
    void invalidEffectsSoundKeyIsRejected() throws Exception {
        YamlConfiguration config = yaml("item:\n  material: PAPER\neffects:\n  sound: \"bad$key 1 1\"\n");
        assertThatThrownBy(() -> VoucherParser.parseVoucher(config, "bad"))
            .isInstanceOf(VoucherParseException.class)
            .hasMessageContaining("effects.sound");
    }

    @Test
    void missingItemSectionIsRejected() throws Exception {
        assertThatThrownBy(() -> VoucherParser.parseVoucher(yaml("display-name: x\n"), "bad"))
            .isInstanceOf(VoucherParseException.class)
            .hasMessageContaining("item");
    }

    @Test
    void conditionWithoutTypeIsRejected() throws Exception {
        YamlConfiguration config = yaml("""
            item:
              material: PAPER
            conditions:
              - value: "no type here"
            """);
        assertThatThrownBy(() -> VoucherParser.parseVoucher(config, "bad"))
            .isInstanceOf(VoucherParseException.class)
            .hasMessageContaining("type");
    }

    @Test
    void unknownRewardTypeIsRejected() throws Exception {
        YamlConfiguration config = yaml("""
            item:
              material: PAPER
            rewards:
              - "not-a-reward: spawn"
            """);
        assertThatThrownBy(() -> VoucherParser.parseVoucher(config, "bad"))
            .isInstanceOf(VoucherParseException.class);
    }

    @Test
    void parsesLocationsInTextAndSectionFormAndTheirRefs() throws Exception {
        YamlConfiguration config = yaml("""
            item:
              material: PAPER
            locations:
              Arena: "world 100.5 64 -200.5 90 0"
              lobby:
                world: world
                x: 0.5
                y: 80
                z: 10000000.5
                pitch: -10
            rewards:
              - "message: off you go"
              - "teleport: @arena"
            random-rewards:
              - rewards:
                  - "message: lucky"
            """);
        Voucher voucher = VoucherParser.parseVoucher(config, "arena");

        assertThat(voucher.locations()).containsOnlyKeys("arena", "lobby");
        assertThat(voucher.locations().get("arena")).isEqualTo(new LocationSpec("world", 100.5, 64, -200.5, 90f, 0f));
        assertThat(voucher.locations().get("lobby"))
            .isEqualTo(new LocationSpec("world", 0.5, 80, 10_000_000.5, null, -10f));
        assertThat(voucher.refs().locations()).isEqualTo(voucher.locations());
    }

    @Test
    void rejectsABadOrUndefinedLocation() throws Exception {
        assertThatThrownBy(() -> VoucherParser.parseVoucher(yaml("""
            item:
              material: PAPER
            rewards:
              - "teleport: @missing"
            """), "bad"))
            .isInstanceOf(VoucherParseException.class)
            .hasMessageContaining("undefined location 'missing'");
        assertThatThrownBy(() -> VoucherParser.parseVoucher(yaml("""
            item:
              material: PAPER
            locations:
              arena: "world 1 2"
            """), "bad"))
            .isInstanceOf(VoucherParseException.class)
            .hasMessageContaining("location 'arena'");
        assertThatThrownBy(() -> VoucherParser.parseVoucher(yaml("""
            item:
              material: PAPER
            locations:
              arena:
                world: world
                x: 1
                z: 3
            """), "bad"))
            .isInstanceOf(VoucherParseException.class)
            .hasMessageContaining("needs world, x, y and z");
        assertThatThrownBy(() -> VoucherParser.parseVoucher(yaml("""
            item:
              material: PAPER
            locations: "world 1 2 3"
            """), "bad"))
            .isInstanceOf(VoucherParseException.class)
            .hasMessageContaining("locations must be a map");
        assertThatThrownBy(() -> VoucherParser.parseVoucher(yaml("""
            item:
              material: PAPER
            locations:
              home: "%player%_home 0 64 0"
            """), "bad"))
            .isInstanceOf(VoucherParseException.class)
            .hasMessage("'bad': location 'home': the world cannot hold a placeholder here; placeholders work in the"
                + " teleport line, such as teleport: %arg% 0 64 0");
    }

    @Test
    void aNamedLocationWithAPlaceholderIsCheckedOnlyWhenItRuns() throws Exception {
        VoucherCode code = VoucherParser.parseCode(yaml("""
            has-argument: true
            rewards:
              - "teleport: @%arg%"
            """), "warpto");

        assertThat(code.locations()).isEmpty();
        assertThat(code.refs().locations()).isEmpty();
    }

    @Test
    void aRedeemTeleportsOnlyOnce() throws Exception {
        assertThatThrownBy(() -> VoucherParser.parseVoucher(yaml("""
            item:
              material: PAPER
            rewards:
              - "teleport: spawn"
              - "tp: world 0 64 0"
            """), "bad"))
            .isInstanceOf(VoucherParseException.class)
            .hasMessageContaining("rewards hold 2 teleport lines");
        assertThatThrownBy(() -> VoucherParser.parseCode(yaml("""
            rewards:
              - "teleport: spawn"
            random-rewards:
              - rewards:
                  - "message: none"
              - rewards:
                  - "teleport: spawn world_nether"
            """), "bad"))
            .isInstanceOf(VoucherParseException.class)
            .hasMessageContaining("random-rewards[2] holds a teleport line, but rewards already teleport");
        assertThatThrownBy(() -> VoucherParser.parseVoucher(yaml("""
            item:
              material: PAPER
            random-rewards:
              - rewards:
                  - "teleport: spawn"
                  - "teleport: spawn"
            """), "bad"))
            .isInstanceOf(VoucherParseException.class)
            .hasMessageContaining("random-rewards[1] holds 2 teleport lines");

        Voucher eachSetOnce = VoucherParser.parseVoucher(yaml("""
            item:
              material: PAPER
            random-rewards:
              - rewards:
                  - "teleport: spawn"
              - rewards:
                  - "teleport: spawn world_nether"
            """), "ok");
        assertThat(eachSetOnce.randomRewards()).hasSize(2);
    }

    @Test
    void anUnquotedRewardLineFailsTheFileAndSaysHowToQuoteIt() throws Exception {
        YamlConfiguration config = yaml("""
            item:
              material: PAPER
            rewards:
              - "message: hi"
              - xp: 30
            """);
        assertThatThrownBy(() -> VoucherParser.parseVoucher(config, "bad"))
            .isInstanceOf(VoucherParseException.class)
            .hasMessage("voucher 'bad': rewards[2] (xp) is not in quotes, so YAML reads it as a mapping; put the "
                + "whole line in quotes, exactly as written, as in - \"heal: full\"");
    }

    @Test
    void theQuotingHintNeverRebuildsTheLineFromWhatYamlRead() throws Exception {
        for (String line : List.of("message: yes", "command: tellraw %player% {\"text\":\"hi\"}")) {
            YamlConfiguration config = yaml("rewards:\n  - " + line + "\n");
            assertThatThrownBy(() -> VoucherParser.parseCode(config, "bad"))
                .isInstanceOf(VoucherParseException.class)
                .hasMessageEndingWith("exactly as written, as in - \"heal: full\"")
                .message().doesNotContain("true", "tellraw", "text");
        }
    }

    @Test
    void aMappingWithSeveralKeysIsNamedWithoutAType() throws Exception {
        YamlConfiguration config = yaml("""
            rewards:
              - {xp: 30, message: hi}
            """);
        assertThatThrownBy(() -> VoucherParser.parseCode(config, "bad"))
            .isInstanceOf(VoucherParseException.class)
            .hasMessage("voucher 'bad': rewards[1] is not in quotes, so YAML reads it as a mapping; put the whole "
                + "line in quotes, exactly as written, as in - \"heal: full\"");
    }

    @Test
    void aNestedListIsNotARewardLine() throws Exception {
        YamlConfiguration config = yaml("""
            rewards:
              - [ "message: hi" ]
            """);
        assertThatThrownBy(() -> VoucherParser.parseCode(config, "bad"))
            .isInstanceOf(VoucherParseException.class)
            .hasMessage("voucher 'bad': rewards[1] is a list, not a reward line");
    }

    @Test
    void aRandomSetSkipsEmptyEntriesButNeedsALine() throws Exception {
        YamlConfiguration config = yaml("""
            random-rewards:
              - weight: 1
                rewards: [ ~, "message: hi" ]
            """);
        assertThat(VoucherParser.parseCode(config, "ok").randomRewards().get(0).rewards()).hasSize(1);
        YamlConfiguration empty = yaml("""
            random-rewards:
              - weight: 50
                rewards: [ ~ ]
            """);
        assertThatThrownBy(() -> VoucherParser.parseCode(empty, "bad"))
            .isInstanceOf(VoucherParseException.class)
            .hasMessage("voucher 'bad': random-rewards[1].rewards must be a non-empty list");
    }

    @Test
    void anUnquotedLineInARandomSetNamesTheSetAndTheLine() throws Exception {
        YamlConfiguration config = yaml("""
            random-rewards:
              - weight: 1
                rewards:
                  - command: say hi
            """);
        assertThatThrownBy(() -> VoucherParser.parseCode(config, "bad"))
            .isInstanceOf(VoucherParseException.class)
            .hasMessage("voucher 'bad': random-rewards[1]: rewards[1] (command) is not in quotes, so YAML reads it "
                + "as a mapping; put the whole line in quotes, exactly as written, as in - \"heal: full\"");
    }

    @Test
    void rewardsThatAreNotAListFailTheFile() throws Exception {
        YamlConfiguration config = yaml("""
            rewards: "message: hi"
            """);
        assertThatThrownBy(() -> VoucherParser.parseCode(config, "bad"))
            .isInstanceOf(VoucherParseException.class)
            .hasMessage("voucher 'bad': rewards must be a list of reward lines");
    }

    @Test
    void anEmptyRewardEntryIsSkippedAndOtherScalarsAreRead() throws Exception {
        YamlConfiguration config = yaml("""
            rewards:
              -
              - "message: hi"
            """);
        assertThat(VoucherParser.parseCode(config, "ok").rewards()).hasSize(1);
        assertThatThrownBy(() -> VoucherParser.parseCode(yaml("rewards:\n  - 5\n"), "bad"))
            .isInstanceOf(VoucherParseException.class)
            .hasMessageContaining("separator");
    }

    @Test
    void invalidMaterialIsRejectedAtLoad() throws Exception {
        assertThatThrownBy(() -> VoucherParser.parseVoucher(yaml("item:\n  material: DIMAOND\n"), "bad"))
            .isInstanceOf(VoucherParseException.class)
            .hasMessageContaining("material");
    }

    @Test
    void malformedCustomItemIsRejectedAtLoad() throws Exception {
        YamlConfiguration config = yaml("""
            item:
              material: PAPER
              custom: "itemsadder:"
            """);
        assertThatThrownBy(() -> VoucherParser.parseVoucher(config, "bad"))
            .isInstanceOf(VoucherParseException.class)
            .hasMessageContaining("custom");
    }

    @Test
    void unknownItemProviderIsRejectedAtLoad() throws Exception {
        YamlConfiguration config = yaml("item:\n  material: PAPER\n  custom: \"oraxin:sword\"\n");
        assertThatThrownBy(() -> VoucherParser.parseVoucher(config, "bad"))
            .isInstanceOf(VoucherParseException.class)
            .hasMessageContaining("provider");
    }

    @Test
    void knownItemProvidersAreAccepted() throws Exception {
        for (String ref : List.of("itemsadder:ns:id", "oraxen:id", "nexo:id", "headdatabase:7129", "hdb:7129", "ia:foo")) {
            Voucher voucher = VoucherParser.parseVoucher(
                yaml("item:\n  material: PAPER\n  custom: \"" + ref + "\"\n"), "ok");
            assertThat(voucher.item().customItem()).isEqualTo(ref);
        }
    }

    @Test
    void malformedExpiryIsRejectedAtLoad() throws Exception {
        YamlConfiguration config = yaml("item:\n  material: PAPER\nexpiry: \"1 month\"\n");
        assertThatThrownBy(() -> VoucherParser.parseVoucher(config, "bad"))
            .isInstanceOf(VoucherParseException.class)
            .hasMessageContaining("expiry");
    }

    @Test
    void validCustomItemAndRelativeExpiryAccepted() throws Exception {
        Voucher voucher = VoucherParser.parseVoucher(yaml("""
            item:
              material: PAPER
              custom: "itemsadder:ax_wings_pack:phoenix_wings"
            expiry: "30d"
            """), "ok");
        assertThat(voucher.item().customItem()).isEqualTo("itemsadder:ax_wings_pack:phoenix_wings");
        assertThat(voucher.expiry()).isEqualTo("30d");
    }

    @Test
    void parsesSkullItem() throws Exception {
        YamlConfiguration config = yaml("""
            item:
              skull:
                source: texture
                value: "eyJ0ZXh0dXJlcyI6..."
            """);
        var voucher = VoucherParser.parseVoucher(config, "head");
        assertThat(voucher.item().skull()).isNotNull();
        assertThat(voucher.item().skull().source())
            .isEqualTo(so.alaz.provouchers.voucher.SkullSpec.Source.TEXTURE);
    }

    @Test
    void rejectsSkullWithUnknownSourceOrBadUuid() throws Exception {
        assertThatThrownBy(() -> VoucherParser.parseVoucher(
            yaml("item:\n  skull:\n    source: hologram\n    value: x\n"), "bad"))
            .isInstanceOf(VoucherParseException.class)
            .hasMessageContaining("skull");
        assertThatThrownBy(() -> VoucherParser.parseVoucher(
            yaml("item:\n  skull:\n    source: uuid\n    value: not-a-uuid\n"), "bad"))
            .isInstanceOf(VoucherParseException.class);
    }

    @Test
    void parsesACode() throws Exception {
        YamlConfiguration config = yaml("""
            code: WELCOME
            case-sensitive: true
            max-uses: 50
            uses-per-player: 3
            rewards:
              - "message: <green>hi"
            """);
        VoucherCode code = VoucherParser.parseCode(config, "welcome");
        assertThat(code.code()).isEqualTo("WELCOME");
        assertThat(code.caseSensitive()).isTrue();
        assertThat(code.maxUses()).isEqualTo(50);
        assertThat(code.usesPerPlayer()).isEqualTo(3);
        assertThat(code.hasGlobalLimit()).isTrue();
    }

    @Test
    void zeroUsesPerPlayerRejected() throws Exception {
        YamlConfiguration config = yaml("code: X\nuses-per-player: 0\n");
        assertThatThrownBy(() -> VoucherParser.parseCode(config, "x"))
            .isInstanceOf(VoucherParseException.class);
    }

    @Test
    void codeLongerThanTheUseCounterColumnIsRejected() throws Exception {
        assertThat(VoucherParser.parseCode(yaml("code: " + "A".repeat(64) + "\n"), "x").code()).hasSize(64);
        assertThatThrownBy(() -> VoucherParser.parseCode(yaml("code: " + "A".repeat(65) + "\n"), "x"))
            .isInstanceOf(VoucherParseException.class)
            .hasMessageContaining("at most 64 characters");
    }

    @Test
    void codeLengthCountsCharactersNotUtf16Units() throws Exception {
        String face = "\uD83D\uDE00";
        assertThat(VoucherParser.parseCode(yaml("code: " + face.repeat(64) + "\n"), "x").code())
            .isEqualTo(face.repeat(64));
        assertThatThrownBy(() -> VoucherParser.parseCode(yaml("code: " + face.repeat(65) + "\n"), "x"))
            .isInstanceOf(VoucherParseException.class)
            .hasMessageContaining("at most 64 characters");
    }

    @Test
    void invalidCodeEffectsSoundKeyIsRejected() throws Exception {
        YamlConfiguration config = yaml("code: X\neffects:\n  sound: \"bad$key\"\n");
        assertThatThrownBy(() -> VoucherParser.parseCode(config, "x"))
            .isInstanceOf(VoucherParseException.class)
            .hasMessageContaining("effects.sound");
    }

    @Test
    void aCodesListMakesOneCodeForEachEntryWithTheFileSettings() throws Exception {
        CodeFile file = VoucherParser.parseCodes(yaml("""
            max-uses: 1
            uses-per-player: 1
            rewards:
              - "message: hi"
            codes:
              - SPRING-AAAA
              - spring.b+c_d
            """), "spring");
        assertThat(file.pool()).isTrue();
        assertThat(file.codes()).extracting(VoucherCode::code).containsExactly("SPRING-AAAA", "spring.b+c_d");
        assertThat(file.codes()).allSatisfy(code -> {
            assertThat(code.maxUses()).isEqualTo(1);
            assertThat(code.rewards()).hasSize(1);
        });
        assertThat(file.generation()).isEqualTo(CodeGeneration.DEFAULT);
    }

    @Test
    void anEmptyCodesListIsATemplateWithNoCode() throws Exception {
        CodeFile file = VoucherParser.parseCodes(yaml("codes: []\nrewards:\n  - \"message: hi\"\n"), "template");
        assertThat(file.pool()).isTrue();
        assertThat(file.codes()).isEmpty();
    }

    @Test
    void aFileWithoutCodesIsOneCode() throws Exception {
        CodeFile file = VoucherParser.parseCodes(yaml("code: WELCOME\n"), "welcome");
        assertThat(file.pool()).isFalse();
        assertThat(file.codes()).extracting(VoucherCode::code).containsExactly("WELCOME");
        assertThat(file.settings().code()).isEqualTo("WELCOME");
    }

    @Test
    void rejectsACodesListThatCannotBeRedeemedAsWritten() throws Exception {
        assertCodesProblem("code: A\ncodes: [B]\n", "code 'x': set code or codes, not both");
        assertCodesProblem("codes: SPRING\n",
            "code 'x': codes must be a list, such as codes: [SPRING-7KQ2M9XAPF], or codes: [] for a template");
        assertCodesProblem("codes: [A, 12]\n", "code 'x': codes entry 2 is not text; write it in quotes");
        assertCodesProblem("codes: [A, null]\n", "code 'x': codes entry 2 is empty");
        assertCodesProblem("codes: [\" \"]\n", "code 'x': codes entry 1 is blank");
        assertCodesProblem("codes: [" + "A".repeat(65) + "]\n",
            "code 'x': codes entry 1 is longer than 64 characters");
        assertCodesProblem("codes: [\"A B\"]\n", "code 'x': codes entry 1, 'A B', holds a character other than"
            + " ASCII letters, digits and _ . + -, so /voucher redeem cannot read it");
        assertCodesProblem("codes: [\"café\"]\n", "code 'x': codes entry 1, 'café', holds a character"
            + " other than ASCII letters, digits and _ . + -, so /voucher redeem cannot read it");
        assertCodesProblem("codes: [AB, C, ab]\n", "code 'x': codes entries 1 and 3 are the same code, 'ab'");
        assertThat(VoucherParser.parseCodes(yaml("case-sensitive: true\ncodes: [AB, ab]\n"), "x").codes())
            .hasSize(2);
    }

    @Test
    void readsAGenerateBlockAndRejectsOneThatCannotMakeCodes() throws Exception {
        assertThat(VoucherParser.parseCodes(yaml("codes: []\ngenerate:\n  prefix: \"VIP-\"\n  length: 12\n"), "x")
            .generation()).isEqualTo(new CodeGeneration("VIP-", 12));
        assertThat(VoucherParser.parseGeneration(yaml("generate:\n  length: 8\n"), "x"))
            .isEqualTo(new CodeGeneration("", 8));
        assertThat(VoucherParser.parseGeneration(yaml("generate:\n  prefix: \"" + "P".repeat(56) + "\"\n"
            + "  length: 8\n"), "x").length()).isEqualTo(8);

        assertGenerationProblem("generate: 10\n", "generate must be a section with prefix and length");
        assertGenerationProblem("generate:\n  prefix: 12\n", "generate.prefix must be text; write it in quotes");
        assertGenerationProblem("generate:\n  prefix: \"A B\"\n", "generate.prefix 'A B' holds a character");
        assertGenerationProblem("generate:\n  prefix: \"" + "P".repeat(57) + "\"\n",
            "generate.prefix is 57 characters long, which leaves fewer than 8");
        assertGenerationProblem("generate:\n  length: 7\n", "generate.length");
        assertGenerationProblem("generate:\n  prefix: \"" + "P".repeat(50) + "\"\n  length: 15\n",
            "generate.length");
        assertGenerationProblem("generate:\n  length: ten\n", "generate.length must be a whole number");
    }

    private static void assertCodesProblem(String content, String message) throws Exception {
        YamlConfiguration config = yaml(content);
        assertThatThrownBy(() -> VoucherParser.parseCodes(config, "x"))
            .isInstanceOf(VoucherParseException.class).hasMessage(message);
    }

    private static void assertGenerationProblem(String content, String message) throws Exception {
        YamlConfiguration config = yaml(content);
        assertThatThrownBy(() -> VoucherParser.parseGeneration(config, "x"))
            .isInstanceOf(VoucherParseException.class).hasMessageContaining(message);
    }

    @Test
    void aCodesKeyWithNothingUnderItListsNoCode() throws Exception {
        for (String text : List.of("codes:\nrewards:\n  - \"message: hi\"\n", "codes: ~\n",
            "codes:\n#  - SPRING-A\n", "﻿codes:\n", "'codes':\n")) {
            CodeFile file = VoucherParser.parseCodes(yaml(text.replace("﻿", "")), "spring", text);
            assertThat(file.pool()).as(text).isTrue();
            assertThat(file.codes()).as(text).isEmpty();
        }
        String commented = "# codes:\nrewards: []\n";
        assertThat(VoucherParser.parseCodes(yaml(commented), "spring", commented).codes())
            .extracting(VoucherCode::code).containsExactly("spring");
        assertCodesProblem("code: A\ncodes:\n", "code 'x': set code or codes, not both", "code: A\ncodes:\n");
    }

    private static void assertCodesProblem(String content, String message, String fileText) throws Exception {
        YamlConfiguration config = yaml(content);
        assertThatThrownBy(() -> VoucherParser.parseCodes(config, "x", fileText))
            .isInstanceOf(VoucherParseException.class).hasMessage(message);
    }

    @Test
    void findsAnEmptyCodesKeyInEveryYamlFormButNotInsideAValue() throws Exception {
        for (String text : List.of("{codes: ~, enabled: true}\n", "{\"codes\": null}\n", "  codes:\n  enabled: true\n",
            "? codes\n:\n", "&k codes:\n")) {
            CodeFile file = VoucherParser.parseCodes(yaml(text), "spring", text);
            assertThat(file.pool()).as(text).isTrue();
            assertThat(file.codes()).as(text).isEmpty();
        }
        for (String text : List.of("name: \"hello\ncodes: x\"\n", "extra: {\ncodes: ~\n}\n")) {
            assertThat(VoucherParser.parseCodes(yaml(text), "spring", text).codes()).as(text)
                .extracting(VoucherCode::code).containsExactly("spring");
        }
    }

    @Test
    void parsesABundleOfBareIdsAndIdsWithAmounts() throws Exception {
        VoucherBundle bundle = VoucherParser.parseBundle(yaml("""
            display-name: "<gold>Starter Pack"
            vouchers:
              - welcome_crate
              - "crate_key   3"
              - "08"
              - vip_trial 2304
            """), "starter");

        assertThat(bundle.id()).isEqualTo("starter");
        assertThat(bundle.displayName()).isEqualTo("<gold>Starter Pack");
        assertThat(bundle.enabled()).isTrue();
        assertThat(bundle.entries()).containsExactly(
            new VoucherBundle.Entry("welcome_crate", 1),
            new VoucherBundle.Entry("crate_key", 3),
            new VoucherBundle.Entry("08", 1),
            new VoucherBundle.Entry("vip_trial", 2304));
    }

    @Test
    void sumsTheEntriesOfOneVoucherIgnoringCaseIntoTheFirst() throws Exception {
        VoucherBundle bundle = VoucherParser.parseBundle(yaml("""
            vouchers: [crate_key 2, welcome_crate, Crate_Key 5]
            enabled: false
            display-name: "  "
            """), "pack");

        assertThat(bundle.entries()).containsExactly(
            new VoucherBundle.Entry("crate_key", 7), new VoucherBundle.Entry("welcome_crate", 1));
        assertThat(bundle.enabled()).isFalse();
        assertThat(bundle.displayName()).isNull();
    }

    @Test
    void rejectsABundleWithoutVouchersOrWithABadEntry() {
        assertThatThrownBy(() -> VoucherParser.parseBundle(yaml("display-name: x"), "pack"))
            .hasMessage("bundle 'pack': missing required 'vouchers' list");
        assertThatThrownBy(() -> VoucherParser.parseBundle(yaml("vouchers: crate_key"), "pack"))
            .hasMessageStartingWith("bundle 'pack': vouchers must be a list");
        assertThatThrownBy(() -> VoucherParser.parseBundle(yaml("vouchers: []"), "pack"))
            .hasMessage("bundle 'pack': vouchers lists no voucher");
        assertThatThrownBy(() -> VoucherParser.parseBundle(yaml("vouchers: [a, '']"), "pack"))
            .hasMessage("bundle 'pack': vouchers entry 2 is blank");
        assertThatThrownBy(() -> VoucherParser.parseBundle(yaml("vouchers:\n  - a\n  - b: 1\n"), "pack"))
            .hasMessage("bundle 'pack': vouchers entry 2 is a mapping; write it as text with no colon, such as"
                + " crate_key 3");
        assertThatThrownBy(() -> VoucherParser.parseBundle(yaml("vouchers: [a, [b, 1]]"), "pack"))
            .hasMessage("bundle 'pack': vouchers entry 2 is a list; write it as text, such as crate_key 3");
        for (String entry : List.of("010", "42", "1.50", "0x1A", "yes", "true", "2025-01-01")) {
            assertThat(catchThrowable(() -> VoucherParser.parseBundle(yaml("vouchers: [a, " + entry + "]"), "pack")))
                .as(entry)
                .hasMessage("bundle 'pack': vouchers entry 2 is not text; write it in quotes");
        }
        assertThatThrownBy(() -> VoucherParser.parseBundle(yaml("vouchers: [a, ~]"), "pack"))
            .hasMessage("bundle 'pack': vouchers entry 2 is empty");
        assertThatThrownBy(() -> VoucherParser.parseBundle(yaml("vouchers: [a 1 2]"), "pack"))
            .hasMessageStartingWith("bundle 'pack': vouchers entry 1, 'a 1 2', must be a voucher id");
        for (String amount : List.of("0", "2305", "-1", "1.5", "three", "99999999999")) {
            assertThatThrownBy(() -> VoucherParser.parseBundle(yaml("vouchers: ['a " + amount + "']"), "pack"))
                .as(amount)
                .hasMessage("bundle 'pack': vouchers entry 1, 'a " + amount + "': the amount must be a whole number"
                    + " from 1 to 2304");
        }
        assertThatThrownBy(() -> VoucherParser.parseBundle(yaml("vouchers: [a 2000, A 305]"), "pack"))
            .hasMessage("bundle 'pack': the entries for 'a' add up to 2305, more than 2304");
    }
}

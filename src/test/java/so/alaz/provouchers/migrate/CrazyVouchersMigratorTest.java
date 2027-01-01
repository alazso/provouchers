package so.alaz.provouchers.migrate;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.bukkit.Color;
import org.bukkit.FireworkEffect;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import so.alaz.provouchers.condition.ConditionRegistry;
import so.alaz.provouchers.config.ConfigManager;
import so.alaz.provouchers.config.LiveSettings;
import so.alaz.provouchers.config.VoucherParser;
import so.alaz.provouchers.hook.HookRegistry;
import so.alaz.provouchers.locale.Messages;
import so.alaz.provouchers.metrics.MetricCounters;
import so.alaz.provouchers.platform.Text;
import so.alaz.provouchers.redeem.RedeemHandler;
import so.alaz.provouchers.voucher.ItemResolver;
import so.alaz.provouchers.voucher.SkullSpec;
import so.alaz.provouchers.voucher.Voucher;
import so.alaz.provouchers.voucher.VoucherCode;
import so.alaz.provouchers.voucher.VoucherRegistry;

import java.io.File;
import java.io.IOException;
import java.lang.reflect.Proxy;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class CrazyVouchersMigratorTest {

    /** The worlds loaded on the server the tests import on. */
    private static final List<String> LOADED_WORLDS = List.of("world", "world_nether", "Spawn_Hub");

    /** The line of a run of the MULTIPLE layout that holds a definition CrazyVouchers fails to load. */
    private static final String UNCAUGHT_LOAD_FAILURE = "CrazyVouchers 6.0.2 stops at the first file of its vouchers"
        + " or codes folder that it fails to load, so if it fails to load a definition held for review here, the"
        + " server disables CrazyVouchers at startup, and a reload loads no file after that one";

    @TempDir
    Path plugins;

    private CrazyVouchersMigrator importer(VoucherRegistry registry, String... enabledPlugins) throws Exception {
        Path dataFolder = plugins.resolve("ProVouchers");
        Files.createDirectories(dataFolder);
        return new CrazyVouchersMigrator(dataFolder.toFile(), registry, () -> LOADED_WORLDS,
            List.of(enabledPlugins)::contains);
    }

    private Voucher importedVoucher(String id) {
        return VoucherParser.parseVoucher(YamlConfiguration.loadConfiguration(
            plugins.resolve("ProVouchers/vouchers/" + id + ".yml").toFile()), id);
    }

    @Test
    void importsAModernPerFileVoucher() throws Exception {
        Path cv = plugins.resolve("CrazyVouchers/vouchers");
        Files.createDirectories(cv);
        Files.writeString(cv.resolve("Rank-Up.yml"), """
            voucher:
              item: 'paper'
              name: '&bRank Up &e{arg}'
              lore:
                - '&7Right click to redeem.'
              glowing: 'add_glow'
              custom-model-data: -1
              has-argument: true
              commands:
                - 'lp user {player} parent set {arg}'
              items:
                - 'Item:diamond_sword, Name:&cA fancy sword, Lore:&eline one,&7line two, Amount:2, Glowing:true'
              random-commands:
                "1":
                  weight: 70.0
                  commands:
                    - '70 eco give {player} 100'
                "2":
                  weight: 30.0
                  commands:
                    - 'eco give {player} 1000'
              options:
                message: '&aCongrats {player}!'
                two-step-authentication: true
                sound:
                  toggle: true
                  volume: 1.0
                  pitch: 1.0
                  sounds:
                    - 'block.amethyst_block.step'
            """);
        CrazyVouchersMigrator migrator = importer(new VoucherRegistry());
        assertThat(migrator.isPresent()).isTrue();
        MigrationReport result = migrator.migrate();
        assertThat(result.imported()).containsExactly("voucher rank-up");

        Voucher voucher = importedVoucher("rank-up");
        assertThat(voucher.enabled()).as("has-argument: true").isFalse();
        assertThat(heldLines(result)).hasSize(2)
            .anySatisfy(line -> assertThat(line).startsWith("held for review: voucher rank-up: has-argument is true"))
            .contains("held for review: voucher rank-up: items line 1: ProVouchers gives a glowing diamond_sword a"
                + " hidden Unbreaking I, which makes it wear more slowly, while CrazyVouchers gives it only the glint");
        assertThat(voucher.displayName()).isEqualTo("<aqua>Rank Up <yellow>%arg%");
        assertThat(voucher.hasArgument()).isTrue();
        assertThat(voucher.twoStep()).isTrue();
        assertThat(voucher.item().glow()).as("glowing: add_glow").isTrue();
        assertThat(voucher.item().customModelData()).as("-1 sentinel skipped").isNull();
        assertThat(voucher.rewards().get(0).payload()).isEqualTo("lp user %player% parent set %arg%");
        assertThat(voucher.definedItems().get("imported_1").displayName()).isEqualTo("<red>A fancy sword");
        assertThat(voucher.definedItems().get("imported_1").lore())
            .containsExactly("<yellow>line one", "<gray>line two");
        assertThat(voucher.randomRewards()).hasSize(2);
        assertThat(voucher.randomRewards().get(0).rewards().get(0).payload())
            .isEqualTo("70 eco give %player% 100");
        assertThat(result.warnings()).contains("rank-up: random-commands entry '1' runs '70 eco give {player} 100',"
            + " which starts with a number, as the older inline weight did; CrazyVouchers 6.0.2 runs the number as part"
            + " of the command, so it is imported as written");
        assertThat(voucher.effects().sound()).startsWith("block.amethyst_block.step");
    }

    @Test
    void mapsGatesAndReportsEveryUnmappedKey() throws Exception {
        Path cv = plugins.resolve("CrazyVouchers/vouchers");
        Files.createDirectories(cv);
        Files.writeString(cv.resolve("Gated.yml"), """
            voucher:
              item: 'diamond_chestplate'
              override-anti-dupe: false
              allow-vouchers-in-item-frames: false
              display-damage: 50
              display-trim:
                material: 'quartz'
                pattern: 'sentry'
              is-edible: false
              options:
                whitelist-worlds:
                  toggle: true
                  message: '{prefix}Wrong world.'
                  worlds: [ 'world', 'world_nether' ]
                limiter:
                  toggle: true
                  amount: 10
                permission:
                  whitelist-permission:
                    toggle: true
                    message: '{prefix}No permission.'
                    permissions: [ 'vouchers.use.gated' ]
                  blacklist-permission:
                    toggle: true
                    permissions: [ 'some.node' ]
            """);
        MigrationReport result = importer(new VoucherRegistry()).migrate();
        assertThat(result.imported()).containsExactly("voucher gated");

        Voucher voucher = importedVoucher("gated");
        assertThat(voucher.enabled()).as("both permission lists on").isFalse();
        assertThat(heldLines(result)).containsExactly(
            "held for review: voucher gated: options.permission.whitelist-permission and blacklist-permission are"
                + " both on, so CrazyVouchers checks the blacklist permissions as the whitelist and refuses every"
                + " player who is not an operator",
            "held for review: voucher gated: no reward was converted, so a redeem would give nothing");
        assertThat(voucher.usesPerPlayer()).isEqualTo(10);
        assertThat(voucher.maxUses()).isEqualTo(-1);
        assertThat(voucher.stackable()).as("dupe protection is off without a config.yml").isTrue();
        assertThat(voucher.item().damage()).isEqualTo(50);
        assertThat(voucher.item().trim()).isEqualTo(new so.alaz.provouchers.voucher.ItemTrim("quartz", "sentry"));
        assertThat(voucher.conditionMaps()).hasSize(2);
        assertThat(voucher.conditionMaps().get(0)).containsEntry("type", "world")
            .containsEntry("deny", "Wrong world.");
        assertThat(voucher.conditionMaps().get(1)).containsEntry("type", "permission")
            .containsEntry("permission", "vouchers.use.gated").doesNotContainKey("deny");
        assertThat(result.warnings()).noneMatch(w -> w.contains("override-anti-dupe"))
            .anyMatch(w -> w.contains("allow-vouchers-in-item-frames"))
            .anyMatch(w -> w.contains("is-edible"))
            .anyMatch(w -> w.contains("blacklist-permission"));
    }

    @Test
    void mapsItemDslDamageTrimAndEnchantments() throws Exception {
        Path cv = plugins.resolve("CrazyVouchers/vouchers");
        Files.createDirectories(cv);
        Files.writeString(cv.resolve("Trim.yml"), """
            voucher:
              item: 'paper'
              items:
                - 'Item:diamond_helmet, Damage:50, Trim:sentry!quartz, Amount:1, protection:4, unbreaking:3'
            """);
        MigrationReport result = importer(new VoucherRegistry()).migrate();

        var defined = importedVoucher("trim").definedItems().get("imported_1").item();
        assertThat(defined.material()).isEqualTo("DIAMOND_HELMET");
        assertThat(defined.damage()).isEqualTo(50);
        assertThat(defined.trim()).isEqualTo(new so.alaz.provouchers.voucher.ItemTrim("quartz", "sentry"));
        assertThat(defined.enchantments()).containsEntry("protection", 4).containsEntry("unbreaking", 3);
        assertThat(result.warnings()).noneMatch(w -> w.contains("item option"));
    }

    @Test
    void mapsCooldownPlaceholdersAndItemModel() throws Exception {
        Path cv = plugins.resolve("CrazyVouchers/vouchers");
        Files.createDirectories(cv);
        Files.writeString(cv.resolve("Full.yml"), """
            voucher:
              item: 'paper'
              cooldown:
                toggle: true
                interval: 3600
              components:
                item-model:
                  namespace: 'minecraft'
                  key: 'emerald'
                hide-tooltip: true
              options:
                required-placeholders-message: '{prefix}Not eligible.'
                required-placeholders:
                  one:
                    placeholder: '%player_level%'
                    value: '30'
            """);
        importer(new VoucherRegistry()).migrate();

        Voucher voucher = importedVoucher("full");
        assertThat(voucher.cooldownSeconds()).isEqualTo(3600);
        assertThat(voucher.item().itemModel()).isEqualTo("minecraft:emerald");
        assertThat(voucher.item().hideTooltip()).isTrue();
        assertThat(voucher.conditionMaps()).anyMatch(c -> "papi".equals(c.get("type"))
            && "%player_level%".equals(c.get("placeholder")) && "30".equals(c.get("value")));
    }

    @Test
    void singleUnweightedRandomCommandBecomesGuaranteed() throws Exception {
        Path cv = plugins.resolve("CrazyVouchers/vouchers");
        Files.createDirectories(cv);
        Files.writeString(cv.resolve("Loot.yml"), """
            voucher:
              item: 'paper'
              random-commands:
                "1":
                  weight: 70.0
                  commands: [ 'eco give {player} 100' ]
                "2":
                  weight: 30.0
                  commands: [ 'eco give {player} 1000' ]
                "3":
                  commands: [ 'give {player} diamond 5' ]
            """);
        MigrationReport result = importer(new VoucherRegistry()).migrate();

        Voucher voucher = importedVoucher("loot");
        assertThat(voucher.randomRewards()).hasSize(2);
        assertThat(voucher.rewards()).anyMatch(r -> r.payload().equals("give %player% diamond 5"));
        assertThat(result.warnings()).noneMatch(w -> w.contains("random-commands"));
    }

    @Test
    void importsCodes() throws Exception {
        Path cv = plugins.resolve("CrazyVouchers/codes");
        Files.createDirectories(cv);
        Files.writeString(cv.resolve("Starter-Money.yml"), """
            voucher-code:
              code: 'startermoney'
              commands:
                - 'eco give {player} 10000'
              options:
                case-sensitive: false
                enabled: true
                message: '{prefix}<gray>You got $10,000.'
                limiter:
                  toggle: true
                  amount: 5
                sound:
                  toggle: true
                  sounds: [ 'block.note_block.pling' ]
            """);
        MigrationReport result = importer(new VoucherRegistry()).migrate();
        assertThat(result.imported()).containsExactly("code starter-money");

        VoucherCode code = VoucherParser.parseCode(YamlConfiguration.loadConfiguration(
            plugins.resolve("ProVouchers/codes/starter-money.yml").toFile()), "starter-money");
        assertThat(code.code()).isEqualTo("startermoney");
        assertThat(code.enabled()).isTrue();
        assertThat(code.caseSensitive()).isFalse();
        assertThat(code.usesPerPlayer()).isEqualTo(5);
        assertThat(code.maxUses()).isEqualTo(-1);
        assertThat(code.rewards().get(0).payload()).isEqualTo("eco give %player% 10000");
        assertThat(code.effects()).isNotNull();
        assertThat(code.effects().sound()).startsWith("block.note_block.pling");
        assertThat(result.warnings()).noneMatch(w -> w.contains("sound/firework"));
    }

    @Test
    void importsLegacySectionsAndSkipsExistingIds() throws Exception {
        Path cv = plugins.resolve("CrazyVouchers");
        Files.createDirectories(cv);
        writeConfig("""
            settings:
              file-system: SINGLE
            """);
        Files.writeString(cv.resolve("vouchers.yml"), """
            vouchers:
              Starter Kit:
                item: 'chest'
                name: '&6Starter'
                commands:
                  - 'kit starter {player}'
              taken:
                item: 'paper'
            """);
        VoucherRegistry registry = new VoucherRegistry();
        registry.register(VoucherParser.parseVoucher(yaml("item:\n  material: PAPER\n"), "taken"));

        MigrationReport result = importer(registry).migrate();
        assertThat(result.imported()).containsExactly("voucher starter_kit");
        assertThat(result.skipped()).hasSize(1);
        assertThat(result.skipped().get(0)).contains("taken");
    }

    @Test
    void colorsTheVoucherItemAsCrazyVouchersColorsIt() throws Exception {
        String commands = "  commands: [ 'give {player} diamond 1' ]\n";
        writeVoucher("Dyed", """
            voucher:
              item: 'leather_chestplate'
              settings:
                rgb: '122,33,57'
            """ + commands);
        writeVoucher("Gold", """
            voucher:
              item: 'leather_chestplate'
              settings:
                color: 'gold'
            """ + commands);
        writeVoucher("Hex", """
            voucher:
              item: 'potion'
              settings:
                color: '#FF0000'
            """ + commands);
        writeVoucher("Arrow", """
            voucher:
              item: 'tipped_arrow'
              settings:
                color: 'Navy'
            """ + commands);
        writeVoucher("Both", """
            voucher:
              item: 'leather_helmet'
              settings:
                color: 'red'
                rgb: '1,2,3'
            """ + commands);
        writeVoucher("Blank", """
            voucher:
              item: 'leather_boots'
              settings:
                color: ' '
                rgb: '1,2,3'
            """ + commands);
        writeVoucher("Pair", """
            voucher:
              item: 'leather_leggings'
              settings:
                rgb: '1,2'
            """ + commands);
        writeVoucher("Plain", """
            voucher:
              item: 'paper'
              settings:
                color: '#FF0000'
            """ + commands);
        writeVoucher("Map", """
            voucher:
              item: 'filled_map'
              settings:
                rgb: '255,0,0'
            """ + commands);
        writeVoucher("Shield", """
            voucher:
              item: 'shield'
              settings:
                color: 'red'
            """ + commands);
        writeVoucher("Ticket", """
            voucher:
              item: 'nexo@ticket'
              settings:
                color: '#FF0000'
            """ + commands);
        writeVoucher("Wolf", """
            voucher:
              item: 'nexo@wolf_armor'
              settings:
                color: 'red'
            """ + commands);
        writeVoucher("Vanilla-Wolf", """
            voucher:
              item: 'wolf_armor'
              settings:
                color: 'red'
            """ + commands);
        MigrationReport result = importer(new VoucherRegistry()).migrate();

        assertThat(importedVoucher("dyed").item().color()).isEqualTo("122,33,57");
        assertThat(importedVoucher("gold").item().color()).as("a name Fusion does not know").isEqualTo("255,255,255");
        assertThat(importedVoucher("hex").item().color()).as("Fusion reads it as a name").isEqualTo("255,255,255");
        assertThat(importedVoucher("arrow").item().color()).isEqualTo("0,0,128");
        assertThat(importedVoucher("both").item().color()).isEqualTo("255,0,0");
        assertThat(importedVoucher("blank").item().color()).as("a blank color is not empty").isEqualTo("255,255,255");
        assertThat(importedVoucher("pair").item().color()).isNull();
        assertThat(importedVoucher("plain").item().color()).isNull();
        assertThat(importedVoucher("map").item().color()).isNull();
        assertThat(importedVoucher("shield").item().color()).isNull();
        Voucher ticket = importedVoucher("ticket");
        assertThat(ticket.item().customItem()).isEqualTo("nexo:ticket");
        assertThat(ticket.item().color()).isEqualTo("255,255,255");
        Voucher wolf = importedVoucher("wolf");
        assertThat(wolf.item().material()).isEqualTo("WOLF_ARMOR");
        assertThat(wolf.item().customItem()).isEqualTo("nexo:wolf_armor");
        assertThat(wolf.item().color()).isEqualTo("255,0,0");
        assertThat(importedVoucher("vanilla-wolf").item().color()).isNull();
        assertThat(heldLines(result)).isEmpty();
        assertThat(result.warnings()).contains(
            "pair: item color '1,2' has not three parts split by commas, so CrazyVouchers gives no color, and so does"
                + " the import",
            "plain: item color '#FF0000' is not imported, since CrazyVouchers colors only leather items, potions,"
                + " tipped arrows and shields",
            "map: item color '255,0,0' is not imported, since CrazyVouchers colors only leather items, potions,"
                + " tipped arrows and shields",
            "shield: item color 'red' is the base color of a shield in CrazyVouchers, which ProVouchers does not"
                + " give; not imported",
            "ticket: item color '#FF0000' is set on an item whose kind the import does not know, so if that item is a"
                + " potion or tipped arrow, CrazyVouchers drops its potion type, effects and custom potion name, which"
                + " ProVouchers keeps; if it is a shield, CrazyVouchers sets its base color, which ProVouchers does"
                + " not; and if it is"
                + " wolf armor, or a filled map on Minecraft 26.1 or 26.2, ProVouchers colors it, which CrazyVouchers"
                + " does not",
            "wolf: item color 'red' is set on an item whose kind the import does not know, so if that item is a"
                + " potion or tipped arrow, CrazyVouchers drops its potion type, effects and custom potion name, which"
                + " ProVouchers keeps; if it is a shield, CrazyVouchers sets its base color, which ProVouchers does"
                + " not; and if it is"
                + " wolf armor, or a filled map on Minecraft 26.1 or 26.2, ProVouchers colors it, which CrazyVouchers"
                + " does not",
            "vanilla-wolf: item color 'red' is not imported, since CrazyVouchers colors only leather items, potions,"
                + " tipped arrows and shields");
        assertThat(result.warnings()).noneMatch(line -> line.startsWith("gold:") || line.startsWith("hex:")
            || line.startsWith("blank:"));
        assertThat(result.warnings()).filteredOn(line -> line.startsWith("ticket:")).hasSize(1);
    }

    @Test
    void holdsAVoucherWhoseColorCrazyVouchersFailsToLoad() throws Exception {
        String commands = "  commands: [ 'give {player} diamond 1' ]\n";
        writeVoucher("Spaced", """
            voucher:
              item: 'leather_chestplate'
              settings:
                color: '10, 20, 30'
            """ + commands);
        writeVoucher("Bright", """
            voucher:
              item: 'splash_potion'
              settings:
                rgb: '10,20,300'
            """ + commands);
        writeVoucher("Paper-Spaced", """
            voucher:
              item: 'paper'
              settings:
                color: '10, 20, 30'
            """ + commands);
        writeVoucher("Shield-Spaced", """
            voucher:
              item: 'shield'
              settings:
                rgb: '10, 20, 30'
            """ + commands);
        writeVoucher("Hood", """
            voucher:
              item: 'nexo@hood'
              settings:
                color: '10, 20, 30'
            """ + commands);
        writeVoucher("Cap", """
            voucher:
              item: 'nexo@cap'
              settings:
                rgb: '1,2'
            """ + commands);
        writeVoucher("No-Item", """
            voucher:
              item: ''
              settings:
                color: '10, 20, 30'
            """ + commands);
        MigrationReport result = importer(new VoucherRegistry()).migrate();

        Voucher spaced = importedVoucher("spaced");
        assertThat(spaced.enabled()).isFalse();
        assertThat(spaced.item().color()).isNull();
        assertThat(importedVoucher("bright").enabled()).isFalse();
        assertThat(importedVoucher("paper-spaced").enabled()).isTrue();
        assertThat(importedVoucher("shield-spaced").enabled()).isTrue();
        Voucher hood = importedVoucher("hood");
        assertThat(hood.enabled()).isFalse();
        assertThat(hood.item().color()).isNull();
        assertThat(importedVoucher("cap").enabled()).isTrue();
        String spaces = " is not three whole numbers of 0 to 255 split by commas with no space";
        String fails = ", so CrazyVouchers fails to load this voucher";
        assertThat(heldLines(result)).containsExactlyInAnyOrder(
            "held for review: voucher spaced: item color '10, 20, 30'" + spaces + fails,
            "held for review: voucher bright: item color '10,20,300'" + spaces + fails,
            "held for review: voucher hood: item color '10, 20, 30'" + spaces + ", if the item is a leather item, a"
                + " potion or a tipped arrow" + fails,
            "held for review: voucher no-item: item '' is blank" + fails);
        assertThat(result.warnings()).contains(
            "paper-spaced: item color '10, 20, 30' is not imported, since CrazyVouchers colors only leather items,"
                + " potions, tipped arrows and shields",
            "shield-spaced: item color '10, 20, 30' is the base color of a shield in CrazyVouchers, which"
                + " ProVouchers does not give; not imported",
            "cap: item color '1,2' has not three parts split by commas, so CrazyVouchers gives no color, if the item"
                + " is a leather item, and so does the import",
            "cap: item color '1,2' is set on an item whose kind the import does not know, so if that item is a"
                + " potion or tipped arrow, CrazyVouchers drops its potion type, effects, custom potion name and"
                + " color, which ProVouchers keeps; and if it is a shield, CrazyVouchers sets its base color, which"
                + " ProVouchers does not",
            "hood: item color '10, 20, 30' is set on an item whose kind the import does not know, so if that item is"
                + " a shield, CrazyVouchers sets its base color, which ProVouchers does not");
        assertThat(result.warnings()).noneMatch(line -> line.startsWith("no-item: item color"));
    }

    @Test
    void holdsAVoucherWhoseDisplayDamageIsBelowMinusOne() throws Exception {
        String commands = "  commands: [ 'give {player} diamond 1' ]\n";
        writeVoucher("Minus-Five", """
            voucher:
              item: 'diamond_sword'
              display-damage: -5
            """ + commands);
        writeVoucher("Quoted", """
            voucher:
              item: 'paper'
              display-damage: '-2'
            """ + commands);
        writeVoucher("Minus-One", """
            voucher:
              item: 'diamond_sword'
              display-damage: -1
            """ + commands);
        writeVoucher("Worn", """
            voucher:
              item: 'diamond_sword'
              display-damage: 10
            """ + commands);
        MigrationReport result = importer(new VoucherRegistry()).migrate();

        Voucher minusFive = importedVoucher("minus-five");
        assertThat(minusFive.enabled()).isFalse();
        assertThat(minusFive.item().damage()).isNull();
        assertThat(importedVoucher("quoted").enabled()).isFalse();
        Voucher minusOne = importedVoucher("minus-one");
        assertThat(minusOne.enabled()).isTrue();
        assertThat(minusOne.item().damage()).isNull();
        Voucher worn = importedVoucher("worn");
        assertThat(worn.enabled()).isTrue();
        assertThat(worn.item().damage()).isEqualTo(10);
        String refused = " is below 0, which Paper refuses as the damage of an item, so CrazyVouchers fails to load"
            + " this voucher";
        assertThat(heldLines(result)).containsExactlyInAnyOrder(
            "held for review: voucher minus-five: display-damage -5" + refused,
            "held for review: voucher quoted: display-damage -2" + refused);
    }

    @Test
    void holdsADamageBelowMinusOneInAnItemsLineOrAKeyedItemsEntry() throws Exception {
        writeConfig("""
            root:
              use-different-items-layout: true
            """);
        writeVoucher("Line-Damage", """
            voucher:
              item: 'paper'
              items:
                - 'Item:diamond_sword, Damage:-5'
                - 'Item:diamond, Damage:-2'
                - 'Item:diamond_sword, Damage:-1'
            """);
        writeVoucher("Keyed-Damage", """
            voucher:
              item: 'paper'
              items:
                sword:
                  material: 'diamond_sword'
                  settings:
                    damage: -5
                gem:
                  material: 'diamond'
                  settings:
                    damage: '-3'
                kept:
                  material: 'diamond'
                  settings:
                    damage: -1
            """);
        MigrationReport result = importer(new VoucherRegistry()).migrate();

        assertThat(importedVoucher("line-damage").enabled()).isFalse();
        Voucher keyed = importedVoucher("keyed-damage");
        assertThat(keyed.enabled()).isFalse();
        assertThat(keyed.definedItems().get("imported_1").item().damage()).isNull();
        assertThat(keyed.definedItems().get("imported_2").item().damage()).isNull();
        assertThat(keyed.definedItems().get("imported_3").item().damage()).isNull();
        String refused = " is below 0, which Paper refuses as the damage of an item";
        String error = ", so CrazyVouchers gives a red terracotta named ERROR in place of the item";
        String fails = ", so CrazyVouchers fails to load this voucher";
        assertThat(heldLines(result)).containsExactlyInAnyOrder(
            "held for review: voucher line-damage: items line 1: Damage -5" + refused + error,
            "held for review: voucher line-damage: items line 2: Damage -2" + refused + error,
            "held for review: voucher keyed-damage: items entry 'sword': settings.damage -5" + refused + fails,
            "held for review: voucher keyed-damage: items entry 'gem': settings.damage -3" + refused + fails);
    }

    @Test
    void readsAWholeNumberAsCrazyVouchersReadsAnInteger() throws Exception {
        writeConfig("""
            root:
              use-different-items-layout: true
            """);
        String commands = "  commands: [ 'give {player} diamond 1' ]\n";
        Map<String, String> damages = Map.of("Whole-Decimal", "-2.0", "Part-Decimal", "-2.5", "Spaced", "' -2'",
            "Too-Large", "3000000000", "Suffixed", "'-2i'", "Hex", "'0x1F'", "Hash", "'#a'");
        for (Map.Entry<String, String> damage : damages.entrySet()) {
            writeVoucher(damage.getKey(), """
                voucher:
                  item: 'diamond_sword'
                """ + "  display-damage: " + damage.getValue() + "\n" + commands);
        }
        writeVoucher("Keyed-Decimal", """
            voucher:
              item: 'paper'
              items:
                sword:
                  material: 'diamond_sword'
                  settings:
                    damage: -3.0
            """);
        writeVoucher("Decimal-Cooldown", """
            voucher:
              item: 'paper'
              cooldown:
                toggle: true
                interval: 2.5
            """ + commands);
        MigrationReport result = importer(new VoucherRegistry()).migrate();

        assertThat(importedVoucher("whole-decimal").item().damage()).as("the absolute value").isEqualTo(2);
        assertThat(importedVoucher("part-decimal").item().damage()).isNull();
        assertThat(importedVoucher("spaced").item().damage()).as("no trimming").isNull();
        assertThat(importedVoucher("too-large").item().damage()).isNull();
        assertThat(importedVoucher("suffixed").item().damage()).isNull();
        assertThat(importedVoucher("suffixed").enabled()).isFalse();
        assertThat(importedVoucher("hex").item().damage()).isEqualTo(31);
        assertThat(importedVoucher("hash").item().damage()).isEqualTo(10);
        Voucher keyed = importedVoucher("keyed-decimal");
        assertThat(keyed.enabled()).isTrue();
        assertThat(keyed.definedItems().get("imported_1").item().damage()).isEqualTo(3);
        assertThat(importedVoucher("decimal-cooldown").cooldownSeconds()).as("the default").isEqualTo(5);
        assertThat(heldLines(result)).containsExactly("held for review: voucher suffixed: display-damage -2 is below"
            + " 0, which Paper refuses as the damage of an item, so CrazyVouchers fails to load this voucher");
    }

    @Test
    void colorsAKeyedItemReadFromDataOrAPluginAsCrazyVouchersReadsTheColor() throws Exception {
        writeConfig("""
            root:
              use-different-items-layout: true
            """);
        writeVoucher("Keyed-Unknown", """
            voucher:
              item: 'paper'
              items:
                data:
                  material: 'stone'
                  data: 'SGVsbG8='
                  settings:
                    color: '#FF0000'
                hood:
                  material: 'nexo@hood'
                  settings:
                    rgb: '10, 20, 30'
                cap:
                  material: 'nexo@cap'
                  settings:
                    color: 'lime'
                elixir:
                  material: 'nexo@elixir'
                  settings:
                    rgb: '1,2'
            """);
        MigrationReport result = importer(new VoucherRegistry()).migrate();

        Voucher voucher = importedVoucher("keyed-unknown");
        assertThat(voucher.definedItems().get("imported_1").item().color()).isEqualTo("255,255,255");
        assertThat(voucher.definedItems().get("imported_2").item().color()).isNull();
        assertThat(voucher.definedItems().get("imported_3").item().color()).isEqualTo("0,255,0");
        assertThat(voucher.definedItems().get("imported_4").item().color()).isNull();
        String potion = " is set on an item read from data or from a plugin, so if that item is a potion or tipped"
            + " arrow, CrazyVouchers drops its potion type, effects and custom potion name, which ProVouchers keeps";
        assertThat(heldLines(result)).containsExactlyInAnyOrder(
            "held for review: voucher keyed-unknown: items entry 'hood': item color '10, 20, 30' is not three whole"
                + " numbers of 0 to 255 split by commas with no space, if the item is a leather item, a potion or a"
                + " tipped arrow, so CrazyVouchers fails to load this voucher",
            "held for review: voucher keyed-unknown: items entry 'data': item color '#FF0000'" + potion,
            "held for review: voucher keyed-unknown: items entry 'cap': item color 'lime'" + potion,
            "held for review: voucher keyed-unknown: items entry 'elixir': item color '1,2' is set on an item read"
                + " from data or from a plugin, so if that item is a potion or tipped arrow, CrazyVouchers drops its"
                + " potion type, effects, custom potion name and color, which ProVouchers keeps");
        String kind = " is set on an item whose kind the import does not know, so if that item is a shield,"
            + " CrazyVouchers sets its base color, which ProVouchers does not";
        String map = "; and if it is wolf armor, or a filled map on Minecraft 26.1 or 26.2, ProVouchers colors it,"
            + " which CrazyVouchers does not";
        assertThat(result.warnings()).contains(
            "keyed-unknown: items entry 'data': item color '#FF0000'" + kind + map,
            "keyed-unknown: items entry 'hood': item color '10, 20, 30'" + kind,
            "keyed-unknown: items entry 'cap': item color 'lime'" + kind + map,
            "keyed-unknown: items entry 'elixir': item color '1,2' has not three parts split by commas, so"
                + " CrazyVouchers gives no color, if the item is a leather item, and so does the import",
            "keyed-unknown: items entry 'elixir': item color '1,2'" + kind);
        assertThat(result.warnings()).noneMatch(line -> line.contains("drops its potion type")
            && !line.startsWith(CrazyVouchersMigrator.HELD));
    }

    @Test
    void colorsAnItemOfAPluginProVouchersCannotBuildAsItsFallback() throws Exception {
        writeConfig("""
            root:
              use-different-items-layout: true
            """);
        String commands = "  commands: [ 'give {player} diamond 1' ]\n";
        writeVoucher("Flask", """
            voucher:
              item: 'craftengine@flask'
              settings:
                color: 'red'
            """ + commands);
        writeVoucher("Helmet", """
            voucher:
              item: 'craftengine@leather_helmet'
              settings:
                color: 'red'
            """ + commands);
        writeVoucher("Wolf-Wrap", """
            voucher:
              item: 'hmcwraps@wolf_armor'
              settings:
                rgb: '1,2,3'
            """ + commands);
        writeVoucher("Spaced-Flask", """
            voucher:
              item: 'craftengine@flask'
              settings:
                color: '10, 20, 30'
            """ + commands);
        writeVoucher("Keyed-Wraps", """
            voucher:
              item: 'paper'
              items:
                cape:
                  material: 'hmcwraps@cape'
                  settings:
                    color: 'red'
                hat:
                  material: 'craftengine@leather_helmet'
                  settings:
                    color: 'red'
            """);
        MigrationReport result = importer(new VoucherRegistry()).migrate();

        Voucher flask = importedVoucher("flask");
        assertThat(flask.enabled()).isTrue();
        assertThat(flask.item().material()).isEqualTo("STONE");
        assertThat(flask.item().color()).isNull();
        Voucher helmet = importedVoucher("helmet");
        assertThat(helmet.item().material()).isEqualTo("LEATHER_HELMET");
        assertThat(helmet.item().color()).as("Fusion colors the fallback as ProVouchers does").isEqualTo("255,0,0");
        Voucher wolf = importedVoucher("wolf-wrap");
        assertThat(wolf.item().material()).isEqualTo("WOLF_ARMOR");
        assertThat(wolf.item().color()).as("Fusion colors no wolf armor").isNull();
        assertThat(importedVoucher("spaced-flask").enabled()).isFalse();
        Voucher keyed = importedVoucher("keyed-wraps");
        assertThat(keyed.definedItems().get("imported_1").item().color()).isNull();
        assertThat(keyed.definedItems().get("imported_2").item().color()).isEqualTo("255,0,0");
        assertThat(heldLines(result)).containsExactlyInAnyOrder(
            "held for review: voucher spaced-flask: item color '10, 20, 30' is not three whole numbers of 0 to 255"
                + " split by commas with no space, if the item is a leather item, a potion or a tipped arrow, so"
                + " CrazyVouchers fails to load this voucher",
            "held for review: voucher keyed-wraps: items entry 'cape': material 'hmcwraps@cape' is the hmcwraps item"
                + " cape, which ProVouchers cannot give, so the import gives stone in its place",
            "held for review: voucher keyed-wraps: items entry 'hat': material 'craftengine@leather_helmet' is the"
                + " craftengine item leather_helmet, which ProVouchers cannot give, so the import gives"
                + " leather_helmet in its place");
        String shield = "' is set on an item whose kind the import does not know, so if that item is a shield,"
            + " CrazyVouchers sets its base color, which ProVouchers does not";
        assertThat(result.warnings()).contains(
            "flask: item color 'red" + shield,
            "helmet: item color 'red" + shield,
            "wolf-wrap: item color '1,2,3" + shield,
            "spaced-flask: item color '10, 20, 30" + shield,
            "keyed-wraps: items entry 'cape': item color 'red" + shield,
            "keyed-wraps: items entry 'hat': item color 'red" + shield);
        assertThat(result.warnings()).noneMatch(line -> line.contains("ProVouchers keeps")
            || line.contains("filled map"));
    }

    @Test
    void reportsThatCrazyVouchersStopsAtTheFirstFileItFailsToLoad() throws Exception {
        String commands = "  commands: [ 'give {player} diamond 1' ]\n";
        writeVoucher("Broken", """
            voucher:
              item: ''
            """ + commands);
        writeVoucher("Fine", """
            voucher:
              item: 'paper'
            """ + commands);
        MigrationReport result = importer(new VoucherRegistry()).migrate();

        assertThat(importedVoucher("broken").enabled()).isFalse();
        assertThat(importedVoucher("fine").enabled()).isTrue();
        assertThat(result.warnings()).containsOnlyOnce(UNCAUGHT_LOAD_FAILURE);
    }

    @Test
    void reportsNoStopForAHoldCrazyVouchersLoads() throws Exception {
        writeVoucher("Argued", """
            voucher:
              item: 'paper'
              has-argument: true
              commands: [ 'give {player} diamond 1' ]
            """);
        MigrationReport result = importer(new VoucherRegistry()).migrate();

        assertThat(importedVoucher("argued").enabled()).isFalse();
        assertThat(result.warnings()).doesNotContain(UNCAUGHT_LOAD_FAILURE);
    }

    @Test
    void reportsNoStopInTheSingleLayout() throws Exception {
        writeConfig("""
            settings:
              file-system: SINGLE
            """);
        Files.writeString(plugins.resolve("CrazyVouchers/vouchers.yml"), """
            vouchers:
              Broken:
                item: ''
                commands: [ 'give {player} diamond 1' ]
            """);
        MigrationReport result = importer(new VoucherRegistry()).migrate();

        assertThat(importedVoucher("broken").enabled()).isFalse();
        assertThat(result.warnings()).doesNotContain(UNCAUGHT_LOAD_FAILURE);
    }

    @Test
    void holdsKeyedPotionsThatCrazyVouchersFailsToLoad() throws Exception {
        writeConfig("""
            root:
              use-different-items-layout: true
            """);
        writeVoucher("Sword", """
            voucher:
              item: 'paper'
              items:
                sword:
                  material: 'diamond_sword'
                  settings:
                    potions:
                      speed:
                        duration: 10
            """);
        writeVoucher("Brews", """
            voucher:
              item: 'paper'
              items:
                data:
                  material: 'stone'
                  data: 'SGVsbG8='
                  settings:
                    potions:
                      speed:
                        duration: 10
                elixir:
                  material: 'nexo@elixir'
                  settings:
                    potions:
                      speed:
                        duration: 10
                splash:
                  material: 'splash_potion'
                  settings:
                    potions:
                      SPEED:
                        duration: 10
                      'minecraft:speed':
                        duration: 10
                      'Odd:Key':
                        duration: 10
                      slowness:
                        duration: 10
                upper:
                  material: 'DIAMOND'
                  settings:
                    potions:
                      speed:
                        duration: 10
            """);
        MigrationReport result = importer(new VoucherRegistry()).migrate();

        assertThat(importedVoucher("sword").enabled()).isFalse();
        assertThat(importedVoucher("brews").enabled()).isFalse();
        String fails = ", so CrazyVouchers fails to load this voucher";
        String unless = ": settings.potions is set on an item read from data or from a plugin" + fails
            + " unless that item is a potion or tipped arrow";
        String effects = ": settings.potions is not imported, since ProVouchers cannot give a reward item potion"
            + " effects";
        String key = " is not a key as CrazyVouchers 6.0.2 reads one, of a-z, 0-9, /, ., _ and - with no namespace";
        assertThat(heldLines(result)).containsExactlyInAnyOrder(
            "held for review: voucher sword: items entry 'sword': settings.potions is set while material is not a"
                + " potion or tipped arrow" + fails,
            "held for review: voucher brews: items entry 'data'" + unless,
            "held for review: voucher brews: items entry 'data'" + effects,
            "held for review: voucher brews: items entry 'elixir'" + unless,
            "held for review: voucher brews: items entry 'elixir'" + effects,
            "held for review: voucher brews: items entry 'splash'" + effects,
            "held for review: voucher brews: items entry 'splash': the potion effect 'SPEED'" + key + fails,
            "held for review: voucher brews: items entry 'splash': the potion effect 'minecraft:speed'" + key + fails,
            "held for review: voucher brews: items entry 'upper': material 'DIAMOND' holds a character other than"
                + " a-z, 0-9, /, ., _ and -" + fails,
            "held for review: voucher brews: items entry 'upper'" + effects);
        assertThat(result.warnings()).containsOnlyOnce(UNCAUGHT_LOAD_FAILURE);
    }

    @Test
    void reportsNoStopForKeyedPotionsOnAPotionOrTippedArrow() throws Exception {
        writeConfig("""
            root:
              use-different-items-layout: true
            """);
        writeVoucher("Arrows", """
            voucher:
              item: 'paper'
              items:
                arrow:
                  material: 'tipped_arrow'
                  settings:
                    potions:
                      speed:
                        duration: 10
                potion:
                  material: 'lingering_potion'
                  settings:
                    potions: 'speed'
            """);
        MigrationReport result = importer(new VoucherRegistry()).migrate();

        assertThat(importedVoucher("arrows").enabled()).isFalse();
        String effects = ": settings.potions is not imported, since ProVouchers cannot give a reward item potion"
            + " effects";
        assertThat(heldLines(result)).containsExactlyInAnyOrder(
            "held for review: voucher arrows: items entry 'arrow'" + effects,
            "held for review: voucher arrows: items entry 'potion'" + effects);
        assertThat(result.warnings()).doesNotContain(UNCAUGHT_LOAD_FAILURE);
    }

    @Test
    void holdsAVoucherWhoseItemModelIsNotANamespacedKey() throws Exception {
        writeVoucher("Bad-Model", """
            voucher:
              item: 'paper'
              commands: [ 'give {player} diamond 1' ]
              components:
                item-model:
                  namespace: 'MyPack'
                  key: 'wand'
            """);
        writeVoucher("Space-Model", """
            voucher:
              item: 'paper'
              commands: [ 'give {player} diamond 1' ]
              components:
                item-model:
                  namespace: ' '
                  key: 'wand'
            """);
        writeVoucher("No-Key", """
            voucher:
              item: 'paper'
              commands: [ 'give {player} diamond 1' ]
              components:
                item-model:
                  namespace: 'mypack'
                  key: ''
            """);
        MigrationReport result = importer(new VoucherRegistry()).migrate();

        Voucher bad = importedVoucher("bad-model");
        assertThat(bad.enabled()).isFalse();
        assertThat(bad.item().itemModel()).isNull();
        Voucher noKey = importedVoucher("no-key");
        assertThat(noKey.enabled()).isTrue();
        assertThat(noKey.item().itemModel()).isNull();
        String key = " is not a namespaced key, whose namespace holds only a-z, 0-9, ., _ and - and whose key holds"
            + " only those and /, so CrazyVouchers fails to load this voucher";
        assertThat(heldLines(result)).containsExactlyInAnyOrder(
            "held for review: voucher bad-model: components.item-model MyPack:wand" + key,
            "held for review: voucher space-model: components.item-model  :wand" + key);
    }

    @Test
    void holdsALimiterThatIsOnWithAnAmountOfZeroOrBelow() throws Exception {
        String limiter = """
              options:
                enabled: true
                limiter:
                  toggle: true
            """;
        writeVoucher("No-Limit", """
            voucher:
              item: 'paper'
              commands: [ 'give {player} apple 1' ]
            """ + limiter);
        writeVoucher("Minus-One", """
            voucher:
              item: 'paper'
              commands: [ 'give {player} apple 1' ]
            """ + limiter + "      amount: -1\n");
        writeVoucher("Zero", """
            voucher:
              item: 'paper'
              commands: [ 'give {player} apple 1' ]
            """ + limiter + "      amount: 0\n");
        writeCode("Minus-Code", """
            voucher-code:
              code: 'MINUSCODE'
              commands: [ 'eco give {player} 5' ]
            """ + limiter + "      amount: -1\n");
        writeCode("Zero-Code", """
            voucher-code:
              code: 'ZEROCODE'
              commands: [ 'eco give {player} 5' ]
            """ + limiter + "      amount: 0\n");
        writeCode("Text-Amount", """
            voucher-code:
              code: 'TEXTAMOUNT'
              commands: [ 'eco give {player} 5' ]
            """ + limiter + "      amount: 'unlimited'\n");
        MigrationReport result = importer(new VoucherRegistry()).migrate();

        for (String id : List.of("no-limit", "minus-one", "zero")) {
            Voucher voucher = importedVoucher(id);
            assertThat(voucher.enabled()).as(id).isFalse();
            assertThat(voucher.usesPerPlayer()).as(id).isEqualTo(-1);
            assertThat(voucher.maxUses()).as(id).isEqualTo(-1);
        }
        for (String id : List.of("minus-code", "zero-code", "text-amount")) {
            VoucherCode code = importedCode(id);
            assertThat(code.enabled()).as(id).isFalse();
            assertThat(code.usesPerPlayer()).as(id).isEqualTo(1);
            assertThat(code.maxUses()).as(id).isEqualTo(-1);
        }
        String zeroVoucher = ", so CrazyVouchers let the first player who redeemed the voucher do so once and set no"
            + " limit for any other player, which no ProVouchers limit matches, so no limit is written";
        String zeroCode = ", so CrazyVouchers let the first player who redeemed the code do so once and set no limit"
            + " for any other player, which no ProVouchers limit matches, so it is written with the default"
            + " uses-per-player: 1";
        assertThat(heldLines(result)).containsExactlyInAnyOrder(
            "held for review: voucher no-limit: options.limiter is on with no amount, read as 0" + zeroVoucher,
            "held for review: voucher minus-one: options.limiter is on with amount -1, so CrazyVouchers let the"
                + " voucher be redeemed once on the whole server and refused every later redeem by a player without"
                + " crazyvouchers.bypass, while ProVouchers would set no limit",
            "held for review: voucher zero: options.limiter is on with amount 0" + zeroVoucher,
            "held for review: code minus-code: options.limiter is on with amount -1, so CrazyVouchers refused the"
                + " code to every player, operators included, while ProVouchers would let each player redeem it once",
            "held for review: code zero-code: options.limiter is on with amount 0" + zeroCode,
            "held for review: code text-amount: options.limiter is on with amount 'unlimited', read as 0"
                + zeroCode);
        assertThat(result.warnings()).noneMatch(w -> w.contains("is imported as uses-per-player"));
    }

    @Test
    void saysNeitherTheLimiterNorTheCooldownAppliedWhileDupeProtectionIsOn() throws Exception {
        writeConfig("""
            settings:
              dupe-protection:
                enabled: true
            """);
        writeVoucher("Limited", """
            voucher:
              item: 'paper'
              commands: [ 'give {player} diamond 1' ]
              cooldown:
                toggle: true
                interval: 30
              options:
                limiter:
                  toggle: true
                  amount: 3
            """);
        writeVoucher("Negative", """
            voucher:
              item: 'paper'
              override-anti-dupe: true
              commands: [ 'give {player} diamond 1' ]
              options:
                limiter:
                  toggle: true
                  amount: -1
            """);
        writeCode("Code-Limited", """
            voucher-code:
              code: 'CODELIMITED'
              commands: [ 'eco give {player} 5' ]
              options:
                enabled: true
                limiter:
                  toggle: true
                  amount: 4
            """);
        MigrationReport result = importer(new VoucherRegistry()).migrate();

        Voucher limited = importedVoucher("limited");
        assertThat(limited.enabled()).isTrue();
        assertThat(limited.usesPerPlayer()).isEqualTo(3);
        assertThat(limited.cooldownSeconds()).isEqualTo(30);
        Voucher negative = importedVoucher("negative");
        assertThat(negative.enabled()).as("CrazyVouchers never applied the limiter").isTrue();
        assertThat(negative.usesPerPlayer()).isEqualTo(-1);
        assertThat(negative.maxUses()).isEqualTo(-1);
        assertThat(importedCode("code-limited").usesPerPlayer()).isEqualTo(4);
        String unrecorded = ": CrazyVouchers records no redeem of a voucher whose options.limiter is on while"
            + " settings.dupe-protection.enabled is on in its config.yml, so neither the limiter nor the cooldown of"
            + " this voucher applied there";
        assertThat(result.warnings())
            .contains("limited" + unrecorded + ", while ProVouchers applies uses-per-player: 3 and cooldown: 30",
                "negative" + unrecorded + ", and none is imported",
                "code-limited: options.limiter.amount 4 is imported as uses-per-player: 4 with no max-uses, the limit for"
                + " each player that the setting describes; CrazyVouchers 6.0.2 counted the redeems of only the first"
                + " player who redeemed it, so it set no limit for anyone else")
            .noneMatch(w -> w.startsWith("limited: options.limiter.amount"))
            .noneMatch(w -> w.startsWith("limited: CrazyVouchers checks the cooldown"));
        assertThat(heldLines(result)).isEmpty();
    }

    @Test
    void writesChanceCommandsBesideTheEntriesWithoutAWeightAndHoldsThem() throws Exception {
        Path cv = plugins.resolve("CrazyVouchers/vouchers");
        Files.createDirectories(cv);
        Files.writeString(cv.resolve("Mixed.yml"), """
            voucher:
              item: 'paper'
              chance-commands:
                - '50 eco give {player} 100'
              random-commands:
                "1":
                  commands: [ 'give {player} dirt 1' ]
                "2":
                  commands: [ 'give {player} stone 1' ]
            """);
        MigrationReport result = importer(new VoucherRegistry()).migrate();

        Voucher voucher = importedVoucher("mixed");
        assertThat(voucher.enabled()).isFalse();
        assertThat(voucher.randomRewards()).extracting(set -> set.weight()).containsExactly(50.0, 1.0, 1.0);
        assertThat(voucher.randomRewards()).extracting(set -> set.rewards().getFirst().payload())
            .containsExactly("eco give %player% 100", "give %player% dirt 1", "give %player% stone 1");
        assertThat(heldLines(result)).containsExactly("held for review: voucher mixed: chance-commands are converted"
            + " to random-rewards, but CrazyVouchers 6.0.2 never runs them, though earlier versions did");
        assertThat(result.warnings()).noneMatch(w -> w.contains("weighted pool") || w.contains("merged"));
    }

    @Test
    void holdsABlankItemAndReadsAMissingOneAsStone() throws Exception {
        writeVoucher("Blank", """
            voucher:
              item: ''
              name: '&aThing'
              commands: [ 'give {player} diamond 1' ]
            """);
        writeVoucher("Missing", """
            voucher:
              name: '&aThing'
              commands: [ 'give {player} diamond 1' ]
            """);
        MigrationReport result = importer(new VoucherRegistry()).migrate();

        assertThat(importedVoucher("blank").item().material()).isEqualTo("STONE");
        assertThat(importedVoucher("missing").item().material()).isEqualTo("STONE");
        assertThat(importedVoucher("missing").enabled()).isTrue();
        assertThat(heldLines(result)).containsExactly(
            "held for review: voucher blank: item '' is blank, so CrazyVouchers fails to load this voucher");
    }

    @Test
    void skipsCodeWhoseValueAlreadyLoaded() throws Exception {
        Path cv = plugins.resolve("CrazyVouchers/codes");
        Files.createDirectories(cv);
        Files.writeString(cv.resolve("Gift.yml"), """
            voucher-code:
              code: 'WELCOME'
              commands: [ 'eco give {player} 1' ]
            """);
        VoucherRegistry registry = new VoucherRegistry();
        registry.register(VoucherParser.parseCode(yaml("code: WELCOME\n"), "other-file"));

        MigrationReport result = importer(registry).migrate();
        assertThat(result.imported()).isEmpty();
        assertThat(result.skipped()).anyMatch(s -> s.contains("id or input"));
    }

    @Test
    void missingSourceFolderIsNotPresent() throws Exception {
        assertThat(importer(new VoucherRegistry()).isPresent()).isFalse();
    }

    @Test
    void holdsAVoucherAndACodeWhoseBlacklistIsOn() throws Exception {
        writeVoucher("No-Staff", """
            voucher:
              item: 'paper'
              commands:
                - 'give {player} diamond 1'
              options:
                permission:
                  blacklist-permission:
                    toggle: true
                    message: '{prefix}Staff cannot use this.'
                    permissions:
                      - 'group.staff'
            """);
        writeCode("Member-Gift", """
            voucher-code:
              code: 'MEMBERGIFT'
              commands:
                - 'eco give {player} 500'
              options:
                enabled: true
                permission:
                  blacklist-permission:
                    toggle: true
                    permissions:
                      - 'group.staff'
            """);
        MigrationReport result = importer(new VoucherRegistry()).migrate();

        assertThat(result.imported()).containsExactly("voucher no-staff", "code member-gift");
        assertThat(importedVoucher("no-staff").enabled()).isFalse();
        assertThat(importedCode("member-gift").enabled()).isFalse();
        assertThat(heldLines(result)).containsExactly(
            "held for review: voucher no-staff: options.permission.blacklist-permission is on, and ProVouchers"
                + " conditions cannot refuse a player for holding a permission",
            "held for review: code member-gift: options.permission.blacklist-permission is on, and ProVouchers"
                + " conditions cannot refuse a player for holding a permission");
        assertThat(YamlConfiguration.loadConfiguration(importedFile("vouchers/no-staff")).getKeys(false))
            .as("enabled: false is the first key").first().isEqualTo("enabled");
        assertThat(YamlConfiguration.loadConfiguration(importedFile("codes/member-gift")).getKeys(false))
            .first().isEqualTo("enabled");
    }

    @Test
    void holdsAVoucherWhitelistWithTwoOrMoreNodes() throws Exception {
        writeVoucher("Ranked", """
            voucher:
              item: 'paper'
              commands:
                - 'give {player} emerald 4'
              options:
                permission:
                  whitelist-permission:
                    toggle: true
                    node: 'vouchers.rank.mvp'
                    permissions:
                      - 'vouchers.rank.vip'
            """);
        MigrationReport result = importer(new VoucherRegistry()).migrate();

        Voucher voucher = importedVoucher("ranked");
        assertThat(voucher.enabled()).isFalse();
        assertThat(voucher.conditionMaps()).hasSize(2);
        assertThat(heldLines(result)).containsExactly("held for review: voucher ranked:"
            + " options.permission.whitelist-permission lists 2 permissions, and CrazyVouchers lets a player redeem"
            + " a voucher with any one of them, while ProVouchers conditions require all of them");
    }

    @Test
    void holdsAWhitelistGateThatRunsCommands() throws Exception {
        writeVoucher("Greeter", """
            voucher:
              item: 'paper'
              commands:
                - 'give {player} emerald 4'
              options:
                whitelist-worlds:
                  toggle: true
                  worlds: [ 'world' ]
                  commands: 'say {player} is in the wrong world'
                permission:
                  whitelist-permission:
                    toggle: true
                    node: 'vouchers.use'
                    commands:
                      - 'say {player} may redeem'
                      - ''
                      - 'eco give {player} 10'
            """);
        writeCode("Starter", """
            voucher-code:
              code: 'START'
              commands:
                - 'give {player} bread 1'
              options:
                enabled: true
                permission:
                  whitelist-permission:
                    toggle: true
                    permissions: [ 'vouchers.code' ]
                    commands: [ 'say {player} lacks the permission' ]
            """);
        writeVoucher("Quiet", """
            voucher:
              item: 'paper'
              commands:
                - 'give {player} emerald 1'
              options:
                permission:
                  whitelist-permission:
                    toggle: true
                    node: 'vouchers.use'
                    commands: [ '' ]
            """);
        MigrationReport result = importer(new VoucherRegistry()).migrate();

        assertThat(importedVoucher("greeter").enabled()).isFalse();
        assertThat(importedCode("starter").enabled()).isFalse();
        assertThat(importedVoucher("quiet").enabled()).isTrue();
        assertThat(heldLines(result)).containsExactlyInAnyOrder(
            "held for review: voucher greeter: options.whitelist-worlds runs 1 command each time it refuses a"
                + " player, which ProVouchers conditions cannot run",
            "held for review: voucher greeter: options.permission.whitelist-permission runs 2 commands each time"
                + " it lets a player through, which ProVouchers conditions cannot run",
            "held for review: code starter: options.permission.whitelist-permission runs 1 command each time it"
                + " refuses a player, which ProVouchers conditions cannot run");
    }

    @Test
    void holdsBothPermissionListsOnAsOneReasonOnAVoucherAndAsTheBlacklistOnACode() throws Exception {
        String options = """
                permission:
                  whitelist-permission:
                    toggle: true
                    permissions: [ 'vouchers.use.a', 'vouchers.use.b' ]
                  blacklist-permission:
                    toggle: true
                    permissions: [ 'vouchers.deny' ]
            """;
        writeVoucher("Both-Lists", """
            voucher:
              item: 'paper'
              commands:
                - 'give {player} gold_ingot 2'
              options:
            """ + options);
        writeCode("Both-Code", """
            voucher-code:
              code: 'BOTHLISTS'
              commands:
                - 'eco give {player} 20'
              options:
                enabled: true
            """ + options);
        MigrationReport result = importer(new VoucherRegistry()).migrate();

        assertThat(importedVoucher("both-lists").enabled()).isFalse();
        assertThat(importedCode("both-code").enabled()).isFalse();
        assertThat(heldLines(result)).containsExactly(
            "held for review: voucher both-lists: options.permission.whitelist-permission and blacklist-permission"
                + " are both on, so CrazyVouchers checks the blacklist permissions as the whitelist and refuses"
                + " every player who is not an operator",
            "held for review: code both-code: options.permission.blacklist-permission is on, and ProVouchers"
                + " conditions cannot refuse a player for holding a permission");
    }

    @Test
    void holdsACodeWhoseWorldGateIsOn() throws Exception {
        writeCode("Overworld-Only", """
            voucher-code:
              code: 'NETHERLESS'
              commands:
                - 'eco give {player} 50'
              options:
                enabled: true
                whitelist-worlds:
                  toggle: true
                  message: '{prefix}Not here.'
                  worlds:
                    - 'world_nether'
            """);
        MigrationReport result = importer(new VoucherRegistry()).migrate();

        VoucherCode code = importedCode("overworld-only");
        assertThat(code.enabled()).isFalse();
        assertThat(code.conditionMaps()).as("no world condition, which would admit only world_nether").isEmpty();
        assertThat(heldLines(result)).containsExactly("held for review: code overworld-only:"
            + " options.whitelist-worlds is on, and CrazyVouchers refuses a code to players inside world_nether,"
            + " which ProVouchers conditions cannot express, so no world condition is written");
    }

    @Test
    void holdsAWhitelistThatIsOnWithNothingRead() throws Exception {
        writeVoucher("No-Nodes", """
            voucher:
              item: 'paper'
              commands: [ 'give {player} apple 1' ]
              options:
                permission:
                  whitelist-permission:
                    toggle: true
                    permissions: []
            """);
        writeVoucher("No-Worlds", """
            voucher:
              item: 'paper'
              commands: [ 'give {player} apple 1' ]
              options:
                whitelist-worlds:
                  toggle: true
                  worlds: []
            """);
        writeCode("No-Code-Nodes", """
            voucher-code:
              code: 'NONODES'
              commands: [ 'eco give {player} 5' ]
              options:
                enabled: true
                permission:
                  whitelist-permission:
                    toggle: true
            """);
        writeCode("No-Code-Worlds", """
            voucher-code:
              code: 'NOWORLDS'
              commands: [ 'eco give {player} 5' ]
              options:
                enabled: true
                whitelist-worlds:
                  toggle: true
            """);
        MigrationReport result = importer(new VoucherRegistry()).migrate();

        assertThat(importedVoucher("no-nodes").enabled()).isFalse();
        assertThat(importedVoucher("no-worlds").enabled()).isFalse();
        assertThat(importedCode("no-code-nodes").enabled()).isFalse();
        assertThat(importedCode("no-code-worlds").enabled()).isFalse();
        assertThat(heldLines(result)).containsExactlyInAnyOrder(
            "held for review: voucher no-nodes: options.permission.whitelist-permission is on, but no permission"
                + " was read from it",
            "held for review: voucher no-worlds: options.whitelist-worlds is on, but no world was read from it",
            "held for review: code no-code-nodes: options.permission.whitelist-permission is on, but no"
                + " permission was read from it",
            "held for review: code no-code-worlds: options.whitelist-worlds is on, but no world was read from it");
    }

    @Test
    void holdsAVoucherWhoseConvertedLinesUseArg() throws Exception {
        writeVoucher("Rank-Command", """
            voucher:
              item: 'paper'
              commands:
                - 'lp user {player} parent set {arg}'
            """);
        writeVoucher("Rank-Lore", """
            voucher:
              item: 'paper'
              lore:
                - '&7Grants the {arg} rank.'
              commands:
                - 'give {player} paper 1'
            """);
        writeVoucher("Rank-Percent", """
            voucher:
              item: 'paper'
              commands:
                - 'lp user {player} parent set %arg%'
            """);
        MigrationReport result = importer(new VoucherRegistry()).migrate();

        assertThat(importedVoucher("rank-command").enabled()).isFalse();
        assertThat(importedVoucher("rank-lore").enabled()).isFalse();
        assertThat(importedVoucher("rank-percent").enabled()).isFalse();
        assertThat(importedVoucher("rank-percent").rewards()).extracting(reward -> reward.payload())
            .containsExactly("lp user %player% parent set %arg%");
        String elsewhere = ": a converted line other than the name and lore uses {arg} or %arg%, which CrazyVouchers"
            + " leaves as written on a voucher without has-argument, while ProVouchers writes {arg} as %arg%, which a"
            + " reward fills with nothing";
        assertThat(heldLines(result)).containsExactlyInAnyOrder(
            "held for review: voucher rank-command" + elsewhere,
            "held for review: voucher rank-percent" + elsewhere,
            "held for review: voucher rank-lore: the name or lore uses {arg}, which CrazyVouchers fills with the"
                + " argument of /crazyvouchers give, or with nothing when none is given, while /voucher give takes"
                + " no argument, so %arg% there is always empty");
    }

    @Test
    void holdsACodeWithAMissingOrBlankCodeValue() throws Exception {
        writeCode("No-Value", """
            voucher-code:
              commands: [ 'eco give {player} 100' ]
              options:
                enabled: true
            """);
        writeCode("Blank-Value", """
            voucher-code:
              code: '  '
              commands: [ 'eco give {player} 100' ]
              options:
                enabled: true
            """);
        MigrationReport result = importer(new VoucherRegistry()).migrate();

        assertThat(importedCode("no-value").enabled()).isFalse();
        assertThat(importedCode("blank-value").enabled()).isFalse();
        assertThat(heldLines(result)).containsExactlyInAnyOrder(
            "held for review: code no-value: the code value is missing or blank, so CrazyVouchers never redeems"
                + " it, while ProVouchers would take 'no-value' as the code",
            "held for review: code blank-value: the code value is missing or blank, so CrazyVouchers never"
                + " redeems it, while ProVouchers would take 'blank-value' as the code");
    }

    @Test
    void holdsChanceCommandsAndStillConvertsThem() throws Exception {
        writeVoucher("Old-Chance", """
            voucher:
              item: 'paper'
              chance-commands:
                - '40 eco give {player} 250'
            """);
        MigrationReport result = importer(new VoucherRegistry()).migrate();

        Voucher voucher = importedVoucher("old-chance");
        assertThat(voucher.enabled()).isFalse();
        assertThat(voucher.randomRewards()).singleElement().satisfies(set -> {
            assertThat(set.weight()).isEqualTo(40.0);
            assertThat(set.rewards().get(0).payload()).isEqualTo("eco give %player% 250");
        });
        assertThat(heldLines(result)).containsExactly("held for review: voucher old-chance: chance-commands are"
            + " converted to random-rewards, but CrazyVouchers 6.0.2 never runs them, though earlier versions did");
    }

    @Test
    void leavesOutAChanceCommandsLineWhoseChanceIsNotAboveZero() throws Exception {
        writeVoucher("Never", """
            voucher:
              item: 'paper'
              commands: [ 'say hi' ]
              chance-commands:
                - '0 say never'
            """);
        writeVoucher("Old", """
            voucher:
              item: 'paper'
              commands: [ 'say hi' ]
              chance-commands:
                - '0 say never'
                - '-5 say less'
                - '50 say half'
            """);
        VoucherRegistry registry = new VoucherRegistry();
        MigrationReport result = importer(registry).migrate();

        assertThat(result.imported()).containsExactly("voucher never", "voucher old");
        assertThat(importedVoucher("never").randomRewards()).isEmpty();
        Voucher old = importedVoucher("old");
        assertThat(old.enabled()).isFalse();
        assertThat(old.randomRewards()).singleElement().satisfies(set -> {
            assertThat(set.weight()).isEqualTo(50.0);
            assertThat(set.rewards()).extracting(reward -> reward.payload()).containsExactly("say half");
        });
        String notWritten = ", which is not above 0, so it is not written";
        assertThat(heldLines(result)).containsExactly(
            "held for review: voucher never: the chance-commands line '0 say never' has chance 0" + notWritten,
            "held for review: voucher old: the chance-commands line '0 say never' has chance 0" + notWritten,
            "held for review: voucher old: the chance-commands line '-5 say less' has chance -5" + notWritten,
            "held for review: voucher old: chance-commands are converted to random-rewards, but CrazyVouchers 6.0.2"
                + " never runs them, though earlier versions did");
        assertThat(configManager(registry).reload()).isEmpty();
        assertThat(registry.getVoucher("old")).isPresent();
    }

    @Test
    void holdsAnEmptyRandomCommandsEntryAndNamesItsKeyAndWeight() throws Exception {
        writeVoucher("Gaps", """
            voucher:
              item: 'paper'
              random-commands:
                "1":
                  weight: 70.0
                  commands:
                    - 'give {player} iron_ingot 8'
                "2":
                  weight: 30.0
                  commands: []
                "3":
                  commands:
                    - 'give {player} bread 4'
                "4":
                  commands: []
                "5": 'not a section'
            """);
        MigrationReport result = importer(new VoucherRegistry()).migrate();

        Voucher voucher = importedVoucher("gaps");
        assertThat(voucher.enabled()).isFalse();
        assertThat(voucher.randomRewards()).singleElement().satisfies(set -> assertThat(set.weight()).isEqualTo(70.0));
        assertThat(heldLines(result)).containsExactly(
            "held for review: voucher gaps: random-commands entry '2' (weight 30.0) has no commands and is not"
                + " written, so the other weighted sets are picked more often than in CrazyVouchers until a set"
                + " with weight 30.0 is added",
            "held for review: voucher gaps: random-commands entry '4' (no weight) has no commands and is not"
                + " written, so the other entries without a weight run more often than in CrazyVouchers",
            "held for review: voucher gaps: random-commands entry '5' (no weight) has no commands and is not"
                + " written, so the other entries without a weight run more often than in CrazyVouchers");
    }

    @Test
    void holdsACodeWeightOfZeroOrBelowOtherThanMinusOne() throws Exception {
        writeCode("Odd-Weights", """
            voucher-code:
              code: 'ODDWEIGHTS'
              options:
                enabled: true
              random-commands:
                "zero":
                  weight: 0
                  commands: [ 'eco give {player} 1' ]
                "negative":
                  weight: '-2.5'
                  commands: [ 'eco give {player} 2' ]
                "real":
                  weight: 10.0
                  commands: [ 'eco give {player} 3' ]
            """);
        writeCode("Unweighted-Marker", """
            voucher-code:
              code: 'MARKER'
              options:
                enabled: true
              random-commands:
                "1":
                  weight: -1
                  commands: [ 'eco give {player} 4' ]
            """);
        MigrationReport result = importer(new VoucherRegistry()).migrate();

        VoucherCode code = importedCode("odd-weights");
        assertThat(code.enabled()).isFalse();
        assertThat(code.randomRewards()).singleElement().satisfies(set -> assertThat(set.weight()).isEqualTo(10.0));
        assertThat(heldLines(result)).containsExactly(
            "held for review: code odd-weights: random-commands entry 'zero' has weight 0, which CrazyVouchers"
                + " never draws on a code (only -1 marks an entry without a weight), so it is not written",
            "held for review: code odd-weights: random-commands entry 'negative' has weight -2.5, which"
                + " CrazyVouchers never draws on a code (only -1 marks an entry without a weight), so it is not"
                + " written");
    }

    @Test
    void holdsALimiterWithOnlyTheOlderLimitKey() throws Exception {
        writeVoucher("Old-Limit", """
            voucher:
              item: 'paper'
              commands: [ 'give {player} coal 1' ]
              options:
                limiter:
                  toggle: true
                  limit: 3
            """);
        writeVoucher("Both-Keys", """
            voucher:
              item: 'paper'
              commands: [ 'give {player} coal 1' ]
              options:
                limiter:
                  toggle: true
                  limit: 3
                  amount: 3
            """);
        MigrationReport result = importer(new VoucherRegistry()).migrate();

        assertThat(importedVoucher("old-limit").enabled()).isFalse();
        assertThat(importedVoucher("both-keys").enabled()).isTrue();
        assertThat(heldLines(result)).containsExactly("held for review: voucher old-limit: options.limiter has only"
            + " the older limit key and no amount, and CrazyVouchers 6.0.2 reads only amount");
    }

    @Test
    void holdsAVoucherAndACodeWithNoRewards() throws Exception {
        writeVoucher("Display", """
            voucher:
              item: 'nether_star'
              name: '&dShowpiece'
            """);
        writeCode("Empty-Code", """
            voucher-code:
              code: 'NOTHING'
              options:
                enabled: true
            """);
        MigrationReport result = importer(new VoucherRegistry()).migrate();

        assertThat(importedVoucher("display").enabled()).isFalse();
        assertThat(importedCode("empty-code").enabled()).isFalse();
        assertThat(heldLines(result)).containsExactlyInAnyOrder(
            "held for review: voucher display: no reward was converted, so a redeem would give nothing",
            "held for review: code empty-code: no reward was converted, so a redeem would give nothing");
    }

    @Test
    void keepsSingleNodeVoucherWhitelistsAndMultiNodeCodeWhitelistsEnabledAndMapped() throws Exception {
        writeVoucher("Vip-Kit", """
            voucher:
              item: 'chest'
              commands:
                - 'kit vip {player}'
              options:
                permission:
                  whitelist-permission:
                    toggle: true
                    message: '{prefix}You need VIP.'
                    permissions:
                      - 'vouchers.use.vip'
            """);
        writeCode("Vip-Gift", """
            voucher-code:
              code: 'VIPGIFT'
              commands:
                - 'eco give {player} 1000'
              options:
                enabled: true
                permission:
                  whitelist-permission:
                    toggle: true
                    permissions:
                      - 'group.vip'
                      - 'server.verified'
            """);
        MigrationReport result = importer(new VoucherRegistry()).migrate();

        Voucher voucher = importedVoucher("vip-kit");
        assertThat(voucher.enabled()).isTrue();
        assertThat(voucher.conditionMaps()).singleElement().satisfies(condition -> assertThat(condition)
            .containsEntry("type", "permission").containsEntry("permission", "vouchers.use.vip"));
        VoucherCode code = importedCode("vip-gift");
        assertThat(code.enabled()).isTrue();
        assertThat(code.conditionMaps()).extracting(condition -> condition.get("permission"))
            .containsExactly("group.vip", "server.verified");
        assertThat(heldLines(result)).isEmpty();
    }

    @Test
    void readsAToggleAsCrazyVouchersDoes() throws Exception {
        writeVoucher("Number-Toggle", """
            voucher:
              item: 'paper'
              commands: [ 'give {player} diamond 1' ]
              options:
                permission:
                  blacklist-permission:
                    toggle: 1
                    permissions: [ 'group.staff' ]
            """);
        writeCode("Text-Toggle", """
            voucher-code:
              code: 'TEXTTOGGLE'
              commands: [ 'eco give {player} 500' ]
              options:
                enabled: true
                permission:
                  blacklist-permission:
                    toggle: 'true'
                    permissions: [ 'group.staff' ]
            """);
        writeVoucher("Text-Argument", """
            voucher:
              item: 'paper'
              has-argument: 'true'
              commands: [ 'lp user {player} parent set {arg}' ]
            """);
        writeVoucher("Mixed-Toggles", """
            voucher:
              item: 'paper'
              commands: [ 'give {player} apple 1' ]
              options:
                limiter:
                  toggle: 'YES'
                  amount: 4
                whitelist-worlds:
                  toggle: 'off'
                  worlds: [ 'world' ]
                permission:
                  whitelist-permission:
                    toggle: 'y'
                    permissions: [ 'vouchers.use.vip' ]
                  blacklist-permission:
                    toggle: 0
                    permissions: [ 'group.staff' ]
            """);
        MigrationReport result = importer(new VoucherRegistry()).migrate();

        assertThat(importedVoucher("number-toggle").enabled()).isFalse();
        assertThat(importedCode("text-toggle").enabled()).isFalse();
        assertThat(importedVoucher("text-argument").hasArgument()).isTrue();
        Voucher mixed = importedVoucher("mixed-toggles");
        assertThat(mixed.enabled()).isTrue();
        assertThat(mixed.usesPerPlayer()).isEqualTo(4);
        assertThat(mixed.maxUses()).isEqualTo(-1);
        assertThat(mixed.conditionMaps()).singleElement().satisfies(condition -> assertThat(condition)
            .containsEntry("type", "permission").containsEntry("permission", "vouchers.use.vip"));
        assertThat(heldLines(result)).containsExactlyInAnyOrder(
            "held for review: voucher number-toggle: options.permission.blacklist-permission is on, and"
                + " ProVouchers conditions cannot refuse a player for holding a permission",
            "held for review: code text-toggle: options.permission.blacklist-permission is on, and ProVouchers"
                + " conditions cannot refuse a player for holding a permission",
            "held for review: voucher text-argument: has-argument is true, and a voucher given with /voucher give"
                + " has no argument, so %arg% is empty when it is redeemed");
    }

    @Test
    void saysAHeldCodeIsDisabledInCrazyVouchersToo() throws Exception {
        writeCode("Retired", """
            voucher-code:
              code: 'RETIRED'
              commands: [ 'eco give {player} 50' ]
              options:
                enabled: false
                permission:
                  blacklist-permission:
                    toggle: true
                    permissions: [ 'group.staff' ]
            """);
        writeCode("Retired-Plain", """
            voucher-code:
              code: 'RETIREDPLAIN'
              commands: [ 'eco give {player} 50' ]
              options:
                enabled: false
            """);
        MigrationReport result = importer(new VoucherRegistry()).migrate();

        assertThat(importedCode("retired").enabled()).isFalse();
        assertThat(importedCode("retired-plain").enabled()).isFalse();
        assertThat(heldLines(result)).containsExactly(
            "held for review: code retired: options.permission.blacklist-permission is on, and ProVouchers"
                + " conditions cannot refuse a player for holding a permission",
            "held for review: code retired: it is disabled in CrazyVouchers too, so keep enabled: false after the"
                + " review");
        assertThat(YamlConfiguration.loadConfiguration(importedFile("codes/retired")).getKeys(false))
            .first().isEqualTo("enabled");
    }

    @Test
    void countsEachRunItsWrittenDefinitionsAndEachHeldDefinitionOnceForTheImportMetrics() throws Exception {
        writeVoucher("Daily-Kit", """
            voucher:
              item: 'chest'
              commands:
                - 'kit daily {player}'
            """);
        writeVoucher("Taken", """
            voucher:
              item: 'paper'
              commands:
                - 'give {player} apple 1'
            """);
        writeCode("Welcome", """
            voucher-code:
              code: 'WELCOME'
              commands:
                - 'eco give {player} 100'
              options:
                enabled: true
            """);
        writeCode("Retired", """
            voucher-code:
              code: 'RETIRED'
              commands:
                - 'eco give {player} 50'
              options:
                enabled: false
                whitelist-worlds:
                  toggle: true
                  worlds: [ 'world_nether' ]
                permission:
                  blacklist-permission:
                    toggle: true
                    permissions: [ 'group.staff' ]
            """);
        VoucherRegistry registry = new VoucherRegistry();
        registry.register(VoucherParser.parseVoucher(yaml("item:\n  material: PAPER\n"), "taken"));
        CrazyVouchersMigrator migrator = importer(registry);
        MetricCounters counters = new MetricCounters();

        MigrationReport result = migrator.migrate();
        counters.recordImport(result);

        assertThat(result.imported()).containsExactlyInAnyOrder("voucher daily-kit", "code welcome", "code retired");
        assertThat(result.held()).containsExactly("code retired");
        assertThat(heldLines(result)).as("two reasons and the line that it is disabled in CrazyVouchers too")
            .hasSize(3).allMatch(line -> line.startsWith("held for review: code retired: "));
        assertThat(result.skipped()).singleElement().asString().startsWith("voucher taken: ");
        assertThat(counters.importsRun()).isEqualTo(1);
        assertThat(counters.definitionsImported()).isEqualTo(3);
        assertThat(counters.definitionsHeld()).isEqualTo(1);

        MigrationReport again = migrator.migrate();
        counters.recordImport(again);

        assertThat(again.imported()).as("every id exists after the first run").isEmpty();
        assertThat(again.held()).isEmpty();
        assertThat(heldLines(again)).isEmpty();
        assertThat(counters.importsRun()).isEqualTo(2);
        assertThat(counters.definitionsImported()).isEqualTo(3);
        assertThat(counters.definitionsHeld()).isEqualTo(1);
    }

    @Test
    void reportsAHeldDefinitionWhoseFileCannotBeWrittenAsSkippedAndNotHeld() throws Exception {
        writeVoucher("No-Staff", """
            voucher:
              item: 'paper'
              commands:
                - 'give {player} diamond 1'
              options:
                permission:
                  blacklist-permission:
                    toggle: true
                    permissions: [ 'group.staff' ]
            """);
        Files.createDirectories(plugins.resolve("ProVouchers/vouchers/no-staff.yml"));

        MigrationReport result = importer(new VoucherRegistry()).migrate();

        assertThat(result.imported()).isEmpty();
        assertThat(result.held()).isEmpty();
        assertThat(result.skipped()).singleElement().asString()
            .startsWith("voucher no-staff: could not write file");
    }

    @Test
    void deletesThePartOfAFileItCouldNotFinishWriting() throws Exception {
        writeVoucher("Starter", """
            voucher:
              item: 'paper'
              commands:
                - 'give {player} diamond 1'
              options:
                permission:
                  whitelist-permission:
                    toggle: true
                    node: 'vouchers.starter'
            """);
        Path dataFolder = Files.createDirectories(plugins.resolve("ProVouchers"));
        CrazyVouchersMigrator fullDisk = new CrazyVouchersMigrator(dataFolder.toFile(), new VoucherRegistry(),
            () -> LOADED_WORLDS, name -> false, (out, target) -> {
                String contents = out.saveToString();
                Files.writeString(target.toPath(), contents.substring(0, contents.indexOf("conditions:")));
                throw new IOException("No space left on device");
            });

        MigrationReport result = fullDisk.migrate();

        assertThat(result.imported()).isEmpty();
        assertThat(result.held()).isEmpty();
        assertThat(result.skipped())
            .containsExactly("voucher starter: could not write file (No space left on device)");
        assertThat(plugins.resolve("ProVouchers/vouchers/starter.yml")).doesNotExist();
        assertThat(importer(new VoucherRegistry()).migrate().imported()).containsExactly("voucher starter");
        assertThat(importedVoucher("starter").conditionMaps()).singleElement().satisfies(condition -> assertThat(
            condition).containsEntry("type", "permission").containsEntry("permission", "vouchers.starter"));
    }

    @Test
    void heldDefinitionsLoadAndRefuseEveryPlayerAfterTheReload() throws Exception {
        writeVoucher("No-Staff", """
            voucher:
              item: 'paper'
              commands:
                - 'give {player} diamond 1'
              options:
                permission:
                  blacklist-permission:
                    toggle: true
                    permissions: [ 'group.staff' ]
            """);
        writeCode("Member-Gift", """
            voucher-code:
              code: 'MEMBERGIFT'
              commands:
                - 'eco give {player} 500'
              options:
                enabled: true
                permission:
                  blacklist-permission:
                    toggle: true
                    permissions: [ 'group.staff' ]
            """);
        VoucherRegistry registry = new VoucherRegistry();
        assertThat(heldLines(importer(registry).migrate())).hasSize(2);
        File dataFolder = plugins.resolve("ProVouchers").toFile();

        assertThat(configManager(registry).reload()).isEmpty();

        Voucher voucher = registry.getVoucher("no-staff").orElseThrow();
        assertThat(voucher.enabled()).isFalse();
        assertThat(registry.findCode("MEMBERGIFT")).isNotNull().satisfies(code -> assertThat(code.enabled()).isFalse());
        LiveSettings settings = LiveSettings.from(new YamlConfiguration());
        RedeemHandler handler = new RedeemHandler(registry, null, null, null, null, null, new Text(),
            new Messages(dataFolder, "en", false), null, null, new MetricCounters(), null, null, null,
            () -> settings);
        for (String name : List.of("A", "B")) {
            List<String> received = new ArrayList<>();
            Player player = player(received);

            assertThat(handler.canClaim(player, voucher)).as("player %s claims the voucher", name).isFalse();
            handler.redeemCode(player, "MEMBERGIFT", null, false);

            assertThat(received).as("player %s", name)
                .containsExactly("This voucher is currently disabled.", "This code is currently disabled.");
        }
    }

    @Test
    void importsACodeWithItsLimiterOffAsOneRedeemOnTheWholeServer() throws Exception {
        writeCode("Starter-Money", """
            voucher-code:
              code: 'startermoney'
              commands:
                - 'eco give {player} 10000'
              random-commands:
                "1":
                  weight: 60.0
                  commands:
                    - 'eco give {player} 100'
                "2":
                  weight: 40.0
                  commands:
                    - 'eco give {player} 1000'
              options:
                case-sensitive: false
                enabled: true
                message: '{prefix}<gray>Here is your $10,000.'
                whitelist-worlds:
                  toggle: false
                  worlds:
                    - 'world'
                  commands:
                    - 'msg {player} not in this world'
                permission:
                  whitelist-permission:
                    toggle: false
                    permissions:
                      - 'voucher.startermoney'
                    commands:
                      - 'msg {player} missing the permission'
                  blacklist-permission:
                    toggle: false
                    permissions:
                      - 'voucher.blacklist.startermoney'
                    commands:
                      - 'msg {player} holds a blacklisted permission'
                limiter:
                  toggle: false
                  amount: 10
            """);
        MigrationReport result = importer(new VoucherRegistry()).migrate();

        VoucherCode code = importedCode("starter-money");
        assertThat(code.enabled()).isTrue();
        assertThat(code.maxUses()).as("CrazyVouchers redeems it once on the whole server").isEqualTo(1);
        assertThat(code.usesPerPlayer()).isEqualTo(1);
        assertThat(code.conditionMaps()).isEmpty();
        assertThat(heldLines(result)).isEmpty();
        assertThat(result.warnings()).filteredOn(w -> w.contains("starter-money")).containsExactly("starter-money:"
            + " options.message holds {prefix}, which CrazyVouchers fills with its prefix, while the import removes it,"
            + " so the message shows without the prefix");
    }

    @Test
    void importsAnEnabledLimiterAsALimitForEachPlayerWithNoServerLimit() throws Exception {
        writeCode("Ten-Each", """
            voucher-code:
              code: 'TENEACH'
              commands: [ 'eco give {player} 10' ]
              options:
                enabled: true
                limiter:
                  toggle: true
                  amount: 10
            """);
        writeVoucher("Once-Each", """
            voucher:
              item: 'paper'
              commands: [ 'give {player} diamond 1' ]
              options:
                limiter:
                  toggle: true
                  amount: 1
            """);
        writeVoucher("Quoted-Amount", """
            voucher:
              item: 'paper'
              commands: [ 'give {player} diamond 1' ]
              options:
                limiter:
                  toggle: true
                  amount: '3'
            """);
        MigrationReport result = importer(new VoucherRegistry()).migrate();

        VoucherCode code = importedCode("ten-each");
        assertThat(code.usesPerPlayer()).isEqualTo(10);
        assertThat(code.maxUses()).isEqualTo(-1);
        Voucher voucher = importedVoucher("once-each");
        assertThat(voucher.usesPerPlayer()).isEqualTo(1);
        assertThat(voucher.maxUses()).isEqualTo(-1);
        assertThat(importedVoucher("quoted-amount").usesPerPlayer()).isEqualTo(3);
        assertThat(result.warnings()).contains(
            "ten-each: options.limiter.amount 10 is imported as uses-per-player: 10 with no max-uses, the limit for"
                + " each player that the setting describes; CrazyVouchers 6.0.2 counted the redeems of only the first"
                + " player who redeemed it, so it set no limit for anyone else",
            "once-each: options.limiter.amount 1 is imported as uses-per-player: 1 with no max-uses, the limit for"
                + " each player that the setting describes; CrazyVouchers 6.0.2 counted the redeems of only the first"
                + " player who redeemed it, so it set no limit for anyone else");
        assertThat(heldLines(result)).isEmpty();
    }

    @Test
    void importsACodeDisabledUnlessItsEnabledOptionIsOn() throws Exception {
        writeCode("No-Option", """
            voucher-code:
              code: 'NOOPTION'
              commands: [ 'eco give {player} 1' ]
            """);
        writeCode("Quoted-False", """
            voucher-code:
              code: 'QUOTEDFALSE'
              commands: [ 'eco give {player} 1' ]
              options:
                enabled: 'false'
            """);
        writeCode("Quoted-True", """
            voucher-code:
              code: 'QUOTEDTRUE'
              commands: [ 'eco give {player} 1' ]
              options:
                enabled: 'true'
                case-sensitive: 'yes'
            """);
        writeCode("Number-On", """
            voucher-code:
              code: 'NUMBERON'
              commands: [ 'eco give {player} 1' ]
              options:
                enabled: 1
            """);
        MigrationReport result = importer(new VoucherRegistry()).migrate();

        assertThat(importedCode("no-option").enabled()).isFalse();
        assertThat(importedCode("quoted-false").enabled()).isFalse();
        VoucherCode quotedTrue = importedCode("quoted-true");
        assertThat(quotedTrue.enabled()).isTrue();
        assertThat(quotedTrue.caseSensitive()).isTrue();
        assertThat(importedCode("number-on").enabled()).isTrue();
        assertThat(importedCode("number-on").caseSensitive()).isFalse();
        assertThat(heldLines(result)).isEmpty();
    }

    @Test
    void importsTheTwoFactorBlockAsTwoStepAuthentication() throws Exception {
        String twoFactor = """
                two-factor:
                  toggle: %s
                  message:
                    - '{prefix}<gray>Right click once more to confirm.'
                    - '&7The voucher is used up when you do.'
            """;
        String voucher = """
            voucher:
              item: 'paper'
              commands: [ 'give {player} diamond 1' ]
              options:
            """;
        writeVoucher("Factor-Off", voucher + twoFactor.formatted("false"));
        writeVoucher("Factor-On", voucher + twoFactor.formatted("true"));
        writeVoucher("Legacy-Off", voucher + "    two-step-authentication: false\n" + twoFactor.formatted("true"));
        writeVoucher("Legacy-On", voucher + "    two-step-authentication: 'yes'\n");
        MigrationReport result = importer(new VoucherRegistry()).migrate();

        assertThat(importedVoucher("factor-off").twoStep()).isFalse();
        assertThat(YamlConfiguration.loadConfiguration(importedFile("vouchers/factor-off")).getKeys(false))
            .doesNotContain("two-step-authentication", "two-step-authentication-message");
        Voucher on = importedVoucher("factor-on");
        assertThat(on.twoStep()).isTrue();
        assertThat(on.confirmMessage()).as("ProVouchers fills {prefix} in the prompt").isEqualTo(
            "{prefix}<gray>Right click once more to confirm.<newline><gray>The voucher is used up when you do.");
        assertThat(importedVoucher("legacy-off").twoStep()).as("the legacy key wins").isFalse();
        Voucher legacyOn = importedVoucher("legacy-on");
        assertThat(legacyOn.twoStep()).isTrue();
        assertThat(legacyOn.confirmMessage()).isNull();
        assertThat(result.warnings()).noneMatch(w -> w.contains("no equivalent"));
        assertThat(heldLines(result)).isEmpty();
    }

    @Test
    void readsASingleStringWhereCrazyVouchersReadsAList() throws Exception {
        writeVoucher("Single-Strings", """
            voucher:
              item: 'paper'
              lore: '&7One line of lore'
              commands: 'give {player} diamond 1'
              random-commands:
                "1":
                  weight: 10.0
                  commands: 'give {player} emerald 1'
                "2":
                  weight: 5.0
                  commands: 'give {player} gold_ingot 1'
              options:
                sound:
                  toggle: true
                  sounds: 'block.note_block.pling'
                whitelist-worlds:
                  toggle: true
                  worlds: 'world'
                permission:
                  whitelist-permission:
                    toggle: true
                    permissions: 'vouchers.use.single'
            """);
        writeCode("Single-Code", """
            voucher-code:
              code: 'SINGLE'
              commands: 'eco give {player} 5'
              options:
                enabled: true
                permission:
                  whitelist-permission:
                    toggle: true
                    permissions: 'group.member'
            """);
        MigrationReport result = importer(new VoucherRegistry()).migrate();

        Voucher voucher = importedVoucher("single-strings");
        assertThat(voucher.enabled()).isTrue();
        assertThat(voucher.lore()).containsExactly("<gray>One line of lore");
        assertThat(voucher.rewards()).extracting(reward -> reward.payload()).containsExactly("give %player% diamond 1");
        assertThat(voucher.randomRewards()).extracting(set -> set.rewards().get(0).payload())
            .containsExactly("give %player% emerald 1", "give %player% gold_ingot 1");
        assertThat(voucher.effects().sound()).startsWith("block.note_block.pling");
        assertThat(voucher.conditionMaps()).satisfiesExactly(
            world -> assertThat(world).containsEntry("type", "world").containsEntry("worlds", List.of("world")),
            permission -> assertThat(permission).containsEntry("type", "permission")
                .containsEntry("permission", "vouchers.use.single"));
        VoucherCode code = importedCode("single-code");
        assertThat(code.enabled()).isTrue();
        assertThat(code.rewards()).extracting(reward -> reward.payload()).containsExactly("eco give %player% 5");
        assertThat(code.conditionMaps()).singleElement().satisfies(condition -> assertThat(condition)
            .containsEntry("type", "permission").containsEntry("permission", "group.member"));
        assertThat(heldLines(result)).isEmpty();
    }

    @Test
    void importsOnlyThePerFileLayoutByDefaultAndListsTheOtherAsInactive() throws Exception {
        writeConfig("""
            settings:
              prefix: '<gray>[<gold>CrazyVouchers<gray>]: '
              file-system: MULTIPLE
              dupe-protection:
                enabled: false
            """);
        writeVoucher("Example", """
            voucher:
              item: 'paper'
              commands: [ 'give {player} diamond 1' ]
            """);
        writeCode("Starter-Money", """
            voucher-code:
              code: 'startermoney'
              commands: [ 'eco give {player} 10000' ]
              options:
                enabled: true
            """);
        Path cv = plugins.resolve("CrazyVouchers");
        Files.writeString(cv.resolve("vouchers.yml"), """
            vouchers:
              money:
                item: 'paper'
                commands: [ 'eco give {player} 100' ]
              RankUp:
                item: 'paper'
                commands: [ 'lp user {player} parent set vip' ]
            """);
        Files.writeString(cv.resolve("codes.yml"), """
            voucher-codes:
              Starter-Money:
                code: 'startermoney'
                commands: [ 'eco give {player} 10000' ]
                options:
                  enabled: true
            """);
        MigrationReport result = importer(new VoucherRegistry()).migrate();

        assertThat(result.imported()).containsExactly("voucher example", "code starter-money");
        assertThat(result.skipped()).containsExactly(
            "voucher money: vouchers.yml is inactive, since settings.file-system in CrazyVouchers/config.yml is"
                + " MULTIPLE, so CrazyVouchers loads only the vouchers folder",
            "voucher rankup: vouchers.yml is inactive, since settings.file-system in CrazyVouchers/config.yml is"
                + " MULTIPLE, so CrazyVouchers loads only the vouchers folder",
            "code starter-money: codes.yml is inactive, since settings.file-system in CrazyVouchers/config.yml is"
                + " MULTIPLE, so CrazyVouchers loads only the codes folder");
    }

    @Test
    void importsOnlyTheSingleFileLayoutWhenTheConfigSelectsIt() throws Exception {
        writeConfig("""
            settings:
              file-system: SINGLE
            """);
        writeVoucher("Example", """
            voucher:
              item: 'paper'
              commands: [ 'give {player} diamond 1' ]
            """);
        writeCode("Starter-Money", """
            voucher-code:
              code: 'startermoney'
              commands: [ 'eco give {player} 10000' ]
              options:
                enabled: true
            """);
        Path cv = plugins.resolve("CrazyVouchers");
        Files.writeString(cv.resolve("vouchers.yml"), """
            vouchers:
              Starter Kit:
                item: 'chest'
                commands: [ 'kit starter {player}' ]
              starter_kit:
                item: 'chest'
                commands: [ 'kit other {player}' ]
              broken: 'not a section'
            """);
        Files.writeString(cv.resolve("codes.yml"), """
            codes:
              Starter-Money:
                code: 'startermoney'
            """);
        MigrationReport result = importer(new VoucherRegistry()).migrate();

        assertThat(result.imported()).containsExactly("voucher starter_kit");
        assertThat(importedVoucher("starter_kit").rewards().get(0).payload()).isEqualTo("kit starter %player%");
        assertThat(result.skipped()).containsExactly(
            "vouchers.yml entry 'broken': not imported, since it is not a section",
            "voucher starter_kit: vouchers.yml entry 'starter_kit' is not imported, since vouchers.yml entry"
                + " 'Starter Kit', read first, also becomes this id (names are lowercased, and each character other"
                + " than a-z, 0-9, _ and - becomes _)",
            "codes.yml: not imported, since it has no voucher-codes: section",
            "voucher example: vouchers/Example.yml is inactive, since settings.file-system in"
                + " CrazyVouchers/config.yml is SINGLE, so CrazyVouchers loads only vouchers.yml",
            "code starter-money: codes/Starter-Money.yml is inactive, since settings.file-system in"
                + " CrazyVouchers/config.yml is SINGLE, so CrazyVouchers loads only codes.yml");
    }

    @Test
    void importsCodesFromCodesYmlWhenTheConfigSelectsSingle() throws Exception {
        writeConfig("""
            settings:
              file-system: SINGLE
            """);
        Path cv = plugins.resolve("CrazyVouchers");
        Files.writeString(cv.resolve("codes.yml"), """
            voucher-codes:
              Welcome-Gift:
                code: 'welcomegift'
                commands:
                  - 'eco give {player} 2500'
                options:
                  enabled: true
                  limiter:
                    toggle: false
              Member-Bonus:
                code: 'MEMBERBONUS'
                commands: [ 'eco give {player} 50' ]
                options:
                  enabled: true
                  case-sensitive: 'true'
                  limiter:
                    toggle: true
                    amount: 2
            """);
        MigrationReport result = importer(new VoucherRegistry()).migrate();

        assertThat(result.imported()).containsExactly("code welcome-gift", "code member-bonus");
        VoucherCode welcome = importedCode("welcome-gift");
        assertThat(welcome.code()).isEqualTo("welcomegift");
        assertThat(welcome.enabled()).isTrue();
        assertThat(welcome.maxUses()).isEqualTo(1);
        assertThat(welcome.rewards()).extracting(reward -> reward.payload()).containsExactly("eco give %player% 2500");
        VoucherCode member = importedCode("member-bonus");
        assertThat(member.caseSensitive()).isTrue();
        assertThat(member.usesPerPlayer()).isEqualTo(2);
        assertThat(member.maxUses()).isEqualTo(-1);
        assertThat(result.skipped()).isEmpty();
        assertThat(heldLines(result)).isEmpty();
    }

    @Test
    void importsEachSingleFileEntryWhoseNameHoldsADotAsOneDefinition() throws Exception {
        writeConfig("""
            settings:
              file-system: SINGLE
            """);
        Path cv = plugins.resolve("CrazyVouchers");
        Files.writeString(cv.resolve("vouchers.yml"), """
            vouchers:
              vip.rank:
                item: 'paper'
                commands: [ 'lp user {player} parent set vip' ]
              vip.gold:
                item: 'gold_ingot'
                commands: [ 'give {player} gold_ingot 5' ]
            """);
        Files.writeString(cv.resolve("codes.yml"), """
            voucher-codes:
              free.cash:
                code: 'FREE'
                commands: [ 'eco give {player} 100' ]
                options:
                  enabled: true
            """);
        MigrationReport result = importer(new VoucherRegistry()).migrate();

        assertThat(result.imported()).containsExactly("voucher vip_rank", "voucher vip_gold", "code free_cash");
        assertThat(importedVoucher("vip_rank").rewards()).extracting(reward -> reward.payload())
            .containsExactly("lp user %player% parent set vip");
        Voucher gold = importedVoucher("vip_gold");
        assertThat(gold.item().material()).isEqualTo("GOLD_INGOT");
        assertThat(gold.rewards()).extracting(reward -> reward.payload()).containsExactly("give %player% gold_ingot 5");
        VoucherCode code = importedCode("free_cash");
        assertThat(code.code()).isEqualTo("FREE");
        assertThat(code.enabled()).isTrue();
        assertThat(code.rewards()).extracting(reward -> reward.payload()).containsExactly("eco give %player% 100");
        assertThat(result.skipped()).isEmpty();
        assertThat(heldLines(result)).isEmpty();
        assertThat(result.warnings()).noneMatch(w -> w.contains("no equivalent"));
    }

    @Test
    void importsASingleFileEntryWhoseNameHoldsADotBeforeAnEntryNamedForItsFirstPart() throws Exception {
        writeConfig("""
            settings:
              file-system: SINGLE
            """);
        Path cv = plugins.resolve("CrazyVouchers");
        Files.writeString(cv.resolve("vouchers.yml"), """
            vouchers:
              vip.rank:
                item: 'paper'
                commands: [ 'lp user {player} parent set vip' ]
              vip:
                item: 'diamond'
                commands: [ 'say vip' ]
                rank:
                  item: 'stone'
            """);
        Files.writeString(cv.resolve("codes.yml"), """
            voucher-codes:
              free.cash:
                code: 'FREE'
                commands: [ 'eco give {player} 100' ]
                options:
                  enabled: true
              free:
                code: 'GIFT'
                commands: [ 'say gift' ]
                options:
                  enabled: true
            """);
        MigrationReport result = importer(new VoucherRegistry()).migrate();

        assertThat(result.imported())
            .containsExactly("voucher vip_rank", "voucher vip", "code free_cash", "code free");
        Voucher rank = importedVoucher("vip_rank");
        assertThat(rank.item().material()).isEqualTo("PAPER");
        assertThat(rank.rewards()).extracting(reward -> reward.payload())
            .containsExactly("lp user %player% parent set vip");
        Voucher vip = importedVoucher("vip");
        assertThat(vip.item().material()).isEqualTo("DIAMOND");
        assertThat(vip.rewards()).extracting(reward -> reward.payload()).containsExactly("say vip");
        VoucherCode cash = importedCode("free_cash");
        assertThat(cash.code()).isEqualTo("FREE");
        assertThat(cash.rewards()).extracting(reward -> reward.payload()).containsExactly("eco give %player% 100");
        assertThat(importedCode("free").code()).isEqualTo("GIFT");
        assertThat(result.skipped()).isEmpty();
        assertThat(heldLines(result)).isEmpty();
        assertThat(result.warnings()).noneMatch(w -> w.startsWith("vip_rank:") || w.startsWith("free_cash:"));
    }

    @Test
    void importsASingleFileEntryWithItsOwnKeysBeforeAnEntryNamedForOneOfThem() throws Exception {
        writeConfig("""
            settings:
              file-system: SINGLE
            """);
        Files.writeString(plugins.resolve("CrazyVouchers/vouchers.yml"), """
            vouchers:
              vip:
                item: 'diamond'
                commands: [ 'lp user {player} parent set vip' ]
                options:
                  permission:
                    whitelist-permission:
                      toggle: true
                      node: 'vouchers.vip'
              vip.options:
                item: 'paper'
                commands: [ 'say hi' ]
            """);
        MigrationReport result = importer(new VoucherRegistry()).migrate();

        assertThat(result.imported()).containsExactly("voucher vip", "voucher vip_options");
        Voucher vip = importedVoucher("vip");
        assertThat(vip.enabled()).isTrue();
        assertThat(vip.item().material()).isEqualTo("DIAMOND");
        assertThat(vip.rewards()).extracting(reward -> reward.payload())
            .containsExactly("lp user %player% parent set vip");
        assertThat(vip.conditionMaps()).singleElement().satisfies(condition -> assertThat(condition)
            .containsEntry("type", "permission").containsEntry("permission", "vouchers.vip"));
        Voucher options = importedVoucher("vip_options");
        assertThat(options.item().material()).isEqualTo("PAPER");
        assertThat(options.rewards()).extracting(reward -> reward.payload()).containsExactly("say hi");
        assertThat(result.skipped()).isEmpty();
        assertThat(heldLines(result)).isEmpty();
        assertThat(result.warnings()).noneMatch(w -> w.contains("no equivalent"));
    }

    @Test
    void holdsASingleFileEntryWhoseNameHoldsADotForAKeyTheImportCannotRead() throws Exception {
        writeConfig("""
            settings:
              file-system: SINGLE
            """);
        Files.writeString(plugins.resolve("CrazyVouchers/vouchers.yml"), """
            vouchers:
              vip.rank:
                item: 'paper'
                commands: [ 'lp user {player} parent set vip' ]
                options:
                  '': 'x'
              vip.gold:
                item: 'gold_ingot'
                commands: [ 'give {player} gold_ingot 5' ]
            """);
        MigrationReport result = importer(new VoucherRegistry()).migrate();

        assertThat(result.imported()).containsExactly("voucher vip_rank", "voucher vip_gold");
        assertThat(heldLines(result)).containsExactly("held for review: voucher vip_rank: the key '' under options"
            + " is not imported, since the import cannot read a key that is empty or ends in a dot");
        assertThat(importedVoucher("vip_rank").enabled()).isFalse();
        assertThat(importedVoucher("vip_gold").enabled()).isTrue();
    }

    @Test
    void holdsASingleFileEntryOnlyForAKeyTheImportCannotReadInItsOwnKeys() throws Exception {
        writeConfig("""
            settings:
              file-system: SINGLE
            """);
        Files.writeString(plugins.resolve("CrazyVouchers/vouchers.yml"), """
            vouchers:
              vip:
                item: 'diamond'
                commands: [ 'say vip' ]
              vip.rank:
                item: 'paper'
                commands: [ 'say rank' ]
                options:
                  '': 'x'
              gold:
                item: 'gold_ingot'
                commands: [ 'say gold' ]
                rank:
                  options:
                    '': 'y'
              gold.rank:
                item: 'stone'
                commands: [ 'say gold rank' ]
            """);
        MigrationReport result = importer(new VoucherRegistry()).migrate();

        assertThat(result.imported())
            .containsExactly("voucher vip", "voucher vip_rank", "voucher gold", "voucher gold_rank");
        String unread = " is not imported, since the import cannot read a key that is empty or ends in a dot";
        assertThat(heldLines(result)).containsExactlyInAnyOrder(
            "held for review: voucher vip_rank: the key '' under options" + unread,
            "held for review: voucher gold: the key '' under rank.options" + unread);
        assertThat(importedVoucher("vip").enabled()).isTrue();
        assertThat(importedVoucher("vip_rank").enabled()).isFalse();
        assertThat(importedVoucher("gold").enabled()).isFalse();
        assertThat(importedVoucher("gold_rank").enabled()).isTrue();
    }

    @Test
    void listsEachInactiveSingleFileEntryWhoseNameHoldsADot() throws Exception {
        Path cv = Files.createDirectories(plugins.resolve("CrazyVouchers"));
        Files.writeString(cv.resolve("vouchers.yml"), """
            vouchers:
              vip.rank:
                item: 'paper'
                commands: [ 'lp user {player} parent set vip' ]
              vip.gold:
                item: 'gold_ingot'
                commands: [ 'give {player} gold_ingot 5' ]
            """);
        MigrationReport result = importer(new VoucherRegistry()).migrate();

        assertThat(result.imported()).isEmpty();
        String inactive = ": vouchers.yml is inactive, since settings.file-system in CrazyVouchers/config.yml is"
            + " MULTIPLE, so CrazyVouchers loads only the vouchers folder";
        assertThat(result.skipped()).containsExactly("voucher vip_rank" + inactive, "voucher vip_gold" + inactive);
    }

    @Test
    void importsOnlyFolderFilesWhoseNamesEndInLowercaseYml() throws Exception {
        writeVoucher("Example", """
            voucher:
              item: 'paper'
              commands: [ 'give {player} diamond 1' ]
            """);
        Path vouchers = plugins.resolve("CrazyVouchers/vouchers");
        Files.writeString(vouchers.resolve("Vip.YML"), """
            voucher:
              item: 'paper'
              commands: [ 'kit vip {player}' ]
            """);
        Path codes = Files.createDirectories(plugins.resolve("CrazyVouchers/codes"));
        Files.writeString(codes.resolve("Gift.Yml"), """
            voucher-code:
              code: 'GIFT'
              commands: [ 'eco give {player} 5' ]
              options:
                enabled: true
            """);
        MigrationReport result = importer(new VoucherRegistry()).migrate();

        assertThat(result.imported()).containsExactly("voucher example");
        assertThat(result.skipped()).containsExactly(
            "vouchers/Vip.YML: not imported, since CrazyVouchers loads only files whose names end in .yml in"
                + " lowercase",
            "codes/Gift.Yml: not imported, since CrazyVouchers loads only files whose names end in .yml in"
                + " lowercase");
    }

    @Test
    void holdsACodeWhitelistThatListsABlankPermission() throws Exception {
        writeCode("Vip-Code", """
            voucher-code:
              code: 'VIPCODE'
              commands: [ 'eco give {player} 100' ]
              options:
                enabled: true
                permission:
                  whitelist-permission:
                    toggle: true
                    permissions: [ 'vip.code', '' ]
            """);
        writeCode("Blank-Node", """
            voucher-code:
              code: 'BLANKNODE'
              commands: [ 'eco give {player} 100' ]
              options:
                enabled: true
                permission:
                  whitelist-permission:
                    toggle: true
                    node: ' '
                    permissions: [ 'group.member' ]
            """);
        writeVoucher("Vip-Voucher", """
            voucher:
              item: 'paper'
              commands: [ 'kit vip {player}' ]
              options:
                permission:
                  whitelist-permission:
                    toggle: true
                    permissions: [ 'vouchers.use.vip', '' ]
            """);
        MigrationReport result = importer(new VoucherRegistry()).migrate();

        VoucherCode code = importedCode("vip-code");
        assertThat(code.enabled()).isFalse();
        assertThat(code.conditionMaps()).singleElement().satisfies(condition -> assertThat(condition)
            .containsEntry("permission", "vip.code"));
        assertThat(importedCode("blank-node").enabled()).isFalse();
        Voucher voucher = importedVoucher("vip-voucher");
        assertThat(voucher.enabled()).as("a voucher needs any one listed permission").isTrue();
        assertThat(voucher.conditionMaps()).singleElement().satisfies(condition -> assertThat(condition)
            .containsEntry("permission", "vouchers.use.vip"));
        String reason = ": options.permission.whitelist-permission lists a blank permission, and CrazyVouchers"
            + " requires every listed permission on a code, so it refused every player who is not an operator and"
            + " has no crazyvouchers.bypass, while the import writes no condition for it";
        assertThat(heldLines(result)).containsExactlyInAnyOrder(
            "held for review: code vip-code" + reason,
            "held for review: code blank-node" + reason);
    }

    @Test
    void readsTheFireworkAndHideTooltipTogglesAsCrazyVouchersDoes() throws Exception {
        writeVoucher("Toggles", """
            voucher:
              item: 'paper'
              commands: [ 'give {player} diamond 1' ]
              components:
                hide-tooltip: 1
              options:
                firework:
                  toggle: 'true'
                  colors: 'Red, Blue'
            """);
        writeCode("Firework-Code", """
            voucher-code:
              code: 'FIREWORK'
              commands: [ 'eco give {player} 5' ]
              options:
                enabled: true
                firework:
                  toggle: 'yes'
                  colors: 'Lime'
            """);
        importer(new VoucherRegistry()).migrate();

        Voucher voucher = importedVoucher("toggles");
        assertThat(voucher.item().hideTooltip()).isTrue();
        assertThat(voucher.effects().firework()).isNotNull();
        assertThat(voucher.effects().firework().colors()).hasSize(2);
        assertThat(importedCode("firework-code").effects().firework().colors()).hasSize(1);
    }

    @Test
    void importsTheFireworkCrazyVouchersSpawns() throws Exception {
        writeVoucher("Burst", """
            voucher:
              item: 'paper'
              commands: [ 'give {player} diamond 1' ]
              options:
                firework:
                  toggle: true
                  colors: 'Red, BLUE, white, teal, '
            """);
        writeCode("Burst-Code", """
            voucher-code:
              code: 'BURST'
              commands: [ 'eco give {player} 5' ]
              options:
                enabled: true
                firework:
                  toggle: true
                  colors: 'Lime'
            """);
        VoucherRegistry registry = new VoucherRegistry();
        MigrationReport result = importer(registry).migrate();

        var firework = importedVoucher("burst").effects().firework();
        assertThat(firework.colors()).containsExactly(Color.RED, Color.BLUE, Color.WHITE, Color.TEAL);
        assertThat(firework.type()).isEqualTo(FireworkEffect.Type.BALL_LARGE);
        assertThat(firework.fade()).isEmpty();
        assertThat(firework.power()).isZero();
        var code = importedCode("burst-code").effects().firework();
        assertThat(code.colors()).containsExactly(Color.LIME);
        assertThat(code.type()).isEqualTo(FireworkEffect.Type.BALL_LARGE);
        assertThat(result.warnings()).noneMatch(line -> line.contains("firework"));
        assertThat(heldLines(result)).isEmpty();
        assertThat(configManager(registry).reload()).isEmpty();
    }

    @Test
    void givesWhiteForEachFireworkColorCrazyVouchersDoesNotName() throws Exception {
        writeVoucher("Odd", """
            voucher:
              item: 'paper'
              commands: [ 'give {player} diamond 1' ]
              options:
                firework:
                  toggle: true
                  colors: 'Pink, #FF0000, Red,Blue, , 255,0,0, aqua'
            """);
        writeVoucher("Spaced", """
            voucher:
              item: 'paper'
              commands: [ 'give {player} diamond 1' ]
              options:
                firework:
                  toggle: true
                  colors: 'Red , Blue'
            """);
        writeCode("Odd-Code", """
            voucher-code:
              code: 'ODD'
              commands: [ 'eco give {player} 5' ]
              options:
                enabled: true
                firework:
                  toggle: true
                  colors: 5
            """);
        VoucherRegistry registry = new VoucherRegistry();
        MigrationReport result = importer(registry).migrate();

        assertThat(importedVoucher("odd").effects().firework().colors())
            .containsExactly(Color.WHITE, Color.WHITE, Color.WHITE, Color.WHITE, Color.WHITE, Color.AQUA);
        assertThat(importedVoucher("spaced").effects().firework().colors()).containsExactly(Color.WHITE, Color.BLUE);
        assertThat(importedCode("odd-code").effects().firework().colors()).containsExactly(Color.WHITE);
        assertThat(result.warnings()).contains(
            "odd: firework colors 'Pink', '#FF0000', 'Red,Blue', '' and '255,0,0' are not color names CrazyVouchers"
                + " reads, so it gives white for each, and so does the import; it splits options.firework.colors only"
                + " at a comma followed by a space",
            "spaced: firework color 'Red ' is not a color name CrazyVouchers reads, so it gives white for it, and so"
                + " does the import",
            "odd-code: firework color '5' is not a color name CrazyVouchers reads, so it gives white for it, and so"
                + " does the import");
        assertThat(heldLines(result)).isEmpty();
        assertThat(configManager(registry).reload()).isEmpty();
    }

    @Test
    void givesOneWhiteFireworkColorForAValueCrazyVouchersReadsAsNoText() throws Exception {
        writeVoucher("Unset", """
            voucher:
              item: 'paper'
              commands: [ 'give {player} diamond 1' ]
              options:
                firework:
                  toggle: true
            """);
        writeVoucher("Blank", """
            voucher:
              item: 'paper'
              commands: [ 'give {player} diamond 1' ]
              options:
                firework:
                  toggle: true
                  colors: ''
            """);
        writeVoucher("Listed", """
            voucher:
              item: 'paper'
              commands: [ 'give {player} diamond 1' ]
              options:
                firework:
                  toggle: true
                  colors: [ 'Red', 'Blue' ]
            """);
        writeVoucher("Sectioned", """
            voucher:
              item: 'paper'
              commands: [ 'give {player} diamond 1' ]
              options:
                firework:
                  toggle: true
                  colors:
                    first: 'Red'
            """);
        writeVoucher("Dated", """
            voucher:
              item: 'paper'
              commands: [ 'give {player} diamond 1' ]
              options:
                firework:
                  toggle: true
                  colors: 2026-12-28
            """);
        VoucherRegistry registry = new VoucherRegistry();
        MigrationReport result = importer(registry).migrate();

        for (String id : List.of("unset", "blank", "listed", "sectioned", "dated")) {
            var firework = importedVoucher(id).effects().firework();
            assertThat(firework.colors()).as(id).containsExactly(Color.WHITE);
            assertThat(firework.type()).as(id).isEqualTo(FireworkEffect.Type.BALL_LARGE);
        }
        String white = ", so CrazyVouchers gives the firework one color, white, and so does the import";
        assertThat(result.warnings()).contains(
            "unset: options.firework.colors is not set" + white,
            "blank: options.firework.colors is empty" + white,
            "listed: options.firework.colors is a list" + white,
            "sectioned: options.firework.colors is a section" + white,
            "dated: options.firework.colors is not a text" + white);
        assertThat(heldLines(result)).isEmpty();
        assertThat(configManager(registry).reload()).isEmpty();
    }

    @Test
    void importsTheColorMinecraftDrawsForFireworkColorsThatLeaveNoPart() throws Exception {
        writeVoucher("Commas", """
            voucher:
              item: 'paper'
              commands: [ 'give {player} diamond 1' ]
              options:
                firework:
                  toggle: true
                  colors: ', , '
            """);
        writeCode("Comma-Code", """
            voucher-code:
              code: 'COMMA'
              commands: [ 'eco give {player} 5' ]
              options:
                enabled: true
                firework:
                  toggle: true
                  colors: ', '
            """);
        VoucherRegistry registry = new VoucherRegistry();
        MigrationReport result = importer(registry).migrate();

        var firework = importedVoucher("commas").effects().firework();
        assertThat(firework.colors()).containsExactly(Color.fromRGB(30, 27, 27));
        assertThat(firework.type()).isEqualTo(FireworkEffect.Type.BALL_LARGE);
        assertThat(firework.fade()).isEmpty();
        assertThat(firework.power()).isZero();
        assertThat(importedCode("comma-code").effects().firework().colors()).containsExactly(Color.fromRGB(30, 27, 27));
        String none = "' leaves no color once CrazyVouchers splits it at each comma followed by a space, so its"
            + " firework bursts in the color Minecraft draws for a firework explosion with no color, 30,27,27, and so"
            + " does the import";
        assertThat(result.warnings().stream().filter(line -> line.startsWith("comma")))
            .containsExactly("commas: options.firework.colors ', , " + none,
                "comma-code: options.firework.colors ', " + none);
        assertThat(heldLines(result)).isEmpty();
        assertThat(configManager(registry).reload()).isEmpty();
    }

    @Test
    void readsOnlyOptionsFireworkAsCrazyVouchersDoes() throws Exception {
        writeVoucher("Plural", """
            voucher:
              item: 'paper'
              commands: [ 'give {player} diamond 1' ]
              options:
                fireworks:
                  toggle: true
                  colors: 'Red'
            """);
        writeVoucher("Both", """
            voucher:
              item: 'paper'
              commands: [ 'give {player} diamond 1' ]
              options:
                firework:
                  toggle: true
                fireworks:
                  colors: 'Red'
            """);
        writeCode("Plural-Code", """
            voucher-code:
              code: 'PLURAL'
              commands: [ 'eco give {player} 5' ]
              options:
                enabled: true
                fireworks:
                  toggle: true
                  colors: 'Red'
            """);
        MigrationReport result = importer(new VoucherRegistry()).migrate();

        assertThat(importedVoucher("plural").effects()).isNull();
        assertThat(importedCode("plural-code").effects()).isNull();
        assertThat(importedVoucher("both").effects().firework().colors()).containsExactly(Color.WHITE);
        String plural = ": options.fireworks is not read by CrazyVouchers, which reads only options.firework; not"
            + " imported";
        assertThat(result.warnings()).contains("plural" + plural, "both" + plural, "plural-code" + plural,
            "both: options.firework.colors is not set, so CrazyVouchers gives the firework one color, white, and so"
                + " does the import");
        assertThat(result.warnings()).noneMatch(line -> line.contains("no equivalent"));
        assertThat(result.warnings()).noneMatch(line -> line.startsWith("plural") && line.contains("one color"));
    }

    @Test
    void importsADisplayTrimOnlyOnAnItemProVouchersTrims() throws Exception {
        String trim = """
              display-trim:
                material: 'quartz'
                pattern: 'sentry'
              commands: [ 'give {player} diamond 1' ]
            """;
        writeVoucher("Paper-Trim", "voucher:\n  item: 'paper'\n" + trim);
        writeVoucher("Horse-Trim", "voucher:\n  item: 'leather_horse_armor'\n" + trim);
        writeVoucher("Wolf-Trim", "voucher:\n  item: 'wolf_armor'\n" + trim);
        writeVoucher("Turtle-Trim", "voucher:\n  item: 'turtle_helmet'\n" + trim);
        writeVoucher("Odd-Trim", "voucher:\n  item: 'not_an_item'\n" + trim);
        writeVoucher("Ticket-Trim", "voucher:\n  item: 'nexo@ticket'\n" + trim);
        writeVoucher("Chair-Trim", "voucher:\n  item: 'craftengine@chair'\n" + trim);
        writeVoucher("Helm-Trim", "voucher:\n  item: 'craftengine@iron_helmet'\n" + trim);
        VoucherRegistry registry = new VoucherRegistry();
        MigrationReport result = importer(registry).migrate();

        var trimmed = new so.alaz.provouchers.voucher.ItemTrim("quartz", "sentry");
        for (String id : List.of("paper-trim", "horse-trim", "odd-trim", "chair-trim")) {
            assertThat(importedVoucher(id).item().trim()).as(id).isNull();
        }
        for (String id : List.of("wolf-trim", "turtle-trim", "ticket-trim", "helm-trim")) {
            assertThat(importedVoucher(id).item().trim()).as(id).isEqualTo(trimmed);
        }
        String only = ": display-trim is not imported, since ProVouchers trims only a helmet, a chestplate, leggings,"
            + " boots or wolf armor";
        String any = ", while CrazyVouchers gives any item a trim whose material and pattern the server has, this ";
        assertThat(result.warnings()).contains(
            "paper-trim" + only + any + "paper included",
            "horse-trim" + only + any + "leather_horse_armor included",
            "odd-trim" + only + any + "stone included",
            "chair-trim" + only + ", and the import writes stone in place of the craftengine item chair, which"
                + " CrazyVouchers gives the trim if the server has that trim material and pattern",
            "ticket-trim: display-trim is set on an item whose kind the import does not know, so if the server has"
                + " that trim material and pattern and that item is not a helmet, a chestplate, leggings, boots or"
                + " wolf armor, CrazyVouchers gives it the trim, which ProVouchers does not");
        assertThat(result.warnings()).noneMatch(line -> (line.startsWith("wolf-trim:")
            || line.startsWith("turtle-trim:") || line.startsWith("helm-trim:")) && line.contains("display-trim"));
        assertThat(heldLines(result)).isEmpty();
        assertThat(configManager(registry).reload()).containsExactly(
            "ticket-trim.yml: item provider 'nexo' is not installed; the item falls back to its material");
    }

    @Test
    void importsAnItemsLineTrimOnlyOnAnItemProVouchersTrims() throws Exception {
        writeVoucher("Lines-Trim", """
            voucher:
              item: 'paper'
              items:
                - 'Item:paper, Trim:sentry!quartz'
                - 'Item:diamond_helmet, Trim:sentry!quartz, Item:paper'
                - 'Item:nexo@ruby, Trim:sentry!quartz'
                - 'Item:golden_boots, Trim:sentry!quartz'
            """);
        VoucherRegistry registry = new VoucherRegistry();
        MigrationReport result = importer(registry).migrate();

        Voucher voucher = importedVoucher("lines-trim");
        var trimmed = new so.alaz.provouchers.voucher.ItemTrim("quartz", "sentry");
        assertThat(voucher.definedItems().get("imported_1").item().trim()).isNull();
        assertThat(voucher.definedItems().get("imported_2").item().trim()).isNull();
        assertThat(voucher.definedItems().get("imported_3").item().trim()).isEqualTo(trimmed);
        assertThat(voucher.definedItems().get("imported_4").item().trim()).isEqualTo(trimmed);
        String only = ": Trim is not imported, since ProVouchers trims only a helmet, a chestplate, leggings, boots"
            + " or wolf armor, while CrazyVouchers gives any item a trim whose material and pattern the server has,"
            + " this paper included";
        assertThat(result.warnings()).contains(
            "lines-trim: items line 1" + only,
            "lines-trim: items line 2" + only,
            "lines-trim: items line 3: Trim is set on an item whose kind the import does not know, so if the server"
                + " has that trim material and pattern and that item is not a helmet, a chestplate, leggings, boots"
                + " or wolf armor, CrazyVouchers gives it the trim, which ProVouchers does not");
        assertThat(result.warnings()).noneMatch(line -> line.startsWith("lines-trim: items line 4"));
        assertThat(heldLines(result)).isEmpty();
        assertThat(configManager(registry).reload()).isEmpty();
    }

    @Test
    void importsAKeyedTrimOnlyOnAnItemProVouchersTrims() throws Exception {
        writeConfig("""
            root:
              use-different-items-layout: true
            """);
        writeVoucher("Keyed-Trim", """
            voucher:
              item: 'paper'
              items:
                sword:
                  material: 'diamond_sword'
                  settings:
                    trim:
                      pattern: 'sentry'
                      material: 'quartz'
                data:
                  material: 'stone'
                  data: 'SGVsbG8='
                  settings:
                    trim:
                      pattern: 'sentry'
                      material: 'quartz'
                boots:
                  material: 'leather_boots'
                  settings:
                    trim:
                      pattern: 'sentry'
                      material: 'quartz'
            """);
        MigrationReport result = importer(new VoucherRegistry()).migrate();

        Voucher voucher = importedVoucher("keyed-trim");
        var trimmed = new so.alaz.provouchers.voucher.ItemTrim("quartz", "sentry");
        assertThat(voucher.definedItems().get("imported_1").item().trim()).isNull();
        assertThat(voucher.definedItems().get("imported_2").item().trim()).isEqualTo(trimmed);
        assertThat(voucher.definedItems().get("imported_3").item().trim()).isEqualTo(trimmed);
        assertThat(result.warnings()).contains(
            "keyed-trim: items entry 'sword': settings.trim is not imported, since ProVouchers trims only a helmet, a"
                + " chestplate, leggings, boots or wolf armor, while CrazyVouchers gives any item a trim whose"
                + " material and pattern the server has, this diamond_sword included",
            "keyed-trim: items entry 'data': settings.trim is set on an item whose kind the import does not know, so"
                + " if the server has that trim material and pattern and that item is not a helmet, a chestplate,"
                + " leggings, boots or wolf armor, CrazyVouchers gives it the trim, which ProVouchers does not");
        assertThat(result.warnings()).noneMatch(line -> line.startsWith("keyed-trim: items entry 'boots'"));
        assertThat(heldLines(result)).isEmpty();
    }

    @Test
    void listsAnUnreadableFileOfTheInactiveLayoutAsInactive() throws Exception {
        Path cv = Files.createDirectories(plugins.resolve("CrazyVouchers"));
        Files.writeString(cv.resolve("vouchers.yml"), "vouchers: [ 'unclosed'\n");
        MigrationReport result = importer(new VoucherRegistry()).migrate();

        assertThat(result.imported()).isEmpty();
        assertThat(result.skipped()).containsExactly("vouchers.yml is inactive, since settings.file-system in"
            + " CrazyVouchers/config.yml is MULTIPLE, so CrazyVouchers loads only the vouchers folder");
    }

    @Test
    void holdsAWhitelistWhoseOnlyEntryIsBlank() throws Exception {
        writeVoucher("Blank-Node", """
            voucher:
              item: 'paper'
              commands: [ 'give {player} apple 1' ]
              options:
                permission:
                  whitelist-permission:
                    toggle: true
                    permissions: ' '
                whitelist-worlds:
                  toggle: true
                  worlds: ''
            """);
        MigrationReport result = importer(new VoucherRegistry()).migrate();

        assertThat(importedVoucher("blank-node").conditionMaps()).isEmpty();
        assertThat(heldLines(result)).containsExactly(
            "held for review: voucher blank-node: options.whitelist-worlds is on, but no world was read from it",
            "held for review: voucher blank-node: options.permission.whitelist-permission is on, but no permission"
                + " was read from it");
    }

    @Test
    void namesBothFilesWhoseNamesBecomeOneId() throws Exception {
        writeVoucher("Rank Up", """
            voucher:
              item: 'paper'
              commands: [ 'lp user {player} parent set vip' ]
            """);
        writeVoucher("rank_up", """
            voucher:
              item: 'paper'
              commands: [ 'lp user {player} parent set mvp' ]
            """);
        MigrationReport result = importer(new VoucherRegistry()).migrate();

        assertThat(result.imported()).containsExactly("voucher rank_up");
        assertThat(importedVoucher("rank_up").rewards().get(0).payload()).isEqualTo("lp user %player% parent set vip");
        assertThat(result.skipped()).containsExactly("voucher rank_up: vouchers/rank_up.yml is not imported, since"
            + " vouchers/Rank Up.yml, read first, also becomes this id (names are lowercased, and each character"
            + " other than a-z, 0-9, _ and - becomes _)");
    }

    @Test
    void listsFilesThatAreEmptyUnreadableOrHaveNoRootSection() throws Exception {
        writeVoucher("Empty", "");
        writeVoucher("Comments", "# nothing but a comment\n");
        writeVoucher("Wrong-Root", """
            voucher-code:
              code: 'WRONG'
            """);
        writeVoucher("Broken", """
            voucher:
              item: [ 'paper'
            """);
        writeCode("Text-Root", "voucher-code: 'just text'\n");
        MigrationReport result = importer(new VoucherRegistry()).migrate();

        assertThat(result.imported()).isEmpty();
        assertThat(result.skipped()).hasSize(5).containsSubsequence(
                "vouchers/Comments.yml: not imported, since it is empty",
                "vouchers/Empty.yml: not imported, since it is empty",
                "vouchers/Wrong-Root.yml: not imported, since it has no voucher: section",
                "codes/Text-Root.yml: not imported, since it has no voucher-code: section")
            .first().asString().startsWith("vouchers/Broken.yml: not imported, since it could not be read as YAML (");
    }

    @Test
    void listsAFileWithASectionOrListThatHoldsItselfAsUnreadable() throws Exception {
        writeVoucher("Loop", """
            voucher:
              item: 'paper'
              loop: &loop
                again: *loop
            """);
        writeVoucher("Loop-Unread", """
            voucher:
              item: 'paper'
              loop: &loop
                '': 1
                again: *loop
            """);
        writeVoucher("Odd", """
            voucher:
              item: 'paper'
              commands: [ 'give {player} diamond 1' ]
              'x.': &odd
                again: *odd
            """);
        writeVoucher("Kit", """
            voucher:
              item: 'paper'
              commands: [ 'give {player} diamond 1' ]
            """);
        writeCode("Amount", """
            voucher-code:
              code: 'LOOP'
              commands: [ 'say hi' ]
              options:
                enabled: true
                limiter:
                  toggle: true
                  amount: &amount [ [ *amount ] ]
            """);
        writeCode("Self", """
            voucher-code:
              code: 'SELF'
              commands: [ 'say hi' ]
              options:
                enabled: true
              extra: &extra [ *extra ]
            """);
        Files.writeString(plugins.resolve("CrazyVouchers/codes.yml"), """
            voucher-codes: &codes
              again: *codes
            """);
        MigrationReport result = importer(new VoucherRegistry()).migrate();

        assertThat(result.imported()).containsExactly("voucher kit");
        String unreadable = ": not imported, since it could not be read as YAML (a value in it other than an empty"
            + " section is used again through an alias)";
        assertThat(result.skipped()).containsExactly("vouchers/Loop-Unread.yml" + unreadable,
            "vouchers/Loop.yml" + unreadable, "vouchers/Odd.yml" + unreadable, "codes/Amount.yml" + unreadable,
            "codes/Self.yml" + unreadable, "codes.yml is inactive, since settings.file-system in"
                + " CrazyVouchers/config.yml is MULTIPLE, so CrazyVouchers loads only the codes folder");
        assertThat(result.warnings()).containsOnlyOnce("CrazyVouchers 6.0.2 reads config.yml and each file of its"
            + " active layout at startup and stops at one it cannot read, so if it cannot read one of"
            + " vouchers/Loop-Unread.yml, vouchers/Loop.yml, vouchers/Odd.yml, codes/Amount.yml and codes/Self.yml"
            + " either, the server disables CrazyVouchers at startup and none of the vouchers and codes imported here"
            + " work in it");
        assertThat(heldLines(result)).isEmpty();
    }

    @Test
    void listsAFileWithAValueUsedAgainOrAMergeKeyAsUnreadable() throws Exception {
        writeVoucher("Base", """
            base: &base
              item: 'paper'
              commands: [ 'give {player} diamond 1' ]
            voucher: *base
            """);
        writeVoucher("Name", """
            voucher:
              item: 'paper'
              name: &name '&bKit'
              lore: [ *name ]
              commands: [ 'give {player} diamond 1' ]
            """);
        writeVoucher("Lore", """
            voucher:
              item: 'paper'
              lore: &lore [ '&7A' ]
              commands: [ 'give {player} diamond 1' ]
              extra: *lore
            """);
        writeVoucher("Merge", """
            voucher:
              <<: { item: 'paper' }
              commands: [ 'give {player} diamond 1' ]
            """);
        StringBuilder many = new StringBuilder("empty: &empty {}\nvoucher:\n  item: 'paper'\n"
            + "  commands: [ 'give {player} diamond 1' ]\n");
        for (int i = 1; i <= 51; i++) {
            many.append("  extra-").append(i).append(": *empty\n");
        }
        writeVoucher("Many", many.toString());
        writeVoucher("Deep", "voucher:\n  item: 'paper'\n  commands: [ 'give {player} diamond 1' ]\n  deep: "
            + "{ a: ".repeat(49) + "1" + " }".repeat(49) + "\n");
        writeVoucher("Alias-Key", """
            name: &name 'kit'
            voucher:
              item: 'paper'
              commands: [ 'give {player} diamond 1' ]
              ? *name
              : 'x'
            """);
        writeVoucher("Held", """
            held: &held { a: {} }
            voucher:
              item: 'paper'
              commands: [ 'give {player} diamond 1' ]
              again: *held
            """);
        writeVoucher("Kit", """
            voucher:
              item: 'paper'
              commands: [ 'give {player} diamond 1' ]
            """);
        writeCode("Empty-List", """
            voucher-code:
              code: 'EMPTY'
              commands: [ 'say hi' ]
              options:
                enabled: true
              none: &none [ ]
              extra: *none
            """);
        MigrationReport result = importer(new VoucherRegistry()).migrate();

        assertThat(result.imported()).containsExactly("voucher kit");
        String unreadable = ": not imported, since it could not be read as YAML (";
        String usedAgain = unreadable + "a value in it other than an empty section is used again through an alias)";
        assertThat(result.skipped()).containsExactly("vouchers/Alias-Key.yml" + usedAgain,
            "vouchers/Base.yml" + usedAgain, "vouchers/Deep.yml" + unreadable + "Nesting Depth exceeded max 50)",
            "vouchers/Held.yml" + usedAgain, "vouchers/Lore.yml" + usedAgain,
            "vouchers/Many.yml" + unreadable + "Number of aliases for non-scalar nodes exceeds the specified max=50)",
            "vouchers/Merge.yml" + unreadable + "it has a << merge key)", "vouchers/Name.yml" + usedAgain,
            "codes/Empty-List.yml" + usedAgain);
        assertThat(result.warnings()).containsOnlyOnce("CrazyVouchers 6.0.2 reads config.yml and each file of its"
            + " active layout at startup and stops at one it cannot read, so if it cannot read one of"
            + " vouchers/Alias-Key.yml, vouchers/Base.yml, vouchers/Deep.yml, vouchers/Held.yml, vouchers/Lore.yml,"
            + " vouchers/Many.yml, vouchers/Merge.yml, vouchers/Name.yml and codes/Empty-List.yml either, the server"
            + " disables CrazyVouchers at startup and none of the vouchers and codes imported here work in it");
        assertThat(heldLines(result)).isEmpty();
    }

    @Test
    void listsAFileWithANullKeyOrAnOmapOrPairsListWithAnEntryAsUnreadable() throws Exception {
        writeVoucher("Tilde", """
            voucher:
              item: 'paper'
              commands: [ 'give {player} diamond 1' ]
              ~: 'note'
            """);
        writeVoucher("Word", """
            voucher:
              item: 'paper'
              commands: [ 'give {player} diamond 1' ]
              settings:
                NULL: 'note'
            """);
        writeVoucher("Blank", """
            voucher:
              item: 'paper'
              commands: [ 'give {player} diamond 1' ]
              ?
              : 'note'
            """);
        writeVoucher("Complex", """
            voucher:
              item: 'paper'
              commands: [ 'give {player} diamond 1' ]
              ? { ~: 'a' }
              : 'x'
            """);
        writeVoucher("Omap", """
            voucher:
              item: 'paper'
              commands: [ 'give {player} diamond 1' ]
              extra: !!omap [ a: 1 ]
            """);
        writeVoucher("Pairs", """
            voucher:
              item: 'paper'
              lore: [ !!pairs [ a: 1 ] ]
              commands: [ 'give {player} diamond 1' ]
            """);
        writeVoucher("Kit", """
            voucher:
              item: 'paper'
              name: '&bKit'
              commands: [ 'give {player} diamond 1' ]
              'null': 'note'
              nULL: 'note'
              extra: !!omap [ ]
              more: !!pairs [ ]
            """);
        writeCode("Null", """
            voucher-code:
              code: 'NULL'
              commands: [ 'say hi' ]
              options:
                enabled: true
              null: 'note'
            """);
        MigrationReport result = importer(new VoucherRegistry()).migrate();

        assertThat(result.imported()).containsExactly("voucher kit");
        String unreadable = ": not imported, since it could not be read as YAML (";
        String nullKey = unreadable + "it has a key that YAML reads as null, such as ~ or null)";
        String pairs = unreadable + "it has a list tagged !!omap or !!pairs that is not empty)";
        assertThat(result.skipped()).containsExactly("vouchers/Blank.yml" + nullKey,
            "vouchers/Complex.yml" + nullKey, "vouchers/Omap.yml" + pairs, "vouchers/Pairs.yml" + pairs,
            "vouchers/Tilde.yml" + nullKey, "vouchers/Word.yml" + nullKey, "codes/Null.yml" + nullKey);
        assertThat(result.warnings()).containsOnlyOnce("CrazyVouchers 6.0.2 reads config.yml and each file of its"
            + " active layout at startup and stops at one it cannot read, so if it cannot read one of"
            + " vouchers/Blank.yml, vouchers/Complex.yml, vouchers/Omap.yml, vouchers/Pairs.yml, vouchers/Tilde.yml,"
            + " vouchers/Word.yml and codes/Null.yml either, the server disables CrazyVouchers at startup and none of"
            + " the vouchers and codes imported here work in it");
        assertThat(heldLines(result)).isEmpty();
        assertThat(importedVoucher("kit").displayName()).isEqualTo("<aqua>Kit");
    }

    @Test
    void listsAFileOfTheSingleLayoutWithANullKeyAsUnreadable() throws Exception {
        writeConfig("""
            settings:
              file-system: SINGLE
            """);
        Path cv = plugins.resolve("CrazyVouchers");
        Files.writeString(cv.resolve("vouchers.yml"), """
            vouchers:
              null:
                item: 'paper'
                commands: [ 'give {player} diamond 1' ]
              kit:
                item: 'paper'
                commands: [ 'give {player} diamond 1' ]
            """);
        Files.writeString(cv.resolve("codes.yml"), """
            voucher-codes:
              Starter-Money:
                code: 'startermoney'
                commands: [ 'eco give {player} 10000' ]
                options:
                  enabled: true
            """);
        MigrationReport result = importer(new VoucherRegistry()).migrate();

        assertThat(result.imported()).containsExactly("code starter-money");
        assertThat(result.skipped()).containsExactly("vouchers.yml: not imported, since it could not be read as YAML"
            + " (it has a key that YAML reads as null, such as ~ or null)");
        assertThat(result.warnings()).containsOnlyOnce("CrazyVouchers 6.0.2 reads config.yml and each file of its"
            + " active layout at startup and stops at one it cannot read, so if it cannot read vouchers.yml either,"
            + " the server disables CrazyVouchers at startup and none of the vouchers and codes imported here work"
            + " in it");
    }

    @Test
    void namesAConfigWithANullKeyAsUnreadable() throws Exception {
        writeConfig("""
            settings:
              file-system: SINGLE
              ~: 'note'
            """);
        writeVoucher("Kit", """
            voucher:
              item: 'paper'
              commands: [ 'give {player} diamond 1' ]
            """);
        MigrationReport result = importer(new VoucherRegistry()).migrate();

        assertThat(result.imported()).containsExactly("voucher kit");
        assertThat(result.warnings().getFirst()).isEqualTo("CrazyVouchers/config.yml could not be read as YAML"
            + " (it has a key that YAML reads as null, such as ~ or null), so the import used its defaults:"
            + " settings.file-system MULTIPLE, and settings.dupe-protection.enabled and root.use-different-items-layout"
            + " off");
        assertThat(result.warnings()).containsOnlyOnce("CrazyVouchers 6.0.2 reads config.yml and each file of its"
            + " active layout at startup and stops at one it cannot read, so if it cannot read config.yml either,"
            + " the server disables CrazyVouchers at startup and none of the vouchers and codes imported here work"
            + " in it");
    }

    @Test
    void listsAFileThatIsNotValidUtf8AsUnreadable() throws Exception {
        writeVoucher("Kit", """
            voucher:
              item: 'paper'
              lore: [ '&7Caf\u00e9' ]
              commands: [ 'give {player} diamond 1' ]
            """);
        Files.write(plugins.resolve("CrazyVouchers/vouchers/Cafe.yml"), """
            voucher:
              item: 'paper'
              lore: [ '&7Caf\u00e9' ]
              commands: [ 'give {player} diamond 1' ]
            """.getBytes(StandardCharsets.ISO_8859_1));
        Path codes = Files.createDirectories(plugins.resolve("CrazyVouchers/codes"));
        Files.write(codes.resolve("Sign.yml"), """
            voucher-code:
              code: 'SIGN'
              commands: [ 'say hi' ]
              options:
                enabled: true
                message: '\u00a7bThanks'
            """.getBytes(StandardCharsets.ISO_8859_1));
        MigrationReport result = importer(new VoucherRegistry()).migrate();

        assertThat(result.imported()).containsExactly("voucher kit");
        String unreadable = ": not imported, since it could not be read as YAML (it is not valid UTF-8)";
        assertThat(result.skipped()).containsExactly("vouchers/Cafe.yml" + unreadable,
            "codes/Sign.yml" + unreadable);
        assertThat(result.warnings()).containsOnlyOnce("CrazyVouchers 6.0.2 reads config.yml and each file of its"
            + " active layout at startup and stops at one it cannot read, so if it cannot read one of"
            + " vouchers/Cafe.yml and codes/Sign.yml either, the server disables CrazyVouchers at startup and none of"
            + " the vouchers and codes imported here work in it");
        assertThat(heldLines(result)).isEmpty();
        assertThat(importedVoucher("kit").lore()).containsExactly("<gray>Caf\u00e9");
    }

    @Test
    void namesAConfigThatIsNotValidUtf8AsUnreadable() throws Exception {
        Path cv = Files.createDirectories(plugins.resolve("CrazyVouchers"));
        Files.write(cv.resolve("config.yml"), """
            settings:
              prefix: '&7Caf\u00e9 '
              file-system: SINGLE
            """.getBytes(StandardCharsets.ISO_8859_1));
        writeVoucher("Kit", """
            voucher:
              item: 'paper'
              commands: [ 'give {player} diamond 1' ]
            """);
        MigrationReport result = importer(new VoucherRegistry()).migrate();

        assertThat(result.imported()).containsExactly("voucher kit");
        assertThat(result.warnings().getFirst()).isEqualTo("CrazyVouchers/config.yml could not be read as YAML"
            + " (it is not valid UTF-8), so the import used its defaults: settings.file-system MULTIPLE, and"
            + " settings.dupe-protection.enabled and root.use-different-items-layout off");
        assertThat(result.warnings()).containsOnlyOnce("CrazyVouchers 6.0.2 reads config.yml and each file of its"
            + " active layout at startup and stops at one it cannot read, so if it cannot read config.yml either,"
            + " the server disables CrazyVouchers at startup and none of the vouchers and codes imported here work"
            + " in it");
    }

    @Test
    void readsAFileThatUsesAgainOnlySectionsWithNoValueButSectionsInThem() throws Exception {
        StringBuilder kit = new StringBuilder("""
            empty: &empty {}
            sections: &sections
              ? {}
              : {}
            voucher:
              item: &item 'paper'
              name: '&bKit'
              commands: [ 'give {player} diamond 1' ]
              again: *sections
              listed: [ *empty ]
            """);
        for (int i = 1; i <= 48; i++) {
            kit.append("  extra-").append(i).append(": *empty\n");
        }
        kit.append("  deep: ").append("{ a: ".repeat(48)).append("1").append(" }".repeat(48)).append('\n');
        writeVoucher("Kit", kit.toString());
        MigrationReport result = importer(new VoucherRegistry()).migrate();

        assertThat(result.imported()).containsExactly("voucher kit");
        assertThat(result.skipped()).isEmpty();
        assertThat(heldLines(result)).isEmpty();
        assertThat(result.warnings()).noneMatch(line -> line.startsWith("CrazyVouchers 6.0.2 reads config.yml"));
        assertThat(importedVoucher("kit").displayName()).isEqualTo("<aqua>Kit");
    }

    @Test
    void namesOnlyTheConfigAsReadAtStartupWhenItCannotBeRead() throws Exception {
        writeConfig("""
            settings: &settings
              file-system: SINGLE
              again: *settings
            """);
        writeVoucher("Kit", """
            voucher:
              item: 'paper'
              commands: [ 'give {player} diamond 1' ]
            """);
        writeVoucher("Broken", """
            voucher:
              item: [ 'paper'
            """);
        Files.writeString(plugins.resolve("CrazyVouchers/vouchers.yml"), """
            vouchers:
              money:
                item: 'paper'
                commands: [ 'eco give {player} 100' ]
            """);
        MigrationReport result = importer(new VoucherRegistry()).migrate();

        assertThat(result.imported()).containsExactly("voucher kit");
        assertThat(result.skipped()).hasSize(2).last().isEqualTo("voucher money: vouchers.yml is not imported, since"
            + " CrazyVouchers/config.yml could not be read, so the import read only the vouchers folder, as for"
            + " MULTIPLE");
        assertThat(result.skipped().getFirst())
            .startsWith("vouchers/Broken.yml: not imported, since it could not be read as YAML (");
        assertThat(result.warnings().getFirst()).isEqualTo("CrazyVouchers/config.yml could not be read as YAML"
            + " (a value in it other than an empty section is used again through an alias), so the import used its"
            + " defaults: settings.file-system MULTIPLE, and settings.dupe-protection.enabled and"
            + " root.use-different-items-layout off");
        assertThat(result.warnings()).containsOnlyOnce("CrazyVouchers 6.0.2 reads config.yml and each file of its"
            + " active layout at startup and stops at one it cannot read, so if it cannot read config.yml either,"
            + " the server disables CrazyVouchers at startup and none of the vouchers and codes imported here work"
            + " in it");
    }

    @Test
    void namesAnUnreadableFileOfTheSingleLayoutAsReadAtStartup() throws Exception {
        writeConfig("""
            settings:
              file-system: SINGLE
            """);
        Path cv = plugins.resolve("CrazyVouchers");
        Files.writeString(cv.resolve("vouchers.yml"), "vouchers: [ 'unclosed'\n");
        Files.writeString(cv.resolve("codes.yml"), """
            voucher-codes:
              Starter-Money:
                code: 'startermoney'
                commands: [ 'eco give {player} 10000' ]
                options:
                  enabled: true
            """);
        writeCode("Broken", "voucher-code: [ 'unclosed'\n");
        MigrationReport result = importer(new VoucherRegistry()).migrate();

        assertThat(result.imported()).containsExactly("code starter-money");
        assertThat(result.skipped()).hasSize(2).last().isEqualTo("code broken: codes/Broken.yml is inactive, since"
            + " settings.file-system in CrazyVouchers/config.yml is SINGLE, so CrazyVouchers loads only codes.yml");
        assertThat(result.skipped().getFirst())
            .startsWith("vouchers.yml: not imported, since it could not be read as YAML (");
        assertThat(result.warnings()).containsOnlyOnce("CrazyVouchers 6.0.2 reads config.yml and each file of its"
            + " active layout at startup and stops at one it cannot read, so if it cannot read vouchers.yml either,"
            + " the server disables CrazyVouchers at startup and none of the vouchers and codes imported here work"
            + " in it");
    }

    @Test
    void holdsADefinitionWithAKeyTheImportCannotRead() throws Exception {
        writeConfig("""
            root:
              use-different-items-layout: true
            """);
        writeVoucher("Brew", """
            voucher:
              item: 'paper'
              items:
                brew:
                  material: 'potion'
                  settings:
                    potions:
                      '':
                        duration: 10
            """);
        writeVoucher("Dotted", """
            voucher:
              item: 'paper'
              commands: [ 'give {player} diamond 1' ]
              items:
                'sword.':
                  material: 'diamond_sword'
                gem:
                  material: 'diamond'
            """);
        writeVoucher("Fine", """
            '': 'outside'
            voucher:
              item: 'paper'
              '':
              commands: [ 'give {player} diamond 1' ]
            """);
        writeCode("Blank-Key", """
            voucher-code:
              code: 'BLANK'
              '': 'text'
              commands: [ 'eco give {player} 5' ]
              options:
                enabled: true
            """);
        Files.writeString(Files.createDirectories(plugins.resolve("CrazyVouchers")).resolve("codes.yml"), """
            voucher-codes:
              old:
                '': 'text'
              '':
                code: 'EMPTY'
            """);
        VoucherRegistry registry = new VoucherRegistry();
        MigrationReport result = importer(registry).migrate();

        assertThat(result.imported()).containsExactly("voucher brew", "voucher dotted", "voucher fine",
            "code blank-key");
        assertThat(result.held()).containsExactly("voucher brew", "voucher dotted", "code blank-key");
        String unread = " is not imported, since the import cannot read a key that is empty or ends in a dot";
        assertThat(heldLines(result)).contains(
            "held for review: voucher brew: the key '' under items.brew.settings.potions" + unread,
            "held for review: voucher dotted: the key 'sword.' under items" + unread,
            "held for review: code blank-key: the key ''" + unread);
        assertThat(heldLines(result)).noneMatch(line -> line.startsWith("held for review: voucher fine"));
        assertThat(heldLines(result).stream().filter(line -> line.contains("cannot read a key"))).hasSize(3);
        assertThat(importedVoucher("dotted").definedItems().values())
            .singleElement().satisfies(item -> assertThat(item.item().material()).isEqualTo("DIAMOND"));
        String inactive = " is inactive, since settings.file-system in CrazyVouchers/config.yml is MULTIPLE, so"
            + " CrazyVouchers loads only the codes folder";
        assertThat(result.skipped()).containsExactly("code old: codes.yml" + inactive, "codes.yml entry ''" + inactive);
        assertThat(result.warnings()).noneMatch(line -> line.contains("no equivalent for ''"));
        assertThat(configManager(registry).reload()).isEmpty();
    }

    @Test
    void readsAConfigWithAKeyTheImportCannotReadAsCrazyVouchersDoes() throws Exception {
        writeConfig("""
            '': 'text'
            settings:
              'odd.': 'text'
              file-system: SINGLE
              dupe-protection:
                enabled: true
            root:
              use-different-items-layout: true
            """);
        Files.writeString(Files.createDirectories(plugins.resolve("CrazyVouchers")).resolve("vouchers.yml"), """
            vouchers:
              '':
                item: 'paper'
                commands: [ 'give {player} diamond 1' ]
              kit:
                item: 'paper'
                items:
                  gem:
                    material: 'diamond'
                    '': 'text'
              plain:
                item: 'paper'
                commands: [ 'give {player} diamond 1' ]
            """);
        writeVoucher("Example", """
            voucher:
              item: 'paper'
              commands: [ 'give {player} diamond 1' ]
            """);
        MigrationReport result = importer(new VoucherRegistry()).migrate();

        assertThat(result.imported()).containsExactly("voucher kit", "voucher plain");
        assertThat(result.skipped()).containsExactly(
            "vouchers.yml entry '': not imported, since the import cannot read a key that is empty or ends in a dot",
            "voucher example: vouchers/Example.yml is inactive, since settings.file-system in"
                + " CrazyVouchers/config.yml is SINGLE, so CrazyVouchers loads only vouchers.yml");
        assertThat(heldLines(result)).containsExactly("held for review: voucher kit: the key '' under items.gem is"
            + " not imported, since the import cannot read a key that is empty or ends in a dot");
        assertThat(importedVoucher("kit").definedItems()).hasSize(1);
        assertThat(importedVoucher("plain").stackable()).isFalse();
        assertThat(result.warnings()).noneMatch(line -> line.startsWith("CrazyVouchers/config.yml"));
    }

    @Test
    void holdsADefinitionWithAKeyMadeOnlyOfDots() throws Exception {
        writeVoucher("Dot", """
            voucher:
              item: 'paper'
              '.': 'text'
              commands: [ 'give {player} diamond 1' ]
            """);
        writeVoucher("Dots", """
            voucher:
              item: 'paper'
              commands: [ 'give {player} diamond 1' ]
              options:
                '..':
                  item: 'stone'
            """);
        Files.writeString(Files.createDirectories(plugins.resolve("CrazyVouchers")).resolve("codes.yml"), """
            voucher-codes:
              '.':
                code: 'DOT'
            """);
        VoucherRegistry registry = new VoucherRegistry();
        MigrationReport result = importer(registry).migrate();

        assertThat(result.imported()).containsExactly("voucher dot", "voucher dots");
        assertThat(result.held()).containsExactly("voucher dot", "voucher dots");
        String unread = " is not imported, since the import cannot read a key that is empty or ends in a dot";
        assertThat(heldLines(result)).contains("held for review: voucher dot: the key '.'" + unread,
            "held for review: voucher dots: the key '..' under options" + unread);
        assertThat(result.skipped()).containsExactly("codes.yml entry '.' is inactive, since settings.file-system in"
            + " CrazyVouchers/config.yml is MULTIPLE, so CrazyVouchers loads only the codes folder");
        assertThat(configManager(registry).reload()).isEmpty();
    }

    @Test
    void skipsASingleFileEntryNamedWithOnlyDots() throws Exception {
        writeConfig("""
            settings:
              file-system: SINGLE
            """);
        Files.writeString(Files.createDirectories(plugins.resolve("CrazyVouchers")).resolve("vouchers.yml"), """
            vouchers:
              '.':
                item: 'paper'
                commands: [ 'give {player} diamond 1' ]
              kit:
                item: 'stone'
                commands: [ 'give {player} diamond 1' ]
            """);
        VoucherRegistry registry = new VoucherRegistry();
        MigrationReport result = importer(registry).migrate();

        assertThat(result.imported()).containsExactly("voucher kit");
        assertThat(result.skipped()).containsExactly("vouchers.yml entry '.': not imported, since the import cannot"
            + " read a key that is empty or ends in a dot");
        assertThat(heldLines(result)).isEmpty();
        assertThat(importedVoucher("kit").item().material()).isEqualTo("STONE");
        assertThat(plugins.resolve("ProVouchers/vouchers").toFile().list()).containsExactly("kit.yml");
        assertThat(configManager(registry).reload()).isEmpty();
    }

    @Test
    void namesTheKeysTheImportCannotReadInAFileWithNoRootSection() throws Exception {
        writeVoucher("Blank-Root", """
            '':
              item: 'paper'
              commands: [ 'give {player} diamond 1' ]
            """);
        writeCode("Dotted-Root", """
            'voucher-code.':
              code: 'DOT'
            '': 'text'
            """);
        MigrationReport result = importer(new VoucherRegistry()).migrate();

        assertThat(result.imported()).isEmpty();
        assertThat(result.skipped()).containsExactly(
            "vouchers/Blank-Root.yml: not imported, since it has no voucher: section; its key '' is not read, since"
                + " the import cannot read a key that is empty or ends in a dot",
            "codes/Dotted-Root.yml: not imported, since it has no voucher-code: section; its keys 'voucher-code.'"
                + " and '' are not read, since the import cannot read a key that is empty or ends in a dot");
    }

    @Test
    void writesStackableFalseWhileCrazyVouchersDupeProtectionIsOn() throws Exception {
        writeConfig("""
            settings:
              dupe-protection:
                enabled: true
            """);
        writeVoucher("Protected", """
            voucher:
              item: 'paper'
              override-anti-dupe: false
              commands: [ 'give {player} diamond 1' ]
            """);
        writeVoucher("Unset", """
            voucher:
              item: 'paper'
              commands: [ 'give {player} diamond 1' ]
            """);
        writeVoucher("Overridden", """
            voucher:
              item: 'paper'
              override-anti-dupe: true
              commands: [ 'give {player} diamond 1' ]
            """);
        MigrationReport result = importer(new VoucherRegistry()).migrate();

        assertThat(importedVoucher("protected").stackable()).isFalse();
        assertThat(importedVoucher("unset").stackable()).isFalse();
        assertThat(importedVoucher("overridden").stackable()).isTrue();
        assertThat(result.warnings()).noneMatch(w -> w.contains("override-anti-dupe"));
    }

    @Test
    void warnsAboutACooldownThatCrazyVouchersChecksOnlyWithTheLimiterOn() throws Exception {
        writeVoucher("Cooldown-Only", """
            voucher:
              item: 'paper'
              commands: [ 'give {player} diamond 1' ]
              cooldown:
                toggle: 'true'
                interval: '60'
            """);
        writeVoucher("Cooldown-Limited", """
            voucher:
              item: 'paper'
              commands: [ 'give {player} diamond 1' ]
              cooldown:
                toggle: true
                interval: 30
              options:
                limiter:
                  toggle: true
                  amount: 5
            """);
        MigrationReport result = importer(new VoucherRegistry()).migrate();

        assertThat(importedVoucher("cooldown-only").cooldownSeconds()).as("a quoted interval").isEqualTo(60);
        assertThat(importedVoucher("cooldown-limited").cooldownSeconds()).isEqualTo(30);
        assertThat(result.warnings()).contains("cooldown-only: CrazyVouchers checks the cooldown only while"
                + " options.limiter is on, which it is not here, so the cooldown of 60 seconds never applied there,"
                + " while ProVouchers applies it to every redeem")
            .noneMatch(w -> w.startsWith("cooldown-limited: CrazyVouchers checks the cooldown"));
    }

    @Test
    void namesEachWhitelistedWorldAsItIsLoaded() throws Exception {
        writeVoucher("Worlds", """
            voucher:
              item: 'paper'
              commands: [ 'give {player} diamond 1' ]
              options:
                whitelist-worlds:
                  toggle: true
                  message: '{prefix}Not in this world.'
                  worlds: [ 'WORLD', 'spawn_hub', 'world', 'Mining' ]
            """);
        MigrationReport result = importer(new VoucherRegistry()).migrate();

        assertThat(importedVoucher("worlds").conditionMaps()).singleElement().satisfies(condition -> assertThat(condition)
            .containsEntry("type", "world").containsEntry("worlds", List.of("world", "Spawn_Hub", "Mining"))
            .containsEntry("deny", "Not in this world."));
        assertThat(result.warnings()).filteredOn(w -> w.startsWith("worlds: world ")).containsExactly(
            "worlds: world 'Mining' in options.whitelist-worlds matches no world loaded on this server, and the world"
                + " condition admits only a world named exactly 'Mining', while CrazyVouchers ignored case, so check"
                + " its spelling");
    }

    @Test
    void reportsWhitelistPermissionMessagesInsteadOfWritingThemAsDenyText() throws Exception {
        writeVoucher("Vip", """
            voucher:
              item: 'paper'
              commands: [ 'kit vip {player}' ]
              options:
                permission:
                  whitelist-permission:
                    toggle: true
                    message: '{prefix}You have {permission}, enjoy.'
                    permissions: [ 'vouchers.use.vip' ]
            """);
        writeVoucher("Vip-Off", """
            voucher:
              item: 'paper'
              commands: [ 'kit vip {player}' ]
              options:
                permission:
                  whitelist-permission:
                    toggle: false
                    message: '{prefix}You have {permission}, enjoy.'
                    permissions: [ 'vouchers.use.vip' ]
            """);
        writeCode("Vip-Code", """
            voucher-code:
              code: 'VIPCODE'
              commands: [ 'eco give {player} 100' ]
              options:
                enabled: true
                permission:
                  whitelist-permission:
                    toggle: true
                    message: '{prefix}You need {permission}.'
                    permissions: [ 'group.vip' ]
            """);
        MigrationReport result = importer(new VoucherRegistry()).migrate();

        assertThat(importedVoucher("vip").conditionMaps()).singleElement().satisfies(condition -> assertThat(condition)
            .containsEntry("permission", "vouchers.use.vip").doesNotContainKey("deny"));
        assertThat(importedVoucher("vip-off").conditionMaps()).isEmpty();
        assertThat(importedCode("vip-code").conditionMaps()).singleElement().satisfies(condition -> assertThat(condition)
            .containsEntry("permission", "group.vip").doesNotContainKey("deny"));
        assertThat(result.warnings()).contains(
                "vip: options.permission.whitelist-permission.message is not imported, since CrazyVouchers shows it"
                    + " to a player who has the permission each time that check passes, while a condition shows its"
                    + " text only to a player it refuses",
                "vip-code: options.permission.whitelist-permission.message is not imported, since CrazyVouchers"
                    + " refuses a code with its own no-permission message and never shows this one")
            .noneMatch(w -> w.startsWith("vip-off:"));
    }

    @Test
    void dropsRequiredPlaceholdersOnACodeAndReportsBlacklistCommands() throws Exception {
        writeCode("Level-Code", """
            voucher-code:
              code: 'LEVELCODE'
              commands: [ 'eco give {player} 100' ]
              options:
                enabled: true
                required-placeholders-message: '{prefix}Not eligible.'
                required-placeholders:
                  one:
                    placeholder: '%player_level%'
                    value: '30'
            """);
        writeVoucher("Blacklisted", """
            voucher:
              item: 'paper'
              commands: [ 'give {player} diamond 1' ]
              options:
                permission:
                  blacklist-permission:
                    toggle: true
                    permissions: [ 'group.staff' ]
                    commands: [ 'say {player} is staff' ]
            """);
        writeVoucher("Blacklist-Off", """
            voucher:
              item: 'paper'
              commands: [ 'give {player} diamond 1' ]
              options:
                permission:
                  whitelist-permission:
                    toggle: true
                    node: 'vouchers.use'
                    commands: [ 'say {player} may redeem' ]
                  blacklist-permission:
                    toggle: false
                    permissions: [ 'group.staff' ]
                    commands: [ 'say {player} is staff' ]
            """);
        MigrationReport result = importer(new VoucherRegistry()).migrate();

        VoucherCode code = importedCode("level-code");
        assertThat(code.enabled()).isTrue();
        assertThat(code.conditionMaps()).isEmpty();
        assertThat(importedVoucher("blacklisted").enabled()).isFalse();
        assertThat(importedVoucher("blacklist-off").enabled()).as("the whitelist runs commands").isFalse();
        assertThat(result.warnings())
            .contains("level-code: options.required-placeholders is not imported, since CrazyVouchers never checks it"
                    + " on a code",
                "blacklisted: no equivalent for 'options.permission.blacklist-permission.commands', not imported")
            .noneMatch(w -> w.startsWith("blacklist-off: no equivalent"))
            .noneMatch(w -> w.contains("no equivalent for 'options.permission.whitelist-permission.commands'"));
    }

    @Test
    void namesEachWrittenMessageWhosePrefixIsRemoved() throws Exception {
        writeVoucher("Gated", """
            voucher:
              item: 'paper'
              commands: [ 'give {player} diamond 1' ]
              options:
                message: [ '{prefix}&aYou opened it.', '&7Enjoy' ]
                whitelist-worlds:
                  toggle: true
                  message: '{prefix}Wrong world.'
                  worlds: [ 'world' ]
                required-placeholders-message: 'Not eligible.'
                required-placeholders:
                  one:
                    placeholder: '%player_level%'
                    value: '30'
                permission:
                  whitelist-permission:
                    toggle: true
                    message: '{prefix}You have it.'
                    node: 'vouchers.use'
            """);
        writeVoucher("Plain", """
            voucher:
              item: 'paper'
              commands: [ 'give {player} diamond 1' ]
              options:
                message: '&aYou opened it.'
                required-placeholders-message: '{prefix}Not eligible.'
            """);
        writeVoucher("Placeholders", """
            voucher:
              item: 'paper'
              commands: [ 'give {player} diamond 1' ]
              options:
                required-placeholders-message: '{prefix}Not eligible.'
                required-placeholders:
                  one:
                    placeholder: '%player_level%'
                    value: '30'
            """);
        writeCode("Gift", """
            voucher-code:
              code: 'GIFT'
              commands: [ 'say hi' ]
              options:
                enabled: true
                message: [ '{prefix}&aCode {arg}!', '&7Enjoy' ]
            """);
        MigrationReport result = importer(new VoucherRegistry()).migrate();

        Voucher gated = importedVoucher("gated");
        assertThat(gated.rewards()).extracting(reward -> reward.payload())
            .contains("<green>You opened it.<newline><gray>Enjoy");
        assertThat(gated.conditionMaps().getFirst()).containsEntry("deny", "Wrong world.");
        String removed = " {prefix}, which CrazyVouchers fills with its prefix, while the import removes it, so the";
        assertThat(result.warnings()).filteredOn(w -> w.contains(removed)).containsExactly(
            "gated: options.message and options.whitelist-worlds.message hold" + removed
                + " messages show without the prefix",
            "placeholders: options.required-placeholders-message holds" + removed + " message shows without the prefix",
            "gift: options.message holds" + removed + " message shows without the prefix");
    }

    @Test
    void readsEachRequiredPlaceholderWhoseKeyHoldsADotAsOneEntry() throws Exception {
        writeVoucher("Gated", """
            voucher:
              item: 'paper'
              commands: [ 'give {player} diamond 1' ]
              options:
                required-placeholders-message: 'Not eligible.'
                required-placeholders:
                  vip.rank:
                    placeholder: '%vault_rank%'
                    value: 'vip'
                  1.5:
                    placeholder: '%player_level%'
                    value: '30'
                  '2':
                    placeholder: '%player_world%'
                    value: 'world'
            """);
        MigrationReport result = importer(new VoucherRegistry()).migrate();

        Voucher voucher = importedVoucher("gated");
        assertThat(voucher.enabled()).isTrue();
        assertThat(voucher.conditionMaps())
            .extracting(c -> c.get("type") + " " + c.get("placeholder") + " " + c.get("operator") + " " + c.get("value")
                + " / " + c.get("deny"))
            .containsExactly("papi %vault_rank% equals vip / Not eligible.",
                "papi %player_level% equals 30 / Not eligible.", "papi %player_world% equals world / Not eligible.");
        assertThat(heldLines(result)).isEmpty();
        assertThat(result.warnings()).noneMatch(w -> w.startsWith("gated:"));
    }

    @Test
    void checksEachRequiredPlaceholderOnlyForTheValueOfItsLastEntry() throws Exception {
        writeVoucher("Gated", """
            voucher:
              item: 'paper'
              commands: [ 'give {player} diamond 1' ]
              options:
                required-placeholders-message: 'Not eligible.'
                required-placeholders:
                  vip.rank:
                    placeholder: '%vault_rank%'
                    value: 'vip'
                  level:
                    placeholder: '%player_level%'
                    value: '30'
                  again:
                    placeholder: '%vault_rank%'
                    value: 'gold'
                  vip.gold:
                    placeholder: '%vault_rank%'
                    value: 'gold'
                  world:
                    placeholder: '%player_world%'
                    value: 'world'
                  world.again:
                    placeholder: '%player_world%'
                    value: 'world'
            """);
        MigrationReport result = importer(new VoucherRegistry()).migrate();

        Voucher voucher = importedVoucher("gated");
        assertThat(voucher.enabled()).isTrue();
        assertThat(voucher.conditionMaps())
            .extracting(c -> c.get("type") + " " + c.get("placeholder") + " " + c.get("operator") + " "
                + c.get("value"))
            .containsExactly("papi %vault_rank% equals gold", "papi %player_level% equals 30",
                "papi %player_world% equals world");
        assertThat(heldLines(result)).isEmpty();
        assertThat(result.warnings()).filteredOn(w -> w.startsWith("gated:")).containsExactly("gated:"
            + " options.required-placeholders entry 'vip.rank' is not imported, since the later entry 'vip.gold' also"
            + " checks %vault_rank%, and CrazyVouchers checks a placeholder only for the value of the last entry that"
            + " names it");
    }

    @Test
    void readsListedItemsAndHoldsKeyedOnesWhileTheKeyedLayoutIsOff() throws Exception {
        writeVoucher("Keyed", """
            voucher:
              item: 'paper'
              commands: [ 'give {player} diamond 1' ]
              items:
                "1":
                  material: 'diamond'
            """);
        writeVoucher("Single-Item", """
            voucher:
              item: 'paper'
              items: 'Item:emerald, Amount:3'
            """);
        writeCode("Keyed-Code", """
            voucher-code:
              code: 'KEYEDCODE'
              commands: [ 'eco give {player} 5' ]
              items:
                "1":
                  material: 'diamond'
              options:
                enabled: true
            """);
        MigrationReport result = importer(new VoucherRegistry()).migrate();

        Voucher keyed = importedVoucher("keyed");
        assertThat(keyed.enabled()).isFalse();
        assertThat(keyed.definedItems()).isEmpty();
        assertThat(importedCode("keyed-code").enabled()).isFalse();
        Voucher single = importedVoucher("single-item");
        assertThat(single.enabled()).isTrue();
        assertThat(single.definedItems().get("imported_1").item().material()).isEqualTo("EMERALD");
        assertThat(single.rewards()).extracting(reward -> reward.payload()).containsExactly("@imported_1 3");
        assertThat(heldLines(result)).containsExactly(
            "held for review: voucher keyed: items is a keyed map while root.use-different-items-layout is off in"
                + " CrazyVouchers/config.yml, so CrazyVouchers fails to load this voucher and no player could redeem"
                + " it there",
            "held for review: code keyed-code: items is a keyed map while root.use-different-items-layout is off in"
                + " CrazyVouchers/config.yml, so CrazyVouchers fails to load this code and no player could redeem it"
                + " there");
        assertThat(result.warnings()).noneMatch(w -> w.startsWith("keyed: items"));
    }

    @Test
    void readsOnlyListedItemsWhileTheKeyedLayoutIsOn() throws Exception {
        writeConfig("""
            root:
              use-different-items-layout: true
            """);
        writeVoucher("Keyed", """
            voucher:
              item: 'paper'
              commands: [ 'give {player} diamond 1' ]
              items:
                "1":
                  material: 'diamond'
            """);
        writeVoucher("Single-Item", """
            voucher:
              item: 'paper'
              commands: [ 'give {player} diamond 1' ]
              items: 'Item:emerald, Amount:3'
            """);
        writeVoucher("Listed", """
            voucher:
              item: 'paper'
              items:
                - 'Item:gold_ingot, Amount:2'
            """);
        MigrationReport result = importer(new VoucherRegistry()).migrate();

        Voucher keyed = importedVoucher("keyed");
        assertThat(keyed.definedItems().get("imported_1").item().material()).isEqualTo("DIAMOND");
        assertThat(keyed.rewards()).extracting(reward -> reward.payload())
            .containsExactly("give %player% diamond 1", "@imported_1");
        assertThat(importedVoucher("single-item").definedItems()).as("CrazyVouchers reads it as a keyed map").isEmpty();
        assertThat(importedVoucher("listed").definedItems().get("imported_1").item().material())
            .isEqualTo("GOLD_INGOT");
        assertThat(heldLines(result)).isEmpty();
        assertThat(result.warnings()).noneMatch(w -> w.startsWith("keyed: ") || w.startsWith("single-item: items"));
    }

    @Test
    void usesTheDefaultsWhenTheConfigCannotBeRead() throws Exception {
        writeConfig("settings: [ 'unclosed'\n");
        writeVoucher("Example", """
            voucher:
              item: 'paper'
              commands: [ 'give {player} diamond 1' ]
            """);
        MigrationReport result = importer(new VoucherRegistry()).migrate();

        assertThat(result.imported()).containsExactly("voucher example");
        assertThat(result.warnings().getFirst()).startsWith("CrazyVouchers/config.yml could not be read as YAML (")
            .endsWith("), so the import used its defaults: settings.file-system MULTIPLE, and"
                + " settings.dupe-protection.enabled and root.use-different-items-layout off");
    }

    @Test
    void readsAnUnknownFileSystemAsMultiple() throws Exception {
        writeConfig("""
            settings:
              file-system: BOTH
            """);
        writeVoucher("Example", """
            voucher:
              item: 'paper'
              commands: [ 'give {player} diamond 1' ]
            """);
        Files.writeString(plugins.resolve("CrazyVouchers/vouchers.yml"), """
            vouchers:
              money:
                item: 'paper'
                commands: [ 'eco give {player} 100' ]
            """);
        MigrationReport result = importer(new VoucherRegistry()).migrate();

        assertThat(result.imported()).containsExactly("voucher example");
        assertThat(result.warnings().getFirst()).isEqualTo("CrazyVouchers/config.yml sets settings.file-system to"
            + " 'BOTH', which is neither SINGLE nor MULTIPLE, so the import read the vouchers and codes folders, as for"
            + " MULTIPLE");
        assertThat(result.skipped()).containsExactly("voucher money: vouchers.yml is not imported, since"
            + " settings.file-system in CrazyVouchers/config.yml is 'BOTH', which is neither SINGLE nor MULTIPLE, so"
            + " the import read only the vouchers folder, as for MULTIPLE");
    }

    @Test
    void endsTheReportWithTheThreeFixedLinesOnce() throws Exception {
        writeVoucher("Kit", """
            voucher:
              item: 'paper'
              commands: [ 'kit starter {player}' ]
              cooldown:
                toggle: true
                interval: 60
            """);
        writeCode("Kit-Code", """
            voucher-code:
              code: 'KITCODE'
              commands: [ 'kit starter {player}' ]
              options:
                enabled: true
                case-sensitive: true
            """);
        MigrationReport result = importer(new VoucherRegistry()).migrate();

        List<String> warnings = result.warnings();
        assertThat(warnings.getFirst()).startsWith("kit: ");
        assertThat(warnings.subList(warnings.size() - 3, warnings.size())).containsExactly(
            "CrazyVouchers use counts, offline deliveries and the voucher items it gave out are not carried over, so"
                + " a code already used up in CrazyVouchers can be redeemed again until you disable it or lower its"
                + " max-uses",
            "crazyvouchers.redeem, which /crazyvouchers redeem needs, is for operators only by default, while"
                + " provouchers.redeem, which /voucher redeem needs, is given to every player by default",
            "CrazyVouchers let operators skip the permission and world checks of vouchers and codes, and let players"
                + " with crazyvouchers.bypass skip those of codes, while ProVouchers checks conditions for every"
                + " player, so test the imported vouchers and codes as a player who is not an operator");
        assertThat(warnings).filteredOn(CrazyVouchersMigrator.CLOSING_LINES::contains).hasSize(3);
        assertThat(importedCode("kit-code").caseSensitive()).isTrue();
    }

    @Test
    void writesEveryPairOfAnEntryWithoutAWeightAndAWeightedEntry() throws Exception {
        writeVoucher("Crate", """
            voucher:
              item: 'chest'
              random-commands:
                "A":
                  weight: 75
                  commands: [ 'give {player} iron_ingot 3' ]
                "B":
                  weight: 25
                  commands:
                    - 'give {player} diamond 1'
                    - 'say {player} found a diamond'
                "C":
                  commands: [ 'eco give {player} 50' ]
                "D":
                  commands: 'give {player} bread 2'
            """);
        MigrationReport result = importer(new VoucherRegistry()).migrate();

        Voucher voucher = importedVoucher("crate");
        assertThat(voucher.enabled()).isTrue();
        assertThat(voucher.rewards()).isEmpty();
        var sets = voucher.randomRewards();
        assertThat(sets).extracting(set -> set.weight()).containsExactly(75.0, 75.0, 25.0, 25.0);
        double total = sets.stream().mapToDouble(set -> set.weight()).sum();
        assertThat(sets).extracting(set -> set.weight() / total).containsExactly(0.375, 0.375, 0.125, 0.125);
        assertThat(sets).extracting(set -> set.rewards().stream().map(reward -> reward.payload()).toList())
            .containsExactly(
                List.of("eco give %player% 50", "give %player% iron_ingot 3"),
                List.of("give %player% bread 2", "give %player% iron_ingot 3"),
                List.of("eco give %player% 50", "give %player% diamond 1", "say %player% found a diamond"),
                List.of("give %player% bread 2", "give %player% diamond 1", "say %player% found a diamond"));
        assertThat(heldLines(result)).isEmpty();
        assertThat(result.warnings()).noneMatch(w -> w.startsWith("crate:"));
    }

    @Test
    void readsACodeWeightOfMinusOneAsNoWeightAndAQuotedWeightAsANumber() throws Exception {
        writeCode("Spin", """
            voucher-code:
              code: 'SPIN'
              options:
                enabled: true
              random-commands:
                "marked":
                  weight: -1
                  commands: [ 'eco give {player} 10' ]
                "plain":
                  commands: [ 'eco give {player} 20' ]
                "small":
                  weight: 10
                  commands: [ 'give {player} emerald 1' ]
                "quoted":
                  weight: '30'
                  commands: [ 'give {player} diamond 1' ]
            """);
        MigrationReport result = importer(new VoucherRegistry()).migrate();

        VoucherCode code = importedCode("spin");
        assertThat(code.enabled()).isTrue();
        assertThat(code.randomRewards()).extracting(set -> set.weight()).containsExactly(10.0, 10.0, 30.0, 30.0);
        assertThat(code.randomRewards())
            .extracting(set -> set.rewards().stream().map(reward -> reward.payload()).toList())
            .containsExactly(
                List.of("eco give %player% 10", "give %player% emerald 1"),
                List.of("eco give %player% 20", "give %player% emerald 1"),
                List.of("eco give %player% 10", "give %player% diamond 1"),
                List.of("eco give %player% 20", "give %player% diamond 1"));
        assertThat(heldLines(result)).isEmpty();
    }

    @Test
    void readsAVoucherWeightOfZeroOrBelowAsNoWeightAndAQuotedWeightAsANumber() throws Exception {
        writeVoucher("Weights", """
            voucher:
              item: 'paper'
              random-commands:
                "zero":
                  weight: 0
                  commands: [ 'give {player} dirt 1' ]
                "negative":
                  weight: -3.5
                  commands: [ 'give {player} stone 1' ]
                "text":
                  weight: 'heavy'
                  commands: [ 'give {player} sand 1' ]
                "quoted":
                  weight: '12.5'
                  commands: [ 'give {player} gold_ingot 1' ]
            """);
        writeVoucher("Quoted-Only", """
            voucher:
              item: 'paper'
              random-commands:
                "1":
                  weight: '70'
                  commands: [ 'eco give {player} 100' ]
                "2":
                  weight: ' 30 '
                  commands: [ 'eco give {player} 1000' ]
            """);
        MigrationReport result = importer(new VoucherRegistry()).migrate();

        Voucher weights = importedVoucher("weights");
        assertThat(weights.enabled()).isTrue();
        assertThat(weights.randomRewards()).extracting(set -> set.weight()).containsExactly(12.5, 12.5, 12.5);
        assertThat(weights.randomRewards()).extracting(set -> set.rewards().getFirst().payload())
            .containsExactly("give %player% dirt 1", "give %player% stone 1", "give %player% sand 1");
        assertThat(weights.randomRewards()).allSatisfy(set -> assertThat(set.rewards().getLast().payload())
            .isEqualTo("give %player% gold_ingot 1"));
        assertThat(importedVoucher("quoted-only").randomRewards()).extracting(set -> set.weight())
            .containsExactly(70.0, 30.0);
        assertThat(heldLines(result)).isEmpty();
    }

    @Test
    void holdsRandomCommandsThatWouldTakeMoreThanAHundredPairs() throws Exception {
        writeVoucher("Hundred", "voucher:\n  item: 'paper'\n  random-commands:\n" + randomEntries(10, 10));
        writeVoucher("Too-Many", "voucher:\n  item: 'paper'\n  commands: [ 'say {player} opened it' ]\n"
            + "  random-commands:\n" + randomEntries(11, 10));
        writeVoucher("Gap-Too-Many", "voucher:\n  item: 'paper'\n  commands: [ 'say {player} opened it' ]\n"
            + "  random-commands:\n" + randomEntries(10, 10) + "    \"gap\":\n      weight: 1\n      commands: []\n");
        MigrationReport result = importer(new VoucherRegistry()).migrate();

        Voucher hundred = importedVoucher("hundred");
        assertThat(hundred.enabled()).isTrue();
        assertThat(hundred.randomRewards()).hasSize(CrazyVouchersMigrator.MAX_PAIRINGS);
        Voucher tooMany = importedVoucher("too-many");
        assertThat(tooMany.enabled()).isFalse();
        assertThat(tooMany.randomRewards()).isEmpty();
        assertThat(tooMany.rewards()).extracting(reward -> reward.payload()).containsExactly("say %player% opened it");
        assertThat(importedVoucher("gap-too-many").randomRewards()).isEmpty();
        assertThat(heldLines(result)).containsExactly(
            "held for review: voucher gap-too-many: random-commands has 10 entries without a weight and 11 with one,"
                + " and CrazyVouchers runs one of each on every redeem, which takes 110 random-rewards sets, one for"
                + " each pair, while the import writes at most 100, so random-commands is not written",
            "held for review: voucher too-many: random-commands has 11 entries without a weight and 10 with one, and"
                + " CrazyVouchers runs one of each on every redeem, which takes 110 random-rewards sets, one for each"
                + " pair, while the import writes at most 100, so random-commands is not written");
    }

    @Test
    void warnsAboutRandomCommandsInTheOlderListForm() throws Exception {
        writeVoucher("Old-List", """
            voucher:
              item: 'paper'
              commands: [ 'give {player} bread 1' ]
              random-commands:
                - 'give {player} diamond 1'
                - 'give {player} emerald 1'
            """);
        MigrationReport result = importer(new VoucherRegistry()).migrate();

        Voucher voucher = importedVoucher("old-list");
        assertThat(voucher.randomRewards()).isEmpty();
        assertThat(voucher.rewards()).extracting(reward -> reward.payload()).containsExactly("give %player% bread 1");
        assertThat(result.warnings()).contains("old-list: random-commands is a list, the older form that"
            + " CrazyVouchers 6.0.2 warns about and never runs, so it is not imported");
        assertThat(heldLines(result)).isEmpty();
    }

    @Test
    void writesRandomAmountsInCommandsWithTheUpperBoundCrazyVouchersExcludes() throws Exception {
        writeVoucher("Amounts", """
            voucher:
              item: 'paper'
              commands:
                - 'give {player} diamond {random}:128-256'
                - 'say {player} rolled {random}:1-3, then {random}:1-3 and {random}:4-6'
                - 'give {player} gold_ingot {random}:5-99999999999'
                - 'give {player} dirt {random}:0-5'
                - 'give {player} stone {random}:9-3'
                - 'give {player} sand {random}:2-2 {random}:1-3'
                - 'give {player} clay {random}: 1-3'
              random-commands:
                "1":
                  weight: 10
                  commands: [ 'give {player} emerald {random}:2-5' ]
                "2":
                  weight: 10
                  commands: [ 'say {player} {random}:7-9 {random}:7-9' ]
              options:
                message: '{prefix}You rolled {random}:1-6.'
            """);
        MigrationReport result = importer(new VoucherRegistry()).migrate();

        Voucher voucher = importedVoucher("amounts");
        assertThat(voucher.enabled()).isTrue();
        assertThat(voucher.rewards()).extracting(reward -> reward.payload()).containsExactly(
            "give %player% diamond %random:128-255%",
            "say %player% rolled %random:1-2:cv1%, then %random:1-2:cv1% and %random:4-5%",
            "give %player% gold_ingot %random:5-9%",
            "give %player% dirt {random}:0-5",
            "give %player% stone {random}:9-3",
            "give %player% sand {random}:2-2 %random:1-2:cv1%",
            "give %player% clay {random}: 1-3",
            "You rolled {random}:1-6.");
        assertThat(voucher.randomRewards()).extracting(set -> set.rewards().getFirst().payload())
            .containsExactly("give %player% emerald %random:2-4%", "say %player% %random:7-8:cv2% %random:7-8:cv2%");
        String kept = "' holds {random}:, which ProVouchers never fills, so it stays as written, as CrazyVouchers"
            + " left it";
        assertThat(result.warnings()).filteredOn(w -> w.contains("{random}:")).containsExactly(
            "amounts: 'command: give %player% dirt {random}:0-5" + kept,
            "amounts: 'command: give %player% stone {random}:9-3" + kept,
            "amounts: 'command: give %player% sand {random}:2-2 %random:1-2:cv1%" + kept,
            "amounts: 'command: give %player% clay {random}: 1-3" + kept,
            "amounts: 'message: You rolled {random}:1-6." + kept);
    }

    @Test
    void givesATokenAfterAStopTheNumberAnEarlierCommandOfTheRedeemDrew() throws Exception {
        writeVoucher("Carried", """
            voucher:
              item: 'paper'
              commands:
                - 'eco give {player} {random}:10-20'
                - 'say {player} got {random}:3-3 {random}:10-20 {random}:30-40'
              random-commands:
                "1":
                  commands: [ 'give {player} gold_ingot {random}:5-8' ]
                "2":
                  commands: [ 'say {player} drew nothing' ]
                "3":
                  weight: 50
                  commands: [ 'say {player} rolled {random}:2-2 {random}:5-8' ]
            """);
        MigrationReport result = importer(new VoucherRegistry()).migrate();

        Voucher voucher = importedVoucher("carried");
        assertThat(voucher.enabled()).isTrue();
        assertThat(voucher.rewards()).extracting(reward -> reward.payload()).containsExactly(
            "eco give %player% %random:10-19:cv1%",
            "say %player% got {random}:3-3 %random:10-19:cv1% {random}:30-40");
        assertThat(voucher.randomRewards()).extracting(set -> set.weight()).containsExactly(50.0, 50.0);
        assertThat(voucher.randomRewards())
            .extracting(set -> set.rewards().stream().map(reward -> reward.payload()).toList())
            .containsExactly(
                List.of("give %player% gold_ingot %random:5-7:cv2%",
                    "say %player% rolled {random}:2-2 %random:5-7:cv2%"),
                List.of("say %player% drew nothing", "say %player% rolled {random}:2-2 {random}:5-8"));
        assertThat(heldLines(result)).isEmpty();
    }

    @Test
    void holdsACommandWhoseRandomAmountStartsWithOneDrawnBeforeIt() throws Exception {
        writeVoucher("Overlap", """
            voucher:
              item: 'paper'
              commands:
                - 'give {player} diamond {random}:1-10'
                - 'eco give {player} {random}:1-100'
            """);
        writeVoucher("Same-Line", """
            voucher:
              item: 'paper'
              commands: [ 'eco give {player} {random}:5-100 {random}:5-10' ]
            """);
        writeVoucher("Tiers", """
            voucher:
              item: 'paper'
              random-commands:
                "small":
                  weight: 80
                  commands: [ 'eco give {player} {random}:100-500' ]
                "big":
                  weight: 20
                  commands: [ 'eco give {player} {random}:100-5000' ]
            """);
        MigrationReport result = importer(new VoucherRegistry()).migrate();

        assertThat(importedVoucher("overlap").enabled()).isFalse();
        assertThat(importedVoucher("overlap").rewards()).extracting(reward -> reward.payload())
            .containsExactly("give %player% diamond %random:1-9%", "eco give %player% %random:1-99%");
        assertThat(importedVoucher("same-line").enabled()).isFalse();
        Voucher tiers = importedVoucher("tiers");
        assertThat(tiers.enabled()).isTrue();
        assertThat(tiers.randomRewards()).extracting(set -> set.rewards().getFirst().payload())
            .containsExactly("eco give %player% %random:100-499%", "eco give %player% %random:100-4999%");
        String drew = ", and CrazyVouchers can fill the start of it with the number it drew for ";
        assertThat(heldLines(result)).containsExactlyInAnyOrder(
            "held for review: voucher overlap: the command 'eco give {player} {random}:1-100' holds {random}:1-100"
                + drew + "{random}:1-10, so the amount can differ from CrazyVouchers",
            "held for review: voucher same-line: the command 'eco give {player} {random}:5-100 {random}:5-10' holds"
                + " {random}:5-100" + drew + "{random}:5-10, so the amount can differ from CrazyVouchers");
    }

    @Test
    void pairsAWeightedEntryWithNoCommandsWithEachEntryWithoutAWeight() throws Exception {
        writeVoucher("Gap-Pairs", """
            voucher:
              item: 'paper'
              random-commands:
                "1":
                  commands: [ 'give {player} bread 1' ]
                "2":
                  commands: [ 'give {player} apple 1' ]
                "3":
                  weight: 70
                  commands: [ 'give {player} diamond 1' ]
                "4":
                  weight: 30
                  commands: []
            """);
        writeVoucher("Only-Gap", """
            voucher:
              item: 'paper'
              random-commands:
                "1":
                  commands: [ 'give {player} bread 1' ]
                "2":
                  commands: [ 'give {player} apple 1' ]
                "3":
                  weight: 30
                  commands: []
            """);
        MigrationReport result = importer(new VoucherRegistry()).migrate();

        Voucher gaps = importedVoucher("gap-pairs");
        assertThat(gaps.enabled()).isTrue();
        assertThat(gaps.randomRewards()).extracting(set -> set.weight()).containsExactly(70.0, 70.0, 30.0, 30.0);
        assertThat(gaps.randomRewards())
            .extracting(set -> set.rewards().stream().map(reward -> reward.payload()).toList())
            .containsExactly(
                List.of("give %player% bread 1", "give %player% diamond 1"),
                List.of("give %player% apple 1", "give %player% diamond 1"),
                List.of("give %player% bread 1"),
                List.of("give %player% apple 1"));
        Voucher onlyGap = importedVoucher("only-gap");
        assertThat(onlyGap.enabled()).isTrue();
        assertThat(onlyGap.randomRewards()).extracting(set -> set.weight()).containsExactly(30.0, 30.0);
        assertThat(onlyGap.randomRewards()).extracting(set -> set.rewards().getFirst().payload())
            .containsExactly("give %player% bread 1", "give %player% apple 1");
        assertThat(heldLines(result)).isEmpty();
    }

    @Test
    void dropsAnEntryWithNoCommandsWithoutAHoldWhenNoOtherEntryOfItsPoolHasCommands() throws Exception {
        writeVoucher("Empty-First", """
            voucher:
              item: 'paper'
              random-commands:
                "a":
                  commands: []
                "b":
                  weight: 10
                  commands: [ 'give {player} diamond 1' ]
            """);
        writeVoucher("Empty-Weighted", """
            voucher:
              item: 'paper'
              random-commands:
                "a":
                  commands: [ 'give {player} bread 1' ]
                "b":
                  weight: 30
                  commands: []
            """);
        writeVoucher("Empty-Beside-Weights", """
            voucher:
              item: 'paper'
              random-commands:
                "1":
                  weight: 60
                  commands: [ 'give {player} iron_ingot 1' ]
                "2":
                  weight: 40
                  commands: [ 'give {player} gold_ingot 1' ]
                "3":
                  commands: []
            """);
        MigrationReport result = importer(new VoucherRegistry()).migrate();

        Voucher emptyFirst = importedVoucher("empty-first");
        assertThat(emptyFirst.enabled()).isTrue();
        assertThat(emptyFirst.rewards()).isEmpty();
        assertThat(emptyFirst.randomRewards()).singleElement().satisfies(set -> {
            assertThat(set.weight()).isEqualTo(10.0);
            assertThat(set.rewards()).extracting(reward -> reward.payload()).containsExactly("give %player% diamond 1");
        });
        Voucher emptyWeighted = importedVoucher("empty-weighted");
        assertThat(emptyWeighted.enabled()).isTrue();
        assertThat(emptyWeighted.rewards()).extracting(reward -> reward.payload())
            .containsExactly("give %player% bread 1");
        assertThat(emptyWeighted.randomRewards()).isEmpty();
        Voucher besideWeights = importedVoucher("empty-beside-weights");
        assertThat(besideWeights.enabled()).isTrue();
        assertThat(besideWeights.randomRewards()).extracting(set -> set.weight()).containsExactly(60.0, 40.0);
        assertThat(heldLines(result)).isEmpty();
    }

    @Test
    void holdsAnEntryWeightedNanAndDrawsOnlyTheLastWeightedEntryWhenTheWeightsAddUpToInfinity() throws Exception {
        writeVoucher("Nan-Weight", """
            voucher:
              item: 'paper'
              random-commands:
                "a":
                  weight: .nan
                  commands: [ 'give {player} diamond 64' ]
                "b":
                  weight: 10
                  commands: [ 'give {player} dirt 1' ]
            """);
        writeCode("Nan-Code", """
            voucher-code:
              code: 'NANCODE'
              options:
                enabled: true
              random-commands:
                "a":
                  weight: 'NaN'
                  commands: [ 'eco give {player} 500' ]
                "b":
                  commands: [ 'eco give {player} 5' ]
                "c":
                  weight: 10
                  commands: [ 'eco give {player} 50' ]
            """);
        writeVoucher("Endless", """
            voucher:
              item: 'paper'
              random-commands:
                "a":
                  weight: .inf
                  commands: [ 'give {player} diamond 64' ]
                "b":
                  weight: 10
                  commands: [ '10 give {player} dirt 1' ]
                "c":
                  weight: 5
                  commands: [ 'give {player} stone 1' ]
                "d":
                  commands: [ 'give {player} bread 1' ]
                "e":
                  weight: -.inf
                  commands: [ 'give {player} apple 1' ]
            """);
        writeCode("Endless-Code", """
            voucher-code:
              code: 'ENDLESS'
              options:
                enabled: true
              random-commands:
                "a":
                  weight: -.inf
                  commands: [ 'eco give {player} 9' ]
                "b":
                  weight: 1.0e+308
                  commands: [ 'eco give {player} 1' ]
                "c":
                  weight: 1.0e+308
                  commands: [ 'eco give {player} 2' ]
            """);
        MigrationReport result = importer(new VoucherRegistry()).migrate();

        Voucher nan = importedVoucher("nan-weight");
        assertThat(nan.enabled()).isFalse();
        assertThat(nan.rewards()).isEmpty();
        assertThat(nan.randomRewards()).singleElement().satisfies(set -> {
            assertThat(set.weight()).isEqualTo(10.0);
            assertThat(set.rewards()).extracting(reward -> reward.payload()).containsExactly("give %player% dirt 1");
        });
        VoucherCode nanCode = importedCode("nan-code");
        assertThat(nanCode.enabled()).isFalse();
        assertThat(nanCode.rewards()).extracting(reward -> reward.payload()).containsExactly("eco give %player% 5");
        assertThat(nanCode.randomRewards()).singleElement().satisfies(set -> assertThat(set.weight()).isEqualTo(10.0));
        Voucher endless = importedVoucher("endless");
        assertThat(endless.enabled()).isTrue();
        assertThat(endless.randomRewards()).extracting(set -> set.weight()).containsExactly(1.0, 1.0);
        assertThat(endless.randomRewards())
            .extracting(set -> set.rewards().stream().map(reward -> reward.payload()).toList())
            .containsExactly(
                List.of("give %player% bread 1", "give %player% stone 1"),
                List.of("give %player% apple 1", "give %player% stone 1"));
        VoucherCode endlessCode = importedCode("endless-code");
        assertThat(endlessCode.enabled()).isFalse();
        assertThat(endlessCode.randomRewards()).singleElement().satisfies(set -> {
            assertThat(set.weight()).isEqualTo(1.0);
            assertThat(set.rewards()).extracting(reward -> reward.payload()).containsExactly("eco give %player% 2");
        });
        String nanReason = ", which is neither above 0 nor 0 or below, so CrazyVouchers never draws it, and it is not"
            + " written";
        assertThat(heldLines(result)).containsExactlyInAnyOrder(
            "held for review: voucher nan-weight: random-commands entry 'a' has weight NaN" + nanReason,
            "held for review: code nan-code: random-commands entry 'a' has weight NaN" + nanReason,
            "held for review: code endless-code: random-commands entry 'a' has weight -Infinity, which CrazyVouchers"
                + " never draws on a code (only -1 marks an entry without a weight), so it is not written");
        String endlessLine = ": the random-commands weights add up to infinity, with which CrazyVouchers draws the last"
            + " weighted entry, 'c', on every redeem and never another weighted entry, so only that entry is imported"
            + " as a weighted entry, with weight 1";
        assertThat(result.warnings()).contains("endless" + endlessLine, "endless-code" + endlessLine)
            .noneMatch(w -> w.startsWith("endless: random-commands entry"));
    }

    @Test
    void holdsNoEmptyWeightedEntryWhenTheWeightsAddUpToInfinity() throws Exception {
        writeVoucher("Endless-Gap", """
            voucher:
              item: 'paper'
              random-commands:
                "a":
                  weight: .inf
                  commands: []
                "b":
                  weight: 5
                  commands: [ 'give {player} stone 1' ]
            """);
        writeVoucher("Endless-Empty-Last", """
            voucher:
              item: 'paper'
              random-commands:
                "a":
                  weight: .inf
                  commands: [ 'give {player} diamond 64' ]
                "b":
                  weight: 5
                  commands: []
                "c":
                  commands: [ 'give {player} bread 1' ]
            """);
        writeVoucher("Endless-Empty-Paired", """
            voucher:
              item: 'paper'
              random-commands:
                "c":
                  commands: [ 'give {player} bread 1' ]
                "d":
                  commands: [ 'give {player} apple 1' ]
                "a":
                  weight: .inf
                  commands: [ 'give {player} diamond 64' ]
                "b":
                  weight: 5
                  commands: []
            """);
        MigrationReport result = importer(new VoucherRegistry()).migrate();

        Voucher gap = importedVoucher("endless-gap");
        assertThat(gap.enabled()).isTrue();
        assertThat(gap.randomRewards()).singleElement().satisfies(set -> {
            assertThat(set.weight()).isEqualTo(1.0);
            assertThat(set.rewards()).extracting(reward -> reward.payload()).containsExactly("give %player% stone 1");
        });
        Voucher emptyLast = importedVoucher("endless-empty-last");
        assertThat(emptyLast.enabled()).isTrue();
        assertThat(emptyLast.rewards()).extracting(reward -> reward.payload()).containsExactly("give %player% bread 1");
        assertThat(emptyLast.randomRewards()).isEmpty();
        Voucher emptyPaired = importedVoucher("endless-empty-paired");
        assertThat(emptyPaired.enabled()).isTrue();
        assertThat(emptyPaired.rewards()).isEmpty();
        assertThat(emptyPaired.randomRewards()).extracting(set -> set.weight()).containsExactly(1.0, 1.0);
        assertThat(emptyPaired.randomRewards())
            .extracting(set -> set.rewards().stream().map(reward -> reward.payload()).toList())
            .containsExactly(List.of("give %player% bread 1"), List.of("give %player% apple 1"));
        assertThat(heldLines(result)).isEmpty();
        String draws = ": the random-commands weights add up to infinity, with which CrazyVouchers draws the last"
            + " weighted entry, '";
        String noCommands = "', on every redeem and never another weighted entry, and that entry has no commands, so"
            + " no command of a weighted entry is imported";
        assertThat(result.warnings()).contains(
            "endless-gap" + draws + "b', on every redeem and never another weighted entry, so only that entry is"
                + " imported as a weighted entry, with weight 1",
            "endless-empty-last" + draws + "b" + noCommands,
            "endless-empty-paired" + draws + "b" + noCommands);
    }

    @Test
    void givesACarriedTokenTheNumberOfItsLatestDrawOnTheRedeemPath() throws Exception {
        writeVoucher("Redrawn", """
            voucher:
              item: 'paper'
              commands:
                - 'eco give {player} {random}:10-20'
                - 'give {player} diamond {random}:10-20'
                - 'say {player} got {random}:2-2 {random}:10-20'
            """);
        writeVoucher("Carried-Into-Set", """
            voucher:
              item: 'paper'
              random-commands:
                "1":
                  commands: [ 'give {player} gold_ingot {random}:5-8' ]
                "2":
                  weight: 50
                  commands: [ 'say {player} rolled {random}:2-2 {random}:5-8' ]
            """);
        MigrationReport result = importer(new VoucherRegistry()).migrate();

        assertThat(importedVoucher("redrawn").rewards()).extracting(reward -> reward.payload()).containsExactly(
            "eco give %player% %random:10-19:cv1%",
            "give %player% diamond %random:10-19:cv2%",
            "say %player% got {random}:2-2 %random:10-19:cv2%");
        Voucher intoSet = importedVoucher("carried-into-set");
        assertThat(intoSet.rewards()).extracting(reward -> reward.payload())
            .containsExactly("give %player% gold_ingot %random:5-7:cv1%");
        assertThat(intoSet.randomRewards()).singleElement().satisfies(set -> assertThat(set.rewards())
            .extracting(reward -> reward.payload())
            .containsExactly("say %player% rolled {random}:2-2 %random:5-7:cv1%"));
        assertThat(heldLines(result)).isEmpty();
    }

    @Test
    void holdsACommandWithARandomAmountThatCrazyVouchersLeavesAsWritten() throws Exception {
        writeVoucher("Curly", """
            voucher:
              item: 'paper'
              commands:
                - 'give {player} diamond {random:1-10}'
                - 'eco give {player} %random:5-50%'
                - 'say {player} {random:1-3} {random:1-3} %random:2-4:x%'
                - 'give {player} emerald {random}:1-3'
            """);
        MigrationReport result = importer(new VoucherRegistry()).migrate();

        Voucher voucher = importedVoucher("curly");
        assertThat(voucher.enabled()).isFalse();
        assertThat(voucher.rewards()).extracting(reward -> reward.payload()).containsExactly(
            "give %player% diamond {random:1-10}",
            "eco give %player% %random:5-50%",
            "say %player% {random:1-3} {random:1-3} %random:2-4:x%",
            "give %player% emerald %random:1-2%");
        String leaves = ", which CrazyVouchers leaves as written, while ProVouchers draws a number for ";
        assertThat(heldLines(result)).containsExactly(
            "held for review: voucher curly: the command 'give {player} diamond {random:1-10}' holds {random:1-10}"
                + leaves + "it",
            "held for review: voucher curly: the command 'eco give {player} %random:5-50%' holds %random:5-50%"
                + leaves + "it",
            "held for review: voucher curly: the command 'say {player} {random:1-3} {random:1-3} %random:2-4:x%'"
                + " holds {random:1-3} and %random:2-4:x%" + leaves + "each");
    }

    @Test
    void holdsACommandWithAPercentPlayerOrOnACodeAPercentArgThatCrazyVouchersLeavesAsWritten() throws Exception {
        writeVoucher("Percent-Player", """
            voucher:
              item: 'paper'
              commands:
                - 'eco give %player% 100'
                - 'say {player} redeemed it'
              random-commands:
                "1":
                  weight: 10
                  commands: [ 'give %player% diamond 1' ]
              options:
                message: '&7Enjoy, %player%.'
            """);
        writeCode("Percent-Arg", """
            voucher-code:
              code: 'SPRING'
              options:
                enabled: true
              commands:
                - 'eco give {player} 5 %arg%'
                - 'say {arg} for %player%'
                - 'give {player} bread {arg}'
            """);
        MigrationReport result = importer(new VoucherRegistry()).migrate();

        Voucher voucher = importedVoucher("percent-player");
        assertThat(voucher.enabled()).isFalse();
        assertThat(voucher.rewards()).extracting(reward -> reward.payload()).containsExactly(
            "eco give %player% 100", "say %player% redeemed it", "<gray>Enjoy, %player%.");
        assertThat(voucher.randomRewards()).singleElement().satisfies(set -> assertThat(set.rewards())
            .extracting(reward -> reward.payload()).containsExactly("give %player% diamond 1"));
        VoucherCode code = importedCode("percent-arg");
        assertThat(code.enabled()).isFalse();
        assertThat(code.rewards()).extracting(reward -> reward.payload()).containsExactly(
            "eco give %player% 5 %arg%", "say SPRING for %player%", "give %player% bread SPRING");
        String player = " holds %player%, which CrazyVouchers leaves as written, while ProVouchers fills it with the"
            + " player's name";
        assertThat(heldLines(result)).containsExactlyInAnyOrder(
            "held for review: voucher percent-player: the command 'eco give %player% 100'" + player,
            "held for review: voucher percent-player: the command 'give %player% diamond 1'" + player,
            "held for review: code percent-arg: the command 'eco give {player} 5 %arg%' holds %arg%, which"
                + " CrazyVouchers leaves as written, while ProVouchers fills it with nothing, since an imported code"
                + " takes no argument",
            "held for review: code percent-arg: the command 'say {arg} for %player%'" + player);
    }

    @Test
    void holdsACommandWithAPlaceholderApiPlaceholderThatProVouchersDoesNotFillInACommand() throws Exception {
        writeVoucher("Papi", """
            voucher:
              item: 'paper'
              commands:
                - 'eco give %player_name% 100'
                - 'say {player} has %vault_eco_balance% and %server_online%'
                - 'say 50% off for {player}'
                - 'give {player} diamond %random:1-3:my_roll%'
                - "say %player%'s_rank is %luckperms_prefix%"
                - 'say %%player_name% and %_rank%'
              options:
                message: '&7Balance: %vault_eco_balance%'
            """);
        MigrationReport result = importer(new VoucherRegistry()).migrate();

        Voucher voucher = importedVoucher("papi");
        assertThat(voucher.enabled()).isFalse();
        assertThat(voucher.rewards()).extracting(reward -> reward.payload()).containsExactly(
            "eco give %player_name% 100", "say %player% has %vault_eco_balance% and %server_online%",
            "say 50% off for %player%", "give %player% diamond %random:1-3:my_roll%",
            "say %player%'s_rank is %luckperms_prefix%", "say %%player_name% and %_rank%",
            "<gray>Balance: %vault_eco_balance%");
        String papi = ", which CrazyVouchers fills through PlaceholderAPI when that is installed, while ProVouchers"
            + " runs a command without PlaceholderAPI, so ";
        assertThat(heldLines(result)).containsExactly(
            "held for review: voucher papi: the command 'eco give %player_name% 100' holds %player_name%" + papi
                + "it stays as written",
            "held for review: voucher papi: the command 'say {player} has %vault_eco_balance% and %server_online%'"
                + " holds %vault_eco_balance% and %server_online%" + papi + "they stay as written",
            "held for review: voucher papi: the command 'give {player} diamond %random:1-3:my_roll%' holds"
                + " %random:1-3:my_roll%, which CrazyVouchers leaves as written, while ProVouchers draws a number"
                + " for it",
            "held for review: voucher papi: the command 'say %player%'s_rank is %luckperms_prefix%' holds %player%,"
                + " which CrazyVouchers leaves as written, while ProVouchers fills it with the player's name",
            "held for review: voucher papi: the command 'say %player%'s_rank is %luckperms_prefix%' holds"
                + " %luckperms_prefix%" + papi + "it stays as written");
        assertThat(result.warnings()).noneMatch(w -> w.contains(" the message '"));
    }

    @Test
    void holdsACodeCommandWhoseArgFormsARandomAmountOnceItIsWrittenAsTheCode() throws Exception {
        writeCode("Hundred", """
            voucher-code:
              code: '100'
              options:
                enabled: true
              commands:
                - 'eco give {player} {random:1-{arg}}'
                - 'eco give {player} %random:1-{arg}%'
                - 'say {player} redeemed {arg}'
                - 'give {player} diamond {random:1-5} {random:1-{arg}}'
            """);
        MigrationReport result = importer(new VoucherRegistry()).migrate();

        VoucherCode code = importedCode("hundred");
        assertThat(code.enabled()).isFalse();
        assertThat(code.rewards()).extracting(reward -> reward.payload()).containsExactly(
            "eco give %player% {random:1-100}", "eco give %player% %random:1-100%", "say %player% redeemed 100",
            "give %player% diamond {random:1-5} {random:1-100}");
        String once = " once {arg} is written as the code, which CrazyVouchers leaves as written, while ProVouchers"
            + " draws a number for it";
        assertThat(heldLines(result)).containsExactly(
            "held for review: code hundred: the command 'eco give {player} {random:1-{arg}}' holds {random:1-100}"
                + once,
            "held for review: code hundred: the command 'eco give {player} %random:1-{arg}%' holds %random:1-100%"
                + once,
            "held for review: code hundred: the command 'give {player} diamond {random:1-5} {random:1-{arg}}' holds"
                + " {random:1-5}, and {random:1-100} once {arg} is written as the code, which CrazyVouchers leaves as"
                + " written, while ProVouchers draws a number for each");
    }

    @Test
    void warnsAboutAMessageThatCrazyVouchersShowsAsWrittenWhileProVouchersFillsIt() throws Exception {
        writeVoucher("Shown", """
            voucher:
              item: 'paper'
              commands: [ 'give {player} diamond 1' ]
              options:
                message: '&aYou won {random:1-10} coins, %player%, and %random:2-4%'
            """);
        writeCode("Shown-Code", """
            voucher-code:
              code: '25'
              commands: [ 'give {player} diamond 1' ]
              options:
                enabled: true
                message: 'You got %random:1-{arg}% for %arg%.'
            """);
        MigrationReport result = importer(new VoucherRegistry()).migrate();

        assertThat(importedVoucher("shown").enabled()).isTrue();
        assertThat(importedVoucher("shown").rewards()).extracting(reward -> reward.payload()).containsExactly(
            "give %player% diamond 1", "<green>You won %random:1-10% coins, %player%, and %random:2-4%");
        assertThat(importedCode("shown-code").enabled()).isTrue();
        assertThat(importedCode("shown-code").rewards()).extracting(reward -> reward.payload()).containsExactly(
            "give %player% diamond 1", "You got %random:1-25% for %arg%.");
        assertThat(heldLines(result)).isEmpty();
        String voucherMessage = "shown: the message '&aYou won {random:1-10} coins, %player%, and %random:2-4%'";
        String codeMessage = "shown-code: the message 'You got %random:1-{arg}% for %arg%.'";
        assertThat(result.warnings()).filteredOn(w -> w.contains(" the message '")).containsExactly(
            voucherMessage + " holds {random:1-10} and %random:2-4%, which CrazyVouchers shows as written, while"
                + " ProVouchers draws a number for each",
            voucherMessage + " holds %player%, which CrazyVouchers shows as written, while ProVouchers fills it with"
                + " the player's name",
            codeMessage + " holds %random:1-25% once {arg} is written as the code, which CrazyVouchers shows as"
                + " written, while ProVouchers draws a number for it",
            codeMessage + " holds %arg%, which CrazyVouchers shows as written, while ProVouchers fills it with"
                + " nothing, since an imported code takes no argument");
    }

    @Test
    void readsARandomCommandsKeyWithADotAsOneEntryAsCrazyVouchersDoes() throws Exception {
        writeVoucher("Dotted", """
            voucher:
              item: 'paper'
              commands: [ 'say hi' ]
              random-commands:
                "1":
                  weight: 50
                  commands: [ 'eco give {player} 100' ]
                tier.gold:
                  weight: 50
                  commands: [ 'eco give {player} 1000' ]
            """);
        writeVoucher("Dotted-First", """
            voucher:
              item: 'paper'
              random-commands:
                tier.gold:
                  weight: 50
                  commands: [ 'eco give {player} 1000' ]
                tier:
                  weight: 50
                  commands: [ 'eco give {player} 100' ]
            """);
        writeVoucher("Dotted-Number", """
            voucher:
              item: 'paper'
              random-commands:
                0.5:
                  weight: 10
                  commands: [ 'eco give {player} 5' ]
                "0":
                  weight: 10
                  commands: [ 'eco give {player} 10' ]
                1.5:
                  weight: 10
                  commands: [ 'eco give {player} 15' ]
            """);
        writeVoucher("Nested", """
            voucher:
              item: 'paper'
              random-commands:
                tier:
                  weight: 50
                  commands: [ 'eco give {player} 100' ]
                  gold:
                    weight: 50
                    commands: [ 'eco give {player} 1000' ]
            """);
        writeVoucher("Dotted-Carried", """
            voucher:
              item: 'paper'
              commands: [ 'eco give {player} {random}:1-10' ]
              random-commands:
                "1":
                  weight: 50
                  commands: [ 'say {player} drew nothing' ]
                tier.gold:
                  weight: 50
                  commands: [ 'say {player} rolled {random}:2-2 {random}:1-10' ]
            """);
        writeCode("Dotted-Code", """
            voucher-code:
              code: 'DOTS'
              options:
                enabled: true
              random-commands:
                tier.gold:
                  weight: 25
                  commands: [ 'eco give {player} 1000' ]
                tier:
                  weight: 75
                  commands: [ 'eco give {player} 100' ]
            """);
        MigrationReport result = importer(new VoucherRegistry()).migrate();

        assertThat(heldLines(result)).isEmpty();
        Voucher dotted = importedVoucher("dotted");
        assertThat(dotted.enabled()).isTrue();
        assertThat(dotted.rewards()).extracting(reward -> reward.payload()).containsExactly("say hi");
        assertThat(dotted.randomRewards()).extracting(set -> set.weight()).containsExactly(50.0, 50.0);
        assertThat(dotted.randomRewards()).extracting(set -> set.rewards().getFirst().payload())
            .containsExactly("eco give %player% 100", "eco give %player% 1000");
        Voucher first = importedVoucher("dotted-first");
        assertThat(first.enabled()).isTrue();
        assertThat(first.randomRewards()).extracting(set -> set.weight()).containsExactly(50.0, 50.0);
        assertThat(first.randomRewards()).extracting(set -> set.rewards().getFirst().payload())
            .containsExactly("eco give %player% 1000", "eco give %player% 100");
        Voucher number = importedVoucher("dotted-number");
        assertThat(number.enabled()).isTrue();
        assertThat(number.randomRewards()).extracting(set -> set.rewards().getFirst().payload())
            .containsExactly("eco give %player% 5", "eco give %player% 10", "eco give %player% 15");
        Voucher nested = importedVoucher("nested");
        assertThat(nested.enabled()).isTrue();
        assertThat(nested.randomRewards()).singleElement().satisfies(set -> {
            assertThat(set.weight()).isEqualTo(50.0);
            assertThat(set.rewards()).extracting(reward -> reward.payload())
                .containsExactly("eco give %player% 100");
        });
        Voucher carried = importedVoucher("dotted-carried");
        assertThat(carried.enabled()).isTrue();
        assertThat(carried.rewards()).extracting(reward -> reward.payload())
            .containsExactly("eco give %player% %random:1-9:cv1%");
        assertThat(carried.randomRewards()).extracting(set -> set.weight()).containsExactly(50.0, 50.0);
        assertThat(carried.randomRewards()).extracting(set -> set.rewards().getFirst().payload())
            .containsExactly("say %player% drew nothing", "say %player% rolled {random}:2-2 %random:1-9:cv1%");
        VoucherCode code = importedCode("dotted-code");
        assertThat(code.enabled()).isTrue();
        assertThat(code.randomRewards()).extracting(set -> set.weight()).containsExactly(25.0, 75.0);
        assertThat(code.randomRewards()).extracting(set -> set.rewards().getFirst().payload())
            .containsExactly("eco give %player% 1000", "eco give %player% 100");
    }

    @Test
    void readsARandomCommandsKeyWithADotInVouchersYmlAndCodesYmlAsOneEntry() throws Exception {
        writeConfig("""
            settings:
              file-system: SINGLE
            """);
        Path cv = plugins.resolve("CrazyVouchers");
        Files.writeString(cv.resolve("vouchers.yml"), """
            vouchers:
              Tiered:
                item: 'paper'
                random-commands:
                  tier.gold:
                    weight: 25
                    commands: [ 'eco give {player} 1000' ]
                  tier:
                    weight: 75
                    commands: [ 'eco give {player} 100' ]
            """);
        Files.writeString(cv.resolve("codes.yml"), """
            voucher-codes:
              Dots:
                code: 'DOTS'
                options:
                  enabled: true
                random-commands:
                  tier.gold:
                    weight: 40
                    commands: [ 'eco give {player} 500' ]
                  tier:
                    weight: 60
                    commands: [ 'eco give {player} 50' ]
            """);
        MigrationReport result = importer(new VoucherRegistry()).migrate();

        assertThat(result.imported()).containsExactly("voucher tiered", "code dots");
        assertThat(result.skipped()).isEmpty();
        assertThat(heldLines(result)).isEmpty();
        Voucher voucher = importedVoucher("tiered");
        assertThat(voucher.enabled()).isTrue();
        assertThat(voucher.randomRewards()).extracting(set -> set.weight()).containsExactly(25.0, 75.0);
        assertThat(voucher.randomRewards()).extracting(set -> set.rewards().getFirst().payload())
            .containsExactly("eco give %player% 1000", "eco give %player% 100");
        VoucherCode code = importedCode("dots");
        assertThat(code.enabled()).isTrue();
        assertThat(code.randomRewards()).extracting(set -> set.weight()).containsExactly(40.0, 60.0);
        assertThat(code.randomRewards()).extracting(set -> set.rewards().getFirst().payload())
            .containsExactly("eco give %player% 500", "eco give %player% 50");
    }

    @Test
    void leavesNoRandomTextInTheExampleVoucherAndTheStarterMoneyCode() throws Exception {
        String randomCommands = """
              random-commands:
                "1":
                  weight: 45.0
                  commands: [ "give {player} gold_ingot {random}:1-5" ]
                "2":
                  weight: 25.0
                  commands: [ "give {player} iron_ingot {random}:5-10" ]
                "3":
                  weight: 15.0
                  commands: [ "give {player} emerald {random}:16-32" ]
                "4":
                  weight: 10.0
                  commands: [ "give {player} lapis_lazuli {random}:32-64" ]
                "5":
                  weight: 5.0
                  commands: [ "give {player} netherite_scrap {random}:64-128" ]
                "6":
                  commands: [ "give {player} diamond {random}:128-256" ]
            """;
        writeVoucher("Example", """
            voucher:
              item: 'diamond_helmet'
              name: '<red>Trim Example'
              commands:
                - 'msg {player} wow you claimed a voucher.'
            """ + randomCommands + """
              options:
                message: '<gray>Congratulations, you gave yourself fancy trims'
            """);
        writeCode("Starter-Money", """
            voucher-code:
              code: 'startermoney'
              commands:
                - 'eco give {player} 10000'
            """ + randomCommands + """
              options:
                case-sensitive: false
                enabled: true
                message: '{prefix}<gray>You have been given $10,000.'
            """);
        MigrationReport result = importer(new VoucherRegistry()).migrate();

        assertThat(Files.readString(importedFile("vouchers/example").toPath())).doesNotContain("{random}");
        assertThat(Files.readString(importedFile("codes/starter-money").toPath())).doesNotContain("{random}");
        List<String> weighted = List.of("give %player% gold_ingot %random:1-4%",
            "give %player% iron_ingot %random:5-9%", "give %player% emerald %random:16-31%",
            "give %player% lapis_lazuli %random:32-63%", "give %player% netherite_scrap %random:64-127%");
        Voucher voucher = importedVoucher("example");
        assertThat(voucher.rewards()).extracting(reward -> reward.payload())
            .contains("give %player% diamond %random:128-255%");
        assertThat(voucher.randomRewards()).extracting(set -> set.weight())
            .containsExactly(45.0, 25.0, 15.0, 10.0, 5.0);
        assertThat(voucher.randomRewards()).extracting(set -> set.rewards().getFirst().payload())
            .containsExactlyElementsOf(weighted);
        VoucherCode code = importedCode("starter-money");
        assertThat(code.rewards()).extracting(reward -> reward.payload())
            .containsExactly("eco give %player% 10000", "<gray>You have been given $10,000.",
                "give %player% diamond %random:128-255%");
        assertThat(code.randomRewards()).extracting(set -> set.rewards().getFirst().payload())
            .containsExactlyElementsOf(weighted);
        assertThat(result.warnings()).noneMatch(w -> w.contains("{random}"));
    }

    @Test
    void holdsEachCommandAndWarnsAboutEachOtherLineWithATokenProVouchersDoesNotFill() throws Exception {
        writeVoucher("Tokens", """
            voucher:
              item: 'paper'
              lore:
                - '&7Found in {world}'
              commands:
                - 'say {player} is in {world}'
                - 'tp {player} {x} {y} {z}'
                - 'msg {player} {prefix}Enjoy.'
                - 'say {player} used {permission}'
                - 'give {player} diamond 1'
              options:
                message: '{prefix}You used {permission} in {world}.'
                two-factor:
                  toggle: true
                  message: '{prefix}Click again in {world}.'
            """);
        writeVoucher("Gated-Tokens", """
            voucher:
              item: 'paper'
              commands:
                - 'say {player} passed with {permission}'
              options:
                permission:
                  whitelist-permission:
                    toggle: true
                    permissions: [ 'vouchers.vip' ]
            """);
        writeVoucher("Both-Lists", """
            voucher:
              item: 'paper'
              commands:
                - 'say {player} used {permission}'
              options:
                permission:
                  whitelist-permission:
                    toggle: true
                    permissions: [ 'vouchers.vip' ]
                  blacklist-permission:
                    toggle: true
                    permissions: [ 'vouchers.banned' ]
            """);
        writeCode("Code-Tokens", """
            voucher-code:
              code: 'TOKENS'
              commands:
                - 'say {player} used {permission}'
                - 'tp {player} {x} {y} {z}'
              options:
                enabled: true
                permission:
                  whitelist-permission:
                    toggle: true
                    permissions: [ 'vouchers.code' ]
            """);
        MigrationReport result = importer(new VoucherRegistry()).migrate();

        String fill = ", which ProVouchers does not fill, so ";
        assertThat(result.warnings()).filteredOn(w -> w.contains(fill)).containsExactly(
            "both-lists: 'command: say %player% used {permission}' holds {permission}" + fill
                + "it stays as written",
            "tokens: '<gray>Found in {world}' holds {world}" + fill + "it stays as written",
            "tokens: '{prefix}Click again in {world}.' holds {world}" + fill + "it stays as written",
            "tokens: 'command: say %player% used {permission}' holds {permission}" + fill + "it stays as written",
            "tokens: 'message: You used {permission} in {world}.' holds {world} and {permission}" + fill
                + "they stay as written",
            "code-tokens: 'command: say %player% used {permission}' holds {permission}" + fill
                + "it stays as written");
        String runs = ", which CrazyVouchers fills when it runs the command, while ProVouchers does not fill ";
        assertThat(heldLines(result)).containsExactlyInAnyOrder(
            "held for review: voucher tokens: the command 'say {player} is in {world}' holds {world}" + runs + "it",
            "held for review: voucher tokens: the command 'tp {player} {x} {y} {z}' holds {x}, {y} and {z}" + runs
                + "them",
            "held for review: voucher tokens: the command 'msg {player} {prefix}Enjoy.' holds {prefix}" + runs + "it",
            "held for review: voucher gated-tokens: the command 'say {player} passed with {permission}' holds"
                + " {permission}, which CrazyVouchers fills with the permission that let a player who is not an"
                + " operator through options.permission.whitelist-permission, while ProVouchers does not fill it",
            "held for review: code code-tokens: the command 'tp {player} {x} {y} {z}' holds {x}, {y} and {z}" + runs
                + "them",
            "held for review: voucher both-lists: options.permission.whitelist-permission and blacklist-permission"
                + " are both on, so CrazyVouchers checks the blacklist permissions as the whitelist and refuses every"
                + " player who is not an operator");
        assertThat(importedVoucher("tokens").enabled()).isFalse();
        assertThat(importedVoucher("gated-tokens").enabled()).isFalse();
        assertThat(importedCode("code-tokens").enabled()).isFalse();
        assertThat(importedVoucher("gated-tokens").rewards()).extracting(reward -> reward.payload())
            .containsExactly("say %player% passed with {permission}");
    }

    @Test
    void holdsAPermissionCommandOnlyWhenTheWhitelistListsAPermissionThatIsNotBlank() throws Exception {
        writeVoucher("Empty-Gate", """
            voucher:
              item: 'paper'
              commands:
                - 'say {player} passed with {permission}'
              options:
                permission:
                  whitelist-permission:
                    toggle: true
                    permissions: []
            """);
        writeVoucher("Blank-Gate", """
            voucher:
              item: 'paper'
              commands:
                - 'say {player} passed with {permission}'
              options:
                permission:
                  whitelist-permission:
                    toggle: true
                    permissions: [ ' ' ]
                    node: ''
            """);
        writeVoucher("Node-Gate", """
            voucher:
              item: 'paper'
              commands:
                - 'say {player} passed with {permission}'
              options:
                permission:
                  whitelist-permission:
                    toggle: true
                    node: 'vouchers.vip'
            """);
        MigrationReport result = importer(new VoucherRegistry()).migrate();

        String nothingRead = ": options.permission.whitelist-permission is on, but no permission was read from it";
        assertThat(heldLines(result)).containsExactlyInAnyOrder(
            "held for review: voucher empty-gate" + nothingRead,
            "held for review: voucher blank-gate" + nothingRead,
            "held for review: voucher node-gate: the command 'say {player} passed with {permission}' holds"
                + " {permission}, which CrazyVouchers fills with the permission that let a player who is not an"
                + " operator through options.permission.whitelist-permission, while ProVouchers does not fill it");
        String fill = ": 'command: say %player% passed with {permission}' holds {permission}, which ProVouchers does"
            + " not fill, so it stays as written";
        assertThat(result.warnings()).filteredOn(w -> w.contains(" holds {permission}, which ProVouchers"))
            .containsExactlyInAnyOrder("empty-gate" + fill, "blank-gate" + fill);
        assertThat(importedVoucher("node-gate").conditionMaps()).singleElement()
            .satisfies(condition -> assertThat(condition).containsEntry("permission", "vouchers.vip"));
    }

    @Test
    void fillsArgInTheRewardAndMessageLinesOfACodeWithItsCode() throws Exception {
        writeCode("Spring", """
            voucher-code:
              code: 'SPRING25'
              commands:
                - 'lp user {player} permission set event.{arg}'
              random-commands:
                "1":
                  weight: 10
                  commands: [ 'say {player} redeemed {arg}' ]
                "2":
                  weight: 20
                  commands: [ 'eco give {player} 25' ]
              options:
                enabled: true
                message: '{prefix}<green>{arg} redeemed.'
                permission:
                  whitelist-permission:
                    toggle: true
                    permissions: [ 'vouchers.code.{arg}' ]
            """);
        VoucherRegistry registry = new VoucherRegistry();
        MigrationReport result = importer(registry).migrate();

        VoucherCode code = importedCode("spring");
        assertThat(code.enabled()).isTrue();
        assertThat(code.hasArgument()).isFalse();
        assertThat(code.rewards()).extracting(reward -> reward.payload()).containsExactly(
            "lp user %player% permission set event.SPRING25", "<green>SPRING25 redeemed.");
        assertThat(code.randomRewards()).extracting(set -> set.rewards().getFirst().payload())
            .containsExactly("say %player% redeemed SPRING25", "eco give %player% 25");
        assertThat(code.conditionMaps()).singleElement().satisfies(condition -> assertThat(condition)
            .containsEntry("type", "permission").containsEntry("permission", "vouchers.code.{arg}"));
        assertThat(heldLines(result)).isEmpty();
        assertThat(configManager(registry).reload()).isEmpty();
    }

    @Test
    void insertsTheCodeAsWrittenWhereItFillsArg() throws Exception {
        writeCode("Lab", """
            voucher-code:
              code: 'R&D'
              commands:
                - 'say {arg} &aready'
                - 'lp user {player} parent add &{arg}'
              options:
                enabled: true
                message: '{prefix}&a{arg} redeemed.'
            """);
        MigrationReport result = importer(new VoucherRegistry()).migrate();

        VoucherCode code = importedCode("lab");
        assertThat(code.code()).isEqualTo("R&D");
        assertThat(code.rewards()).extracting(reward -> reward.payload()).containsExactly(
            "say R&D &aready", "lp user %player% parent add &R&D", "<green>R&D redeemed.");
        assertThat(heldLines(result)).isEmpty();
    }

    @Test
    void keepsTheColorCodesOfACommandAsWritten() throws Exception {
        writeVoucher("Vip-Tag", """
            voucher:
              item: 'paper'
              commands:
                - 'lp user {player} meta setprefix "&a[VIP] "'
              random-commands:
                "1":
                  weight: 10
                  commands: [ 'broadcast &6{player} &ropened a &#FFAA00crate' ]
              chance-commands:
                - '50 say §cluck'
              options:
                message: '&aYou are a VIP now.'
            """);
        MigrationReport result = importer(new VoucherRegistry()).migrate();

        Voucher voucher = importedVoucher("vip-tag");
        assertThat(voucher.rewards()).extracting(reward -> reward.payload()).containsExactly(
            "lp user %player% meta setprefix \"&a[VIP] \"", "<green>You are a VIP now.");
        assertThat(voucher.randomRewards()).extracting(set -> set.rewards().getFirst().payload())
            .containsExactly("say §cluck", "broadcast &6%player% &ropened a &#FFAA00crate");
        assertThat(heldLines(result)).containsExactly("held for review: voucher vip-tag: chance-commands are"
            + " converted to random-rewards, but CrazyVouchers 6.0.2 never runs them, though earlier versions did");
    }

    @Test
    void importsTheItemsOfACodeAsItemRewards() throws Exception {
        writeCode("Diamond-Gift", """
            voucher-code:
              code: 'DIAMONDGIFT'
              items:
                - 'Item:diamond, Name:&bA gift, Amount:1'
              options:
                enabled: true
            """);
        VoucherRegistry registry = new VoucherRegistry();
        MigrationReport result = importer(registry).migrate();

        VoucherCode code = importedCode("diamond-gift");
        assertThat(code.enabled()).isTrue();
        assertThat(code.rewards()).extracting(reward -> reward.payload()).containsExactly("@imported_1 1");
        assertThat(code.definedItems().get("imported_1").item().material()).isEqualTo("DIAMOND");
        assertThat(code.definedItems().get("imported_1").displayName()).isEqualTo("<aqua>A gift");
        assertThat(heldLines(result)).isEmpty();
        assertThat(result.warnings()).noneMatch(w -> w.startsWith("diamond-gift:"));
        assertThat(configManager(registry).reload()).isEmpty();
        assertThat(registry.findCode("DIAMONDGIFT")).isNotNull().satisfies(loaded -> assertThat(loaded.rewards())
            .extracting(reward -> reward.payload()).containsExactly("@imported_1 1"));
    }

    @Test
    void joinsTheLinesOfAMessageWrittenAsAList() throws Exception {
        writeVoucher("Notice", """
            voucher:
              item: 'paper'
              commands: [ 'give {player} diamond 1' ]
              options:
                message:
                  - '{prefix}&aYou opened the voucher.'
                  - '&7Enjoy the diamond.'
                whitelist-worlds:
                  toggle: true
                  message:
                    - '{prefix}&cNot here.'
                    - '&7Try the overworld.'
                  worlds: [ 'world' ]
            """);
        writeCode("Notice-Code", """
            voucher-code:
              code: 'NOTICE'
              commands: [ 'eco give {player} 5' ]
              options:
                enabled: true
                message: [ 'Line one', 'Line two' ]
            """);
        writeCode("Blank-Message", """
            voucher-code:
              code: 'BLANKMESSAGE'
              commands: [ 'eco give {player} 5' ]
              options:
                enabled: true
                message: [ '{prefix}', ' ' ]
            """);
        MigrationReport result = importer(new VoucherRegistry()).migrate();

        Voucher voucher = importedVoucher("notice");
        assertThat(voucher.rewards()).extracting(reward -> reward.payload()).containsExactly(
            "give %player% diamond 1", "<green>You opened the voucher.<newline><gray>Enjoy the diamond.");
        assertThat(voucher.conditionMaps()).singleElement().satisfies(condition -> assertThat(condition)
            .containsEntry("deny", "<red>Not here.<newline><gray>Try the overworld."));
        assertThat(importedCode("notice-code").rewards()).extracting(reward -> reward.payload())
            .containsExactly("eco give %player% 5", "Line one<newline>Line two");
        assertThat(importedCode("blank-message").rewards()).extracting(reward -> reward.payload())
            .containsExactly("eco give %player% 5");
        assertThat(heldLines(result)).isEmpty();
    }

    @Test
    void importsAKeyedItemsMapWhileTheKeyedLayoutIsOn() throws Exception {
        writeConfig("""
            root:
              use-different-items-layout: true
            """);
        writeVoucher("Diamonds", """
            voucher:
              item: 'paper'
              items:
                "1":
                  material: 'diamond'
                  amount: 3
                "2":
                  material: 'diamond_sword'
                  name: '&bShiny'
                  lore: [ '&7One', '&7Two' ]
                  amount: '2'
                  enchantments:
                    sharpness: 5
                    unbreaking:
                      unbreaking: 2
                  custom-model-data: 7
                  hide-tool-tip: true
                  unbreakable-item: 'true'
                  settings:
                    glowing: 'add_glow'
                    damage: 10
                    trim:
                      pattern: 'sentry'
                      material: 'quartz'
                "3":
                  material: 'leather_chestplate'
                  hide-tooltip-advanced: [ 'dyed_color' ]
                  item-model:
                    namespace: 'mypack'
                    key: 'coat'
                  custom-model-data: 4
                  settings:
                    rgb: '10,20,30'
                  is-fancy: true
                "4":
                  material: 'white_banner'
                  settings:
                    patterns:
                      stripe_top: 'red'
            """);
        writeCode("Diamond-Code", """
            voucher-code:
              code: 'DIAMONDS'
              items:
                "1":
                  material: 'diamond'
                  amount: 3
              options:
                enabled: true
            """);
        VoucherRegistry registry = new VoucherRegistry();
        MigrationReport result = importer(registry).migrate();

        Voucher voucher = importedVoucher("diamonds");
        assertThat(voucher.enabled()).isTrue();
        assertThat(voucher.rewards()).extracting(reward -> reward.payload())
            .containsExactly("@imported_1 3", "@imported_2 2", "@imported_3", "@imported_4");
        assertThat(voucher.definedItems().get("imported_1").item().material()).isEqualTo("DIAMOND");
        var sword = voucher.definedItems().get("imported_2");
        assertThat(sword.displayName()).isEqualTo("<aqua>Shiny");
        assertThat(sword.lore()).containsExactly("<gray>One", "<gray>Two");
        assertThat(sword.item().enchantments()).containsOnly(Map.entry("sharpness", 1), Map.entry("unbreaking", 2));
        assertThat(sword.item().customModelData()).isEqualTo(7);
        assertThat(sword.item().hideTooltip()).isTrue();
        assertThat(sword.item().unbreakable()).isTrue();
        assertThat(sword.item().glow()).isTrue();
        assertThat(sword.item().damage()).isEqualTo(10);
        assertThat(sword.item().trim()).as("ProVouchers trims no sword").isNull();
        var coat = voucher.definedItems().get("imported_3").item();
        assertThat(coat.itemModel()).isEqualTo("mypack:coat");
        assertThat(coat.customModelData()).as("the item model replaces it").isNull();
        assertThat(coat.color()).isEqualTo("10,20,30");
        assertThat(result.warnings()).contains(
            "diamonds: items entry '2': enchantment sharpness gets level 1, not 5, since CrazyVouchers 6.0.2 reads a"
                + " level only under a key of the enchantment's own name, such as sharpness: {sharpness: 5}",
            "diamonds: items entry '2': settings.trim is not imported, since ProVouchers trims only a helmet, a"
                + " chestplate, leggings, boots or wolf armor, while CrazyVouchers gives any item a trim whose"
                + " material and pattern the server has, this diamond_sword included",
            "diamonds: items entry '3': hide-tooltip-advanced is not imported, since ProVouchers hides the whole"
                + " tooltip or none of it",
            "diamonds: items entry '3': no equivalent for 'is-fancy', not imported",
            "diamonds: items entry '4': settings.patterns is not imported, since ProVouchers cannot give a reward item"
                + " banner patterns");
        assertThat(voucher.definedItems().get("imported_4").item().material()).isEqualTo("WHITE_BANNER");
        assertThat(result.warnings()).noneMatch(w -> w.contains("keyed map") || w.contains("custom model data"));
        VoucherCode code = importedCode("diamond-code");
        assertThat(code.rewards()).extracting(reward -> reward.payload()).containsExactly("@imported_1 3");
        assertThat(code.definedItems().get("imported_1").item().material()).isEqualTo("DIAMOND");
        assertThat(heldLines(result)).isEmpty();
        assertThat(configManager(registry).reload()).isEmpty();
        assertThat(registry.getVoucher("diamonds")).isPresent();
        assertThat(registry.findCode("DIAMONDS")).isNotNull();
    }

    @Test
    void holdsAKeyedItemThatCrazyVouchersFailsToLoadOrGivesDifferently() throws Exception {
        writeConfig("""
            root:
              use-different-items-layout: true
            """);
        writeVoucher("Keyed-Mixed", """
            voucher:
              item: 'paper'
              items:
                data:
                  material: 'stone'
                  data: 'SGVsbG8='
                  custom-model-data: 3
                upper:
                  material: 'DIAMOND'
                head:
                  material: 'player_head'
                  settings:
                    player: 'Notch'
                    skull: '1234'
                no-head:
                  material: 'diamond'
                  settings:
                    player: 'Notch'
                potion:
                  material: 'potion'
                  settings:
                    potions:
                      speed:
                        duration: 10
                model:
                  material: 'paper'
                  item-model:
                    namespace: 'MyPack'
                    key: 'wand'
                level:
                  material: 'diamond_sword'
                  enchantments:
                    sharpness:
                      sharpness: 0
                wraps:
                  material: 'hmcwraps@cape'
                plain: 'diamond'
                missing:
                  name: 'No material'
                hidden:
                  material: 'leather_boots'
                  hide-tooltip-advanced: [ 'minecraft:dyed_color', 'DYED_COLOR', '' ]
                coat-patterns:
                  material: 'leather_chestplate'
                  settings:
                    patterns:
                      stripe_top: 'red'
                banner:
                  material: 'white_banner'
                  settings:
                    patterns:
                      'minecraft:stripe_top': 'red'
                coat-rgb:
                  material: 'leather_helmet'
                  settings:
                    rgb: '10, 20, 30'
                head-data:
                  material: 'player_head'
                  data: 'SGVsbG8='
                  settings:
                    skull: '42'
                shield:
                  material: 'shield'
                  settings:
                    color: 'red'
                map:
                  material: 'filled_map'
                  settings:
                    rgb: '255,0,0'
                red-boots:
                  material: 'leather_boots'
                  settings:
                    color: 'red'
            """);
        MigrationReport result = importer(new VoucherRegistry()).migrate();

        Voucher voucher = importedVoucher("keyed-mixed");
        assertThat(voucher.enabled()).isFalse();
        assertThat(voucher.definedItems().get("imported_1").item().customItem()).isEqualTo("serialized:SGVsbG8=");
        assertThat(voucher.definedItems().get("imported_1").item().material()).isEqualTo("STONE");
        assertThat(voucher.definedItems().get("imported_3").item().skull())
            .isEqualTo(new SkullSpec(SkullSpec.Source.NAME, "Notch"));
        assertThat(voucher.definedItems().get("imported_3").item().customItem()).isEqualTo("hdb:1234");
        assertThat(voucher.definedItems().get("imported_8").item().material()).isEqualTo("STONE");
        assertThat(voucher.definedItems().get("imported_9").item().material()).isEqualTo("STONE");
        assertThat(voucher.definedItems().get("imported_10").item().material()).isEqualTo("STONE");
        assertThat(heldLines(result)).containsExactly(
            "held for review: voucher keyed-mixed: items entry 'upper': material 'DIAMOND' holds a character other"
                + " than a-z, 0-9, /, ., _ and -, so CrazyVouchers fails to load this voucher",
            "held for review: voucher keyed-mixed: items entry 'no-head': settings.player is set while material is"
                + " not player_head, so CrazyVouchers fails to load this voucher",
            "held for review: voucher keyed-mixed: items entry 'potion': settings.potions is not imported, since"
                + " ProVouchers cannot give a reward item potion effects",
            "held for review: voucher keyed-mixed: items entry 'model': item-model MyPack:wand is not a namespaced"
                + " key, whose namespace holds only a-z, 0-9, ., _ and - and whose key holds only those and /, so"
                + " CrazyVouchers fails to load this voucher",
            "held for review: voucher keyed-mixed: items entry 'level': the enchantment 'sharpness' has level 0,"
                + " outside 1 to 255, so CrazyVouchers fails to load this voucher",
            "held for review: voucher keyed-mixed: items entry 'wraps': material 'hmcwraps@cape' is the hmcwraps"
                + " item cape, which ProVouchers cannot give, so the import gives stone in its place",
            "held for review: voucher keyed-mixed: items entry 'hidden': hide-tooltip-advanced 'minecraft:dyed_color'"
                + " is not a key as CrazyVouchers 6.0.2 reads one, of a-z, 0-9, /, ., _ and - with no namespace, so"
                + " CrazyVouchers fails to load this voucher",
            "held for review: voucher keyed-mixed: items entry 'hidden': hide-tooltip-advanced 'DYED_COLOR' is not a"
                + " key as CrazyVouchers 6.0.2 reads one, of a-z, 0-9, /, ., _ and - with no namespace, so"
                + " CrazyVouchers fails to load this voucher",
            "held for review: voucher keyed-mixed: items entry 'coat-patterns': settings.patterns is set while"
                + " material is not a banner or shield, so CrazyVouchers fails to load this voucher",
            "held for review: voucher keyed-mixed: items entry 'banner': the banner pattern 'minecraft:stripe_top' is"
                + " not a key as CrazyVouchers 6.0.2 reads one, of a-z, 0-9, /, ., _ and - with no namespace, so"
                + " CrazyVouchers fails to load this voucher",
            "held for review: voucher keyed-mixed: items entry 'coat-rgb': item color '10, 20, 30' is not three whole"
                + " numbers of 0 to 255 split by commas with no space, so CrazyVouchers fails to load this voucher");
        assertThat(result.warnings()).contains(
            "keyed-mixed: items entry 'data': custom model data 3 is not imported, since ProVouchers shows a custom"
                + " item with its own model data",
            "keyed-mixed: items entry 'plain' is not a section, so CrazyVouchers gives a stone for it, and so does"
                + " the import",
            "keyed-mixed: items entry 'head-data': settings.skull '42' is set on an item read from data, which"
                + " ProVouchers gives as data holds it; not imported",
            "keyed-mixed: items entry 'shield': item color 'red' is the base color of a shield in CrazyVouchers,"
                + " which ProVouchers does not give; not imported",
            "keyed-mixed: items entry 'map': item color '255,0,0' is not imported, since CrazyVouchers colors only"
                + " leather items, potions, tipped arrows and shields");
        assertThat(result.warnings()).noneMatch(w -> w.startsWith("keyed-mixed: items entry 'hidden': hide-tooltip"));
        assertThat(voucher.definedItems().get("imported_15").item().customItem()).isEqualTo("serialized:SGVsbG8=");
        assertThat(voucher.definedItems().get("imported_16").item().color()).isNull();
        assertThat(voucher.definedItems().get("imported_17").item().color()).isNull();
        assertThat(voucher.definedItems().get("imported_18").item().color()).isEqualTo("255,0,0");
    }

    @Test
    void importsTheCustomItemOfAPluginWrittenWithAnAt() throws Exception {
        writeVoucher("Ticket", """
            voucher:
              item: 'Nexo@ticket'
              items:
                - 'Item:oraxen@ruby, Amount:2'
                - 'Item:itemsadder@gems:emerald'
                - 'Item:craftengine@chair'
            """);
        writeVoucher("Chair", """
            voucher:
              item: 'craftengine@chair'
              commands: [ 'give {player} diamond 1' ]
            """);
        writeVoucher("Broken", """
            voucher:
              item: 'nexo@'
              commands: [ 'give {player} diamond 1' ]
            """);
        VoucherRegistry registry = new VoucherRegistry();
        MigrationReport result = importer(registry).migrate();

        Voucher ticket = importedVoucher("ticket");
        assertThat(ticket.item().customItem()).isEqualTo("nexo:ticket");
        assertThat(ticket.item().material()).isEqualTo("STONE");
        assertThat(ticket.definedItems().get("imported_1").item().customItem()).isEqualTo("oraxen:ruby");
        assertThat(ticket.definedItems().get("imported_2").item().customItem()).isEqualTo("itemsadder:gems:emerald");
        assertThat(ticket.definedItems().get("imported_3").item().customItem()).isNull();
        assertThat(ticket.rewards()).extracting(reward -> reward.payload())
            .containsExactly("@imported_1 2", "@imported_2", "@imported_3");
        Voucher chair = importedVoucher("chair");
        assertThat(chair.enabled()).isTrue();
        assertThat(chair.item().customItem()).isNull();
        assertThat(chair.item().material()).isEqualTo("STONE");
        assertThat(heldLines(result)).containsExactly(
            "held for review: voucher broken: item 'nexo@' has no item id after the @ that names its plugin, so"
                + " CrazyVouchers fails to load this voucher",
            "held for review: voucher ticket: items line 3: Item 'craftengine@chair' is the craftengine item chair,"
                + " which ProVouchers cannot give, so the import gives stone in its place");
        assertThat(result.warnings()).contains("chair: item 'craftengine@chair' is the craftengine item chair, which"
            + " ProVouchers cannot show, so the voucher shows stone instead");
        assertThat(configManager(registry).reload())
            .contains("ticket.yml: item provider 'nexo' is not installed; the item falls back to its material");
        assertThat(registry.getVoucher("ticket")).isPresent();
    }

    @Test
    void splitsTheModelDataAfterAHashFromTheItemOfAVoucher() throws Exception {
        writeVoucher("Modelled", """
            voucher:
              item: 'paper#123'
              commands: [ 'give {player} diamond 1' ]
            """);
        writeVoucher("Twice", """
            voucher:
              item: 'paper#12'
              custom-model-data: 5
              commands: [ 'give {player} diamond 1' ]
            """);
        writeVoucher("Text-Model", """
            voucher:
              item: 'paper#wand'
              commands: [ 'give {player} diamond 1' ]
            """);
        writeVoucher("Zero-Model", """
            voucher:
              item: 'paper'
              custom-model-data: 0
              commands: [ 'give {player} diamond 1' ]
            """);
        writeVoucher("No-Model", """
            voucher:
              item: 'paper#'
              commands: [ 'give {player} diamond 1' ]
            """);
        writeVoucher("Before-Hash", """
            voucher:
              item: '#5'
              commands: [ 'give {player} diamond 1' ]
            """);
        MigrationReport result = importer(new VoucherRegistry()).migrate();

        Voucher modelled = importedVoucher("modelled");
        assertThat(modelled.item().material()).isEqualTo("PAPER");
        assertThat(modelled.item().customModelData()).isEqualTo(123);
        assertThat(importedVoucher("twice").item().customModelData()).isEqualTo(12);
        assertThat(importedVoucher("text-model").item().customModelData()).isNull();
        assertThat(importedVoucher("zero-model").item().customModelData()).isZero();
        assertThat(result.warnings()).contains(
            "twice: item: custom model data 12, 5 is imported as 12 alone, since ProVouchers gives an item one number",
            "text-model: item: custom model data 'wand' is text, which ProVouchers cannot give an item; not imported");
        assertThat(heldLines(result)).containsExactly(
            "held for review: voucher before-hash: item '#5' has no item before its #, so CrazyVouchers fails to load"
                + " this voucher",
            "held for review: voucher no-model: item 'paper#' has nothing after its #, so CrazyVouchers fails to load"
                + " this voucher");
    }

    @Test
    void importsTheHeadsOfThePlayerHeadExampleAsCrazyVouchersShowsThem() throws Exception {
        writeVoucher("PlayerHead", """
            voucher:
              item: 'player_head'
              name: '<red>A player head example'
              player: 'Rukkhadevata'
              glowing: 'none'
              options:
                message: '<gray>Congratulations, you have yourself a fancy head.'
              items:
                - 'Item:player_head, Player:https://textures.minecraft.net/texture/1ee3126ff2c343da525eef2b93272b9fed36273d0ea08c2616b80009948ad57e, Name:<red>A fancy head, Lore:<yellow>A fancy lore,<gray>with lines, Amount: 3, Glowing: true'
                - 'Item:player_head, Player:Rukkhadevata, Name:<red>A fancy head, Lore:<yellow>A fancy lore,<gray>with lines, Amount: 3, Glowing: true'
            """);
        writeVoucher("Texture", """
            voucher:
              item: 'player_head'
              player: '1ee3126ff2c343da525eef2b93272b9fed36273d0ea08c2616b80009948ad57e'
              glowing: true
              commands: [ 'give {player} diamond 1' ]
            """);
        writeVoucher("Not-A-Head", """
            voucher:
              item: 'paper'
              player: 'Notch'
              commands: [ 'give {player} diamond 1' ]
            """);
        writeVoucher("Spaced", """
            voucher:
              item: 'player_head'
              player: 'Two Words'
              commands: [ 'give {player} diamond 1' ]
            """);
        writeVoucher("Dotted", """
            voucher:
              item: 'player_head'
              player: 'not.a.name'
              settings:
                player: 'Notch'
              commands: [ 'give {player} diamond 1' ]
            """);
        MigrationReport result = importer(new VoucherRegistry()).migrate();

        Voucher voucher = importedVoucher("playerhead");
        assertThat(voucher.enabled()).isTrue();
        assertThat(voucher.item().skull()).isEqualTo(new SkullSpec(SkullSpec.Source.NAME, "Rukkhadevata"));
        String texture = "https://textures.minecraft.net/texture/"
            + "1ee3126ff2c343da525eef2b93272b9fed36273d0ea08c2616b80009948ad57e";
        var first = voucher.definedItems().get("imported_1");
        assertThat(first.item().skull()).isEqualTo(new SkullSpec(SkullSpec.Source.URL, texture));
        assertThat(first.displayName()).isEqualTo("<red>A fancy head");
        assertThat(first.lore()).containsExactly("<yellow>A fancy lore", "<gray>with lines");
        assertThat(first.item().glow()).as("' true' is not true").isFalse();
        assertThat(voucher.definedItems().get("imported_2").item().skull())
            .isEqualTo(new SkullSpec(SkullSpec.Source.NAME, "Rukkhadevata"));
        assertThat(voucher.rewards()).extracting(reward -> reward.payload())
            .containsExactly("<gray>Congratulations, you have yourself a fancy head.", "@imported_1 1", "@imported_2 1");
        assertThat(result.warnings()).contains(
            "playerhead: items line 1: Amount ' 3' is not a whole number as CrazyVouchers reads one, with no space, so"
                + " it gives 1, and so does the import",
            "playerhead: items line 2: Amount ' 3' is not a whole number as CrazyVouchers reads one, with no space, so"
                + " it gives 1, and so does the import");
        Voucher textured = importedVoucher("texture");
        assertThat(textured.item().skull()).isEqualTo(new SkullSpec(SkullSpec.Source.URL, texture));
        assertThat(textured.item().glow()).isTrue();
        assertThat(importedVoucher("dotted").item().skull()).isNull();
        assertThat(result.warnings()).contains(
            "dotted: player 'not.a.name' is not a name a player can have, so CrazyVouchers shows the head with no skin,"
                + " and so does the import",
            "dotted: settings.player is read by CrazyVouchers only in an entry of a keyed items map, so it does not"
                + " change the voucher item; not imported");
        assertThat(heldLines(result)).containsExactly(
            "held for review: voucher not-a-head: player 'Notch' is set while item is not player_head, so"
                + " CrazyVouchers fails to load this voucher",
            "held for review: voucher spaced: player 'Two Words' holds a space or a character outside ASCII, which a"
                + " player name cannot hold, so CrazyVouchers fails to load this voucher");
    }

    @Test
    void playsEverySoundOfAVoucherAndACode() throws Exception {
        String sound = """
                sound:
                  toggle: true
                  volume: 0.5
                  pitch: '1.5'
                  sounds:
                    - 'block.note_block.pling'
                    - 'entity.player.levelup'
            """;
        writeVoucher("Chime", """
            voucher:
              item: 'paper'
              commands: [ 'give {player} diamond 1' ]
              options:
            """ + sound);
        writeCode("Chime-Code", """
            voucher-code:
              code: 'CHIME'
              commands: [ 'eco give {player} 5' ]
              options:
                enabled: true
            """ + sound);
        writeVoucher("Only-Sounds", """
            voucher:
              item: 'paper'
              options:
            """ + sound);
        writeVoucher("Loud", """
            voucher:
              item: 'paper'
              commands: [ 'give {player} diamond 1' ]
              options:
                sound:
                  toggle: true
                  sounds:
                    - 'BLOCK_AMETHYST_CLUSTER_STEP'
                    - 'minecraft:block.note_block.pling'
                    - 'Minecraft:Bad'
                    - ''
            """);
        VoucherRegistry registry = new VoucherRegistry();
        MigrationReport result = importer(registry).migrate();

        Voucher voucher = importedVoucher("chime");
        assertThat(voucher.enabled()).isTrue();
        assertThat(voucher.effects().sound()).isEqualTo("block.note_block.pling 0.5 1.5");
        assertThat(voucher.rewards()).extracting(reward -> reward.type().name() + " " + reward.payload())
            .containsExactly("CONSOLE_COMMAND give %player% diamond 1", "SOUND entity.player.levelup 0.5 1.5");
        VoucherCode code = importedCode("chime-code");
        assertThat(code.effects().sound()).isEqualTo("block.note_block.pling 0.5 1.5");
        assertThat(code.rewards()).extracting(reward -> reward.payload())
            .containsExactly("eco give %player% 5", "entity.player.levelup 0.5 1.5");
        assertThat(importedVoucher("only-sounds").rewards()).extracting(reward -> reward.payload())
            .containsExactly("entity.player.levelup 0.5 1.5");
        assertThat(importedVoucher("loud").effects()).isNull();
        assertThat(result.warnings()).noneMatch(w -> w.contains("sounds was imported"))
            .contains("loud: sound 'Minecraft:Bad' is not a valid namespaced key, so CrazyVouchers plays nothing for"
                + " it; not imported");
        assertThat(heldLines(result)).containsExactly(
            "held for review: voucher loud: sound 'BLOCK_AMETHYST_CLUSTER_STEP' is not a key as CrazyVouchers 6.0.2"
                + " reads one, of a-z, 0-9, /, ., _ and - with no namespace, so CrazyVouchers fails to load this"
                + " voucher",
            "held for review: voucher loud: sound 'minecraft:block.note_block.pling' is not a key as CrazyVouchers"
                + " 6.0.2 reads one, of a-z, 0-9, /, ., _ and - with no namespace, so CrazyVouchers fails to load this"
                + " voucher",
            "held for review: voucher only-sounds: no reward was converted, so a redeem would give nothing");
        assertThat(configManager(registry).reload()).isEmpty();
    }

    @Test
    void readsAnItemsLineAsCrazyVouchersDoes() throws Exception {
        writeVoucher("Lines", """
            voucher:
              item: 'paper'
              items:
                - 'Item:diamond_sword, Unbreakable-Item:true, Hide-Tool-Tip:false, Custom-Model-Data:5, DAMAGE_ALL:3, Glowing:false'
                - 'Name:&aNo item'
                - 'Item:diamond, Amount:x, Damage:y'
                - 'Item:paper, Player:Notch, Skull:1234'
                - 'Item:nothing_real, Amount:0'
                - 'Item:player_head, Skull:1234, Name:Named head'
            """);
        writeVoucher("Broken-Lines", """
            voucher:
              item: 'paper'
              items:
                - 'Item:diamond, Lore:&aOne, &bTwo'
                - 'Item:diamond_helmet, Trim:sentry'
                - 'Item:minecraft:diamond'
                - 'Item:diamond_helmet, Trim:Sentry!Bad Material'
                - 'Item:diamond_sword, sharpness:300'
                - 'Item:white_banner, red:Stripe Top'
                - 'Item:nothing_real, sharpness:300'
            """);
        MigrationReport result = importer(new VoucherRegistry()).migrate();

        Voucher voucher = importedVoucher("lines");
        assertThat(voucher.enabled()).isTrue();
        var sword = voucher.definedItems().get("imported_1").item();
        assertThat(sword.unbreakable()).isTrue();
        assertThat(sword.hideTooltip()).isTrue();
        assertThat(sword.customModelData()).isNull();
        assertThat(sword.glow()).isFalse();
        assertThat(sword.enchantments()).containsExactly(Map.entry("sharpness", 3));
        assertThat(voucher.definedItems().get("imported_2").item().material()).isEqualTo("STONE");
        assertThat(voucher.definedItems().get("imported_3").item().damage())
            .as("Damage:y sets a damage of 0 on the diamond").isZero();
        assertThat(voucher.definedItems().get("imported_4").item().skull()).isNull();
        assertThat(voucher.definedItems().get("imported_4").item().customItem()).isNull();
        assertThat(voucher.definedItems().get("imported_5").item().material()).isEqualTo("STONE");
        assertThat(voucher.definedItems().get("imported_6").item().customItem()).isEqualTo("hdb:1234");
        assertThat(voucher.definedItems().get("imported_6").displayName()).as("every 'Name' is removed")
            .isEqualTo("d head");
        assertThat(voucher.rewards()).extracting(reward -> reward.payload())
            .containsExactly("@imported_1", "@imported_2", "@imported_3 1", "@imported_4", "@imported_5 1",
                "@imported_6");
        assertThat(result.warnings()).contains(
            "lines: items line 1: custom-model-data '5' is not imported, since CrazyVouchers 6.0.2 never applies it in"
                + " an items line",
            "lines: items line 2 has no Item:, so CrazyVouchers gives a stone, and so does the import",
            "lines: items line 3: Amount 'x' is not a whole number as CrazyVouchers reads one, with no space, so it"
                + " gives 1, and so does the import",
            "lines: items line 3: Damage 'y' is not a whole number as CrazyVouchers reads one, with no space, so it"
                + " sets a damage of 0, and so does the import",
            "lines: items line 4: Player 'Notch' is set while the item is not player_head, which CrazyVouchers"
                + " ignores; not imported",
            "lines: items line 4: Skull '1234' is set while the item is not player_head, so CrazyVouchers shows no"
                + " head for it; not imported",
            "lines: items line 5: Item 'nothing_real' is not an item, so CrazyVouchers gives a stone for it, and so"
                + " does the import");
        assertThat(importedVoucher("broken-lines").enabled()).isFalse();
        String error = ", so CrazyVouchers gives a red terracotta named ERROR in place of the item";
        assertThat(heldLines(result)).containsExactly(
            "held for review: voucher broken-lines: items line 1: the option '&bTwo' is read as the enchantment"
                + " '&btwo', which is not a key as CrazyVouchers 6.0.2 reads one, of a-z, 0-9, /, ., _ and - (a name or"
                + " lore that holds a comma and a space is split there)" + error,
            "held for review: voucher broken-lines: items line 2: Trim 'sentry' has no trim material after a !"
                + error,
            "held for review: voucher broken-lines: items line 3: Item 'minecraft:diamond' has a namespace, which"
                + " CrazyVouchers 6.0.2 cannot read in an item id" + error,
            "held for review: voucher broken-lines: items line 4: the trim material 'bad material' is not a key as"
                + " CrazyVouchers 6.0.2 reads one, of a-z, 0-9, /, ., _ and - with no namespace" + error,
            "held for review: voucher broken-lines: items line 5: the enchantment 'sharpness' has level 300, outside"
                + " 1 to 255" + error,
            "held for review: voucher broken-lines: items line 6: the option 'red:Stripe Top' gives the banner pattern"
                + " 'stripe top', which is not a key as CrazyVouchers 6.0.2 reads one, of a-z, 0-9, /, ., _ and - with no"
                + " namespace" + error,
            "held for review: voucher broken-lines: items line 7: the enchantment 'sharpness' has level 300, outside"
                + " 1 to 255" + error);
        assertThat(result.warnings()).as("a line that gives the ERROR item gets no line about its item")
            .noneMatch(w -> w.startsWith("broken-lines: items line"));
    }

    @Test
    void readsTheOptionsOfAnItemsLineInTheirOrder() throws Exception {
        writeVoucher("Ordered", """
            voucher:
              item: 'paper'
              items:
                - 'Amount:3, Item:diamond'
                - 'Damage:50, Item:diamond_sword'
                - 'Amount:5, Unbreakable-Item:true, Name:&aKept, Item:diamond_sord'
                - 'Unbreakable-Item:true, Item:diamond_sword, Item:'
                - 'Item:diamond_sword, Damage:20, Item:diamond_axe'
                - 'Item:diamond_sword, Damage:5, Item:diamond'
                - 'Item:diamond, Damage:5, Item:diamond_sword'
                - 'Item:diamond, Damage:-1'
                - 'Amount:3, Glowing:true, Item:'
            """);
        MigrationReport result = importer(new VoucherRegistry()).migrate();

        Voucher voucher = importedVoucher("ordered");
        assertThat(voucher.enabled()).isTrue();
        assertThat(voucher.rewards()).extracting(reward -> reward.payload())
            .containsExactly("@imported_1", "@imported_2", "@imported_3", "@imported_4", "@imported_5",
                "@imported_6", "@imported_7", "@imported_8", "@imported_9 3");
        var blank = voucher.definedItems().get("imported_9").item();
        assertThat(blank.material()).isEqualTo("STONE");
        assertThat(blank.glow()).as("a first Item that is blank keeps the glow").isTrue();
        assertThat(result.warnings()).noneMatch(w -> w.startsWith("ordered: items line 9: Amount"));
        assertThat(voucher.definedItems().get("imported_6").item().damage())
            .as("an Item: keeps the damage an earlier one took").isEqualTo(5);
        assertThat(voucher.definedItems().get("imported_7").item().damage())
            .as("a diamond_sword drops the damage of 0 the diamond took").isNull();
        assertThat(voucher.definedItems().get("imported_8").item().damage()).isNull();
        assertThat(voucher.definedItems().get("imported_1").item().material()).isEqualTo("DIAMOND");
        var sword = voucher.definedItems().get("imported_2").item();
        assertThat(sword.material()).isEqualTo("DIAMOND_SWORD");
        assertThat(sword.damage()).isNull();
        var stone = voucher.definedItems().get("imported_3");
        assertThat(stone.item().material()).isEqualTo("STONE");
        assertThat(stone.item().unbreakable()).isFalse();
        assertThat(stone.displayName()).isEqualTo("<green>Kept");
        var kept = voucher.definedItems().get("imported_4").item();
        assertThat(kept.material()).as("a blank Item changes nothing").isEqualTo("DIAMOND_SWORD");
        assertThat(kept.unbreakable()).isTrue();
        var axe = voucher.definedItems().get("imported_5").item();
        assertThat(axe.material()).isEqualTo("DIAMOND_AXE");
        assertThat(axe.damage()).isEqualTo(20);
        assertThat(result.warnings()).contains(
            "ordered: items line 1: Amount 3 comes before Item 'diamond', which sets the amount back to 1 in"
                + " CrazyVouchers, and so does the import",
            "ordered: items line 2: Damage 50 applies while the item is stone, which takes no damage, so"
                + " CrazyVouchers sets a damage of 0, and so does the import",
            "ordered: items line 7: Damage 5 applies while the item is diamond, which takes no damage, so"
                + " CrazyVouchers sets a damage of 0, and so does the import",
            "ordered: items line 3: Amount 5 comes before Item 'diamond_sord', which sets the amount back to 1 in"
                + " CrazyVouchers, and so does the import",
            "ordered: items line 3: Item 'diamond_sord' gives a new item, so CrazyVouchers drops the options before"
                + " it but Name and Lore, and so does the import",
            "ordered: items line 3: Item 'diamond_sord' is not an item, so CrazyVouchers gives a stone for it, and so"
                + " does the import",
            "ordered: items line 9: Item '' is blank, so CrazyVouchers gives a stone for it, and so does the import",
            "ordered: items line 9: the glow is imported as a hidden Unbreaking I, as ProVouchers gives it, while"
                + " CrazyVouchers gives the item only the glint");
        assertThat(heldLines(result)).isEmpty();
    }

    @Test
    void holdsAnEnchantedBookAndAGlowingRewardThatCanBeDamaged() throws Exception {
        writeConfig("""
            root:
              use-different-items-layout: true
            """);
        writeVoucher("Glow-Lines", """
            voucher:
              item: 'paper'
              items:
                - 'Item:enchanted_book, mending:1'
                - 'sharpness:5, Item:enchanted_book'
                - 'Item:diamond_sword, Glowing:true'
                - 'Item:diamond, Glowing:true'
                - 'Item:diamond_sword, sharpness:2, Glowing:true'
                - 'Item:diamond_sword, Unbreakable-Item:true, Glowing:true'
            """);
        writeVoucher("Glow-Keyed", """
            voucher:
              item: 'paper'
              items:
                book:
                  material: 'enchanted_book'
                  enchantments:
                    mending: 1
                sword:
                  material: 'diamond_sword'
                  settings:
                    glowing: 'add_glow'
                head:
                  material: 'player_head'
                  settings:
                    glowing: 'true'
                pick:
                  material: 'diamond_pickaxe'
                  unbreakable-item: true
                  settings:
                    glowing: 'add_glow'
            """);
        MigrationReport result = importer(new VoucherRegistry()).migrate();

        String stored = "CrazyVouchers gives an enchanted_book its enchantments as stored enchantments, which an"
            + " anvil applies, while ProVouchers gives them as enchantments of the book itself, which an anvil does"
            + " not apply";
        String sword = "ProVouchers gives a glowing diamond_sword a hidden Unbreaking I, which makes it wear more"
            + " slowly, while CrazyVouchers gives it only the glint";
        String unbreakable = " a hidden Unbreaking I, which keeps each enchantment an anvil gives it later out of its"
            + " tooltip, while CrazyVouchers gives it only the glint";
        assertThat(heldLines(result)).containsExactlyInAnyOrder(
            "held for review: voucher glow-lines: items line 1: " + stored,
            "held for review: voucher glow-lines: items line 3: " + sword,
            "held for review: voucher glow-lines: items line 6: ProVouchers gives a glowing unbreakable diamond_sword"
                + unbreakable,
            "held for review: voucher glow-keyed: items entry 'book': " + stored,
            "held for review: voucher glow-keyed: items entry 'sword': " + sword,
            "held for review: voucher glow-keyed: items entry 'pick': ProVouchers gives a glowing unbreakable"
                + " diamond_pickaxe" + unbreakable);
        String glint = ": the glow is imported as a hidden Unbreaking I, as ProVouchers gives it, while CrazyVouchers"
            + " gives the item only the glint";
        assertThat(result.warnings()).contains("glow-lines: items line 4" + glint,
            "glow-keyed: items entry 'head'" + glint);
        Voucher lines = importedVoucher("glow-lines");
        assertThat(lines.definedItems().get("imported_2").item().enchantments())
            .as("an enchantment read while the item is a stone is not stored").containsExactly(Map.entry("sharpness", 5));
        assertThat(lines.definedItems().get("imported_5").item().glow()).isTrue();
        assertThat(importedVoucher("glow-keyed").definedItems().get("imported_3").item().glow()).isTrue();
    }

    @Test
    void skipsAnEnchantmentMinecraftDoesNotHaveAndKeepsTheGlow() throws Exception {
        writeConfig("""
            root:
              use-different-items-layout: true
            """);
        writeVoucher("Unknown-Lines", """
            voucher:
              item: 'paper'
              items:
                - 'Item:diamond, Unbreakable:true, Glowing:true'
                - 'Item:diamond_sword, Durability:500'
                - 'Item:iron_sword, SWEEPING_EDGE:2'
            """);
        writeVoucher("Unknown-Keyed", """
            voucher:
              item: 'paper'
              items:
                tier:
                  material: 'diamond'
                  enchantments:
                    tier: 0
                pack:
                  material: 'diamond_sword'
                  enchantments:
                    'mypack:frost':
                      'mypack:frost': 300
                nested:
                  material: 'diamond_sword'
                  enchantments:
                    sharpness:
                      level: 5
            """);
        MigrationReport result = importer(new VoucherRegistry()).migrate();

        Voucher lines = importedVoucher("unknown-lines");
        assertThat(lines.enabled()).isTrue();
        var diamond = lines.definedItems().get("imported_1").item();
        assertThat(diamond.enchantments()).isEmpty();
        assertThat(diamond.glow()).isTrue();
        assertThat(lines.definedItems().get("imported_2").item().enchantments()).isEmpty();
        assertThat(lines.definedItems().get("imported_3").item().enchantments()).isEmpty();
        Voucher keyed = importedVoucher("unknown-keyed");
        assertThat(keyed.definedItems().get("imported_1").item().enchantments()).isEmpty();
        assertThat(keyed.definedItems().get("imported_3").item().enchantments())
            .containsExactly(Map.entry("sharpness", 1));
        assertThat(result.warnings()).contains(
            "unknown-lines: items line 1: the option 'Unbreakable:true' is read as the enchantment 'unbreakable',"
                + " which Minecraft does not have, so CrazyVouchers skips it, and so does the import",
            "unknown-lines: items line 2: the option 'Durability:500' is read as the enchantment 'durability', which"
                + " Minecraft does not have, so CrazyVouchers skips it, and so does the import",
            "unknown-lines: items line 3: the option 'SWEEPING_EDGE:2' is read as the enchantment 'sweeping', which"
                + " Minecraft does not have, so CrazyVouchers skips it, and so does the import",
            "unknown-keyed: items entry 'tier': the enchantment 'tier' is not an enchantment of Minecraft, so"
                + " CrazyVouchers skips it; not imported",
            "unknown-keyed: items entry 'nested': enchantment sharpness gets level 1, since CrazyVouchers 6.0.2 reads"
                + " a level only under a key of the enchantment's own name, such as sharpness: {sharpness: 5}");
        assertThat(heldLines(result)).containsExactly(
            "held for review: voucher unknown-keyed: items entry 'pack': the enchantment 'mypack:frost' has level"
                + " 300, outside 1 to 255, if a data pack of the server adds that enchantment, so CrazyVouchers fails"
                + " to load this voucher");
    }

    @Test
    void givesLevelOneForALevelUnderItsOwnKeyThatIsNotAWholeNumber() throws Exception {
        writeConfig("""
            root:
              use-different-items-layout: true
            """);
        writeVoucher("Odd-Levels", """
            voucher:
              item: 'paper'
              items:
                sword:
                  material: 'diamond_sword'
                  enchantments:
                    sharpness:
                      sharpness: 2.5
                axe:
                  material: 'diamond_axe'
                  enchantments:
                    efficiency:
                      efficiency: ' 5'
                bow:
                  material: 'bow'
                  enchantments:
                    power:
                      power:
                        level: 3
                pick:
                  material: 'diamond_pickaxe'
                  enchantments:
                    efficiency:
                      efficiency: 4.0
            """);
        MigrationReport result = importer(new VoucherRegistry()).migrate();

        Voucher voucher = importedVoucher("odd-levels");
        assertThat(voucher.definedItems().get("imported_1").item().enchantments())
            .containsExactly(Map.entry("sharpness", 1));
        assertThat(voucher.definedItems().get("imported_2").item().enchantments())
            .containsExactly(Map.entry("efficiency", 1));
        assertThat(voucher.definedItems().get("imported_3").item().enchantments())
            .containsExactly(Map.entry("power", 1));
        assertThat(voucher.definedItems().get("imported_4").item().enchantments())
            .containsExactly(Map.entry("efficiency", 4));
        String read = " is not a whole number as CrazyVouchers 6.0.2 reads one, so it gives level 1, and so does the"
            + " import";
        assertThat(result.warnings()).contains(
            "odd-levels: items entry 'sword': the level '2.5' of enchantment sharpness" + read,
            "odd-levels: items entry 'axe': the level ' 5' of enchantment efficiency" + read,
            "odd-levels: items entry 'bow': the level of enchantment power" + read);
        assertThat(result.warnings()).noneMatch(line -> line.startsWith("odd-levels:")
            && line.contains("reads a level only under a key"));
        assertThat(result.warnings()).noneMatch(line -> line.startsWith("odd-levels: items entry 'pick'"));
    }

    @Test
    void readsAnItemIdWithoutAnAtAsAnItemOfTheFirstEnabledItemPlugin() throws Exception {
        writeConfig("""
            root:
              use-different-items-layout: true
            """);
        writeVoucher("Ticket", """
            voucher:
              item: 'ticket'
              items:
                - 'Item:ruby, Amount:2'
                - 'Item:diamond'
                - 'Item:gems:emerald'
            """);
        writeVoucher("Keyed-Ticket", """
            voucher:
              item: 'paper'
              items:
                gem:
                  material: 'gem'
            """);
        VoucherRegistry registry = new VoucherRegistry();
        MigrationReport result = importer(registry, "HMCWraps", "Nexo").migrate();

        Voucher ticket = importedVoucher("ticket");
        assertThat(ticket.item().customItem()).isEqualTo("nexo:ticket");
        assertThat(ticket.item().material()).isEqualTo("STONE");
        assertThat(ticket.definedItems().get("imported_1").item().customItem()).isEqualTo("nexo:ruby");
        assertThat(ticket.definedItems().get("imported_1").item().material()).isEqualTo("STONE");
        assertThat(ticket.definedItems().get("imported_2").item().customItem()).isNull();
        assertThat(ticket.definedItems().get("imported_2").item().material()).isEqualTo("DIAMOND");
        assertThat(ticket.rewards()).extracting(reward -> reward.payload())
            .containsExactly("@imported_1 2", "@imported_2", "@imported_3");
        assertThat(importedVoucher("keyed-ticket").definedItems().get("imported_1").item().customItem())
            .isEqualTo("nexo:gem");
        assertThat(result.warnings()).noneMatch(w -> w.contains("is not an item"));
        assertThat(heldLines(result)).containsExactly(
            "held for review: voucher ticket: items line 3: Item 'gems:emerald' has a namespace, which CrazyVouchers"
                + " 6.0.2 cannot read in an item id, unless nexo has an item of that id, so CrazyVouchers gives a red"
                + " terracotta named ERROR in place of the item");
    }

    @Test
    void holdsABareItemIdOfCraftEngineWhileItIsTheFirstEnabledItemPlugin() throws Exception {
        writeVoucher("Chair", """
            voucher:
              item: 'chair'
              items:
                - 'Item:stool'
            """);
        MigrationReport result = importer(new VoucherRegistry(), "Nexo", "CraftEngine").migrate();

        Voucher chair = importedVoucher("chair");
        assertThat(chair.item().customItem()).isNull();
        assertThat(chair.item().material()).isEqualTo("STONE");
        assertThat(result.warnings()).contains("chair: item 'chair' is not a vanilla item, so CrazyVouchers reads it"
            + " as the craftengine item chair while craftengine is enabled, which ProVouchers cannot show, so the"
            + " voucher shows stone instead");
        assertThat(heldLines(result)).containsExactly("held for review: voucher chair: items line 1: Item 'stool' is"
            + " not a vanilla item, so CrazyVouchers reads it as the craftengine item stool while craftengine is"
            + " enabled, which ProVouchers cannot give, so the import gives stone in its place");
    }

    @Test
    void holdsAVoucherWhoseTrimOrHiddenComponentCrazyVouchersCannotRead() throws Exception {
        writeVoucher("Trimmed", """
            voucher:
              item: 'diamond_helmet'
              display-trim:
                material: 'minecraft:quartz'
                pattern: 'sentry'
              commands: [ 'give {player} diamond 1' ]
            """);
        writeVoucher("Upper-Trim", """
            voucher:
              item: 'diamond_helmet'
              display-trim:
                material: 'QUARTZ'
                pattern: 'Sentry'
              commands: [ 'give {player} diamond 1' ]
            """);
        writeVoucher("Hidden", """
            voucher:
              item: 'paper'
              components:
                hide-tooltip-advanced: [ 'minecraft:enchantments', 'enchantments' ]
              commands: [ 'give {player} diamond 1' ]
            """);
        MigrationReport result = importer(new VoucherRegistry()).migrate();

        assertThat(importedVoucher("trimmed").item().trim()).isNull();
        Voucher upper = importedVoucher("upper-trim");
        assertThat(upper.enabled()).isTrue();
        assertThat(upper.item().trim()).isEqualTo(new so.alaz.provouchers.voucher.ItemTrim("quartz", "sentry"));
        assertThat(heldLines(result)).containsExactly(
            "held for review: voucher hidden: components.hide-tooltip-advanced 'minecraft:enchantments' is not a key"
                + " as CrazyVouchers 6.0.2 reads one, of a-z, 0-9, /, ., _ and - with no namespace, so CrazyVouchers"
                + " fails to load this voucher",
            "held for review: voucher trimmed: display-trim: the trim material 'minecraft:quartz' is not a key as"
                + " CrazyVouchers 6.0.2 reads one, of a-z, 0-9, /, ., _ and - with no namespace, so CrazyVouchers fails"
                + " to load this voucher");
    }

    @Test
    void setsTheDamageCrazyVouchersGivesAKeyedItemReadFromDataOrAPlugin() throws Exception {
        writeConfig("""
            root:
              use-different-items-layout: true
            """);
        writeVoucher("Saved", """
            voucher:
              item: 'paper'
              items:
                saved:
                  material: 'stone'
                  data: 'SGVsbG8='
                worn:
                  material: 'stone'
                  data: 'SGVsbG8='
                  settings:
                    damage: 40
                kept:
                  material: 'stone'
                  data: 'SGVsbG8='
                  settings:
                    damage: -1
                pick:
                  material: 'nexo@pick'
                  unbreakable-item: true
                sword:
                  material: 'diamond_sword'
            """);
        MigrationReport result = importer(new VoucherRegistry()).migrate();

        Voucher voucher = importedVoucher("saved");
        assertThat(voucher.enabled()).isTrue();
        assertThat(voucher.definedItems().get("imported_1").item().damage()).isZero();
        assertThat(voucher.definedItems().get("imported_2").item().damage()).isEqualTo(40);
        assertThat(voucher.definedItems().get("imported_3").item().damage()).isNull();
        var pick = voucher.definedItems().get("imported_4").item();
        assertThat(pick.customItem()).isEqualTo("nexo:pick");
        assertThat(pick.damage()).isZero();
        assertThat(pick.unbreakable()).isTrue();
        assertThat(voucher.definedItems().get("imported_5").item().damage()).isNull();
        String breakable = " is unbreakable, CrazyVouchers makes it breakable, also with unbreakable-item on, while"
            + " ProVouchers keeps it unbreakable";
        assertThat(result.warnings()).contains(
            "saved: items entry 'saved': if the item read from data" + breakable,
            "saved: items entry 'pick': if the nexo item pick" + breakable);
        assertThat(result.warnings()).noneMatch(w -> w.startsWith("saved: items entry 'sword'"));
        assertThat(heldLines(result)).isEmpty();
    }

    @Test
    void givesTheDamageOfZeroCrazyVouchersSetsOnAnItemThatCannotBeDamagedOrOfAPlugin() throws Exception {
        writeConfig("""
            root:
              use-different-items-layout: true
            """);
        writeVoucher("Gems", """
            voucher:
              item: 'paper'
              items:
                gems:
                  material: 'diamond'
                  amount: 3
                worn:
                  material: 'emerald'
                  settings:
                    damage: 5
                kept:
                  material: 'gold_ingot'
                  settings:
                    damage: -1
            """);
        writeVoucher("More-Gems", """
            voucher:
              item: 'paper'
              items:
                - 'Item:emerald, Damage:0'
                - 'Item:diamond, Damage:0, Item:emerald'
                - 'Item:diamond_sword, Damage:0'
                - 'Item:nexo@ruby_sword, Damage:0'
                - 'Item:nexo@ticket, Damage:y'
                - 'Item:nexo@ruby_sword, Damage:0, Item:nexo@ticket'
                - 'Item:nexo@ruby_sword, Damage:-1'
            """);
        MigrationReport result = importer(new VoucherRegistry()).migrate();

        Voucher voucher = importedVoucher("gems");
        assertThat(voucher.enabled()).isTrue();
        assertThat(voucher.definedItems().get("imported_1").item().damage()).isZero();
        assertThat(voucher.definedItems().get("imported_2").item().damage())
            .as("Fusion sets any damage of an emerald to 0").isZero();
        assertThat(voucher.definedItems().get("imported_3").item().damage()).isNull();
        Voucher lines = importedVoucher("more-gems");
        assertThat(lines.enabled()).isTrue();
        assertThat(lines.definedItems().get("imported_1").item().damage()).isZero();
        assertThat(lines.definedItems().get("imported_2").item().damage())
            .as("an emerald keeps the damage of 0 the diamond took").isZero();
        assertThat(lines.definedItems().get("imported_3").item().damage()).isNull();
        var ruby = lines.definedItems().get("imported_4").item();
        assertThat(ruby.customItem()).isEqualTo("nexo:ruby_sword");
        assertThat(ruby.damage()).isZero();
        assertThat(lines.definedItems().get("imported_5").item().damage()).isZero();
        var ticket = lines.definedItems().get("imported_6").item();
        assertThat(ticket.customItem()).isEqualTo("nexo:ticket");
        assertThat(ticket.damage()).as("a new item drops the damage").isNull();
        assertThat(lines.definedItems().get("imported_7").item().damage()).isNull();
        assertThat(result.warnings()).contains(
            "gems: items entry 'worn': settings.damage 5 is set while the item is emerald, which takes no damage, so"
                + " CrazyVouchers sets a damage of 0, and so does the import",
            "more-gems: items line 5: Damage 'y' is not a whole number as CrazyVouchers reads one, with no space, so"
                + " it sets a damage of 0, and so does the import",
            "more-gems: items line 6: Item 'nexo@ticket' gives a new item, so CrazyVouchers drops the options before"
                + " it but Name and Lore, and so does the import");
        assertThat(result.warnings()).noneMatch(w -> w.startsWith("gems: items entry 'gems'")
            || w.startsWith("gems: items entry 'kept'") || w.contains(" items line 2: ") || w.contains("Damage 0"));
        assertThat(heldLines(result)).isEmpty();
    }

    @Test
    void holdsAVanillaItemThatKeepsWhatAnItemOfAPluginHas() throws Exception {
        writeVoucher("Reskin", """
            voucher:
              item: 'paper'
              items:
                - 'Item:nexo@ruby_sword, Name:&cRuby, Item:diamond_sword'
                - 'Item:craftengine@chair, Item:oak_planks, Item:emerald'
                - 'Item:nexo@ruby_sword, Item:diamond_sword, Item:nexo@ticket'
                - 'Item:nothing_real, Item:diamond_sword'
                - 'Item:nexo@ruby_sword, Item:nothing_real, Item:diamond_sword'
                - 'Item:nexo@ruby_sword, Item:stone, Item:diamond_sword'
                - 'Item:nexo@ruby_sword, Item:, Item:diamond_sword'
            """);
        MigrationReport result = importer(new VoucherRegistry()).migrate();

        Voucher voucher = importedVoucher("reskin");
        assertThat(voucher.enabled()).isFalse();
        var sword = voucher.definedItems().get("imported_1");
        assertThat(sword.item().material()).isEqualTo("DIAMOND_SWORD");
        assertThat(sword.item().customItem()).isNull();
        assertThat(sword.displayName()).isEqualTo("<red>Ruby");
        assertThat(voucher.definedItems().get("imported_3").item().customItem()).isEqualTo("nexo:ticket");
        assertThat(voucher.definedItems().get("imported_4").item().material()).isEqualTo("DIAMOND_SWORD");
        var restarted = voucher.definedItems().get("imported_5").item();
        assertThat(restarted.material()).as("the stone of nothing_real drops the nexo item").isEqualTo("DIAMOND_SWORD");
        assertThat(restarted.customItem()).isNull();
        String keeps = " and other components of the ";
        assertThat(heldLines(result)).containsExactly(
            "held for review: voucher reskin: items line 1: Item 'diamond_sword' comes after Item 'nexo@ruby_sword',"
                + " so the diamond_sword CrazyVouchers gives keeps the name, model, plugin data" + keeps
                + "nexo item ruby_sword while nexo has that item, which ProVouchers cannot give",
            "held for review: voucher reskin: items line 2: Item 'emerald' comes after Item 'craftengine@chair', so the"
                + " emerald CrazyVouchers gives keeps the name, model, plugin data" + keeps + "craftengine item chair"
                + " while craftengine has that item, which ProVouchers cannot give",
            "held for review: voucher reskin: items line 6: Item 'diamond_sword' comes after Item 'nexo@ruby_sword',"
                + " so the diamond_sword CrazyVouchers gives keeps the name, model, plugin data" + keeps
                + "nexo item ruby_sword while nexo has that item, which ProVouchers cannot give",
            "held for review: voucher reskin: items line 7: Item 'diamond_sword' comes after Item 'nexo@ruby_sword',"
                + " so the diamond_sword CrazyVouchers gives keeps the name, model, plugin data" + keeps
                + "nexo item ruby_sword while nexo has that item, which ProVouchers cannot give");
        assertThat(result.warnings()).noneMatch(w -> w.startsWith("reskin: items line 3")
            || w.startsWith("reskin: items line 4") || w.startsWith("reskin: items line 5"));
    }

    @Test
    void readsUnbreakableItemInAnItemsLineAsFusionSetsAndRemovesIt() throws Exception {
        writeVoucher("Tough", """
            voucher:
              item: 'paper'
              items:
                - 'Item:nexo@ruby_sword, Unbreakable-Item:true'
                - 'Item:nexo@ruby_sword, Unbreakable-Item:false'
                - 'Item:nexo@ruby_sword, Unbreakable-Item:false, Unbreakable-Item:true'
                - 'Item:nexo@ruby_sword'
                - 'Item:diamond_sword, Unbreakable-Item:true, Unbreakable-Item:true'
                - 'Unbreakable-Item:true, Item:nexo@ruby_sword'
            """);
        MigrationReport result = importer(new VoucherRegistry()).migrate();

        Voucher voucher = importedVoucher("tough");
        assertThat(voucher.enabled()).isTrue();
        assertThat(voucher.definedItems().get("imported_1").item().customItem()).isEqualTo("nexo:ruby_sword");
        assertThat(voucher.definedItems().get("imported_1").item().unbreakable()).isTrue();
        assertThat(voucher.definedItems().get("imported_2").item().unbreakable()).isFalse();
        assertThat(voucher.definedItems().get("imported_3").item().unbreakable())
            .as("false removes the Unbreakable, so true sets one").isTrue();
        assertThat(voucher.definedItems().get("imported_4").item().unbreakable()).isFalse();
        assertThat(voucher.definedItems().get("imported_5").item().unbreakable())
            .as("a second true removes the Unbreakable the first set").isFalse();
        assertThat(voucher.definedItems().get("imported_6").item().unbreakable()).isFalse();
        String breakable = ": if the nexo item ruby_sword is unbreakable, CrazyVouchers makes it breakable, also with"
            + " Unbreakable-Item:true, while ProVouchers keeps it unbreakable";
        assertThat(result.warnings()).contains("tough: items line 1" + breakable, "tough: items line 2" + breakable,
            "tough: items line 6: Item 'nexo@ruby_sword' gives a new item, so CrazyVouchers drops the options before"
                + " it but Name and Lore, and so does the import");
        assertThat(result.warnings()).noneMatch(w -> w.endsWith(breakable) && !w.startsWith("tough: items line 1")
            && !w.startsWith("tough: items line 2"));
        assertThat(heldLines(result)).isEmpty();
    }

    @Test
    void warnsThatANewItemDropsTheBannerPatternsBeforeIt() throws Exception {
        writeVoucher("Flags", """
            voucher:
              item: 'paper'
              items:
                - 'Item:white_banner, red:stripe_top, Item:nexo@flag'
                - 'Item:shield, blue:cross, Item:nothing_real'
                - 'Item:white_banner, red:stripe_top, Item:red_banner'
            """);
        MigrationReport result = importer(new VoucherRegistry()).migrate();

        Voucher voucher = importedVoucher("flags");
        assertThat(voucher.enabled()).isTrue();
        assertThat(voucher.definedItems().get("imported_1").item().customItem()).isEqualTo("nexo:flag");
        assertThat(voucher.definedItems().get("imported_2").item().material()).isEqualTo("STONE");
        assertThat(voucher.definedItems().get("imported_3").item().material()).isEqualTo("RED_BANNER");
        String drops = " gives a new item, so CrazyVouchers drops the options before it but Name and Lore, and so does"
            + " the import";
        String patterns = ": a banner or shield takes patterns from the options CrazyVouchers reads as enchantments,"
            + " which the import does not convert";
        assertThat(result.warnings()).contains("flags: items line 1: Item 'nexo@flag'" + drops,
            "flags: items line 2: Item 'nothing_real'" + drops, "flags: items line 3" + patterns);
        assertThat(result.warnings()).as("a vanilla Item keeps the patterns, and a new item has none")
            .noneMatch(w -> w.startsWith("flags: items line 3: Item ") || w.equals("flags: items line 1" + patterns)
                || w.equals("flags: items line 2" + patterns));
        assertThat(heldLines(result)).isEmpty();
    }

    @Test
    void importsNoHiddenTooltipThatCrazyVouchersShowsAgainAfterHidingAComponent() throws Exception {
        writeConfig("""
            root:
              use-different-items-layout: true
            """);
        writeVoucher("Tooltip", """
            voucher:
              item: 'paper'
              components:
                hide-tooltip: true
                hide-tooltip-advanced: [ 'enchantments' ]
              items:
                sword:
                  material: 'diamond_sword'
                  hide-tool-tip: true
                  hide-tooltip-advanced: [ 'attribute_modifiers' ]
                plain:
                  material: 'diamond'
                  hide-tool-tip: true
                  hide-tooltip-advanced: [ '' ]
                typo:
                  material: 'diamond_sword'
                  hide-tool-tip: true
                  hide-tooltip-advanced: [ 'enchantment' ]
                waxed:
                  material: 'diamond_sword'
                  hide-tool-tip: true
                  hide-tooltip-advanced: [ 'waxed' ]
                mixed:
                  material: 'diamond_sword'
                  hide-tool-tip: true
                  hide-tooltip-advanced: [ 'map_color', 'waxed' ]
                dispense:
                  material: 'diamond_sword'
                  hide-tool-tip: true
                  hide-tooltip-advanced: [ 'dispense_behavior' ]
                sulfur:
                  material: 'diamond_sword'
                  hide-tool-tip: true
                  hide-tooltip-advanced: [ 'sulfur_cube_content' ]
                split:
                  material: 'diamond_sword'
                  hide-tool-tip: true
                  hide-tooltip-advanced: [ 'map_color', 'dispense_behavior' ]
            """);
        writeVoucher("Typo-Tooltip", """
            voucher:
              item: 'paper'
              components:
                hide-tooltip: true
                hide-tooltip-advanced: [ 'enchantment' ]
              commands: [ 'give {player} diamond 1' ]
            """);
        MigrationReport result = importer(new VoucherRegistry()).migrate();

        Voucher voucher = importedVoucher("tooltip");
        assertThat(voucher.enabled()).isTrue();
        assertThat(voucher.item().hideTooltip()).isFalse();
        assertThat(voucher.definedItems().get("imported_1").item().hideTooltip()).isFalse();
        assertThat(voucher.definedItems().get("imported_2").item().hideTooltip())
            .as("Fusion skips an empty id").isTrue();
        assertThat(voucher.definedItems().get("imported_3").item().hideTooltip())
            .as("Fusion skips an id that names no data component").isTrue();
        assertThat(voucher.definedItems().get("imported_4").item().hideTooltip()).isTrue();
        assertThat(voucher.definedItems().get("imported_5").item().hideTooltip())
            .as("each version of 26.1 to 26.4 has one of the two").isFalse();
        assertThat(voucher.definedItems().get("imported_6").item().hideTooltip())
            .as("only 26.4 has the component").isTrue();
        assertThat(voucher.definedItems().get("imported_7").item().hideTooltip())
            .as("26.1 lacks the component").isTrue();
        assertThat(voucher.definedItems().get("imported_8").item().hideTooltip())
            .as("26.3 has neither of the two").isTrue();
        assertThat(importedVoucher("typo-tooltip").item().hideTooltip()).isTrue();
        assertThat(result.warnings()).contains(
            "tooltip: components.hide-tooltip is not imported, since CrazyVouchers shows the tooltip again once"
                + " components.hide-tooltip-advanced hides a component",
            "tooltip: items entry 'sword': hide-tool-tip is not imported, since CrazyVouchers shows the tooltip again"
                + " once hide-tooltip-advanced hides a component",
            "tooltip: items entry 'waxed': hide-tooltip-advanced hides a component only on Minecraft 26.3 and 26.4,"
                + " on which CrazyVouchers shows the tooltip again, while the import keeps hide-tool-tip",
            "tooltip: items entry 'waxed': hide-tooltip-advanced is not imported, since ProVouchers hides the whole"
                + " tooltip or none of it",
            "tooltip: items entry 'mixed': hide-tool-tip is not imported, since CrazyVouchers shows the tooltip again"
                + " once hide-tooltip-advanced hides a component",
            "tooltip: items entry 'dispense': hide-tooltip-advanced hides a component only on Minecraft 26.4, on which"
                + " CrazyVouchers shows the tooltip again, while the import keeps hide-tool-tip",
            "tooltip: items entry 'dispense': hide-tooltip-advanced is not imported, since ProVouchers hides the"
                + " whole tooltip or none of it",
            "tooltip: items entry 'sulfur': hide-tooltip-advanced hides a component only on Minecraft 26.2, 26.3 and"
                + " 26.4, on which CrazyVouchers shows the tooltip again, while the import keeps hide-tool-tip",
            "tooltip: items entry 'split': hide-tooltip-advanced hides a component only on Minecraft 26.1, 26.2 and"
                + " 26.4, on which CrazyVouchers shows the tooltip again, while the import keeps hide-tool-tip");
        assertThat(result.warnings()).noneMatch(w -> w.startsWith("tooltip: items entry 'plain'")
            || w.startsWith("tooltip: items entry 'typo'") || w.startsWith("typo-tooltip: components.hide-tooltip"));
        assertThat(heldLines(result)).isEmpty();
    }

    @Test
    void importsNoHiddenTooltipWhenMapColorAndAComponentOfEveryLaterVersionAreHidden() throws Exception {
        writeConfig("""
            root:
              use-different-items-layout: true
            """);
        List<String> later = List.of("sulfur_cube_content", "attack_animation", "block_transformer", "brewing_fuel",
            "compostable", "cooking_fuel", "cushion/color", "interact_animation", "mob_visibility",
            "provides_pottery_pattern", "sign_text_back", "sign_text_front", "villager_food", "waxed");
        StringBuilder yaml = new StringBuilder("voucher:\n  item: 'paper'\n  items:\n");
        for (int i = 0; i < later.size(); i++) {
            yaml.append("    entry_").append(i + 1).append(":\n")
                .append("      material: 'diamond_sword'\n")
                .append("      hide-tool-tip: true\n")
                .append("      hide-tooltip-advanced: [ 'map_color', '").append(later.get(i)).append("' ]\n");
        }
        writeVoucher("Later", yaml.toString());
        MigrationReport result = importer(new VoucherRegistry()).migrate();

        Voucher voucher = importedVoucher("later");
        for (int i = 0; i < later.size(); i++) {
            assertThat(voucher.definedItems().get("imported_" + (i + 1)).item().hideTooltip())
                .as("%s is of 26.3 and 26.4, which map_color is not", later.get(i)).isFalse();
        }
        assertThat(heldLines(result)).isEmpty();
    }

    @Test
    void warnsThatCrazyVouchersRemovesTheGlintAnItemHasByDefault() throws Exception {
        writeConfig("""
            root:
              use-different-items-layout: true
            """);
        writeVoucher("Star", """
            voucher:
              item: 'nether_star'
              glowing: 'remove_glow'
              commands: [ 'give {player} diamond 1' ]
            """);
        writeVoucher("Star-Lines", """
            voucher:
              item: 'paper'
              glowing: 'false'
              items:
                - 'Item:nether_star, Glowing:false'
                - 'Glowing:false, Item:nether_star'
                - 'Item:experience_bottle, sharpness:1, Glowing:no'
                - 'Item:written_book, Glowing:false, Glowing:true'
                - 'Item:nexo@ticket, Glowing:false'
                - 'Item:nether_star, Glowing:false, Item:nothing_real, Item:nether_star'
            """);
        writeVoucher("Star-Keyed", """
            voucher:
              item: 'paper'
              items:
                crystal:
                  material: 'end_crystal'
                  settings:
                    glowing: 'remove_glow'
                saved:
                  material: 'stone'
                  data: 'SGVsbG8='
                  settings:
                    glowing: 'false'
                plain:
                  material: 'diamond'
                  settings:
                    glowing: 'remove_glow'
                ticket:
                  material: 'nexo@ticket'
                  settings:
                    glowing: 'false'
            """);
        MigrationReport result = importer(new VoucherRegistry()).migrate();

        String kept = ", which ProVouchers keeps; not imported";
        assertThat(result.warnings()).contains(
            "star: item: glowing 'remove_glow' makes CrazyVouchers remove the default glint of the nether_star" + kept,
            "star-lines: items line 1: Glowing 'false' makes CrazyVouchers remove the default glint of the nether_star"
                + kept,
            "star-lines: items line 5: Glowing 'false' makes CrazyVouchers remove any glint the nexo item ticket has"
                + " without an enchantment" + kept,
            "star-lines: items line 6: Item 'nothing_real' gives a new item, so CrazyVouchers drops the options before"
                + " it but Name and Lore, and so does the import",
            "star-keyed: items entry 'crystal': settings.glowing 'remove_glow' makes CrazyVouchers remove the default"
                + " glint of the end_crystal" + kept,
            "star-keyed: items entry 'saved': settings.glowing 'false' makes CrazyVouchers remove any glint the item"
                + " read from data has without an enchantment" + kept,
            "star-keyed: items entry 'ticket': settings.glowing 'false' makes CrazyVouchers remove any glint the nexo"
                + " item ticket has without an enchantment" + kept);
        assertThat(result.warnings()).noneMatch(w -> w.startsWith("star-lines: item:")
            || w.startsWith("star-lines: items line 2") || w.startsWith("star-lines: items line 3")
            || w.startsWith("star-lines: items line 6") && w.contains("glint")
            || w.startsWith("star-keyed: items entry 'plain'") || w.contains("remove the default glint of the written"));
        assertThat(importedVoucher("star").enabled()).isTrue();
        assertThat(heldLines(result)).isEmpty();
    }

    /**
     * {@code random-commands} entries, indented under the key: {@code unweighted} entries without a weight, then
     * {@code weighted} entries of weight 1.
     */
    private static String randomEntries(int unweighted, int weighted) {
        StringBuilder entries = new StringBuilder();
        for (int i = 1; i <= unweighted; i++) {
            entries.append("    \"u").append(i).append("\":\n      commands: [ 'give {player} dirt ").append(i)
                .append("' ]\n");
        }
        for (int i = 1; i <= weighted; i++) {
            entries.append("    \"w").append(i).append("\":\n      weight: 1\n      commands: [ 'give {player} stone ")
                .append(i).append("' ]\n");
        }
        return entries.toString();
    }

    private ConfigManager configManager(VoucherRegistry registry) {
        HookRegistry hooks = new HookRegistry();
        return new ConfigManager(plugins.resolve("ProVouchers").toFile(), registry,
            new ConditionRegistry(new Text(), hooks), new ItemResolver(hooks), effect -> true, material -> true);
    }

    private void writeConfig(String content) throws Exception {
        Path cv = Files.createDirectories(plugins.resolve("CrazyVouchers"));
        Files.writeString(cv.resolve("config.yml"), content);
    }

    private void writeVoucher(String name, String content) throws Exception {
        Path cv = Files.createDirectories(plugins.resolve("CrazyVouchers/vouchers"));
        Files.writeString(cv.resolve(name + ".yml"), content);
    }

    private void writeCode(String name, String content) throws Exception {
        Path cv = Files.createDirectories(plugins.resolve("CrazyVouchers/codes"));
        Files.writeString(cv.resolve(name + ".yml"), content);
    }

    private File importedFile(String path) {
        return plugins.resolve("ProVouchers/" + path + ".yml").toFile();
    }

    private VoucherCode importedCode(String id) {
        return VoucherParser.parseCode(YamlConfiguration.loadConfiguration(importedFile("codes/" + id)), id);
    }

    private static List<String> heldLines(MigrationReport report) {
        return report.warnings().stream().filter(line -> line.startsWith(CrazyVouchersMigrator.HELD)).toList();
    }

    /** A player that records the plain text of every chat message it is sent. */
    private static Player player(List<String> received) {
        return (Player) Proxy.newProxyInstance(Player.class.getClassLoader(), new Class<?>[] {Player.class},
            (proxy, method, args) -> {
                if (method.getName().equals("sendMessage") && args != null && args.length == 1
                    && args[0] instanceof Component message) {
                    received.add(PlainTextComponentSerializer.plainText().serialize(message));
                }
                return method.getName().equals("locale") ? Locale.ENGLISH : null;
            });
    }

    private static YamlConfiguration yaml(String content) throws Exception {
        YamlConfiguration config = new YamlConfiguration();
        config.loadFromString(content);
        return config;
    }
}

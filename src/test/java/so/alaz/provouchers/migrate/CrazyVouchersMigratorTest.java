package so.alaz.provouchers.migrate;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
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
import so.alaz.provouchers.voucher.Voucher;
import so.alaz.provouchers.voucher.VoucherCode;
import so.alaz.provouchers.voucher.VoucherRegistry;

import java.io.File;
import java.lang.reflect.Proxy;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

import static org.assertj.core.api.Assertions.assertThat;

class CrazyVouchersMigratorTest {

    @TempDir
    Path plugins;

    private CrazyVouchersMigrator importer(VoucherRegistry registry) throws Exception {
        Path dataFolder = plugins.resolve("ProVouchers");
        Files.createDirectories(dataFolder);
        return new CrazyVouchersMigrator(dataFolder.toFile(), registry);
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
                    - 'BLOCK.AMETHYST_BLOCK.STEP'
            """);
        CrazyVouchersMigrator migrator = importer(new VoucherRegistry());
        assertThat(migrator.isPresent()).isTrue();
        MigrationReport result = migrator.migrate();
        assertThat(result.imported()).containsExactly("voucher rank-up");

        Voucher voucher = importedVoucher("rank-up");
        assertThat(voucher.enabled()).as("has-argument: true").isFalse();
        assertThat(heldLines(result)).singleElement().asString()
            .startsWith("held for review: voucher rank-up: has-argument is true");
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
        // An inline weight is dropped when the entry sets an explicit weight.
        assertThat(voucher.randomRewards().get(0).rewards().get(0).payload())
            .isEqualTo("eco give %player% 100");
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
        assertThat(voucher.maxUses()).isEqualTo(10);
        assertThat(voucher.item().damage()).isEqualTo(50);
        assertThat(voucher.item().trim()).isEqualTo(new so.alaz.provouchers.voucher.ItemTrim("quartz", "sentry"));
        assertThat(voucher.conditionMaps()).hasSize(2);
        assertThat(voucher.conditionMaps().get(0)).containsEntry("type", "world")
            .containsEntry("deny", "Wrong world.");
        assertThat(voucher.conditionMaps().get(1)).containsEntry("type", "permission")
            .containsEntry("permission", "vouchers.use.gated");
        assertThat(result.warnings()).anyMatch(w -> w.contains("override-anti-dupe"))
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
        assertThat(code.maxUses()).isEqualTo(5);
        assertThat(code.rewards().get(0).payload()).isEqualTo("eco give %player% 10000");
        assertThat(code.effects()).isNotNull();
        assertThat(code.effects().sound()).startsWith("block.note_block.pling");
        assertThat(result.warnings()).noneMatch(w -> w.contains("sound/firework"));
    }

    @Test
    void importsLegacySectionsAndSkipsExistingIds() throws Exception {
        Path cv = plugins.resolve("CrazyVouchers");
        Files.createDirectories(cv);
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
    void importsValidColorAndReportsUnparseableOne() throws Exception {
        Path cv = plugins.resolve("CrazyVouchers/vouchers");
        Files.createDirectories(cv);
        Files.writeString(cv.resolve("Dyed.yml"), """
            voucher:
              item: 'leather_chestplate'
              settings:
                rgb: '122,33,57'
            """);
        Files.writeString(cv.resolve("Bad-Dye.yml"), """
            voucher:
              item: 'leather_chestplate'
              settings:
                color: 'gold'
            """);
        MigrationReport result = importer(new VoucherRegistry()).migrate();

        assertThat(importedVoucher("dyed").item().color()).isEqualTo("122,33,57");
        assertThat(importedVoucher("bad-dye").item().color()).isNull();
        assertThat(result.warnings()).anyMatch(w -> w.contains("item color 'gold'"));
    }

    @Test
    void reportsInvalidItemModel() throws Exception {
        Path cv = plugins.resolve("CrazyVouchers/vouchers");
        Files.createDirectories(cv);
        Files.writeString(cv.resolve("Bad-Model.yml"), """
            voucher:
              item: 'paper'
              components:
                item-model:
                  namespace: 'MyPack'
                  key: 'wand'
            """);
        MigrationReport result = importer(new VoucherRegistry()).migrate();

        assertThat(importedVoucher("bad-model").item().itemModel()).isNull();
        assertThat(result.warnings()).anyMatch(w -> w.contains("item-model 'MyPack:wand'"));
    }

    @Test
    void reportsLimiterWithoutLimit() throws Exception {
        Path cv = plugins.resolve("CrazyVouchers/vouchers");
        Files.createDirectories(cv);
        Files.writeString(cv.resolve("No-Limit.yml"), """
            voucher:
              item: 'paper'
              options:
                limiter:
                  toggle: true
            """);
        MigrationReport result = importer(new VoucherRegistry()).migrate();

        assertThat(importedVoucher("no-limit").maxUses()).isEqualTo(-1);
        assertThat(result.warnings()).anyMatch(w -> w.contains("limiter is enabled but has no positive limit"));
    }

    @Test
    void warnsWhenChanceCommandsCompeteWithMultipleUnweighted() throws Exception {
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

        assertThat(result.warnings()).anyMatch(w -> w.contains("weighted pool"));
    }

    @Test
    void blankItemDefaultsToPaper() throws Exception {
        Path cv = plugins.resolve("CrazyVouchers/vouchers");
        Files.createDirectories(cv);
        Files.writeString(cv.resolve("Blank.yml"), """
            voucher:
              item: ''
              name: '&aThing'
            """);
        importer(new VoucherRegistry()).migrate();

        assertThat(importedVoucher("blank").item().material()).isEqualTo("PAPER");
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
        MigrationReport result = importer(new VoucherRegistry()).migrate();

        assertThat(importedVoucher("rank-command").enabled()).isFalse();
        assertThat(importedVoucher("rank-lore").enabled()).isFalse();
        assertThat(heldLines(result)).containsExactlyInAnyOrder(
            "held for review: voucher rank-command: a converted line other than the name and lore uses {arg},"
                + " which CrazyVouchers leaves as written on a voucher without has-argument, while ProVouchers"
                + " writes %arg%, which a reward fills with nothing",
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
        assertThat(mixed.maxUses()).isEqualTo(4);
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
        HookRegistry hooks = new HookRegistry();
        ConfigManager manager = new ConfigManager(dataFolder, registry, new ConditionRegistry(new Text(), hooks),
            new ItemResolver(hooks), effect -> true, material -> true);

        assertThat(manager.reload()).isEmpty();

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

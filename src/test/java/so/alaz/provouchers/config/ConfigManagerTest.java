package so.alaz.provouchers.config;

import org.bukkit.Material;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import so.alaz.provouchers.condition.ConditionRegistry;
import so.alaz.provouchers.hook.HookRegistry;
import so.alaz.provouchers.migrate.CrazyVouchersMigrator;
import so.alaz.provouchers.platform.Text;
import so.alaz.provouchers.util.Expiry;
import so.alaz.provouchers.voucher.ItemResolver;
import so.alaz.provouchers.voucher.VoucherBundle;
import so.alaz.provouchers.voucher.VoucherCode;
import so.alaz.provouchers.voucher.VoucherRegistry;

import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/** Loading voucher and code files from the data folder. */
class ConfigManagerTest {

    private static final String GOOD_CODE = """
        rewards:
          - "message: <green>hi"
        uses-per-player: 1
        """;
    private static final String TAB_INDENTED_CODE = """
        rewards:
          - "message: <green>hi"
        \tuses-per-player: 1
        """;
    private static final String UNCLOSED_QUOTE_VOUCHER = """
        item:
          material: PAPER
        rewards:
          - "message: hi
        """;
    private static final Set<String> EFFECTS = Set.of("speed", "strength", "jump_boost");
    /** Stands in for {@link Material#isItem()}, which needs a running server. */
    private static final Set<Material> NOT_ITEMS = Set.of(Material.CARROTS, Material.POTATOES, Material.REDSTONE_WIRE);
    private static final String TAB_PROBLEM =
        "found character '\\t(TAB)' that cannot start any token. (Do not use \\t(TAB) for indentation)";
    private static final String VOUCHER_ARG_NOTE = ": uses %arg%, which is always empty when a held voucher is"
        + " redeemed; only a Stash card from /voucher stashgive with an argument fills it";

    @TempDir
    Path data;

    private Path vouchers;
    private Path codes;
    private VoucherRegistry registry;
    private ConfigManager manager;

    @BeforeEach
    void setUp() throws Exception {
        vouchers = Files.createDirectories(data.resolve("vouchers"));
        codes = Files.createDirectories(data.resolve("codes"));
        registry = new VoucherRegistry();
        manager = manager(data, registry);
    }

    private static ConfigManager manager(Path dataFolder, VoucherRegistry into) {
        HookRegistry hooks = new HookRegistry();
        return new ConfigManager(dataFolder.toFile(), into, new ConditionRegistry(new Text(), hooks),
            new ItemResolver(hooks), ConfigManagerTest::knownEffect, material -> !NOT_ITEMS.contains(material));
    }

    /** A voucher file whose one reward is the command {@code command}. */
    private static String voucher(String command) {
        return "item:\n  material: PAPER\nrewards:\n  - \"command: " + command + "\"\n";
    }

    private static void copyResource(String resource, Path folder) throws Exception {
        try (InputStream in = ConfigManagerTest.class.getResourceAsStream(resource)) {
            assertThat(in).as("bundled resource %s", resource).isNotNull();
            Files.copy(in, folder.resolve(Path.of(resource).getFileName().toString()));
        }
    }

    private static boolean knownEffect(String key) {
        String name = key.toLowerCase(Locale.ROOT);
        return EFFECTS.contains(name.startsWith("minecraft:") ? name.substring("minecraft:".length()) : name);
    }

    @Test
    void failsAVoucherWithAnUnknownEffectAndNamesTheReward() throws Exception {
        Files.writeString(vouchers.resolve("buff.yml"), """
            item:
              material: PAPER
            rewards:
              - "effect: sped 30s"
            """);

        assertThat(manager.reload()).containsExactly("buff.yml: unknown potion effect 'sped' in effect "
            + "reward 'sped 30s'");
        assertThat(registry.getVoucher("buff")).isEmpty();
    }

    @Test
    void failsAVoucherWhoseMaterialIsNotAnItem() throws Exception {
        Files.writeString(vouchers.resolve("crop.yml"), """
            item:
              material: carrots
            """);

        assertThat(manager.reload()).containsExactly("crop.yml: item.material 'carrots' is not an obtainable item");
        assertThat(registry.getVoucher("crop")).isEmpty();
    }

    @Test
    void failsAVoucherWhoseDefinedItemMaterialIsNotAnItem() throws Exception {
        Files.writeString(vouchers.resolve("farm.yml"), """
            item:
              material: PAPER
            items:
              seeds:
                material: minecraft:potatoes
            rewards:
              - "item: @seeds 4"
            """);

        assertThat(manager.reload())
            .containsExactly("farm.yml: items.seeds.material 'minecraft:potatoes' is not an obtainable item");
        assertThat(registry.getVoucher("farm")).isEmpty();
    }

    @Test
    void loadsAVoucherWithAnItemMaterialAndASkullWhoseMaterialGoesUnused() throws Exception {
        Files.writeString(vouchers.resolve("key.yml"), """
            item:
              material: TRIPWIRE_HOOK
            """);
        Files.writeString(vouchers.resolve("head.yml"), """
            item:
              material: REDSTONE_WIRE
              skull:
                source: texture
                value: "eyJ0ZXh0dXJlcyI6..."
            """);

        assertThat(manager.reload()).isEmpty();
        assertThat(registry.getVoucher("key")).isPresent();
        assertThat(registry.getVoucher("head")).isPresent();
    }

    @Test
    void loadsCustomItemsWhoseMaterialIsNotAnItem() throws Exception {
        Files.writeString(vouchers.resolve("ruby.yml"), """
            item:
              material: TRIPWIRE
              custom: "itemsadder:pack:ruby_block"
            items:
              gem:
                material: REDSTONE_WIRE
                custom: "itemsadder:pack:ruby"
            rewards:
              - "item: @gem 1"
            """);

        assertThat(manager.reload()).noneMatch(error -> error.contains("is not an obtainable item"));
        assertThat(registry.getVoucher("ruby")).isPresent();
    }

    @Test
    void suggestsTheCurrentKeyForAnOldBukkitName() throws Exception {
        Files.writeString(codes.resolve("buff.yml"), """
            random-rewards:
              - weight: 1
                rewards:
                  - "potion: INCREASE_DAMAGE 1m 2"
            """);

        assertThat(manager.reload()).containsExactly("buff.yml: unknown potion effect 'INCREASE_DAMAGE' in effect "
            + "reward 'INCREASE_DAMAGE 1m 2' (did you mean 'strength'?)");
        assertThat(registry.findCode("buff")).isNull();
    }

    @Test
    void loadsAKnownEffectAndLeavesAPlaceholderKeyForRedeem() throws Exception {
        Files.writeString(codes.resolve("buff.yml"), """
            has-argument: true
            rewards:
              - "effect: minecraft:SPEED 2m 2"
              - "effect: %arg% 30s"
            """);

        assertThat(manager.reload()).isEmpty();
        assertThat(registry.findCode("buff").rewards()).hasSize(2);
    }

    @Test
    void notesRewardListPlaceholdersThatListNothingOrSitOutsideTheLoreAndStillLoads() throws Exception {
        Files.writeString(vouchers.resolve("crate.yml"), """
            display-name: "<gold>Crate %rewards%"
            lore:
              - "%rewards%"
              - "<gray>One of: %random-rewards%"
            item:
              material: PAPER
            items:
              key:
                lore:
                  - "%random-rewards%"
                item:
                  material: TRIPWIRE_HOOK
            rewards:
              - "command: crates give %player% vote 1"
              - "50% currency: take 5"
            """);

        assertThat(manager.reload()).containsExactly(
            "crate.yml: %rewards% and %random-rewards% work only in a voucher's lore; the display name and the"
                + " items: map show them as written",
            "crate.yml: the lore uses %rewards%, but no line of rewards: is an item, currency given, XP, a rank"
                + " added, an effect, a voucher or a bundle, so that lore line is left out",
            "crate.yml: the lore uses %random-rewards%, but the voucher has no random-rewards, so that lore line"
                + " is left out");
        assertThat(registry.getVoucher("crate")).isPresent();
    }

    @Test
    void notesARewardListPlaceholderInTheItemsMapAlone() throws Exception {
        Files.writeString(vouchers.resolve("crate.yml"), """
            item:
              material: PAPER
            items:
              key:
                name: "<gold>Key %rewards%"
                item:
                  material: TRIPWIRE_HOOK
            rewards:
              - "item: DIAMOND"
            """);

        assertThat(manager.reload()).containsExactly(
            "crate.yml: %rewards% and %random-rewards% work only in a voucher's lore; the display name and the"
                + " items: map show them as written");
    }

    @Test
    void judgesALineWithBothPlaceholdersByTheOneWrittenFirst() throws Exception {
        Files.writeString(vouchers.resolve("crate.yml"), """
            lore:
              - "<gray>Contents: %rewards% %random-rewards%"
            item:
              material: PAPER
            rewards:
              - "item: DIAMOND 3"
            """);

        assertThat(manager.reload()).containsExactly("crate.yml: a lore line holds both %rewards% and"
            + " %random-rewards%; it lists only the one written first and leaves the other out, so put them on"
            + " separate lines");
    }

    @Test
    void doesNotNoteRewardListPlaceholdersWithSomethingToList() throws Exception {
        Files.writeString(vouchers.resolve("crate.yml"), """
            lore:
              - "%rewards%"
              - "<white>» %random-rewards%"
            item:
              material: PAPER
            rewards:
              - "command: say hi"
              - "item: DIAMOND 3"
            random-rewards:
              - weight: 1
                rewards:
                  - "message: hi"
            """);
        Files.writeString(vouchers.resolve("plain.yml"), """
            lore:
              - "<gray>No list here."
            item:
              material: PAPER
            rewards:
              - "command: say hi"
            """);

        assertThat(manager.reload()).isEmpty();
    }

    @Test
    void notesACodeThatUsesTheArgumentWithoutHasArgumentAndStillLoadsIt() throws Exception {
        Files.writeString(codes.resolve("refer.yml"), """
            rewards:
              - "message: hi"
            random-rewards:
              - weight: 1
                rewards:
                  - "broadcast: <green>%player% was referred by %arg%!"
            """);

        assertThat(manager.reload()).containsExactly("refer.yml: uses %arg% without has-argument: true, so /voucher"
            + " redeem refuses an argument for it and %arg% is always empty; add has-argument: true to take one");
        assertThat(registry.findCode("refer")).isNotNull();
    }

    @Test
    void notesEachFileThatHoldsTheCrazyVouchersRandomAmountAndStillLoadsIt() throws Exception {
        Files.writeString(vouchers.resolve("dice.yml"), """
            item:
              material: PAPER
            rewards:
              - "command: give %player% diamond {random}:1-5"
            """);
        Files.writeString(vouchers.resolve("modern.yml"), """
            item:
              material: PAPER
            rewards:
              - "command: give %player% diamond {random:1-5}"
            """);
        Files.writeString(vouchers.resolve("token.yml"), """
            item:
              material: PAPER
            items:
              key:
                lore:
                  - "<gray>Worth {random}:1-3 keys"
                item:
                  material: TRIPWIRE_HOOK
            rewards:
              - "item: @key"
            """);
        Files.writeString(codes.resolve("roll.yml"), """
            rewards:
              - "message: You rolled {random}:2-4"
            """);

        String notice = ": holds {random}:, the CrazyVouchers random amount, which ProVouchers never expands, so it"
            + " stays as written; write %random:min-max% for a whole number from min to max";
        assertThat(manager.reload()).containsExactly(
            "dice.yml" + notice,
            "modern.yml: uses deprecated curly-brace placeholders ({player}, {arg}, {random:..}); switch to"
                + " %player%, %arg%, and %random:..% (the curly-brace form still works for now)",
            "token.yml" + notice,
            "roll.yml" + notice);
        assertThat(registry.getVoucher("dice")).isPresent();
        assertThat(registry.findCode("roll")).isNotNull();
    }

    @Test
    void leavesTheNodeOfAPermissionConditionOutOfThePlaceholderNotes() throws Exception {
        Files.writeString(vouchers.resolve("gate.yml"), """
            item:
              material: PAPER
            rewards:
              - "command: give %player% diamond 1"
            conditions:
              - type: permission
                permission: "vouchers.{player}.{random}:1-2"
            """);
        Files.writeString(codes.resolve("spring.yml"), """
            rewards:
              - "command: eco give %player% 25"
            conditions:
              - type: Permission
                permission: "vouchers.code.{arg}"
            """);
        Files.writeString(codes.resolve("curly.yml"), """
            rewards:
              - "command: eco give {player} 25"
            conditions:
              - type: permission
                permission: "vouchers.code.{player}"
            """);
        Files.writeString(codes.resolve("deny.yml"), """
            rewards:
              - "command: eco give %player% 25"
            conditions:
              - type: permission
                permission: "vouchers.code.spring"
                deny: "<red>Roll {random}:1-2 again."
            """);

        assertThat(manager.reload()).containsExactly(
            "curly.yml: uses deprecated curly-brace placeholders ({player}, {arg}, {random:..}); switch to %player%,"
                + " %arg%, and %random:..% (the curly-brace form still works for now)",
            "deny.yml: holds {random}:, the CrazyVouchers random amount, which ProVouchers never expands, so it stays"
                + " as written; write %random:min-max% for a whole number from min to max");
        assertThat(registry.getVoucher("gate")).isPresent();
        assertThat(registry.findCode("spring")).isNotNull();
        assertThat(registry.findCode("deny")).isNotNull();
    }

    @Test
    void notesACodeWhoseWebhookTemplateUsesTheArgumentWithoutHasArgument() throws Exception {
        Files.writeString(codes.resolve("refer.yml"), """
            discord-webhooks:
              log:
                url: "https://discord.com/api/webhooks/1/abc"
                payload:
                  content: "Referred by %arg%"
            rewards:
              - "discord: @log"
            """);

        assertThat(manager.reload()).containsExactly("refer.yml: uses %arg% without has-argument: true, so /voucher"
            + " redeem refuses an argument for it and %arg% is always empty; add has-argument: true to take one");
    }

    @Test
    void notesAVoucherWrittenLikeTheCrazyVouchersArgumentExampleAndStillLoadsIt() throws Exception {
        Files.writeString(vouchers.resolve("rank-voucher.yml"), """
            display-name: "<blue>Rank Voucher <aqua>%arg%"
            lore:
              - "<gray>Ranks you up to <red>%arg%"
              - "<dark_gray>Right click to redeem."
            item:
              material: PAPER
            has-argument: true
            rewards:
              - "command: lp user %player% parent group set %arg%"
              - "message: <gray>You are now ranked <gold>%arg%<gray>."
            """);

        assertThat(manager.reload()).containsExactly("rank-voucher.yml" + VOUCHER_ARG_NOTE);
        assertThat(registry.getVoucher("rank-voucher")).isPresent();
    }

    @Test
    void notesAnImportedCopyOfTheCrazyVouchersArgumentExampleOnce(@TempDir Path plugins) throws Exception {
        Path cv = Files.createDirectories(plugins.resolve("CrazyVouchers/vouchers"));
        Files.writeString(cv.resolve("Example-Arg.yml"), """
            voucher:
              item: 'paper'
              name: '<blue>Rank Voucher <aqua>{arg}'
              lore:
                - '<gray>Ranks you up to <red>{arg}'
              glowing: 'none'
              has-argument: true
              commands:
                - 'lp user {player} parent group set {arg}'
              options:
                message: '<gray>You are now ranked <gold>{arg}<gray>.'
            """);
        Path imported = Files.createDirectories(plugins.resolve("ProVouchers"));
        VoucherRegistry loaded = new VoucherRegistry();
        CrazyVouchersMigrator migrator = new CrazyVouchersMigrator(imported.toFile(), loaded, List::of, name -> false);
        assertThat(migrator.migrate().imported()).containsExactly("voucher example-arg");

        assertThat(manager(imported, loaded).reload()).filteredOn(error -> error.contains("%arg%"))
            .containsExactly("example-arg.yml" + VOUCHER_ARG_NOTE);
        assertThat(loaded.getVoucher("example-arg")).isPresent();
    }

    @Test
    void notesAVoucherForStashgiveThatUsesTheArgumentEverywhereOnce() throws Exception {
        Files.writeString(vouchers.resolve("tag.yml"), """
            item:
              material: NAME_TAG
            discord-webhooks:
              log:
                url: "https://discord.com/api/webhooks/1/abc"
                payload:
                  content: "%player% unlocked the %arg% tag"
            rewards:
              - "command: lp user %player% permission settemp tags.%arg% true 30d"
              - "message: <green>You unlocked the %arg% tag."
              - "discord: @log"
            random-rewards:
              - weight: 1
                rewards:
                  - "broadcast: <gold>%player% unlocked %arg%"
            """);
        Files.writeString(vouchers.resolve("webhook.yml"), """
            item:
              material: PAPER
            discord-webhooks:
              log:
                url: "https://discord.com/api/webhooks/1/abc"
                payload:
                  content: "Given for %arg%"
            rewards:
              - "discord: @log"
            """);
        Files.writeString(vouchers.resolve("legacy.yml"), """
            item:
              material: PAPER
            rewards:
              - "command: lp user {player} parent add {arg}"
            """);

        assertThat(manager.reload()).containsExactly(
            "legacy.yml: uses deprecated curly-brace placeholders ({player}, {arg}, {random:..}); switch to %player%,"
                + " %arg%, and %random:..% (the curly-brace form still works for now)",
            "legacy.yml" + VOUCHER_ARG_NOTE,
            "tag.yml" + VOUCHER_ARG_NOTE,
            "webhook.yml" + VOUCHER_ARG_NOTE);
        assertThat(manager.reloadOne("tag")).containsExactly("tag.yml" + VOUCHER_ARG_NOTE);
    }

    @Test
    void theBundledExamplesAndValidFilesThatDoNotUseTheArgumentInAVoucherLoadWithNothingToNote() throws Exception {
        Path bundles = Files.createDirectories(data.resolve("bundles"));
        copyResource("/vouchers/example.yml", vouchers);
        copyResource("/codes/example.yml", codes);
        copyResource("/bundles/example.yml", bundles);
        Files.writeString(vouchers.resolve("timed.yml"), """
            lore:
              - "<gray>Expires %expiry%."
            item:
              material: PAPER
            expiry: 30d
            rewards:
              - "command: give %player% diamond 1"
            """);
        Files.writeString(codes.resolve("refer.yml"), """
            has-argument: true
            expiry: "2027-01-01"
            rewards:
              - "command: eco give %arg% 100"
            """);
        Files.writeString(codes.resolve("spring.yml"), GOOD_CODE + """
            expiry: "2027-01-01T00:00:00Z"
            active-from: "2026-03-01"
            codes: [SPRING-A, SPRING-B]
            """);
        Files.writeString(bundles.resolve("timed.yml"), "vouchers: [timed 2, example]\n");

        assertThat(manager.reload()).isEmpty();
        assertThat(registry.voucherIds()).containsExactly("example", "timed");
        assertThat(registry.codeCount()).isEqualTo(4);
        assertThat(registry.bundleIds()).containsExactly("example", "timed");
        assertThat(manager.reloadOne("timed")).isEmpty();
    }

    @Test
    void warnsOfACodeWhoseExpiryIsARelativeDurationAndStillLoadsIt() throws Exception {
        Files.writeString(codes.resolve("promo.yml"), GOOD_CODE + "expiry: 30d\n");
        Files.writeString(codes.resolve("spring.yml"), GOOD_CODE + "expiry: 12h\ncodes: [SPRING-A, SPRING-B]\n");

        assertThat(manager.reload()).containsExactly(
            "promo.yml: expiry '30d' is a relative duration, and a code has no give time to count it from, so the"
                + " code never expires; set a date such as 2026-12-31 instead",
            "spring.yml: expiry '12h' is a relative duration, and a code has no give time to count it from, so the"
                + " code never expires; set a date such as 2026-12-31 instead");
        assertThat(registry.findCode("promo")).isNotNull();
        assertThat(registry.findCode("SPRING-B")).isNotNull();
        assertThat(manager.reloadOne("promo")).containsExactly(
            "promo.yml: expiry '30d' is a relative duration, and a code has no give time to count it from, so the"
                + " code never expires; set a date such as 2026-12-31 instead");
    }

    @Test
    void warnsThatEveryRedeemRefusesACodeWhoseRelativeExpiryIsZeroOrLessAndStillLoadsIt() throws Exception {
        Files.writeString(codes.resolve("never.yml"), GOOD_CODE + "expiry: 0d\n");
        Files.writeString(codes.resolve("past.yml"), GOOD_CODE + "expiry: -1h\n");

        assertThat(manager.reload()).containsExactly(
            "never.yml: expiry '0d' is a relative duration of zero or less, so /voucher redeem refuses the code as"
                + " expired every time; set a date such as 2026-12-31 instead, or leave expiry out for a code that"
                + " never expires",
            "past.yml: expiry '-1h' is a relative duration of zero or less, so /voucher redeem refuses the code as"
                + " expired every time; set a date such as 2026-12-31 instead, or leave expiry out for a code that"
                + " never expires");
        Instant now = Instant.now();
        for (String key : List.of("never", "past")) {
            VoucherCode code = registry.findCode(key);
            assertThat(code).as(key).isNotNull();
            assertThat(Expiry.isExpired(Expiry.resolve(code.expiry(), now), now)).as(key).isTrue();
        }
    }

    @Test
    void reportsACodeFileThatIsNotValidYamlAndDoesNotLoadIt() throws Exception {
        Files.writeString(codes.resolve("broken.yml"), TAB_INDENTED_CODE);

        assertThat(manager.reload())
            .containsExactly("broken.yml is not valid YAML: " + TAB_PROBLEM + " at line 3, column 1");
        assertThat(registry.findCode("broken")).isNull();
        assertThat(registry.codeCount()).isZero();
    }

    @Test
    void reportsAVoucherFileThatIsNotValidYamlByItsParseProblem() throws Exception {
        Files.writeString(vouchers.resolve("broken.yml"), UNCLOSED_QUOTE_VOUCHER);

        assertThat(manager.reload())
            .containsExactly("broken.yml is not valid YAML: found unexpected end of stream at line 5, column 1");
        assertThat(registry.voucherCount()).isZero();
    }

    @Test
    void reloadingOneBrokenCodeKeepsTheCodeLoadedBefore() throws Exception {
        Files.writeString(codes.resolve("welcome.yml"), GOOD_CODE);
        assertThat(manager.reload()).isEmpty();

        Files.writeString(codes.resolve("welcome.yml"), TAB_INDENTED_CODE);

        assertThat(manager.reloadOne("welcome"))
            .containsExactly("welcome.yml is not valid YAML: " + TAB_PROBLEM + " at line 3, column 1");
        assertThat(registry.findCode("welcome")).isNotNull();
        assertThat(registry.findCode("welcome").rewards()).hasSize(1);
    }

    @Test
    void skipsFilesWhoseNameStartsWithADot() throws Exception {
        Files.writeString(codes.resolve("welcome.yml"), GOOD_CODE);
        byte[] appleDouble = new byte[82];
        System.arraycopy(new byte[] {0x00, 0x05, 0x16, 0x07, 0x00, 0x02, 0x00, 0x00}, 0, appleDouble, 0, 8);
        Files.write(codes.resolve("._welcome.yml"), appleDouble);
        Files.writeString(vouchers.resolve(".hidden.yml"), UNCLOSED_QUOTE_VOUCHER);

        assertThat(manager.reload()).isEmpty();
        assertThat(registry.codeCount()).isEqualTo(1);
        assertThat(registry.findCode("._welcome")).isNull();
        assertThat(manager.reloadOne("._welcome")).isNull();
    }

    @Test
    void theFileWhoseNameSortsLastByCharacterCodeWinsADuplicateCode() throws Exception {
        Files.writeString(codes.resolve("a.yml"), """
            code: SAME
            rewards:
              - "message: one"
              - "message: two"
            """);
        Files.writeString(codes.resolve("B.yml"), """
            code: SAME
            rewards:
              - "message: one"
            """);

        assertThat(manager.reload()).containsExactly("a.yml: code 'SAME' is also in B.yml; the one in a.yml is used");
        assertThat(registry.findCode("SAME").rewards()).hasSize(2);
    }

    @Test
    void reportsAValueYamlCannotConstructAndStillLoadsTheOtherFiles() throws Exception {
        Files.writeString(codes.resolve("bad.yml"), "rewards:\n  - \"message: hi\"\nmax-uses: !!int abc\n");
        Files.writeString(codes.resolve("welcome.yml"), GOOD_CODE);

        assertThat(manager.reload())
            .containsExactly("bad.yml is not valid YAML: NumberFormatException: For input string: \"abc\"");
        assertThat(registry.findCode("welcome")).isNotNull();
    }

    @Test
    void reportsACharacterYamlDoesNotAllowWithItsLineAndColumn() throws Exception {
        Files.writeString(codes.resolve("bell.yml"), "rewards:\n  - \"a\u0007b\"\n");

        assertThat(manager.reload()).containsExactly("bell.yml is not valid YAML: contains the character U+0007 "
            + "at line 2, column 7, which YAML does not allow");
    }

    @Test
    void locatesACharacterYamlDoesNotAllowPastTheFirstKilobyteOfACrlfFile() throws Exception {
        String padding = "# padding padding padding padding padding\r\n".repeat(40);
        Files.writeString(codes.resolve("bell.yml"), "rewards:\r\n" + padding + "  - \"a\u0007b\"\r\n");

        assertThat(manager.reload()).containsExactly("bell.yml is not valid YAML: contains the character U+0007 "
            + "at line 42, column 7, which YAML does not allow");
    }

    @Test
    void reportsAValueThatRefersToItselfAndStillLoadsTheOtherFiles() throws Exception {
        Files.writeString(codes.resolve("loop.yml"), "x: &a\n  y: *a\n");
        Files.writeString(codes.resolve("welcome.yml"), GOOD_CODE);

        assertThat(manager.reload()).containsExactly("loop.yml is not valid YAML: it nests too deeply to load, "
            + "as a value that refers to itself through an anchor does");
        assertThat(registry.findCode("welcome")).isNotNull();
    }

    @Test
    void aCodeFileWithACodesListRegistersEachCode() throws Exception {
        Files.writeString(codes.resolve("spring.yml"), GOOD_CODE + "codes: [SPRING-A, SPRING-B]\n");
        Files.writeString(codes.resolve("template.yml"), GOOD_CODE + "codes: []\n");

        assertThat(manager.reload()).isEmpty();
        assertThat(registry.findCode("spring-a")).isNotNull();
        assertThat(registry.findCode("SPRING-B")).isNotNull();
        assertThat(registry.codeCount()).isEqualTo(2);
        assertThat(registry.codeFileIds()).containsExactly("spring", "template");
        assertThat(registry.anyCodePool()).isTrue();
    }

    @Test
    void reloadingOneCodeFileDropsTheCodesItNoLongerDefines() throws Exception {
        Files.writeString(codes.resolve("spring.yml"), GOOD_CODE + "codes: [SPRING-A, SPRING-B]\n");
        Files.writeString(codes.resolve("welcome.yml"), GOOD_CODE + "code: WELCOME\n");
        assertThat(manager.reload()).isEmpty();

        Files.writeString(codes.resolve("spring.yml"), GOOD_CODE + "codes: [SPRING-B, SPRING-C]\n");
        Files.writeString(codes.resolve("welcome.yml"), GOOD_CODE + "code: HELLO\n");
        assertThat(manager.reloadOne("spring")).isEmpty();
        assertThat(manager.reloadOne("welcome")).isEmpty();

        assertThat(registry.findCode("SPRING-A")).isNull();
        assertThat(registry.findCode("SPRING-B")).isNotNull();
        assertThat(registry.findCode("SPRING-C")).isNotNull();
        assertThat(registry.findCode("WELCOME")).isNull();
        assertThat(registry.findCode("HELLO")).isNotNull();
    }

    @Test
    void aFileThatFailsToReloadKeepsItsCodes() throws Exception {
        Files.writeString(codes.resolve("spring.yml"), GOOD_CODE + "codes: [SPRING-A]\n");
        assertThat(manager.reload()).isEmpty();

        Files.writeString(codes.resolve("spring.yml"), GOOD_CODE + "codes: [SPRING-A, \"bad code\"]\n");
        assertThat(manager.reloadOne("spring")).hasSize(1);

        assertThat(registry.findCode("SPRING-A")).isNotNull();
    }

    @Test
    void reportsACodeTwoFilesDefineAndUsesTheFileLoadedLast() throws Exception {
        Files.writeString(codes.resolve("a.yml"), GOOD_CODE + "codes: [SHARED, ONLY-A, ALSO-A, KEPT-A]\n");
        Files.writeString(codes.resolve("b.yml"), GOOD_CODE + "code: shared\n");
        Files.writeString(codes.resolve("c.yml"), GOOD_CODE + "codes: [SHARED, ONLY-A, ALSO-A, OTHER]\n");

        assertThat(manager.reload()).containsExactly(
            "b.yml: code 'shared' is also in a.yml; the one in b.yml is used",
            "c.yml: code 'SHARED' is also in a.yml and b.yml; the one in c.yml is used",
            "c.yml: 2 codes, such as 'ONLY-A', are also in a.yml; the one in c.yml is used");
        assertThat(registry.codeFile("shared")).isEqualTo("c");
        assertThat(registry.codeFile("only-a")).isEqualTo("c");
        assertThat(registry.codeFile("kept-a")).isEqualTo("a");
        assertThat(registry.codeCount()).isEqualTo(5);
    }

    @Test
    void aCodesListEmptiedToABareKeyRegistersNoCode() throws Exception {
        Files.writeString(codes.resolve("spring.yml"), GOOD_CODE + "codes: [SPRING-A]\n");
        assertThat(manager.reload()).isEmpty();

        Files.writeString(codes.resolve("spring.yml"), GOOD_CODE + "codes:\n");
        assertThat(manager.reloadOne("spring")).isEmpty();

        assertThat(registry.findCode("SPRING-A")).isNull();
        assertThat(registry.findCode("spring")).isNull();
        assertThat(registry.codeCount()).isZero();
        assertThat(manager.reload()).isEmpty();
        assertThat(registry.findCode("spring")).isNull();
    }

    @Test
    void aSharedCodePassesToTheOtherFileWhenTheFileUsingItDropsIt() throws Exception {
        Files.writeString(codes.resolve("a.yml"), GOOD_CODE + "codes: [SHARED, ONLY-A]\n");
        Files.writeString(codes.resolve("b.yml"), GOOD_CODE + "code: SHARED\n");
        assertThat(manager.reload()).hasSize(1);
        assertThat(registry.codeFile("shared")).isEqualTo("b");

        Files.writeString(codes.resolve("b.yml"), GOOD_CODE + "code: OTHER\n");
        assertThat(manager.reloadOne("b")).isEmpty();

        assertThat(registry.findCode("SHARED")).isNotNull();
        assertThat(registry.codeFile("shared")).isEqualTo("a");
    }

    @Test
    void reloadingADeletedCodeFileDropsItsCodes() throws Exception {
        Files.writeString(codes.resolve("spring.yml"), GOOD_CODE + "codes: [SPRING-A, SPRING-B]\n");
        Files.writeString(codes.resolve("welcome.yml"), GOOD_CODE + "code: WELCOME\n");
        assertThat(manager.reload()).isEmpty();

        Files.delete(codes.resolve("spring.yml"));
        assertThat(manager.reloadOne("spring")).isEmpty();

        assertThat(registry.findCode("SPRING-A")).isNull();
        assertThat(registry.codeFileIds()).containsExactly("welcome");
        assertThat(manager.reloadOne("spring")).isNull();
    }

    @Test
    void reloadsTheFileWhoseNameDiffersInCaseUnderItsOwnId() throws Exception {
        Files.writeString(codes.resolve("Spring.yml"), GOOD_CODE + "codes: [SPRING-A, SPRING-B]\n");
        assertThat(manager.reload()).isEmpty();

        Files.writeString(codes.resolve("Spring.yml"), GOOD_CODE + "codes: [SPRING-A]\n");
        assertThat(manager.reloadOne("SPRING")).isEmpty();

        assertThat(registry.findCode("SPRING-B")).isNull();
        assertThat(registry.codeFileIds()).containsExactly("Spring");
    }

    @Test
    void reportsACodeTwoFilesDefineWithDifferentCaseSensitivity() throws Exception {
        Files.writeString(codes.resolve("a.yml"), GOOD_CODE + "codes: [SPRING-A]\n");
        Files.writeString(codes.resolve("z.yml"), GOOD_CODE + "case-sensitive: true\ncode: SPRING-A\n");

        assertThat(manager.reload())
            .containsExactly("z.yml: code 'SPRING-A' is also in a.yml; the one in a.yml is used");

        Files.writeString(codes.resolve("a.yml"), GOOD_CODE + "case-sensitive: true\ncodes: [SPRING-A]\n");
        Files.writeString(codes.resolve("z.yml"), GOOD_CODE + "code: spring-a\n");

        assertThat(manager.reload())
            .containsExactly("z.yml: code 'spring-a' is also in a.yml; the one in z.yml is used");
        assertThat(registry.findCode("SPRING-A").code()).isEqualTo("spring-a");
    }

    @Test
    void reloadingOnlyACodeFileLeavesTheVoucherOfTheSameName() throws Exception {
        Files.writeString(codes.resolve("starter.yml"), GOOD_CODE + "code: STARTER\n");
        assertThat(manager.reload()).isEmpty();
        Files.writeString(vouchers.resolve("starter.yml"), "item:\n  material: PAPER\nrewards:\n  - \"message: hi\"\n");

        assertThat(manager.reloadCodeFile("starter")).isEmpty();
        assertThat(registry.getVoucher("starter")).isEmpty();
        assertThat(manager.reloadCodeFile("missing")).isNull();
        assertThat(manager.reloadOne("starter")).isEmpty();
        assertThat(registry.getVoucher("starter")).isPresent();
    }

    @Test
    void reloadingTheFileWhoseSharedCodeIsUsedStillNamesTheOtherFile() throws Exception {
        Files.writeString(codes.resolve("a.yml"), GOOD_CODE + "code: SHARED\n");
        Files.writeString(codes.resolve("b.yml"), GOOD_CODE + "codes: [SHARED, B]\n");
        assertThat(manager.reload())
            .containsExactly("b.yml: code 'SHARED' is also in a.yml; the one in b.yml is used");

        Files.writeString(codes.resolve("b.yml"), GOOD_CODE + "codes: [SHARED, B, C]\n");

        assertThat(manager.reloadOne("b"))
            .containsExactly("b.yml: code 'SHARED' is also in a.yml; the one in b.yml is used");
    }

    @Test
    void reportsACaseSensitiveCodeThatAReloadedCodeNowShadows() throws Exception {
        Files.writeString(codes.resolve("a.yml"), GOOD_CODE + "case-sensitive: true\ncode: PROMO\n");
        Files.writeString(codes.resolve("b.yml"), GOOD_CODE + "case-sensitive: true\ncode: Promo\n");
        assertThat(manager.reload()).isEmpty();

        Files.writeString(codes.resolve("b.yml"), GOOD_CODE + "code: promo\n");

        assertThat(manager.reloadOne("b"))
            .containsExactly("b.yml: code 'promo' is also in a.yml; the one in b.yml is used");
        assertThat(registry.findCode("PROMO").code()).isEqualTo("promo");
    }

    @Test
    void namesTheFileWhoseCodeAnAsciiInputReachesForACodeThatIsNotAllAscii() throws Exception {
        Files.writeString(codes.resolve("b.yml"), GOOD_CODE + "code: DISCOUNT\n");
        Files.writeString(codes.resolve("z.yml"), GOOD_CODE + "code: DıSCOUNT\n");

        assertThat(manager.reload())
            .containsExactly("z.yml: code 'DıSCOUNT' is also in b.yml; the one in b.yml is used");
        assertThat(registry.findCode("DISCOUNT").code()).isEqualTo("DISCOUNT");
    }

    @Test
    void aCodeFileRenamedToAnotherCaseDropsTheCodesOfItsOldId() throws Exception {
        Files.writeString(codes.resolve("Spring.yml"), GOOD_CODE + "codes: [SPRING-A, SPRING-X]\n");
        assertThat(manager.reload()).isEmpty();

        Files.delete(codes.resolve("Spring.yml"));
        Files.writeString(codes.resolve("spring.yml"), GOOD_CODE + "codes: [SPRING-A, SPRING-X]\n");
        assertThat(manager.reloadOne("spring")).isEmpty();
        assertThat(registry.codeFileIds()).containsExactly("spring");

        Files.writeString(codes.resolve("spring.yml"), GOOD_CODE + "codes: [SPRING-A]\n");
        assertThat(manager.reloadOne("Spring")).isEmpty();

        assertThat(registry.findCode("SPRING-X")).isNull();
        assertThat(registry.codeFileIds()).containsExactly("spring");
    }

    @Test
    void ofTwoCodeFilesWithTheSameIdTheOneWhoseNameSortsLastIsLoaded() throws Exception {
        Files.writeString(codes.resolve("x.YML"), GOOD_CODE + "code: FIRST\n");
        Files.writeString(codes.resolve("x.yml"), GOOD_CODE + "code: SECOND\n");
        try (var files = Files.list(codes)) {
            assumeTrue(files.count() == 2, "needs a case-sensitive file system");
        }

        assertThat(manager.reload()).containsExactly("x.YML: not loaded, as x.yml has the same id");
        assertThat(registry.findCode("FIRST")).isNull();
        assertThat(registry.findCode("SECOND")).isNotNull();

        Files.writeString(codes.resolve("x.yml"), GOOD_CODE + "code: THIRD\n");
        assertThat(manager.reloadOne("x")).containsExactly("x.YML: not loaded, as x.yml has the same id");
        assertThat(registry.findCode("THIRD")).isNotNull();
        assertThat(registry.findCode("FIRST")).isNull();
    }

    @Test
    void reloadingAnIdWrittenInAnotherCaseReadsTheFileWhoseNameSortsLast() throws Exception {
        Files.writeString(codes.resolve("x.YML"), GOOD_CODE + "code: FIRST\n");
        Files.writeString(codes.resolve("x.yml"), GOOD_CODE + "code: SECOND\n");
        try (var files = Files.list(codes)) {
            assumeTrue(files.count() == 2, "needs a case-sensitive file system");
        }
        manager.reload();

        Files.writeString(codes.resolve("x.yml"), GOOD_CODE + "code: THIRD\n");

        assertThat(manager.reloadOne("X")).containsExactly("x.YML: not loaded, as x.yml has the same id");
        assertThat(registry.findCode("THIRD")).isNotNull();
        assertThat(registry.findCode("FIRST")).isNull();
    }

    @Test
    void ofTwoCodeFilesWithTheSameIdTheOneBeforeIsLoadedWhenTheLastFails() throws Exception {
        Files.writeString(codes.resolve("x.YML"), GOOD_CODE + "code: FIRST\n");
        Files.writeString(codes.resolve("x.yml"), "code: [\n");
        try (var files = Files.list(codes)) {
            assumeTrue(files.count() == 2, "needs a case-sensitive file system");
        }

        assertThat(manager.reload()).singleElement().asString().startsWith("x.yml is not valid YAML");
        assertThat(registry.findCode("FIRST")).isNotNull();

        Files.writeString(codes.resolve("x.YML"), GOOD_CODE + "code: SECOND\n");

        assertThat(manager.reloadOne("x")).singleElement().asString().startsWith("x.yml is not valid YAML");
        assertThat(registry.findCode("SECOND")).isNotNull();
        assertThat(registry.findCode("FIRST")).isNull();
    }

    @Test
    void aCodeFileThatIsNotLoadedForTheSameIdReportsNoSharedCode() throws Exception {
        Files.writeString(codes.resolve("a.yml"), GOOD_CODE + "code: SHARED\n");
        Files.writeString(codes.resolve("x.YML"), GOOD_CODE + "code: SHARED\n");
        Files.writeString(codes.resolve("x.yml"), GOOD_CODE + "code: OWN\n");
        try (var files = Files.list(codes)) {
            assumeTrue(files.count() == 3, "needs a case-sensitive file system");
        }

        assertThat(manager.reload()).containsExactly("x.YML: not loaded, as x.yml has the same id");
        assertThat(registry.codeFile("shared")).isEqualTo("a");
        assertThat(registry.codeFile("own")).isEqualTo("x");
    }

    @Test
    void aCodeFileLoadedInPlaceOfOneWithTheSameIdKeepsItsOwnPlaceInNameOrder() throws Exception {
        Files.writeString(codes.resolve("promo.YML"), GOOD_CODE + "code: SUMMER\n");
        Files.writeString(codes.resolve("promo.old.yml"), GOOD_CODE + "code: SUMMER\n");
        Files.writeString(codes.resolve("promo.yml"), "code: [\n");
        try (var files = Files.list(codes)) {
            assumeTrue(files.count() == 3, "needs a case-sensitive file system");
        }

        List<String> errors = manager.reload();

        assertThat(errors).hasSize(2);
        assertThat(errors.getFirst()).startsWith("promo.yml is not valid YAML");
        assertThat(errors.getLast())
            .isEqualTo("promo.old.yml: code 'SUMMER' is also in promo.YML; the one in promo.old.yml is used");
        assertThat(registry.codeFile("summer")).isEqualTo("promo.old");
    }

    @Test
    void codeFilesWithTheSameIdThatBothLoadRegisterUnderTheNameOfTheOneUsed() throws Exception {
        Files.writeString(codes.resolve("promo.YML"), GOOD_CODE + "code: SUMMER\n");
        Files.writeString(codes.resolve("promo.old.yml"), GOOD_CODE + "code: SUMMER\n");
        Files.writeString(codes.resolve("promo.yml"), GOOD_CODE + "code: SUMMER\n");
        try (var files = Files.list(codes)) {
            assumeTrue(files.count() == 3, "needs a case-sensitive file system");
        }

        assertThat(manager.reload()).containsExactly(
            "promo.YML: not loaded, as promo.yml has the same id",
            "promo.yml: code 'SUMMER' is also in promo.old.yml; the one in promo.yml is used");
        assertThat(registry.codeFile("summer")).isEqualTo("promo");
        assertThat(registry.codeFileName("promo")).isEqualTo("promo.yml");
    }

    @Test
    void ofTwoVoucherFilesWithOneIdKeyTheOneWhoseNameSortsLastIsLoadedAndTheOtherReported() throws Exception {
        Files.writeString(vouchers.resolve("first.yml"), "id: vip\n" + voucher("first"));
        Files.writeString(vouchers.resolve("second.yml"), "id: vip\n" + voucher("second"));

        assertThat(manager.reload()).containsExactly("first.yml: not loaded, as second.yml has the same voucher id");
        assertThat(registry.voucherIds()).containsExactly("vip");
        assertThat(registry.getVoucher("vip")).get().extracting(voucher -> voucher.rewards().getFirst().payload())
            .isEqualTo("second");
    }

    @Test
    void reportsVoucherIdsThatDifferOnlyInCaseAgainstTheFileLoadedLast() throws Exception {
        Files.writeString(vouchers.resolve("Crate.yml"), voucher("file name"));
        Files.writeString(vouchers.resolve("b.yml"), "id: crate\n" + voucher("b"));
        Files.writeString(vouchers.resolve("c.yml"), "id: CRATE\n" + voucher("c"));
        Files.writeString(vouchers.resolve("d.yml"), "id: other\n" + voucher("d"));

        assertThat(manager.reload()).containsExactly(
            "Crate.yml: not loaded, as c.yml has the same voucher id",
            "b.yml: not loaded, as c.yml has the same voucher id");
        assertThat(registry.voucherIds()).containsExactly("CRATE", "other");
        assertThat(registry.getVoucher("crate")).get().extracting(voucher -> voucher.rewards().getFirst().payload())
            .isEqualTo("c");
    }

    @Test
    void aVoucherFileThatFailsToLoadLeavesItsIdToTheFileLoadedBefore() throws Exception {
        Files.writeString(vouchers.resolve("a.yml"), "id: starter\n" + voucher("a"));
        Files.writeString(vouchers.resolve("starter.yml"), "item:\n  material: carrots\n");

        assertThat(manager.reload())
            .containsExactly("starter.yml: item.material 'carrots' is not an obtainable item");
        assertThat(registry.getVoucher("starter")).get().extracting(voucher -> voucher.rewards().getFirst().payload())
            .isEqualTo("a");

        Files.writeString(vouchers.resolve("starter.yml"), voucher("starter"));
        assertThat(manager.reloadOne("starter"))
            .containsExactly("starter.yml: loaded in place of a.yml, which has the same voucher id");
        assertThat(registry.getVoucher("starter")).get().extracting(voucher -> voucher.rewards().getFirst().payload())
            .isEqualTo("starter");
    }

    @Test
    void reloadingOneFileLoadsItInPlaceOfTheFileWithTheSameVoucherIdAndReportsThatFile() throws Exception {
        Files.writeString(vouchers.resolve("first.yml"), "id: vip\n" + voucher("first"));
        Files.writeString(vouchers.resolve("second.yml"), "id: VIP\n" + voucher("second"));
        assertThat(manager.reload()).containsExactly("first.yml: not loaded, as second.yml has the same voucher id");

        assertThat(manager.reloadOne("first"))
            .containsExactly("first.yml: loaded in place of second.yml, which has the same voucher id");
        assertThat(registry.getVoucher("vip")).get().extracting(voucher -> voucher.rewards().getFirst().payload())
            .isEqualTo("first");
        assertThat(manager.reloadOne("first")).isEmpty();
        assertThat(manager.reloadOne("second"))
            .containsExactly("second.yml: loaded in place of first.yml, which has the same voucher id");
        assertThat(registry.voucherIds()).containsExactly("VIP");
        assertThat(manager.reload()).containsExactly("first.yml: not loaded, as second.yml has the same voucher id");
    }

    @Test
    void reloadingOneFileReportsNothingWhenTheFileItsIdWasLoadedFromNoLongerDefinesIt() throws Exception {
        Path bundles = Files.createDirectories(data.resolve("bundles"));
        Files.writeString(vouchers.resolve("old.yml"), "id: vip\n" + voucher("old"));
        Files.writeString(vouchers.resolve("spare.yml"), "id: spare\n" + voucher("spare"));
        Files.writeString(bundles.resolve("Kit.yml"), "vouchers: [vip]\n");
        assertThat(manager.reload()).isEmpty();

        Files.delete(vouchers.resolve("old.yml"));
        Files.writeString(vouchers.resolve("renamed.yml"), "id: vip\n" + voucher("renamed"));
        Files.writeString(vouchers.resolve("spare.yml"), "id: other\n" + voucher("spare"));
        Files.writeString(vouchers.resolve("moved.yml"), "id: spare\n" + voucher("moved"));
        Files.delete(bundles.resolve("Kit.yml"));
        Files.writeString(bundles.resolve("kit.yml"), "vouchers: [vip 2]\n");

        assertThat(manager.reloadOne("renamed")).isEmpty();
        assertThat(manager.reloadOne("moved")).isEmpty();
        assertThat(manager.reloadOne("kit")).isEmpty();
        assertThat(registry.getVoucher("vip")).get().extracting(voucher -> voucher.rewards().getFirst().payload())
            .isEqualTo("renamed");
        assertThat(registry.getVoucher("spare")).get().extracting(voucher -> voucher.rewards().getFirst().payload())
            .isEqualTo("moved");
        assertThat(registry.getBundle("kit")).get().extracting(VoucherBundle::entries)
            .isEqualTo(List.of(new VoucherBundle.Entry("vip", 2)));
    }

    @Test
    void reportsVoucherAndBundleFilesWhoseNamesDifferOnlyInCase() throws Exception {
        Path bundles = Files.createDirectories(data.resolve("bundles"));
        Files.writeString(vouchers.resolve("Starter.yml"), voucher("upper"));
        Files.writeString(vouchers.resolve("starter.yml"), voucher("lower"));
        Files.writeString(bundles.resolve("Starter.yml"), "vouchers: [starter]\n");
        Files.writeString(bundles.resolve("starter.yml"), "vouchers: [starter 2]\n");
        try (var voucherFiles = Files.list(vouchers); var bundleFiles = Files.list(bundles)) {
            assumeTrue(voucherFiles.count() == 2 && bundleFiles.count() == 2, "needs a case-sensitive file system");
        }

        assertThat(manager.reload()).containsExactly(
            "Starter.yml: not loaded, as starter.yml has the same voucher id",
            "Starter.yml: not loaded, as starter.yml has the same bundle id");
        assertThat(registry.voucherIds()).containsExactly("starter");
        assertThat(registry.getVoucher("Starter")).get().extracting(voucher -> voucher.rewards().getFirst().payload())
            .isEqualTo("lower");
        assertThat(registry.getBundle("starter")).get().extracting(VoucherBundle::entries)
            .isEqualTo(List.of(new VoucherBundle.Entry("starter", 2)));

        assertThat(manager.reloadOne("Starter")).containsExactly(
            "Starter.yml: loaded in place of starter.yml, which has the same voucher id",
            "Starter.yml: loaded in place of starter.yml, which has the same bundle id");
        assertThat(registry.getVoucher("starter")).get().extracting(voucher -> voucher.rewards().getFirst().payload())
            .isEqualTo("upper");
        assertThat(registry.getBundle("starter")).get().extracting(VoucherBundle::entries)
            .isEqualTo(List.of(new VoucherBundle.Entry("starter", 1)));
    }

    @Test
    void loadsBundlesAfterTheVouchersAndReportsTheVouchersThatAreNotLoaded() throws Exception {
        Files.writeString(vouchers.resolve("crate_key.yml"), "item:\n  material: PAPER\n");
        Path bundles = Files.createDirectories(data.resolve("bundles"));
        Files.writeString(bundles.resolve("starter.yml"),
            "display-name: Starter\nvouchers: [crate_key 3, missing, gone 2]\n");
        Files.writeString(bundles.resolve("vip.yml"), "vouchers: [Crate_Key]\n");
        Files.writeString(bundles.resolve("broken.yml"), "vouchers: []\n");
        Files.writeString(bundles.resolve(".hidden.yml"), "vouchers: [\n");

        assertThat(manager.reload()).containsExactly(
            "broken.yml: bundle 'broken': vouchers lists no voucher",
            "starter.yml: bundle 'starter' lists vouchers that are not loaded: missing, gone; /voucher bundle"
                + " refuses to give it until they load");
        assertThat(registry.bundleIds()).containsExactly("starter", "vip");
        assertThat(registry.bundleCount()).isEqualTo(2);
        assertThat(registry.getBundle("STARTER")).get()
            .extracting(VoucherBundle::displayName).isEqualTo("Starter");
        assertThat(registry.voucherIds()).containsExactly("crate_key");
    }

    @Test
    void reloadsOneBundleByIdAndKeepsTheLoadedOneWhenTheFileBreaks() throws Exception {
        Path bundles = Files.createDirectories(data.resolve("bundles"));
        Files.writeString(bundles.resolve("starter.yml"), "vouchers: [crate_key]\n");
        assertThat(manager.reload()).hasSize(1);

        Files.writeString(vouchers.resolve("crate_key.yml"), "item:\n  material: PAPER\n");
        Files.writeString(bundles.resolve("starter.yml"), "vouchers: [crate_key 2]\n");
        assertThat(manager.reloadOne("crate_key")).isEmpty();
        assertThat(manager.reloadOne("Starter")).isEmpty();
        assertThat(registry.getBundle("starter")).get().extracting(VoucherBundle::entries)
            .isEqualTo(List.of(new VoucherBundle.Entry("crate_key", 2)));

        Files.writeString(bundles.resolve("starter.yml"), "vouchers: [crate_key 0]\n");
        assertThat(manager.reloadOne("starter")).containsExactly(
            "starter.yml: bundle 'starter': vouchers entry 1, 'crate_key 0': the amount must be a whole number"
                + " from 1 to 2304");
        assertThat(registry.getBundle("starter")).get().extracting(VoucherBundle::entries)
            .isEqualTo(List.of(new VoucherBundle.Entry("crate_key", 2)));
        assertThat(manager.reloadCodeFile("starter")).isNull();
        assertThat(manager.reloadOne("nothing")).isNull();
    }

    @Test
    void aFullReloadDropsABundleWhoseFileIsGone() throws Exception {
        Path bundles = Files.createDirectories(data.resolve("bundles"));
        Files.writeString(vouchers.resolve("crate_key.yml"), "item:\n  material: PAPER\n");
        Files.writeString(bundles.resolve("starter.yml"), "vouchers: [crate_key]\n");
        assertThat(manager.reload()).isEmpty();

        Files.delete(bundles.resolve("starter.yml"));

        assertThat(manager.reload()).isEmpty();
        assertThat(registry.bundleIds()).isEmpty();
    }
}

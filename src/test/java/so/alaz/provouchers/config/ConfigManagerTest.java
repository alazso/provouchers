package so.alaz.provouchers.config;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import so.alaz.provouchers.condition.ConditionRegistry;
import so.alaz.provouchers.hook.HookRegistry;
import so.alaz.provouchers.platform.Text;
import so.alaz.provouchers.voucher.ItemResolver;
import so.alaz.provouchers.voucher.VoucherRegistry;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Locale;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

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
    private static final String TAB_PROBLEM =
        "found character '\\t(TAB)' that cannot start any token. (Do not use \\t(TAB) for indentation)";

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
        HookRegistry hooks = new HookRegistry();
        manager = new ConfigManager(data.toFile(), registry, new ConditionRegistry(new Text(), hooks),
            new ItemResolver(hooks), ConfigManagerTest::knownEffect);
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

        assertThat(manager.reload()).containsExactly("buff.yml: unknown potion effect 'sped' in reward "
            + "'effect: sped 30s'");
        assertThat(registry.getVoucher("buff")).isEmpty();
    }

    @Test
    void suggestsTheCurrentKeyForAnOldBukkitName() throws Exception {
        Files.writeString(codes.resolve("buff.yml"), """
            random-rewards:
              - weight: 1
                rewards:
                  - "potion: INCREASE_DAMAGE 1m 2"
            """);

        assertThat(manager.reload()).containsExactly("buff.yml: unknown potion effect 'INCREASE_DAMAGE' in reward "
            + "'effect: INCREASE_DAMAGE 1m 2' (did you mean 'strength'?)");
        assertThat(registry.findCode("buff")).isNull();
    }

    @Test
    void loadsAKnownEffectAndLeavesAPlaceholderKeyForRedeem() throws Exception {
        Files.writeString(codes.resolve("buff.yml"), """
            rewards:
              - "effect: minecraft:SPEED 2m 2"
              - "effect: %arg% 30s"
            """);

        assertThat(manager.reload()).isEmpty();
        assertThat(registry.findCode("buff").rewards()).hasSize(2);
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

        assertThat(manager.reload()).isEmpty();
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
}

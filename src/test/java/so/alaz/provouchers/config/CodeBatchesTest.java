package so.alaz.provouchers.config;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import so.alaz.provouchers.condition.ConditionRegistry;
import so.alaz.provouchers.hook.HookRegistry;
import so.alaz.provouchers.platform.Text;
import so.alaz.provouchers.voucher.ItemResolver;
import so.alaz.provouchers.voucher.VoucherRegistry;

import java.nio.charset.StandardCharsets;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.SplittableRandom;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** The batch and export files of {@code /voucher gencodes}. */
class CodeBatchesTest {

    private static final String TEMPLATE = """
        # Spring sale codes
        # Sold in the store.

        code: SPRING-TEMPLATE   # the template's own code
        max-uses: 1
        uses-per-player: 1
        # What a buyer gets
        rewards:
          - "message: <green>Spring!"
        generate:
          prefix: "SPRING-"
          length: 8
        """;

    @TempDir
    Path data;

    private Path codes;
    private VoucherRegistry registry;
    private ConfigManager manager;
    private final List<Integer> written = new ArrayList<>();
    private CodeBatches batches;

    @BeforeEach
    void setUp() throws Exception {
        codes = Files.createDirectories(data.resolve("codes"));
        registry = new VoucherRegistry();
        HookRegistry hooks = new HookRegistry();
        manager = new ConfigManager(data.toFile(), registry, new ConditionRegistry(new Text(), hooks),
            new ItemResolver(hooks), effect -> true);
        batches = batches(new CodeGenerator(new SplittableRandom(7), CodeGenerator.ALPHABET));
    }

    private CodeBatches batches(CodeGenerator generator) {
        return new CodeBatches(data.toFile(), registry, generator,
            Clock.fixed(Instant.parse("2027-01-01T12:00:00.500Z"), ZoneOffset.UTC), written::add);
    }

    @Test
    void writesTheTemplateWithItsCommentsAndANewCodesListThenTheExport() throws Exception {
        Files.writeString(codes.resolve("spring.yml"), TEMPLATE);
        assertThat(manager.reload()).isEmpty();

        CodeBatches.Created created = (CodeBatches.Created) batches.create("spring-batch", 25, "spring");

        assertThat(created.codes()).hasSize(25).doesNotHaveDuplicates()
            .allMatch(code -> code.matches("SPRING-[ABCDEFGHJKMNPQRSTUVWXYZ23456789]{8}"));
        assertThat(created.settings().maxUses()).isEqualTo(1);
        assertThat(created.exportFile()).isEqualTo("exports/spring-batch-20270101-120000.txt");
        assertThat(created.exportProblem()).isNull();
        assertThat(created.templateRedeemable()).isTrue();
        assertThat(written).containsExactly(25);

        String batch = Files.readString(codes.resolve("spring-batch.yml"));
        assertThat(batch)
            .contains("# Made by /voucher gencodes on 2027-01-01T12:00:00Z from codes/spring.yml: 25 codes.")
            .contains("# Each code has its own use count")
            .contains("# Spring sale codes", "# Sold in the store.", "# What a buyer gets")
            .contains("prefix: SPRING-")
            .doesNotContain("SPRING-TEMPLATE");
        assertThat(batch.indexOf("Made by")).isLessThan(batch.indexOf("Spring sale codes"));
        assertThat(Files.readString(codes.resolve("spring.yml"))).isEqualTo(TEMPLATE);
        assertThat(Files.readAllLines(data.resolve(created.exportFile()))).isEqualTo(created.codes());
        try (var files = Files.list(codes)) {
            assertThat(files.map(path -> path.getFileName().toString())).containsExactlyInAnyOrder(
                "spring.yml", "spring-batch.yml");
        }

        assertThat(manager.reloadOne("spring-batch")).isEmpty();
        assertThat(registry.codeCount()).isEqualTo(26);
        assertThat(registry.findCode(created.codes().getLast().toLowerCase())).isNotNull();
        assertThat(registry.codeFile(created.codes().getFirst().toLowerCase())).isEqualTo("spring-batch");
    }

    @Test
    void aTemplateWithAnEmptyCodesListIsNotRedeemableAndAPoolCanBeATemplate() throws Exception {
        Files.writeString(codes.resolve("spring.yml"), TEMPLATE.replace("code: SPRING-TEMPLATE", "codes: []"));
        assertThat(manager.reload()).isEmpty();

        CodeBatches.Created first = (CodeBatches.Created) batches.create("first", 3, "spring");
        assertThat(first.templateRedeemable()).isFalse();
        assertThat(manager.reloadOne("first")).isEmpty();

        CodeBatches.Created second = (CodeBatches.Created) batches.create("second", 3, "first");
        assertThat(second.templateRedeemable()).isFalse();
        assertThat(Files.readString(codes.resolve("second.yml"))).contains("from codes/first.yml: 3 codes.")
            .doesNotContain(first.codes().getFirst());
    }

    @Test
    void withoutATemplateTheBatchIsDisabledWithOneUsePerCode() throws Exception {
        CodeBatches.Created created = (CodeBatches.Created) batches.create("giveaway", 4, null);

        assertThat(created.settings().enabled()).isFalse();
        assertThat(created.settings().maxUses()).isEqualTo(1);
        assertThat(created.settings().usesPerPlayer()).isEqualTo(1);
        assertThat(created.templateRedeemable()).isFalse();
        assertThat(created.codes()).allMatch(code -> code.matches("[ABCDEFGHJKMNPQRSTUVWXYZ23456789]{10}"));
        assertThat(Files.readString(codes.resolve("giveaway.yml")))
            .contains("without a template: 4 codes.", "set enabled: true, then run /voucher reload giveaway.");

        assertThat(manager.reload()).isEmpty();
        assertThat(registry.codeCount()).isEqualTo(4);
    }

    @Test
    void neverReplacesAFileThatExists() throws Exception {
        Files.writeString(codes.resolve("spring.yml"), TEMPLATE);
        Files.writeString(codes.resolve("taken.yml"), "# mine\n");

        assertThat(batches.create("taken", 2, "spring")).isInstanceOf(CodeBatches.Exists.class);
        assertThat(Files.readString(codes.resolve("taken.yml"))).isEqualTo("# mine\n");
        assertThat(batches.exists("taken")).isTrue();
        assertThat(written).isEmpty();

        Path file = data.resolve("plain.txt");
        CodeBatches.create(file, "one".getBytes(StandardCharsets.UTF_8));
        assertThatThrownBy(() -> CodeBatches.create(file, "two".getBytes(StandardCharsets.UTF_8)))
            .isInstanceOf(FileAlreadyExistsException.class);
        assertThat(Files.readString(file)).isEqualTo("one");
        assertThat(data.resolve("plain.txt.tmp")).doesNotExist();
    }

    @Test
    void avoidsEveryLoadedCodeIgnoringCaseAndFailsWhenTooFewAreLeft() throws Exception {
        Files.writeString(codes.resolve("tiny.yml"), "codes: [aaaaaaaa, AAAAAAAB]\ngenerate:\n  length: 8\n");
        assertThat(manager.reload()).isEmpty();
        CodeBatches small = batches(new CodeGenerator(new SplittableRandom(9), "AB"));

        CodeBatches.Created created = (CodeBatches.Created) small.create("rest", 254, "tiny");
        assertThat(created.codes()).hasSize(254).doesNotContain("AAAAAAAA", "AAAAAAAB");

        assertThat(manager.reloadOne("rest")).isEmpty();
        assertThat(small.create("more", 1, "tiny")).isEqualTo(new CodeBatches.Failed(
            "found only 0 of 1 unused codes; use a longer generate.length or another prefix"));
        assertThat(codes.resolve("more.yml")).doesNotExist();
    }

    @Test
    void reportsATemplateThatCannotBeUsedAndWritesNothing() throws Exception {
        Files.writeString(codes.resolve("broken.yml"), "codes: []\ngenerate:\n  length: 3\n");

        assertThat(batches.create("out", 2, "broken")).isInstanceOfSatisfying(CodeBatches.BadTemplate.class,
            bad -> assertThat(bad.problem()).contains("generate.length"));
        assertThat(batches.create("out", 2, "missing")).isInstanceOfSatisfying(CodeBatches.BadTemplate.class,
            bad -> assertThat(bad.problem()).startsWith("cannot read codes/missing.yml"));
        Files.writeString(codes.resolve("tabs.yml"), "rewards:\n\t- x\n");
        assertThat(batches.create("out", 2, "tabs")).isInstanceOfSatisfying(CodeBatches.BadTemplate.class,
            bad -> assertThat(bad.problem()).startsWith("codes/tabs.yml is not valid YAML"));
        assertThat(codes.resolve("out.yml")).doesNotExist();
        assertThat(data.resolve("exports")).doesNotExist();
    }

    @Test
    void keepsTheLineEndingsOfTheTemplate() throws Exception {
        Files.writeString(codes.resolve("crlf.yml"), TEMPLATE.replace("\n", "\r\n"));

        batches.create("out", 2, "crlf");

        String batch = Files.readString(codes.resolve("out.yml"));
        assertThat(batch).contains("\r\n");
        assertThat(batch.replace("\r\n", "")).doesNotContain("\n");
    }

    @Test
    void aDisabledTemplateCodeIsNotReportedAsRedeemable() throws Exception {
        Files.writeString(codes.resolve("spring.yml"), "enabled: false\n" + TEMPLATE);

        CodeBatches.Created created = (CodeBatches.Created) batches.create("out", 2, "spring");

        assertThat(created.templateRedeemable()).isFalse();
        assertThat(created.settings().enabled()).isFalse();
    }

    @Test
    void aTemplateWithABareCodesKeyIsATemplateWithNoCode() throws Exception {
        Files.writeString(codes.resolve("spring.yml"), TEMPLATE.replace("code: SPRING-TEMPLATE", "codes:"));

        CodeBatches.Created created = (CodeBatches.Created) batches.create("out", 2, "spring");

        assertThat(created.templateRedeemable()).isFalse();
        assertThat(created.codes()).hasSize(2);
    }

    @Test
    void putsTheCommentsThatEndedTheTemplateAboveTheCodes() throws Exception {
        Files.writeString(codes.resolve("spring.yml"), TEMPLATE + "# - \"currency: give 500\"\n");

        batches.create("out", 2, "spring");

        String batch = Files.readString(codes.resolve("out.yml"));
        int footer = batch.indexOf("# - \"currency: give 500\"");
        assertThat(footer).isPositive().isLessThan(batch.indexOf("# The codes of this batch."));
        assertThat(batch.indexOf("# The codes of this batch.")).isLessThan(batch.indexOf("codes:\n"));
        assertThat(batch.substring(batch.indexOf("codes:\n"))).doesNotContain("#");
    }

    @Test
    void aBatchMadeFromABatchStatesOnlyItsOwnOrigin() throws Exception {
        Files.writeString(codes.resolve("spring.yml"), TEMPLATE.replace("code: SPRING-TEMPLATE", "codes: []"));
        batches.create("first", 3, "spring");

        batches.create("second", 2, "first");

        String second = Files.readString(codes.resolve("second.yml"));
        assertThat(second.split("Made by /voucher gencodes", -1)).hasSize(2);
        assertThat(second).contains("from codes/first.yml: 2 codes.", "# Spring sale codes")
            .doesNotContain("from codes/spring.yml");
    }

    @Test
    void keepsTheCommentsOnTheTemplatesCodesKeyThroughABatchMadeFromABatch() throws Exception {
        Files.writeString(codes.resolve("spring.yml"), """
            # Spring header
            # sold on store
            codes:
            max-uses: 1
            rewards:
              - "message: hi"
            # trailing note
            """);

        batches.create("first", 2, "spring");
        batches.create("second", 2, "first");

        for (String name : List.of("first.yml", "second.yml")) {
            String batch = Files.readString(codes.resolve(name));
            assertThat(batch).as(name).contains("# Spring header", "# sold on store", "# trailing note");
            assertThat(batch.split("# The codes of this batch", -1)).as(name).hasSize(2);
            assertThat(batch.split("# trailing note", -1)).as(name).hasSize(2);
            assertThat(batch.indexOf("# trailing note")).as(name).isLessThan(batch.indexOf("codes:\n"));
        }
    }

    @Test
    void keepsTheCommentsOnAnEmptyCodesList() throws Exception {
        Files.writeString(codes.resolve("spring.yml"),
            TEMPLATE.replace("code: SPRING-TEMPLATE   # the template's own code", "# template only\ncodes: []"));

        batches.create("out", 2, "spring");

        String batch = Files.readString(codes.resolve("out.yml"));
        assertThat(batch.indexOf("# template only")).isPositive()
            .isLessThan(batch.indexOf("# The codes of this batch"));
    }

    @Test
    void keepsTheOwnersLinesUnderTheStampOfABatchMadeFromABatch() throws Exception {
        Files.writeString(codes.resolve("spring.yml"), TEMPLATE.replace("code: SPRING-TEMPLATE", "codes: []"));
        batches.create("first", 2, "spring");
        Path first = codes.resolve("first.yml");
        Files.writeString(first, Files.readString(first).replace("# Each code has its own use count",
            "# Sold on Tebex in January, do not reuse\n# Each code has its own use count"));

        batches.create("second", 1, "first");

        String second = Files.readString(codes.resolve("second.yml"));
        assertThat(second).contains("# Sold on Tebex in January, do not reuse", "# Spring sale codes");
        assertThat(second.split("Each code has its own use count", -1)).hasSize(2);
        assertThat(second.split("Made by /voucher gencodes", -1)).hasSize(2);
    }
}

package so.alaz.provouchers.voucher;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/** Code lookups and the code files a {@link VoucherRegistry} keeps. */
class VoucherRegistryTest {

    @Test
    void findsACodeAmongManyByItsKeyAndMissesAnUnknownOne() {
        VoucherRegistry registry = new VoucherRegistry();
        List<VoucherCode> pool = new ArrayList<>();
        for (int i = 0; i < 20_000; i++) {
            pool.add(code("POOL-" + i, false));
        }
        registry.replaceFileCodes("pool", "pool.yml", pool, true);

        assertThat(registry.findCode("pool-19999")).isNotNull();
        assertThat(registry.findCode("POOL-20000")).isNull();
        assertThat(registry.codeCount()).isEqualTo(20_000);
        assertThat(registry.codeDefinitions()).hasSize(1);
    }

    @Test
    void findsACodeThatIsNotAllAsciiIgnoringCase() {
        VoucherRegistry registry = new VoucherRegistry();
        registry.replaceFileCodes("dotless", "dotless.yml", List.of(code("DıSCOUNT", false)), false);
        registry.replaceFileCodes("sharp", "sharp.yml", List.of(code("STRASSE", false)), false);
        registry.replaceFileCodes("accent", "accent.yml", List.of(code("CAFÉ", false)), false);

        assertThat(registry.findCode("DISCOUNT")).extracting(VoucherCode::code).isEqualTo("DıSCOUNT");
        assertThat(registry.findCode("café")).extracting(VoucherCode::code).isEqualTo("CAFÉ");
        assertThat(registry.findCode("strasse")).extracting(VoucherCode::code).isEqualTo("STRASSE");
        assertThat(registry.findCode("CAFE")).isNull();
    }

    @Test
    void aCaseSensitiveCodeMatchesOnlyItsOwnCase() {
        VoucherRegistry registry = new VoucherRegistry();
        registry.replaceFileCodes("exact", "exact.yml", List.of(code("Secret", true)), false);

        assertThat(registry.findCode("Secret")).isNotNull();
        assertThat(registry.findCode("secret")).isNull();
    }

    @Test
    void describesEachCodeFileOnceAndEachFilelessCode() {
        VoucherRegistry registry = new VoucherRegistry();
        registry.replaceFileCodes("spring", "spring.yml", List.of(code("A", false), code("B", false)), true);
        registry.replaceFileCodes("template", "template.yml", List.of(), true);
        registry.replaceFileCodes("welcome", "welcome.yml", List.of(code("WELCOME", false)), false);
        registry.register(code("API", false));

        assertThat(registry.codeDefinitions()).extracting(VoucherCode::code)
            .hasSize(3).contains("API", "WELCOME").containsAnyOf("A", "B");
        assertThat(registry.codeFileIds()).containsExactly("spring", "template", "welcome");
        assertThat(registry.codeFileCount()).isEqualTo(3);
        assertThat(registry.hasCodeFile("template")).isTrue();
        assertThat(registry.hasCodeFile("Template")).isFalse();
    }

    @Test
    void aCodeTakenByAnotherFileIsNotDroppedWhenItsFirstFileReloads() {
        VoucherRegistry registry = new VoucherRegistry();
        registry.replaceFileCodes("a", "a.yml", List.of(code("SHARED", false), code("ONLY-A", false)), true);
        registry.replaceFileCodes("b", "b.yml", List.of(code("SHARED", false)), false);

        registry.replaceFileCodes("a", "a.yml", List.of(code("ONLY-A", false)), true);

        assertThat(registry.codeFile("shared")).isEqualTo("b");
        assertThat(registry.findCode("SHARED")).isNotNull();

        registry.replaceFileCodes("b", "b.yml", List.of(), true);

        assertThat(registry.findCode("SHARED")).isNull();
        assertThat(registry.codeCount()).isEqualTo(1);
    }

    @Test
    void aFullReplaceCopiesTheFilesAndLaterChangesStayApart() {
        VoucherRegistry loaded = new VoucherRegistry();
        loaded.replaceFileCodes("spring", "spring.yml", List.of(code("A", false)), true);
        VoucherRegistry live = new VoucherRegistry();
        live.replaceFileCodes("old", "old.yml", List.of(code("OLD", false)), false);

        live.replaceWith(loaded);
        loaded.replaceFileCodes("spring", "spring.yml", List.of(code("B", false)), true);

        assertThat(live.findCode("A")).isNotNull();
        assertThat(live.findCode("B")).isNull();
        assertThat(live.findCode("OLD")).isNull();
        assertThat(live.codeFileIds()).containsExactly("spring");
    }

    private static VoucherCode code(String value, boolean caseSensitive) {
        return new VoucherCode(value, caseSensitive, -1, 1, null, null, List.<Map<String, Object>>of(), List.of(),
            List.of(), Map.of(), false, true, null, Map.of(), Map.of());
    }

    @Test
    void aReleasedCodePassesToTheFileWhoseNameSortsLast() {
        VoucherRegistry registry = new VoucherRegistry();
        registry.replaceFileCodes("a", "a.yml", List.of(code("SHARED", false)), true);
        registry.replaceFileCodes("a-b", "a-b.yml", List.of(code("SHARED", false)), true);
        registry.replaceFileCodes("c", "c.yml", List.of(code("SHARED", false)), false);

        registry.replaceFileCodes("c", "c.yml", List.of(), true);
        assertThat(registry.codeFile("shared")).isEqualTo("a");

        assertThat(registry.removeCodeFile("a")).isTrue();
        assertThat(registry.codeFile("shared")).isEqualTo("a-b");
        assertThat(registry.removeCodeFile("a")).isFalse();

        assertThat(registry.removeCodeFile("a-b")).isTrue();
        assertThat(registry.findCode("SHARED")).isNull();
        assertThat(registry.codeFileIds()).containsExactly("c");
    }

    @Test
    void aReleasedCodeIsFoundAgainWhenItsHeirIsNotAllAscii() {
        VoucherRegistry registry = new VoucherRegistry();
        registry.replaceFileCodes("a", "a.yml", List.of(code("DıSCOUNT", false)), true);
        registry.replaceFileCodes("b", "b.yml", List.of(code("DıSCOUNT", false)), true);

        registry.removeCodeFile("b");

        assertThat(registry.findCode("DISCOUNT")).extracting(VoucherCode::code).isEqualTo("DıSCOUNT");
        assertThat(registry.codeFile("dıscount")).isEqualTo("a");
    }

    @Test
    void aReleasedCodePassesByTheFileNameAFullReloadSortsBy() {
        VoucherRegistry registry = new VoucherRegistry();
        registry.replaceFileCodes("b", "b.YML", List.of(code("K", false)), true);
        registry.replaceFileCodes("b.x", "b.x.yml", List.of(code("K", false)), true);
        registry.replaceFileCodes("c", "c.yml", List.of(code("K", false)), true);

        registry.replaceFileCodes("c", "c.yml", List.of(), true);

        assertThat(registry.codeFile("k")).isEqualTo("b.x");
        assertThat(registry.codeFileName("b")).isEqualTo("b.YML");
        assertThat(registry.listedCodes("b")).extracting(VoucherCode::code).containsExactly("K");
        assertThat(registry.listedCodes("missing")).isEmpty();
    }

    @Test
    void keepsBundlesByIdIgnoringCaseAndSwapsThemWithAFullReload() {
        VoucherRegistry registry = new VoucherRegistry();
        VoucherBundle starter = new VoucherBundle("Starter", null, true, List.of(new VoucherBundle.Entry("a", 1)));
        registry.register(starter);
        registry.register(new VoucherBundle("vip", null, false, List.of(new VoucherBundle.Entry("b", 2))));

        assertThat(registry.getBundle("STARTER")).contains(starter);
        assertThat(registry.getBundle("missing")).isEmpty();
        assertThat(registry.bundleIds()).containsExactly("Starter", "vip");
        assertThat(registry.bundleCount()).isEqualTo(2);

        VoucherRegistry loaded = new VoucherRegistry();
        loaded.register(new VoucherBundle("pack", null, true, List.of(new VoucherBundle.Entry("c", 3))));
        registry.replaceWith(loaded);
        loaded.register(new VoucherBundle("later", null, true, List.of(new VoucherBundle.Entry("d", 1))));

        assertThat(registry.bundleIds()).containsExactly("pack");
        registry.clear();
        assertThat(registry.bundleCount()).isZero();
    }
}

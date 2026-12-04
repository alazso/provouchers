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
        registry.replaceFileCodes("pool", pool, true);

        assertThat(registry.findCode("pool-19999")).isNotNull();
        assertThat(registry.findCode("POOL-20000")).isNull();
        assertThat(registry.codeCount()).isEqualTo(20_000);
        assertThat(registry.codeDefinitions()).hasSize(1);
    }

    @Test
    void findsACodeThatIsNotAllAsciiIgnoringCase() {
        VoucherRegistry registry = new VoucherRegistry();
        registry.replaceFileCodes("dotless", List.of(code("DıSCOUNT", false)), false);
        registry.replaceFileCodes("sharp", List.of(code("STRASSE", false)), false);
        registry.replaceFileCodes("accent", List.of(code("CAFÉ", false)), false);

        assertThat(registry.findCode("DISCOUNT")).extracting(VoucherCode::code).isEqualTo("DıSCOUNT");
        assertThat(registry.findCode("café")).extracting(VoucherCode::code).isEqualTo("CAFÉ");
        assertThat(registry.findCode("strasse")).extracting(VoucherCode::code).isEqualTo("STRASSE");
        assertThat(registry.findCode("CAFE")).isNull();
    }

    @Test
    void aCaseSensitiveCodeMatchesOnlyItsOwnCase() {
        VoucherRegistry registry = new VoucherRegistry();
        registry.replaceFileCodes("exact", List.of(code("Secret", true)), false);

        assertThat(registry.findCode("Secret")).isNotNull();
        assertThat(registry.findCode("secret")).isNull();
    }

    @Test
    void describesEachCodeFileOnceAndEachFilelessCode() {
        VoucherRegistry registry = new VoucherRegistry();
        registry.replaceFileCodes("spring", List.of(code("A", false), code("B", false)), true);
        registry.replaceFileCodes("template", List.of(), true);
        registry.replaceFileCodes("welcome", List.of(code("WELCOME", false)), false);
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
        registry.replaceFileCodes("a", List.of(code("SHARED", false), code("ONLY-A", false)), true);
        registry.replaceFileCodes("b", List.of(code("SHARED", false)), false);

        registry.replaceFileCodes("a", List.of(code("ONLY-A", false)), true);

        assertThat(registry.codeFile("shared")).isEqualTo("b");
        assertThat(registry.findCode("SHARED")).isNotNull();

        registry.replaceFileCodes("b", List.of(), true);

        assertThat(registry.findCode("SHARED")).isNull();
        assertThat(registry.codeCount()).isEqualTo(1);
    }

    @Test
    void aFullReplaceCopiesTheFilesAndLaterChangesStayApart() {
        VoucherRegistry loaded = new VoucherRegistry();
        loaded.replaceFileCodes("spring", List.of(code("A", false)), true);
        VoucherRegistry live = new VoucherRegistry();
        live.replaceFileCodes("old", List.of(code("OLD", false)), false);

        live.replaceWith(loaded);
        loaded.replaceFileCodes("spring", List.of(code("B", false)), true);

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
        registry.replaceFileCodes("a", List.of(code("SHARED", false)), true);
        registry.replaceFileCodes("a-b", List.of(code("SHARED", false)), true);
        registry.replaceFileCodes("c", List.of(code("SHARED", false)), false);

        registry.replaceFileCodes("c", List.of(), true);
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
        registry.replaceFileCodes("a", List.of(code("DıSCOUNT", false)), true);
        registry.replaceFileCodes("b", List.of(code("DıSCOUNT", false)), true);

        registry.removeCodeFile("b");

        assertThat(registry.findCode("DISCOUNT")).extracting(VoucherCode::code).isEqualTo("DıSCOUNT");
        assertThat(registry.codeFile("dıscount")).isEqualTo("a");
    }
}

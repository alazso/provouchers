package so.alaz.provouchers.config;

import org.junit.jupiter.api.Test;

import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.SplittableRandom;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** The random codes of {@code /voucher gencodes}. */
class CodeGeneratorTest {

    @Test
    void makesTheAskedNumberOfDistinctCodesFromThePrefixAndTheAlphabet() {
        List<String> codes = new CodeGenerator(new SplittableRandom(1), CodeGenerator.ALPHABET)
            .generate(2_000, "VIP-", 10, code -> false);

        assertThat(codes).hasSize(2_000).doesNotHaveDuplicates()
            .allMatch(code -> code.matches("VIP-[ABCDEFGHJKMNPQRSTUVWXYZ23456789]{10}"));
    }

    @Test
    void theAlphabetLeavesOutCharactersThatLookAlike() {
        assertThat(CodeGenerator.ALPHABET).hasSize(31).doesNotContain("0", "O", "1", "I", "L");
    }

    @Test
    void skipsTakenCodesAndCodesEqualIgnoringCase() {
        CodeGenerator generator = new CodeGenerator(new SplittableRandom(2), "aAbB");

        List<String> codes = generator.generate(2, "", 1, code -> false);
        assertThat(codes.stream().map(code -> code.toLowerCase(Locale.ROOT))).containsExactlyInAnyOrder("a", "b");
        assertThatThrownBy(() -> generator.generate(3, "", 1, code -> false))
            .isInstanceOf(IllegalStateException.class);

        Set<String> asked = new HashSet<>();
        List<String> untaken = generator.generate(1, "", 1, code -> asked.add(code) && code.equalsIgnoreCase("a"));
        assertThat(untaken).singleElement().satisfies(code -> assertThat(code).isEqualToIgnoringCase("b"));
    }

    @Test
    void givesUpWhenTooFewUnusedCodesRemain() {
        CodeGenerator generator = new CodeGenerator(new SplittableRandom(3), "AB");

        assertThat(generator.generate(2, "", 1, code -> false)).containsExactlyInAnyOrder("A", "B");
        assertThatThrownBy(() -> generator.generate(3, "", 1, code -> false))
            .isInstanceOf(IllegalStateException.class)
            .hasMessage("found only 2 of 3 unused codes; use a longer generate.length or another prefix");
        assertThatThrownBy(() -> generator.generate(1, "X", 1, code -> code.toLowerCase(Locale.ROOT).startsWith("x")))
            .isInstanceOf(IllegalStateException.class)
            .hasMessageStartingWith("found only 0 of 1 unused codes");
    }

    @Test
    void makesNoCodeForAnAmountOfZero() {
        assertThat(new CodeGenerator().generate(0, "", 10, code -> true)).isEmpty();
    }
}

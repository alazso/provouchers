package so.alaz.provouchers.reward;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class RestoreAmountTest {

    @Test
    void parsesFullPointsAndPercent() {
        assertThat(RestoreAmount.parse(" FULL ", "x")).isEqualTo(RestoreAmount.FULL);
        assertThat(RestoreAmount.parse("6", "x")).isEqualTo(new RestoreAmount(RestoreAmount.Kind.POINTS, 6));
        assertThat(RestoreAmount.parse("2.5", "x")).isEqualTo(new RestoreAmount(RestoreAmount.Kind.POINTS, 2.5));
        assertThat(RestoreAmount.parse("50%", "x")).isEqualTo(new RestoreAmount(RestoreAmount.Kind.PERCENT, 50));
    }

    @Test
    void rejectsZeroNegativeAndAnythingButAPlainNumber() {
        for (String text : new String[] {"0", "0%", "0.0", "-1", "abc", "1e3", "NaN", "Infinity", "6d", "0x10",
            "50%%", ".5", "5.", "1 2"}) {
            assertThatThrownBy(() -> RestoreAmount.parse(text, "heal amount"))
                .as(text)
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("heal amount");
        }
    }

    @Test
    void rejectsABlankAmount() {
        assertThatThrownBy(() -> RestoreAmount.parse(" ", "heal amount"))
            .isInstanceOf(IllegalArgumentException.class)
            .hasMessage("heal amount is empty");
    }

    @Test
    void treatsTextStartingWithAPercentSignOrABraceAsAPlaceholder() {
        assertThat(RestoreAmount.isDeferred("%random:2-8%")).isTrue();
        assertThat(RestoreAmount.isDeferred("%random:10-50%%")).isTrue();
        assertThat(RestoreAmount.isDeferred("{random:2-8}")).isTrue();
        assertThat(RestoreAmount.isDeferred("%arg%")).isTrue();
        assertThat(RestoreAmount.isDeferred("50%")).isFalse();
        assertThat(RestoreAmount.isDeferred("6")).isFalse();
        assertThat(RestoreAmount.isDeferred("full")).isFalse();
        assertThat(RestoreAmount.isDeferred("50%%")).isFalse();
        assertThat(RestoreAmount.isDeferred("6{x}")).isFalse();
    }

    @Test
    void resolvesAgainstTheMaximum() {
        assertThat(RestoreAmount.FULL.of(20)).isEqualTo(20);
        assertThat(RestoreAmount.parse("6", "x").of(20)).isEqualTo(6);
        assertThat(RestoreAmount.parse("25%", "x").of(40)).isEqualTo(10);
    }
}

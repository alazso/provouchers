package so.alaz.provouchers.reward;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class RewardSetTest {

    private static final List<RewardLine> LINES = List.of(new RewardLine(RewardType.MESSAGE, "hi"));

    @ParameterizedTest
    @ValueSource(doubles = {Double.NaN, Double.POSITIVE_INFINITY, Double.NEGATIVE_INFINITY, 0, -0.0, -1})
    void rejectsAWeightThatIsNotAPositiveFiniteNumber(double weight) {
        assertThatThrownBy(() -> new RewardSet(weight, LINES))
            .isInstanceOf(IllegalArgumentException.class)
            .hasMessageContaining("positive finite number");
    }

    @ParameterizedTest
    @ValueSource(doubles = {Double.MIN_VALUE, 0.5, 1, 1e300, Double.MAX_VALUE})
    void acceptsAPositiveFiniteWeight(double weight) {
        assertThat(new RewardSet(weight, LINES).weight()).isEqualTo(weight);
    }
}

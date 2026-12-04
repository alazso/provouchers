package so.alaz.provouchers.reward;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.within;

class HealRewardPayloadTest {

    @Test
    void addsTheAmountButNeverPastTheMaximum() {
        assertThat(HealRewardPayload.parse("6").healthToAdd(10, 20)).isEqualTo(6);
        assertThat(HealRewardPayload.parse("6").healthToAdd(18, 20)).isEqualTo(2);
        assertThat(HealRewardPayload.parse("full").healthToAdd(3, 20)).isEqualTo(17);
        assertThat(HealRewardPayload.parse("").healthToAdd(3, 24)).isEqualTo(21);
        assertThat(HealRewardPayload.parse("50%").healthToAdd(5, 20)).isEqualTo(10);
        assertThat(HealRewardPayload.parse("50%").healthToAdd(19, 20)).isCloseTo(1, within(1e-9));
    }

    @Test
    void addsNothingAtOrAboveTheMaximum() {
        assertThat(HealRewardPayload.parse("full").healthToAdd(20, 20)).isZero();
        assertThat(HealRewardPayload.parse("6").healthToAdd(30, 20)).isZero();
        assertThat(HealRewardPayload.parse("6").healthToAdd(10, Double.NaN)).isZero();
    }

    @Test
    void acceptsAPlaceholderAtLoadAndChecksItOnceFilledIn() {
        HealRewardPayload deferred = HealRewardPayload.parse("%random:2-8%");
        assertThat(deferred.amount()).isEqualTo("%random:2-8%");
        assertThatThrownBy(() -> deferred.healthToAdd(10, 20)).isInstanceOf(IllegalArgumentException.class);
        assertThat(HealRewardPayload.parse("4").healthToAdd(10, 20)).isEqualTo(4);
    }

    @Test
    void rejectsABadAmountAtLoad() {
        assertThatThrownBy(() -> HealRewardPayload.parse("lots")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> HealRewardPayload.parse("0")).isInstanceOf(IllegalArgumentException.class);
    }
}

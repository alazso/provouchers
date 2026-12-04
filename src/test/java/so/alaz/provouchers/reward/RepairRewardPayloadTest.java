package so.alaz.provouchers.reward;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static so.alaz.provouchers.reward.RepairRewardPayload.Target.ALL;
import static so.alaz.provouchers.reward.RepairRewardPayload.Target.ARMOR;
import static so.alaz.provouchers.reward.RepairRewardPayload.Target.HAND;
import static so.alaz.provouchers.reward.RepairRewardPayload.Target.HELD;
import static so.alaz.provouchers.reward.RepairRewardPayload.Target.OFFHAND;

class RepairRewardPayloadTest {

    @Test
    void defaultsToBothHandsAndAFullRepair() {
        RepairRewardPayload repair = RepairRewardPayload.parse("held");

        assertThat(repair.targets()).containsExactly(HELD);
        assertThat(repair.amount()).isEqualTo("full");
        assertThat(RepairRewardPayload.parse("250").targets()).containsExactly(HELD);
    }

    @Test
    void readsCombinedTargetsAndAnAmount() {
        RepairRewardPayload repair = RepairRewardPayload.parse("HAND Armour 25%");

        assertThat(repair.targets()).containsExactlyInAnyOrder(HAND, ARMOR);
        assertThat(repair.restore()).isEqualTo(new RestoreAmount(RestoreAmount.Kind.PERCENT, 25));
        assertThat(RepairRewardPayload.parse("off-hand all").targets()).containsExactlyInAnyOrder(OFFHAND, ALL);
    }

    @Test
    void coversEachSlotOnce() {
        assertThat(RepairRewardPayload.parse("held").slots(3)).containsExactly(3, 40);
        assertThat(RepairRewardPayload.parse("hand").slots(8)).containsExactly(8);
        assertThat(RepairRewardPayload.parse("offhand").slots(0)).containsExactly(40);
        assertThat(RepairRewardPayload.parse("armor").slots(0)).containsExactly(36, 37, 38, 39);
        assertThat(RepairRewardPayload.parse("hand held armor all").slots(2)).hasSize(41).first().isEqualTo(0);
        assertThat(RepairRewardPayload.parse("hand held").slots(5)).containsExactly(5, 40);
    }

    @Test
    void repairsFullyByPointsOrByAPercentRoundedUp() {
        assertThat(RepairRewardPayload.parse("hand").repairedDamage(900, 1561)).isZero();
        assertThat(RepairRewardPayload.parse("hand 250").repairedDamage(900, 1561)).isEqualTo(650);
        assertThat(RepairRewardPayload.parse("hand 250").repairedDamage(100, 1561)).isZero();
        assertThat(RepairRewardPayload.parse("hand 10%").repairedDamage(900, 1561)).isEqualTo(900 - 157);
        assertThat(RepairRewardPayload.parse("hand 1%").repairedDamage(10, 59)).isEqualTo(9);
        assertThat(RepairRewardPayload.parse("hand 999999999").repairedDamage(5, 10)).isZero();
    }

    @Test
    void countsDamageAboveTheMaximumAsTheMaximum() {
        assertThat(RepairRewardPayload.parse("hand 20").repairedDamage(150, 100)).isEqualTo(80);
        assertThat(RepairRewardPayload.parse("hand 25%").repairedDamage(150, 100)).isEqualTo(75);
        assertThat(RepairRewardPayload.parse("hand full").repairedDamage(150, 100)).isZero();
    }

    @Test
    void readsFullInAnyCase() {
        assertThat(RepairRewardPayload.parse("hand full").restore()).isEqualTo(RestoreAmount.FULL);
        assertThat(RepairRewardPayload.parse("FULL").targets()).containsExactly(HELD);
        assertThat(RepairRewardPayload.parse("armor Full").repairedDamage(900, 1561)).isZero();
        assertThatThrownBy(() -> RepairRewardPayload.parse("full hand"))
            .isInstanceOf(IllegalArgumentException.class)
            .hasMessage("repair amount 'full' must come after the targets");
    }

    @Test
    void fillsInOnlyTheAmountAndKeepsTheTargetsAsWritten() {
        RepairRewardPayload repair = RepairRewardPayload.parse("hand %arg%");

        RepairRewardPayload filled = repair.withAmount(raw -> "250");
        assertThat(filled.targets()).containsExactly(HAND);
        assertThat(filled.restore()).isEqualTo(new RestoreAmount(RestoreAmount.Kind.POINTS, 250));
        assertThatThrownBy(() -> repair.withAmount(raw -> "")).isInstanceOf(IllegalArgumentException.class)
            .hasMessage("repair amount is empty");
        assertThatThrownBy(() -> repair.withAmount(raw -> "all").restore())
            .isInstanceOf(IllegalArgumentException.class);
        RepairRewardPayload literal = RepairRewardPayload.parse("armor 25%");
        assertThat(literal.withAmount(raw -> "full")).isSameAs(literal);
    }

    @Test
    void namesASecondAmountOrATargetTypoWithADigit() {
        assertThatThrownBy(() -> RepairRewardPayload.parse("armor 25% 10"))
            .isInstanceOf(IllegalArgumentException.class)
            .hasMessage("repair takes one amount, found '25%' and '10'");
        assertThatThrownBy(() -> RepairRewardPayload.parse("armor2 hand"))
            .isInstanceOf(IllegalArgumentException.class)
            .hasMessage("unknown repair target 'armor2' (use held, hand, offhand, armor or all)");
    }

    @Test
    void repairsOnlyADamagedBreakableItemThatIsNotAVoucher() {
        assertThat(RepairRewardPayload.canRepair(false, false, 250, 10)).isTrue();
        assertThat(RepairRewardPayload.canRepair(true, false, 250, 10)).isFalse();
        assertThat(RepairRewardPayload.canRepair(false, true, 250, 10)).isFalse();
        assertThat(RepairRewardPayload.canRepair(false, false, 0, 10)).isFalse();
        assertThat(RepairRewardPayload.canRepair(false, false, 250, 0)).isFalse();
    }

    @Test
    void acceptsAPlaceholderAmountAndChecksItOnceFilledIn() {
        RepairRewardPayload repair = RepairRewardPayload.parse("armor %random:10-50%%");

        assertThat(repair.amount()).isEqualTo("%random:10-50%%");
        assertThatThrownBy(repair::restore).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void rejectsAnUnknownTarget() {
        assertThatThrownBy(() -> RepairRewardPayload.parse("chest"))
            .isInstanceOf(IllegalArgumentException.class)
            .hasMessage("unknown repair target 'chest' (use held, hand, offhand, armor or all)");
    }

    @Test
    void rejectsAnAmountBeforeATarget() {
        assertThatThrownBy(() -> RepairRewardPayload.parse("hand 250 armor"))
            .isInstanceOf(IllegalArgumentException.class)
            .hasMessage("repair amount '250' must come after the targets");
    }

    @Test
    void rejectsPartOfADurabilityPoint() {
        assertThatThrownBy(() -> RepairRewardPayload.parse("hand 2.5"))
            .isInstanceOf(IllegalArgumentException.class)
            .hasMessage("repair amount must be a whole number of durability points, was '2.5'");
        assertThat(RepairRewardPayload.parse("hand 2.5%").amount()).isEqualTo("2.5%");
    }

    @ParameterizedTest
    @ValueSource(strings = {"0", "-5", "0%", "50%%", "5x", ""})
    void rejectsABadAmount(String amount) {
        assertThatThrownBy(() -> RepairRewardPayload.parse(amount)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void keepsItsTargets() {
        assertThat(new RepairRewardPayload(Set.of(ARMOR), "full").targets()).containsExactly(ARMOR);
        assertThatThrownBy(() -> new RepairRewardPayload(Set.of(), "full"))
            .isInstanceOf(IllegalArgumentException.class);
    }
}

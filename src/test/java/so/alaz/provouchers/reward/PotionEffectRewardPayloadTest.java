package so.alaz.provouchers.reward;

import org.bukkit.potion.PotionEffect;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class PotionEffectRewardPayloadTest {

    @Test
    void anEffectAloneLastsThirtySecondsAtLevelOneWithParticlesAndIcon() {
        PotionEffectRewardPayload effect = PotionEffectRewardPayload.parse("speed");

        assertThat(effect.key()).isEqualTo("speed");
        assertThat(effect.resolveTicks()).isEqualTo(600);
        assertThat(effect.resolveAmplifier()).isZero();
        assertThat(effect.hideParticles()).isFalse();
        assertThat(effect.hideIcon()).isFalse();
        assertThat(effect.ambient()).isFalse();
    }

    @Test
    void theLevelFollowsTheDurationAndCountsFromOne() {
        PotionEffectRewardPayload effect = PotionEffectRewardPayload.parse("speed 2m 2");

        assertThat(effect.resolveTicks()).isEqualTo(2 * 60 * 20);
        assertThat(effect.resolveAmplifier()).isEqualTo(1);
    }

    @Test
    void keepsTheKeyAsWritten() {
        assertThat(PotionEffectRewardPayload.parse("minecraft:NIGHT_VISION").key()).isEqualTo("minecraft:NIGHT_VISION");
    }

    @ParameterizedTest
    @CsvSource({"30s, 600", "2m, 2400", "1h, 72000", "1d, 1728000", "5S, 100", "1M, 1200"})
    void convertsEachUnitToTicks(String duration, int ticks) {
        assertThat(PotionEffectRewardPayload.parse("speed " + duration).resolveTicks()).isEqualTo(ticks);
    }

    @Test
    void infiniteLastsUntilRemoved() {
        PotionEffectRewardPayload effect = PotionEffectRewardPayload.parse("night_vision INFINITE");

        assertThat(effect.isInfinite()).isTrue();
        assertThat(effect.resolveTicks()).isEqualTo(PotionEffect.INFINITE_DURATION);
    }

    @Test
    void readsEachOptionAnywhereAfterTheEffect() {
        PotionEffectRewardPayload effect = PotionEffectRewardPayload.parse("haste HIDE-PARTICLES 30s hide-icon 3 ambient");

        assertThat(effect.hideParticles()).isTrue();
        assertThat(effect.hideIcon()).isTrue();
        assertThat(effect.ambient()).isTrue();
        assertThat(effect.resolveTicks()).isEqualTo(600);
        assertThat(effect.resolveAmplifier()).isEqualTo(2);
    }

    @Test
    void rejectsAMissingEffect() {
        assertThatThrownBy(() -> PotionEffectRewardPayload.parse("  "))
            .isInstanceOf(IllegalArgumentException.class)
            .hasMessage("effect reward is missing an effect");
    }

    @Test
    void rejectsAKeyThatIsNotAValidKey() {
        assertThatThrownBy(() -> PotionEffectRewardPayload.parse("speed!"))
            .isInstanceOf(IllegalArgumentException.class)
            .hasMessage("effect 'speed!' is not a valid effect key");
    }

    @Test
    void rejectsADurationWithoutAUnitWithAHint() {
        assertThatThrownBy(() -> PotionEffectRewardPayload.parse("speed 30 1"))
            .isInstanceOf(IllegalArgumentException.class)
            .hasMessage("effect duration '30' needs a unit, such as 30s, 5m, 1h or infinite (the level follows "
                + "the duration: 'speed 30s 2' is Speed II)");
    }

    @ParameterizedTest
    @ValueSource(strings = {"30x", "-5s", "+30s", "1.5m", "1234567890123456789s", "s"})
    void rejectsADurationThatIsNotAWholeNumberAndAUnit(String duration) {
        assertThatThrownBy(() -> PotionEffectRewardPayload.parse("speed " + duration))
            .isInstanceOf(IllegalArgumentException.class)
            .hasMessage("effect duration '" + duration + "' is not valid: expected a whole number followed by "
                + "s, m, h or d, or infinite");
    }

    @Test
    void rejectsAZeroDuration() {
        assertThatThrownBy(() -> PotionEffectRewardPayload.parse("speed 0s"))
            .isInstanceOf(IllegalArgumentException.class)
            .hasMessage("effect duration must be at least one tick");
    }

    @ParameterizedTest
    @ValueSource(strings = {"9999d", "999999999999999999d", "107374183s"})
    void rejectsADurationLongerThanTheLongestEffect(String duration) {
        assertThatThrownBy(() -> PotionEffectRewardPayload.parse("speed " + duration))
            .isInstanceOf(IllegalArgumentException.class)
            .hasMessage("effect duration '" + duration + "' is too long; use infinite");
    }

    @Test
    void acceptsTheLongestDurationThatFitsInTicks() {
        assertThat(PotionEffectRewardPayload.parse("speed 107374182s").resolveTicks()).isEqualTo(2_147_483_640);
    }

    @ParameterizedTest
    @ValueSource(strings = {"0", "256", "99999999999"})
    void rejectsALevelOutsideOneTo255(String level) {
        assertThatThrownBy(() -> PotionEffectRewardPayload.parse("speed 30s " + level))
            .isInstanceOf(IllegalArgumentException.class)
            .hasMessage("effect level must be from 1 to 255, was " + level);
    }

    @Test
    void acceptsLevel255() {
        assertThat(PotionEffectRewardPayload.parse("speed 30s 255").resolveAmplifier()).isEqualTo(254);
    }

    @ParameterizedTest
    @ValueSource(strings = {"two", "+2", "-1", "1.5"})
    void rejectsALevelThatIsNotAWholeNumber(String level) {
        assertThatThrownBy(() -> PotionEffectRewardPayload.parse("speed 30s " + level))
            .isInstanceOf(IllegalArgumentException.class)
            .hasMessage("effect level '" + level + "' is not a number");
    }

    @Test
    void rejectsAnUnknownOption() {
        assertThatThrownBy(() -> PotionEffectRewardPayload.parse("speed 30s 2 glow"))
            .isInstanceOf(IllegalArgumentException.class)
            .hasMessage("unknown effect option 'glow' (use hide-particles, hide-icon or ambient)");
    }

    @Test
    void acceptsPlaceholdersAtLoadAndChecksThemWhenResolved() {
        PotionEffectRewardPayload effect = PotionEffectRewardPayload.parse("%arg% %random:10-30%s {random:1-3}");

        assertThat(effect.key()).isEqualTo("%arg%");
        assertThatThrownBy(effect::resolveTicks).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(effect::resolveAmplifier).isInstanceOf(IllegalArgumentException.class);

        PotionEffectRewardPayload resolved = PotionEffectRewardPayload.parse("jump_boost 20s 2");
        assertThat(resolved.resolveTicks()).isEqualTo(400);
        assertThat(resolved.resolveAmplifier()).isEqualTo(1);
    }

    @Test
    void rejectsARandomDurationWithoutAUnitWithAHint() {
        assertThatThrownBy(() -> PotionEffectRewardPayload.parse("speed %random:20-40% 2"))
            .isInstanceOf(IllegalArgumentException.class)
            .hasMessage("effect duration '%random:20-40%' needs a unit after the placeholder, such as "
                + "%random:20-40%s (the level follows the duration: 'speed 30s 2' is Speed II)");
    }

    @ParameterizedTest
    @ValueSource(strings = {"%random:1-5%min", "{random:1-5}x", "%random:0-30%s", "%random:5--1:d%m"})
    void rejectsARandomDurationThatCannotGiveAValidDuration(String duration) {
        assertThatThrownBy(() -> PotionEffectRewardPayload.parse("speed " + duration))
            .isInstanceOf(IllegalArgumentException.class);
    }

    @ParameterizedTest
    @ValueSource(strings = {"%random:1-5%S", "{random:30-10:d}m", "%arg%", "%random:1-5%%arg%"})
    void acceptsAPlaceholderDurationThatCanGiveAValidDuration(String duration) {
        assertThat(PotionEffectRewardPayload.parse("speed " + duration).duration()).isEqualTo(duration);
    }

    @ParameterizedTest
    @ValueSource(strings = {"%random:0-3%", "{random:1-256}", "%random:1-3%x"})
    void rejectsARandomLevelThatCanRollOutsideOneTo255(String level) {
        assertThatThrownBy(() -> PotionEffectRewardPayload.parse("speed 30s " + level))
            .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void keepsALiteralLevelWithoutLeadingZeros() {
        assertThat(PotionEffectRewardPayload.parse("speed 30s 007").level()).isEqualTo("7");
        assertThat(PotionEffectRewardPayload.parse("speed 30s 01").level()).isEqualTo("1");
    }

    @Test
    void isDeferredOnlyForAPlaceholder() {
        assertThat(PotionEffectRewardPayload.isDeferred("%random:1-3%")).isTrue();
        assertThat(PotionEffectRewardPayload.isDeferred("{random:1-3}")).isTrue();
        assertThat(PotionEffectRewardPayload.isDeferred("speed")).isFalse();
    }
}

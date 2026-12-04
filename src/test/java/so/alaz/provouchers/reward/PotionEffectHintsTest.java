package so.alaz.provouchers.reward;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import static org.assertj.core.api.Assertions.assertThat;

class PotionEffectHintsTest {

    @ParameterizedTest
    @CsvSource({
        "SLOW, slowness",
        "FAST_DIGGING, haste",
        "SLOW_DIGGING, mining_fatigue",
        "INCREASE_DAMAGE, strength",
        "HEAL, instant_health",
        "HARM, instant_damage",
        "JUMP, jump_boost",
        "CONFUSION, nausea",
        "DAMAGE_RESISTANCE, resistance",
        "minecraft:increase_damage, strength",
        "jump-boost, jump_boost",
        "minecraft:Night-Vision, night_vision"
    })
    void suggestsTheCurrentKey(String key, String suggestion) {
        assertThat(PotionEffectHints.suggest(key)).isEqualTo(suggestion);
    }

    @Test
    void hasNoSuggestionForAnUnrelatedKey() {
        assertThat(PotionEffectHints.suggest("sped")).isNull();
        assertThat(PotionEffectHints.suggest("speed")).isNull();
    }

    @Test
    void offersASuggestionOnlyWhenItIsKnown() {
        assertThat(PotionEffectHints.didYouMean("INCREASE_DAMAGE", "strength"::equals))
            .isEqualTo(" (did you mean 'strength'?)");
        assertThat(PotionEffectHints.didYouMean("jump-boost", key -> false)).isEmpty();
        assertThat(PotionEffectHints.didYouMean("sped", key -> true)).isEmpty();
    }
}

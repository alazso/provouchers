package so.alaz.provouchers.reward;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import so.alaz.provouchers.reward.TeleportRewardPayload.Kind;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class TeleportRewardPayloadTest {

    @Test
    void parsesCoordinatesWithAndWithoutAFacing() {
        TeleportRewardPayload plain = TeleportRewardPayload.parse("world 100.5 64 -200.5");
        assertThat(plain.kind()).isEqualTo(Kind.COORDINATES);
        assertThat(plain.location()).isEqualTo(new LocationSpec("world", 100.5, 64, -200.5, null, null));

        TeleportRewardPayload facing = TeleportRewardPayload.parse("  world_nether 0 70 .5 -90 45.5 ");
        assertThat(facing.location()).isEqualTo(new LocationSpec("world_nether", 0, 70, 0.5, -90f, 45.5f));
    }

    @Test
    void parsesANamedLocationInLowerCase() {
        TeleportRewardPayload named = TeleportRewardPayload.parse("@Arena");
        assertThat(named.kind()).isEqualTo(Kind.NAMED);
        assertThat(named.target()).isEqualTo("arena");
        assertThat(named.namesAPlaceholder()).isFalse();
        assertThat(TeleportRewardPayload.parse("@%arg%").namesAPlaceholder()).isTrue();
    }

    @Test
    void parsesTheSpawnOfTheMainWorldOrANamedOne() {
        TeleportRewardPayload main = TeleportRewardPayload.parse("spawn");
        assertThat(main.kind()).isEqualTo(Kind.SPAWN);
        assertThat(main.target()).isNull();
        assertThat(TeleportRewardPayload.parse("SPAWN world_nether"))
            .isEqualTo(new TeleportRewardPayload(Kind.SPAWN, "world_nether", List.of()));
    }

    @Test
    void acceptsPlaceholdersAndChecksThemOnceReplaced() {
        TeleportRewardPayload raw = TeleportRewardPayload.parse("%arg% %random:-500-500% 80 {random:1-9} 0 %p%");
        assertThat(raw.kind()).isEqualTo(Kind.COORDINATES);
        assertThat(raw.target()).isEqualTo("%arg%");
        assertThatThrownBy(() -> TeleportRewardPayload.parse("world 1 80 2 0 95"))
            .isInstanceOf(IllegalArgumentException.class).hasMessage("pitch must be between -90 and 90, was 95.0");
        assertThatThrownBy(() -> TeleportRewardPayload.parse("world 1 80 2 0 %p%").location())
            .isInstanceOf(IllegalArgumentException.class).hasMessage("pitch '%p%' is not a number");

        assertThatThrownBy(() -> TeleportRewardPayload.parse("world %random:1-9% 80 0").location())
            .isInstanceOf(IllegalArgumentException.class).hasMessage("x '%random:1-9%' is not a number");
        assertThat(TeleportRewardPayload.parse("world -123 80 7").location().x()).isEqualTo(-123);
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "world", "world 1 2", "world 1 2 3 4", "world 1 2 3 4 5 6", "spawn a b", "@",
        "lobby", "@a @b"})
    void rejectsAnotherNumberOfParts(String payload) {
        assertThatThrownBy(() -> TeleportRewardPayload.parse(payload)).isInstanceOf(IllegalArgumentException.class);
    }

    @ParameterizedTest
    @ValueSource(strings = {"world NaN 64 0", "world Infinity 64 0", "world 1e5 64 0", "world 0x10 64 0",
        "world 1.5d 64 0", "world +1 64 0", "world 1 64 0 90 91", "world 1 64 0 90 -90.5", "world 1 64 0 NaN 0",
        "world 1-2 64 0"})
    void rejectsANumberThatIsNotAPlainFiniteDecimalOrAPitchOutOfRange(String payload) {
        assertThatThrownBy(() -> TeleportRewardPayload.parse(payload)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void rejectsANumberTooLargeToBeFinite() {
        assertThatThrownBy(() -> TeleportRewardPayload.parse("world 1 1" + "0".repeat(400) + " 0"))
            .isInstanceOf(IllegalArgumentException.class).hasMessage("y must be a finite number");
    }

    @Test
    void aNamedOrSpawnPayloadHasNoCoordinates() {
        assertThatThrownBy(() -> TeleportRewardPayload.parse("spawn").location())
            .isInstanceOf(IllegalArgumentException.class).hasMessage("a spawn teleport has no coordinates");
    }

    @Test
    void parsesALocationWrittenAsText() {
        assertThat(LocationSpec.parse("world 1 2 3 4 5")).isEqualTo(new LocationSpec("world", 1, 2, 3, 4f, 5f));
        assertThatThrownBy(() -> LocationSpec.parse("world 1 2")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> LocationSpec.parse("world 1 2 %x%")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new LocationSpec(" ", 0, 0, 0, null, null))
            .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void replacesThePlaceholdersOfEachPartOnItsOwn() {
        TeleportRewardPayload coordinates = TeleportRewardPayload.parse("%arg% %random:1-9% 64 0")
            .withPlaceholders(raw -> raw.equals("%arg%") ? "world_nether" : "5");
        assertThat(coordinates).isEqualTo(new TeleportRewardPayload(Kind.COORDINATES, "world_nether",
            List.of("5", "64", "0")));
        assertThat(coordinates.location()).isEqualTo(new LocationSpec("world_nether", 5, 64, 0, null, null));

        assertThat(TeleportRewardPayload.parse("@%arg%").withPlaceholders(raw -> "Arena"))
            .isEqualTo(new TeleportRewardPayload(Kind.NAMED, "arena", List.of()));
        assertThat(TeleportRewardPayload.parse("spawn %arg%").withPlaceholders(raw -> "world_the_end"))
            .isEqualTo(new TeleportRewardPayload(Kind.SPAWN, "world_the_end", List.of()));
        TeleportRewardPayload literal = TeleportRewardPayload.parse("world 1 2 3");
        assertThat(literal.withPlaceholders(raw -> {
            throw new AssertionError("a part without a placeholder was replaced: " + raw);
        })).isEqualTo(literal);
    }

    @Test
    void aReplacedPartThatIsEmptyOrHoldsWhitespaceFailsInsteadOfChangingTheForm() {
        assertThatThrownBy(() -> TeleportRewardPayload.parse("%arg% 0 100 0")
            .withPlaceholders(raw -> "world 25000 90"))
            .isInstanceOf(IllegalArgumentException.class)
            .hasMessage("'%arg%' became 'world 25000 90', which is not one word");
        assertThatThrownBy(() -> TeleportRewardPayload.parse("spawn %arg%").withPlaceholders(raw -> ""))
            .isInstanceOf(IllegalArgumentException.class)
            .hasMessage("'%arg%' became '', which is not one word");
        assertThatThrownBy(() -> TeleportRewardPayload.parse("world %arg% 64 0").withPlaceholders(raw -> "1\t2"))
            .isInstanceOf(IllegalArgumentException.class);
    }
}

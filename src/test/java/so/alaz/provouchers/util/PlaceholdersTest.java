package so.alaz.provouchers.util;

import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class PlaceholdersTest {

    @Test
    void namedRandomReusesOneRollAcrossCalls() {
        Map<String, Long> rolls = new HashMap<>();
        Random random = new Random(7);
        String give = Placeholders.apply("%random:1-100:loot%", "Steve", null, random, rolls);
        String announce = Placeholders.apply("%random:1-100:loot%", "Steve", null, random, rolls);
        assertThat(give).isEqualTo(announce);
        assertThat(Integer.parseInt(give)).isBetween(1, 100);
    }

    @Test
    void unnamedRandomsResolveIndependently() {
        assertThat(Placeholders.apply("%random:1-6% and %random:1-6%", "Steve", null))
            .matches("[1-6] and [1-6]");
    }

    @Test
    void appliesExpiryToken() {
        assertThat(Placeholders.applyExpiry("Expires %expiry%", "in 30d")).isEqualTo("Expires in 30d");
        assertThat(Placeholders.applyExpiryAll(List.of("a %expiry%", "plain"), "never"))
            .containsExactly("a never", "plain");
    }

    @Test
    void substitutesPercentPlaceholders() {
        String result = Placeholders.apply("give %player% %arg% (%random:5-5%)", "Steve", "diamond");
        assertThat(result).isEqualTo("give Steve diamond (5)");
    }

    @Test
    void legacyCurlyPlaceholdersStillWork() {
        String result = Placeholders.apply("give {player} {arg} ({random:5-5})", "Steve", "diamond");
        assertThat(result).isEqualTo("give Steve diamond (5)");
    }

    @Test
    void substitutesPlayerAndArgPlaceholders() {
        String result = Placeholders.apply("give %player% {arg} for {player}", "Steve", "diamond");
        assertThat(result).isEqualTo("give Steve diamond for Steve");
    }

    @Test
    void anArgumentHoldingARandomStaysLiteralAndCannotSetANamedRoll() {
        Map<String, Long> rolls = new HashMap<>();

        String first = Placeholders.apply("%arg% %random:1-3:k%", "Steve", "%random:9-9:k% {random:7-7}",
            new Random(1), rolls);
        String second = Placeholders.apply("%random:1-3:k%", "Steve", null, new Random(2), rolls);

        assertThat(rolls.get("k")).isBetween(1L, 3L);
        assertThat(first).isEqualTo("%random:9-9:k% {random:7-7} " + rolls.get("k"));
        assertThat(second).isEqualTo(Long.toString(rolls.get("k")));
    }

    @Test
    void aWholeNumberArgumentCanSetARandomsBounds() {
        assertThat(Placeholders.apply("%random:7-%arg%%", "Steve", "7")).isEqualTo("7");
        assertThat(Placeholders.apply("{random:%arg%--3}", "Steve", "-3")).isEqualTo("-3");
        assertThat(Placeholders.apply("%random:1-%arg%%", "Steve", "x")).isEqualTo("%random:1-x%");
    }

    @Test
    void anArgumentIsInsertedOnceAndNotReadAgain() {
        assertThat(Placeholders.apply("%arg% {arg}", "Steve", "a{arg}%arg%%player%"))
            .isEqualTo("a{arg}%arg%%player% a{arg}%arg%%player%");
        assertThat(Placeholders.apply("{%player%}", "arg", "text")).isEqualTo("{arg}");
    }

    @Test
    void aRandomRangeWiderThanALongFailsInsteadOfLeavingItsBounds() {
        assertThatThrownBy(() -> Placeholders.apply("%random:-%arg%-100%", "Steve", "9223372036854775808"))
            .isInstanceOf(IllegalArgumentException.class)
            .hasMessageContaining("too wide");
        assertThat(Long.parseLong(Placeholders.apply("%random:-%arg%-100%", "Steve", "50"))).isBetween(-50L, 100L);
        assertThat(Long.parseLong(Placeholders.apply("%random:0-9223372036854775806%", "Steve", null)))
            .isBetween(0L, 9223372036854775806L);
    }

    @Test
    void renderedTextTakesAnArgumentThatIsNotAWordAsTheArgTag() {
        String tag = "<" + Placeholders.ARG_TAG + ">";
        String argument = "<red><bold>[Staff] Notch %player_name% x|<gold>FAKE";

        assertThat(Placeholders.applyWithArgTag("<green>%player% was referred by %arg%!|{arg}", "Alice", argument,
            new Random(1), new HashMap<>())).isEqualTo("<green>Alice was referred by " + tag + "!|" + tag);
    }

    @Test
    void renderedTextTakesAWordANumberOrNothingAsWritten() {
        assertThat(Placeholders.applyWithArgTag("<click:suggest_command:'/msg %arg% '>%arg%</click>", "Alice",
            ".Steve_99", new Random(1), new HashMap<>()))
            .isEqualTo("<click:suggest_command:'/msg .Steve_99 '>.Steve_99</click>");
        assertThat(Placeholders.applyWithArgTag("%random:7-%arg%%", "Steve", "7", new Random(1), new HashMap<>()))
            .isEqualTo("7");
        assertThat(Placeholders.applyWithArgTag("by %arg%!", "Steve", null, new Random(1), new HashMap<>()))
            .isEqualTo("by !");
    }

    @Test
    void renderedTextTakesTheArgumentAsWrittenInsideATag() {
        String tag = "<" + Placeholders.ARG_TAG + ">";

        assertThat(Placeholders.applyWithArgTag("<click:suggest_command:'/msg %arg% thanks'>Thank %arg%</click>",
            "Alice", "Steve Jobs", new Random(1), new HashMap<>()))
            .isEqualTo("<click:suggest_command:'/msg Steve Jobs thanks'>Thank " + tag + "</click>");
        assertThat(Placeholders.applyWithArgTag("<click:run_command:/warp {arg}>Go</click> \\<b>%arg%", "Alice",
            "my base", new Random(1), new HashMap<>()))
            .isEqualTo("<click:run_command:/warp my base>Go</click> \\<b>" + tag);
    }

    @Test
    void mentionsArgInsideTagFollowsTagsQuotesAndEscapes() {
        assertThat(Placeholders.mentionsArgInsideTag("<click:run_command:/warp %arg%>Go</click>")).isTrue();
        assertThat(Placeholders.mentionsArgInsideTag("<hover:show_text:'a > b %arg%'>x")).isTrue();
        assertThat(Placeholders.mentionsArgInsideTag("<red>Thank %arg%</red>")).isFalse();
        assertThat(Placeholders.mentionsArgInsideTag("a \\<b %arg%")).isFalse();
        assertThat(Placeholders.mentionsArgInsideTag("<hover:show_text:'it\\'s'>%arg%")).isFalse();
    }

    @Test
    void aWordIsAsciiLettersDigitsAndUnderscoreDotColonOrHyphen() {
        for (String word : List.of("Steve", ".Steve_99", "minecraft:the_nether", "-5", "1.5", "kit-2")) {
            assertThat(Placeholders.isWord(word)).as(word).isTrue();
        }
        for (String other : List.of("", "@a", "*", "Notch 100", "<red>", "%player_name%", "a|b", "[x](y)", "50%",
            "Stéve", "a\nb")) {
            assertThat(Placeholders.isWord(other)).as(other).isFalse();
        }
    }

    @Test
    void mentionsArgFindsBothFormsOnly() {
        assertThat(Placeholders.mentionsArg("give %arg% 1")).isTrue();
        assertThat(Placeholders.mentionsArg("hi {arg}")).isTrue();
        assertThat(Placeholders.mentionsArg("%args% arg %player%")).isFalse();
    }

    @Test
    void blankArgBecomesEmptyString() {
        assertThat(Placeholders.apply("reward {arg}", "Steve", null)).isEqualTo("reward ");
    }

    @Test
    void randomPlaceholderStaysWithinInclusiveRange() {
        Random fixed = new Random(42);
        for (int i = 0; i < 100; i++) {
            String result = Placeholders.apply("{random:1-6}", "Steve", null, fixed);
            int value = Integer.parseInt(result);
            assertThat(value).isBetween(1, 6);
        }
    }

    @Test
    void randomPlaceholderHandlesReversedBounds() {
        String result = Placeholders.apply("{random:6-1}", "Steve", null, new Random(1));
        assertThat(Integer.parseInt(result)).isBetween(1, 6);
    }

    @Test
    void leavesUnknownPlaceholdersUntouched() {
        assertThat(Placeholders.apply("<green>%player_level%", "Steve", null))
            .isEqualTo("<green>%player_level%");
    }

    @Test
    void emptyInputReturnedUnchanged() {
        assertThat(Placeholders.apply("", "Steve", "x")).isEmpty();
    }

    @Test
    void applyAllSubstitutesEveryLine() {
        List<String> lore = List.of("Bound to %player%", "Reward: {random:5-5} gems", "<gray>plain");
        assertThat(Placeholders.applyAll(lore, "Steve", null))
            .containsExactly("Bound to Steve", "Reward: 5 gems", "<gray>plain");
    }
}

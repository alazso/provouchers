package so.alaz.provouchers.voucher;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.ComponentIteratorType;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextDecoration;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.junit.jupiter.api.Test;
import so.alaz.provouchers.platform.Text;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class RewardLoreTest {

    private static final String FORMAT = "<dark_gray>- <gray>{reward}";
    private static final RewardLore.Listing LISTING = new RewardLore.Listing(
        List.of("3x Diamond", "250 currency (50% chance)"), List.of("70%: 1-3x Gold Ingot", "30%: 1x Emerald"),
        FORMAT);
    private static final String BARE = "<dark_gray>- <gray><pv_reward>";

    private final Text text = new Text();

    @Test
    void aLineThatIsOnlyThePlaceholderTakesTheLineFormatInPlace() {
        assertThat(RewardLore.expand(List.of("<gray>Right-click to open.", "  %rewards%  ", "<gold>End"), LISTING))
            .containsExactly(
                new RewardLore.Line("<gray>Right-click to open.", null),
                new RewardLore.Line(BARE, "3x Diamond"),
                new RewardLore.Line(BARE, "250 currency (50% chance)"),
                new RewardLore.Line("<gold>End", null));
    }

    @Test
    void aStyledLineRepeatsItsOwnFormatForEachEntry() {
        assertThat(RewardLore.expand(List.of("<dark_gray>» <white>%random-rewards%"), LISTING)).containsExactly(
            new RewardLore.Line("<dark_gray>» <white><pv_reward>", "70%: 1-3x Gold Ingot"),
            new RewardLore.Line("<dark_gray>» <white><pv_reward>", "30%: 1x Emerald"));
    }

    @Test
    void aPlaceholderWithNothingToListLeavesItsLineOut() {
        RewardLore.Listing commandsOnly = new RewardLore.Listing(List.of(), List.of(), FORMAT);

        assertThat(RewardLore.expand(List.of("<gray>A", "%rewards%", "<gray>B: %random-rewards%", "<gray>C"),
            commandsOnly))
            .extracting(RewardLore.Line::template).containsExactly("<gray>A", "<gray>C");
        assertThat(commandsOnly.isEmpty()).isTrue();
        assertThat(LISTING.isEmpty()).isFalse();
    }

    @Test
    void theRewardsPlaceholderIsNotFoundInsideTheRandomRewardsPlaceholder() {
        assertThat(RewardLore.mentions(List.of("%random-rewards%"), RewardLore.REWARDS)).isFalse();
        assertThat(RewardLore.mentions(List.of("%random-rewards%"), RewardLore.RANDOM_REWARDS)).isTrue();
        assertThat(RewardLore.expand(List.of("%random-rewards%"), LISTING))
            .extracting(RewardLore.Line::entry).containsExactly("70%: 1-3x Gold Ingot", "30%: 1x Emerald");
    }

    @Test
    void aLineWithBothPlaceholdersFollowsTheFirstAndDropsTheOther() {
        assertThat(RewardLore.expand(List.of("<gray>%random-rewards% and %rewards%"), LISTING)).containsExactly(
            new RewardLore.Line("<gray><pv_reward> and ", "70%: 1-3x Gold Ingot"),
            new RewardLore.Line("<gray><pv_reward> and ", "30%: 1x Emerald"));
        assertThat(RewardLore.expand(List.of("%rewards%%random-rewards%"), LISTING))
            .extracting(RewardLore.Line::template).containsOnly(BARE);
    }

    @Test
    void onlyTheExactPlaceholdersCount() {
        assertThat(RewardLore.uses(List.of("%rewards%"))).isTrue();
        assertThat(RewardLore.uses(List.of("<gray>x %random-rewards%"))).isTrue();
        for (String near : List.of("{rewards}", "%reward%", "%REWARDS%", "%random_rewards%", "rewards")) {
            assertThat(RewardLore.uses(List.of(near))).as(near).isFalse();
        }
    }

    @Test
    void rendersEachEntryInTheStyleWhereThePlaceholderStands() {
        List<Component> lines = RewardLore.render(text, List.of(
            new RewardLore.Line(BARE, "3x Diamond"),
            new RewardLore.Line("<gray>x <pv_reward>", "\\<red>vip rank"),
            new RewardLore.Line("<gold>Plain", null)), null);

        assertThat(lines).extracting(RewardLoreTest::plain)
            .containsExactly("- 3x Diamond", "x <red>vip rank", "Plain");
        assertThat(lines).allMatch(line -> line.decoration(TextDecoration.ITALIC) == TextDecoration.State.FALSE);
        Component gray = null;
        for (Component part : lines.getFirst().iterable(ComponentIteratorType.DEPTH_FIRST)) {
            if (NamedTextColor.GRAY.equals(part.color())) {
                gray = part;
                break;
            }
        }
        assertThat(gray).isNotNull();
        assertThat(plain(gray)).isEqualTo("3x Diamond");
    }

    @Test
    void theSameInputRendersEqualLinesSoCopiesStack() {
        List<String> lore = List.of("<gray>Contents:", "%rewards%", "<white>» %random-rewards%");

        assertThat(RewardLore.render(text, RewardLore.expand(lore, LISTING), null))
            .isEqualTo(RewardLore.render(text, RewardLore.expand(lore, LISTING), null));
    }

    @Test
    void theEntriesOfThePreviewTakeTheLineFormatRewardsFirst() {
        assertThat(RewardLore.renderEntries(text, LISTING, null)).extracting(RewardLoreTest::plain).containsExactly(
            "- 3x Diamond", "- 250 currency (50% chance)", "- 70%: 1-3x Gold Ingot", "- 30%: 1x Emerald");
    }

    private static String plain(Component component) {
        return PlainTextComponentSerializer.plainText().serialize(component);
    }
}

package so.alaz.provouchers.voucher;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.TextDecoration;
import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder;
import org.bukkit.entity.Player;
import org.jetbrains.annotations.Nullable;
import so.alaz.provouchers.platform.Text;

import java.util.ArrayList;
import java.util.List;

/**
 * The reward lists of a voucher's lore. A lore line holding {@value #REWARDS} is repeated once for each loot reward
 * of {@code rewards:}, and one holding {@value #RANDOM_REWARDS} once for each set of {@code random-rewards:}, with the
 * entry where the placeholder stands. A line that is only the placeholder takes the {@code reward-preview.line}
 * format instead. A line with nothing to list is left out.
 */
public final class RewardLore {

    /** The placeholder for the loot rewards of {@code rewards:}. */
    public static final String REWARDS = "%rewards%";

    /** The placeholder for the sets of {@code random-rewards:}. */
    public static final String RANDOM_REWARDS = "%random-rewards%";

    static final String TAG = "pv_reward";

    private static final String TAG_TEXT = "<" + TAG + ">";

    private RewardLore() {
    }

    /**
     * The described rewards of one voucher in one language, and the format of a line that is only a placeholder.
     *
     * @param rewards       the descriptions of the loot rewards, as MiniMessage
     * @param randomRewards the descriptions of the random sets, as MiniMessage
     * @param lineFormat    the {@code reward-preview.line} message, holding {@code {reward}}
     */
    public record Listing(List<String> rewards, List<String> randomRewards, String lineFormat) {

        public Listing {
            rewards = List.copyOf(rewards);
            randomRewards = List.copyOf(randomRewards);
        }

        /** Whether neither list has an entry. */
        public boolean isEmpty() {
            return rewards.isEmpty() && randomRewards.isEmpty();
        }
    }

    /**
     * One lore line to render.
     *
     * @param template the line as MiniMessage, holding the {@value #TAG} tag when {@code entry} is non-null
     * @param entry    the reward description that fills the tag, or {@code null} for a line without a placeholder
     */
    record Line(String template, @Nullable String entry) {
    }

    /** Whether any of {@code lines} holds either placeholder. */
    public static boolean uses(List<String> lines) {
        for (String line : lines) {
            if (listedOn(line) != null) {
                return true;
            }
        }
        return false;
    }

    /**
     * Whether a line of {@code lore} lists {@code token}'s rewards: the line holds {@code token}, and no other
     * placeholder before it.
     */
    public static boolean lists(List<String> lore, String token) {
        for (String line : lore) {
            if (token.equals(listedOn(line))) {
                return true;
            }
        }
        return false;
    }

    /**
     * The lists of {@code full} that no line of {@code lore} lists, for a menu that shows the rewards under the item,
     * or {@code null} when {@code full} has nothing to list at all.
     */
    public static @Nullable Listing notListedIn(List<String> lore, Listing full) {
        if (full.isEmpty()) {
            return null;
        }
        return new Listing(lists(lore, REWARDS) ? List.of() : full.rewards(),
            lists(lore, RANDOM_REWARDS) ? List.of() : full.randomRewards(), full.lineFormat());
    }

    /** Whether a line of {@code lore} holds both placeholders, so it lists only the first. */
    public static boolean holdsBoth(List<String> lore) {
        for (String line : lore) {
            if (line.contains(REWARDS) && line.contains(RANDOM_REWARDS)) {
                return true;
            }
        }
        return false;
    }

    /** The placeholder that decides what {@code line} lists, the one found first, or {@code null} for neither. */
    private static @Nullable String listedOn(String line) {
        int rewards = line.indexOf(REWARDS);
        int random = line.indexOf(RANDOM_REWARDS);
        if (rewards < 0 && random < 0) {
            return null;
        }
        return random < 0 || (rewards >= 0 && rewards < random) ? REWARDS : RANDOM_REWARDS;
    }

    /**
     * Expands each of {@code resolved}, the lore with its other placeholders already filled in. The placeholder found
     * first in a line decides which list the line repeats, and the other placeholder is removed from that line.
     */
    static List<Line> expand(List<String> resolved, Listing listing) {
        List<Line> out = new ArrayList<>();
        for (String line : resolved) {
            String token = listedOn(line);
            if (token == null) {
                out.add(new Line(line, null));
                continue;
            }
            boolean listsRewards = token.equals(REWARDS);
            String kept = line.replace(listsRewards ? RANDOM_REWARDS : REWARDS, "");
            String template = kept.strip().equals(token)
                ? listing.lineFormat().replace("{reward}", TAG_TEXT)
                : kept.replace(token, TAG_TEXT);
            for (String entry : listsRewards ? listing.rewards() : listing.randomRewards()) {
                out.add(new Line(template, entry));
            }
        }
        return out;
    }

    /**
     * Renders every entry of {@code listing}, the loot rewards first, each in the {@code reward-preview.line} format.
     */
    public static List<Component> renderEntries(Text text, Listing listing, @Nullable Player viewer) {
        return render(text, expand(List.of(REWARDS, RANDOM_REWARDS), listing), viewer);
    }

    /**
     * Renders {@code lines} for {@code viewer}, without italics. A line's template goes through PlaceholderAPI and
     * MiniMessage; its entry is parsed as MiniMessage on its own, with no PlaceholderAPI pass, and takes the style in
     * effect where the tag stands.
     */
    static List<Component> render(Text text, List<Line> lines, @Nullable Player viewer) {
        List<Component> out = new ArrayList<>(lines.size());
        for (Line line : lines) {
            Component rendered = line.entry() == null
                ? text.render(line.template(), viewer)
                : text.render(line.template(), viewer, Placeholder.component(TAG, text.render(line.entry())));
            out.add(rendered.decoration(TextDecoration.ITALIC, false));
        }
        return out;
    }
}

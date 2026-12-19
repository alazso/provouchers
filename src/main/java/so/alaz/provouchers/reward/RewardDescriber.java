package so.alaz.provouchers.reward;

import org.jetbrains.annotations.Nullable;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Renders rewards as short, player-facing preview text. Only loot rewards (items, currency given, XP,
 * ranks added, potion effects, vouchers and bundles) are described; every other reward returns {@code null} and is
 * skipped. Pure and server-independent: amounts are formatted from the raw payload, so a {@code %random:1-3%} amount
 * shows as the range {@code 1-3}.
 */
public final class RewardDescriber {

    private static final Pattern RANDOM = Pattern.compile("[%{]random:(-?\\d+)-(-?\\d+)(?::\\w+)?[%}]");

    private static final Pattern RANDOM_WITH_UNIT = Pattern.compile(RANDOM.pattern() + "([a-zA-Z]+)");
    private static final Set<String> INSTANT_EFFECTS = Set.of("instant_health", "instant_damage", "saturation");
    private static final String[] NUMERALS = {"I", "II", "III", "IV", "V", "VI", "VII", "VIII", "IX", "X"};

    private RewardDescriber() {
    }

    /** A short description of a single reward, or {@code null} when it is not player-facing loot. */
    @Nullable
    public static String describe(RewardLine reward) {
        return switch (reward.type()) {
            case ITEM -> {
                RewardItemPayload item = RewardItemPayload.parse(reward.payload());
                String reference = item.isDefinedRef() ? item.definedName() : item.reference();
                yield amount(item.amount()) + "x " + humanize(reference);
            }
            case CURRENCY -> {
                CurrencyRewardPayload currency = CurrencyRewardPayload.parse(reward.payload());
                yield currency.action() == CurrencyRewardPayload.Action.GIVE
                    ? amount(currency.amount()) + " currency" : null;
            }
            case XP -> {
                XpRewardPayload xp = XpRewardPayload.parse(reward.payload());
                yield amount(xp.amount()) + (xp.levels() ? " levels" : " XP");
            }
            case GROUP -> {
                GroupRewardPayload group = GroupRewardPayload.parse(reward.payload());
                yield group.action() == GroupRewardPayload.Action.ADD
                    ? group.group() + " rank" + (group.isTemporary() ? " (temporary)" : "") : null;
            }
            case POTION_EFFECT -> describeEffect(PotionEffectRewardPayload.parse(reward.payload()));
            case VOUCHER -> {
                GiveRewardPayload voucher = GiveRewardPayload.parse(reward.payload(), "voucher");
                yield amount(voucher.amount()) + "x " + humanize(voucher.id()) + " voucher";
            }
            case BUNDLE -> {
                GiveRewardPayload bundle = GiveRewardPayload.parse(reward.payload(), "bundle");
                yield amount(bundle.amount()) + "x " + humanize(bundle.id()) + " bundle";
            }
            default -> null;
        };
    }

    /**
     * Describes every loot reward in order, a line with a chance followed by it, such as
     * {@code 3x Diamond (50% chance)}; non-loot and malformed lines are dropped.
     */
    public static List<String> describeAll(List<RewardLine> rewards) {
        List<String> out = new ArrayList<>();
        for (RewardLine reward : rewards) {
            String line = safeDescribe(reward);
            if (line != null) {
                out.add(reward.hasChance() ? line + " (" + percent(reward.chance()) + "% chance)" : line);
            }
        }
        return out;
    }

    /** A chance without trailing zeros, such as {@code 50} or {@code 0.5}. */
    private static String percent(double chance) {
        return BigDecimal.valueOf(chance).stripTrailingZeros().toPlainString();
    }

    /**
     * Describes weighted random sets, each prefixed with its chance percentage. A set's
     * loot lines are joined with {@code " + "}; a set with no previewable loot shows a
     * generic {@code "a reward"}, or {@code "a possible reward"} when every line of the set has a chance.
     */
    public static List<String> describeRandom(List<RewardSet> sets) {
        double total = sets.stream().mapToDouble(RewardSet::weight).sum();
        List<String> out = new ArrayList<>();
        for (RewardSet set : sets) {
            List<String> parts = describeAll(set.rewards());
            String body = !parts.isEmpty() ? String.join(" + ", parts)
                : set.rewards().stream().allMatch(RewardLine::hasChance) ? "a possible reward" : "a reward";
            int percent = total > 0 ? (int) Math.round(set.weight() / total * 100.0) : 0;
            out.add(percent + "%: " + body);
        }
        return out;
    }

    @Nullable
    private static String safeDescribe(RewardLine reward) {
        try {
            return describe(reward);
        } catch (IllegalArgumentException ex) {
            return null;
        }
    }

    /**
     * The effect name, then its level (none for level 1, a Roman numeral from II to X, the plain number above
     * X), then the duration in brackets. A vanilla instant effect has no duration.
     */
    private static String describeEffect(PotionEffectRewardPayload effect) {
        String key = effect.key();
        String name = key.substring(key.lastIndexOf(':') + 1).toLowerCase(Locale.ROOT);
        StringBuilder out = new StringBuilder(PotionEffectRewardPayload.isDeferred(key) ? key : humanize(name));
        String level = amount(effect.level());
        if (!level.equals("1")) {
            out.append(' ').append(level.matches("[1-9]|10") ? NUMERALS[Integer.parseInt(level) - 1] : level);
        }
        if (!INSTANT_EFFECTS.contains(name)) {
            out.append(" (").append(effectDuration(effect)).append(')');
        }
        return out.toString();
    }

    /** {@code infinite}, the duration in lower case, or a {@code %random:10-30%s} duration as {@code 10-30s}. */
    private static String effectDuration(PotionEffectRewardPayload effect) {
        if (effect.isInfinite()) {
            return "infinite";
        }
        String duration = effect.duration().trim();
        Matcher matcher = RANDOM_WITH_UNIT.matcher(duration);
        return matcher.matches()
            ? matcher.group(1) + "-" + matcher.group(2) + matcher.group(3).toLowerCase(Locale.ROOT)
            : duration.toLowerCase(Locale.ROOT);
    }

    /** A placeholder amount like {@code %random:1-3%} becomes {@code "1-3"}; a literal passes through. */
    private static String amount(String raw) {
        Matcher matcher = RANDOM.matcher(raw.trim());
        return matcher.matches() ? matcher.group(1) + "-" + matcher.group(2) : raw.trim();
    }

    /** Title-cases a vanilla material ({@code DIAMOND_SWORD} to {@code Diamond Sword}); other refs pass through. */
    private static String humanize(String reference) {
        if (reference.startsWith("serialized:")) {
            return "a custom item";
        }
        if (reference.indexOf(':') >= 0) {
            return reference; // a provider:id custom item
        }
        StringBuilder out = new StringBuilder();
        for (String word : reference.toLowerCase(Locale.ROOT).split("_")) {
            if (word.isEmpty()) {
                continue;
            }
            if (out.length() > 0) {
                out.append(' ');
            }
            out.append(Character.toUpperCase(word.charAt(0))).append(word.substring(1));
        }
        return out.length() == 0 ? reference : out.toString();
    }
}

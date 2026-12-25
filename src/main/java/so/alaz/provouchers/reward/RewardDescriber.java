package so.alaz.provouchers.reward;

import net.kyori.adventure.text.minimessage.MiniMessage;
import org.jetbrains.annotations.Nullable;

import java.math.BigDecimal;
import java.math.MathContext;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Renders rewards as short, player-facing preview text. Only loot rewards (items, currency given, XP,
 * ranks added, potion effects, vouchers and bundles) are described; every other reward returns {@code null} and is
 * skipped. Every phrase comes from a {@link Wording}, the {@code reward-preview} messages of a language file. The
 * output is MiniMessage: each value taken from a reward line is escaped, so it shows as written. Pure and
 * server-independent: amounts are formatted from the raw payload, so a {@code %random:1-3%} amount shows as the
 * range {@code 1-3}.
 */
public final class RewardDescriber {

    private static final Pattern RANDOM = Pattern.compile("[%{]random:(-?\\d+)-(-?\\d+)(?::\\w+)?[%}]");

    private static final Pattern RANDOM_WITH_UNIT = Pattern.compile(RANDOM.pattern() + "([a-zA-Z]+)");
    private static final Set<String> INSTANT_EFFECTS = Set.of("instant_health", "instant_damage", "saturation");
    private static final String[] NUMERALS = {"I", "II", "III", "IV", "V", "VI", "VII", "VIII", "IX", "X"};
    private static final MathContext TWO_DIGITS = new MathContext(2, RoundingMode.HALF_UP);
    private static final BigDecimal HUNDRED = BigDecimal.valueOf(100);
    private static final BigDecimal NINETY_NINE = BigDecimal.valueOf(99);
    private static final BigDecimal SMALLEST_SHARE = new BigDecimal("0.0001");

    /** Answers every phrase with its key, for telling loot from the other rewards. */
    private static final Wording KEYS = (key, placeholders) -> key;

    /**
     * The phrases of a description. {@code key} names a message under {@code reward-preview}, such as
     * {@code item}, and {@code placeholders} alternate name and value, filled in order.
     */
    @FunctionalInterface
    public interface Wording {
        String text(String key, Object... placeholders);
    }

    private RewardDescriber() {
    }

    /** A short description of a single reward, or {@code null} when it is not player-facing loot. */
    @Nullable
    public static String describe(RewardLine reward, Wording wording) {
        return switch (reward.type()) {
            case ITEM -> {
                RewardItemPayload item = RewardItemPayload.parse(reward.payload());
                String reference = item.isDefinedRef() ? item.definedName() : item.reference();
                String name = reference.startsWith("serialized:")
                    ? wording.text("custom-item")
                    : escape(humanize(reference));
                yield wording.text("item", "amount", escape(amount(item.amount())), "item", name);
            }
            case CURRENCY -> {
                CurrencyRewardPayload currency = CurrencyRewardPayload.parse(reward.payload());
                yield currency.action() == CurrencyRewardPayload.Action.GIVE
                    ? wording.text("currency", "amount", escape(amount(currency.amount()))) : null;
            }
            case XP -> {
                XpRewardPayload xp = XpRewardPayload.parse(reward.payload());
                yield wording.text(xp.levels() ? "xp-levels" : "xp-points", "amount", escape(amount(xp.amount())));
            }
            case GROUP -> {
                GroupRewardPayload group = GroupRewardPayload.parse(reward.payload());
                yield group.action() == GroupRewardPayload.Action.ADD
                    ? wording.text(group.isTemporary() ? "rank-temporary" : "rank", "group", escape(group.group()))
                    : null;
            }
            case POTION_EFFECT -> describeEffect(PotionEffectRewardPayload.parse(reward.payload()), wording);
            case VOUCHER -> {
                GiveRewardPayload voucher = GiveRewardPayload.parse(reward.payload(), "voucher");
                yield wording.text("voucher", "amount", escape(amount(voucher.amount())),
                    "voucher", escape(humanize(voucher.id())));
            }
            case BUNDLE -> {
                GiveRewardPayload bundle = GiveRewardPayload.parse(reward.payload(), "bundle");
                yield wording.text("bundle", "amount", escape(amount(bundle.amount())),
                    "bundle", escape(humanize(bundle.id())));
            }
            default -> null;
        };
    }

    /** Whether {@code reward} is loot that {@link #describe} lists. */
    public static boolean describes(RewardLine reward) {
        return safeDescribe(reward, KEYS) != null;
    }

    /**
     * Describes every loot reward in order, a line with a chance wrapped in the {@code chance} phrase, such as
     * {@code 3x Diamond (50% chance)}; non-loot and malformed lines are dropped.
     */
    public static List<String> describeAll(List<RewardLine> rewards, Wording wording) {
        List<String> out = new ArrayList<>();
        for (RewardLine reward : rewards) {
            String line = safeDescribe(reward, wording);
            if (line != null) {
                out.add(reward.hasChance()
                    ? wording.text("chance", "chance", percent(reward.chance()), "reward", line)
                    : line);
            }
        }
        return out;
    }

    /** A chance without trailing zeros, such as {@code 50} or {@code 0.5}. */
    private static String percent(double chance) {
        return BigDecimal.valueOf(chance).stripTrailingZeros().toPlainString();
    }

    /**
     * The share of a set, in percent, as a whole number, such as {@code 70}. A share below 1 shows two significant
     * digits, such as {@code 0.33}, and a share above 99 shows 100 minus the share of the other sets, which is first
     * rounded to two significant digits, such as {@code 99.67} beside {@code 0.33}, so a set that may or may not be
     * picked never shows as 0 or 100. A share rounded this way is at least {@code 0.0001}, so the text stays short.
     */
    static String share(BigDecimal percent) {
        if (percent.signum() <= 0) {
            return "0";
        }
        if (percent.compareTo(HUNDRED) >= 0) {
            return "100";
        }
        if (percent.compareTo(BigDecimal.ONE) >= 0 && percent.compareTo(NINETY_NINE) <= 0) {
            return percent.setScale(0, RoundingMode.HALF_UP).toPlainString();
        }
        BigDecimal shown = percent.compareTo(BigDecimal.ONE) < 0
            ? smallShare(percent)
            : HUNDRED.subtract(smallShare(HUNDRED.subtract(percent)));
        return shown.stripTrailingZeros().toPlainString();
    }

    /** {@code share}, below 1, to two significant digits and at least {@link #SMALLEST_SHARE}. */
    private static BigDecimal smallShare(BigDecimal share) {
        BigDecimal rounded = share.round(TWO_DIGITS);
        return rounded.compareTo(SMALLEST_SHARE) < 0 ? SMALLEST_SHARE : rounded;
    }

    /**
     * Describes weighted random sets, each in the {@code random-set} phrase with its {@linkplain #share share} of the
     * total weight. A set's loot lines are joined with the {@code random-separator} phrase; a set with no
     * previewable loot shows the {@code any-reward} phrase, or {@code possible-reward} when every line of the set has
     * a chance.
     */
    public static List<String> describeRandom(List<RewardSet> sets, Wording wording) {
        BigDecimal total = sets.stream().map(set -> BigDecimal.valueOf(set.weight()))
            .reduce(BigDecimal.ZERO, BigDecimal::add);
        List<String> out = new ArrayList<>();
        for (RewardSet set : sets) {
            List<String> parts = describeAll(set.rewards(), wording);
            String body = !parts.isEmpty() ? String.join(wording.text("random-separator"), parts)
                : wording.text(set.rewards().stream().allMatch(RewardLine::hasChance)
                    ? "possible-reward" : "any-reward");
            String percent = total.signum() > 0
                ? share(BigDecimal.valueOf(set.weight()).multiply(HUNDRED).divide(total, MathContext.DECIMAL128))
                : "0";
            out.add(wording.text("random-set", "percent", percent, "rewards", body));
        }
        return out;
    }

    @Nullable
    private static String safeDescribe(RewardLine reward, Wording wording) {
        try {
            return describe(reward, wording);
        } catch (IllegalArgumentException ex) {
            return null;
        }
    }

    /**
     * The effect name, then its level (none for level 1, a Roman numeral from II to X, the plain number above
     * X), in the {@code effect} phrase with its duration. A vanilla instant effect shows only its name.
     */
    private static String describeEffect(PotionEffectRewardPayload effect, Wording wording) {
        String key = effect.key();
        String name = key.substring(key.lastIndexOf(':') + 1).toLowerCase(Locale.ROOT);
        StringBuilder out = new StringBuilder(PotionEffectRewardPayload.isDeferred(key) ? key : humanize(name));
        String level = amount(effect.level());
        if (!level.equals("1")) {
            out.append(' ').append(level.matches("[1-9]|10") ? NUMERALS[Integer.parseInt(level) - 1] : level);
        }
        String described = escape(out.toString());
        if (INSTANT_EFFECTS.contains(name)) {
            return described;
        }
        String duration = effect.isInfinite() ? wording.text("effect-infinite") : escape(effectDuration(effect));
        return wording.text("effect", "duration", duration, "effect", described);
    }

    /** The duration in lower case, or a {@code %random:10-30%s} duration as {@code 10-30s}. */
    private static String effectDuration(PotionEffectRewardPayload effect) {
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

    private static String escape(String value) {
        return MiniMessage.miniMessage().escapeTags(value);
    }

    /** Title-cases a vanilla material ({@code DIAMOND_SWORD} to {@code Diamond Sword}); other refs pass through. */
    private static String humanize(String reference) {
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

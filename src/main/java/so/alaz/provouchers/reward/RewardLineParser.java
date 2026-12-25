package so.alaz.provouchers.reward;

import org.jetbrains.annotations.Nullable;
import so.alaz.provouchers.platform.ItemBuilder;
import so.alaz.provouchers.voucher.CustomItemRef;
import so.alaz.provouchers.voucher.Materials;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Parses reward strings of the form {@code "<type>: <payload>"} into
 * {@link RewardLine}s. The keyword is everything before the first colon; the
 * payload is the remainder, with a single leading space trimmed. A provider
 * keyword (such as {@code itemsadder}) is folded into the item reference. Item,
 * currency, XP, group, permission, Discord, heal, feed, effect, repair, teleport, voucher and
 * bundle payloads are validated, so a bad value fails at load; the voucher or bundle id is
 * resolved when the reward runs. A type with a
 * {@link RewardType#defaultValue()}, such as {@code heal}, can also be written as
 * its keyword alone or with nothing after the colon, and the line then holds that
 * value. A line may start with a chance, a number and a percent sign followed by a space, such as
 * {@code 50% item: diamond}; it then runs on that share of redeems.
 */
public final class RewardLineParser {

    private static final Pattern CHANCE = Pattern.compile("\\s*(-?\\d+(?:\\.\\d+)?)%\\s+(\\S.*)", Pattern.DOTALL);
    private static final Pattern CHANCE_LIKE = Pattern.compile("[-+]?[\\d.,]+(?:[eE][-+]?\\d+)?\\s*%.*",
        Pattern.DOTALL);

    private RewardLineParser() {
    }

    /**
     * Parses a single reward line.
     *
     * @throws IllegalArgumentException if the keyword is unknown, if the line has no colon and is not the
     *     keyword of a type with a {@link RewardType#defaultValue()}, if the payload is not valid, or if a chance is
     *     not above 0% and at most 100%
     */
    public static RewardLine parse(String line) {
        if (line == null) {
            throw new IllegalArgumentException("Reward line must not be null");
        }
        Matcher chance = CHANCE.matcher(line);
        if (!chance.matches()) {
            return parseLine(line);
        }
        double percent = Double.parseDouble(chance.group(1));
        if (!(percent > 0 && percent <= RewardLine.ALWAYS)) {
            throw new IllegalArgumentException("Reward chance " + chance.group(1) + "% in '" + line
                + "' must be above 0% and at most 100%");
        }
        RewardLine parsed = parseLine(chance.group(2));
        return new RewardLine(parsed.type(), parsed.payload(), percent);
    }

    private static RewardLine parseLine(String line) {
        int colon = line.indexOf(':');
        if (colon < 0) {
            RewardType bare = RewardType.fromKeyword(line);
            String value = bare == null ? null : bare.defaultValue();
            if (value != null) {
                return new RewardLine(bare, value);
            }
            throw new IllegalArgumentException("Reward '" + line + "' is missing a '<type>: <value>' "
                + "separator" + chanceHint(line));
        }
        String keyword = line.substring(0, colon);
        RewardType type = RewardType.fromKeyword(keyword);
        if (type == null) {
            String hint = keyword.trim().equalsIgnoreCase("warp")
                ? "; run the warp plugin's command instead, such as command: warp <name> %player%"
                : chanceHint(keyword);
            throw new IllegalArgumentException("Unknown reward type '" + keyword.trim() + "' in '" + line
                + "'" + hint);
        }
        String payload = line.substring(colon + 1);
        if (payload.startsWith(" ")) {
            payload = payload.substring(1);
        }
        String defaultValue = type.defaultValue();
        if (payload.isBlank() && defaultValue != null) {
            payload = defaultValue;
        }
        String providerPrefix = RewardType.providerPrefix(keyword);
        if (providerPrefix != null) {
            payload = providerPrefix + ":" + payload;
        }
        switch (type) {
            case ITEM -> validateItemPayload(payload);
            case CURRENCY -> CurrencyRewardPayload.parse(payload);
            case XP -> XpRewardPayload.parse(payload);
            case GROUP -> GroupRewardPayload.parse(payload);
            case PERMISSION -> PermissionRewardPayload.parse(payload);
            case DISCORD -> DiscordRewardPayload.parse(payload);
            case HEAL -> HealRewardPayload.parse(payload);
            case FEED -> FeedRewardPayload.parse(payload);
            case POTION_EFFECT -> PotionEffectRewardPayload.parse(payload);
            case REPAIR -> RepairRewardPayload.parse(payload);
            case TELEPORT -> TeleportRewardPayload.parse(payload);
            case VOUCHER -> GiveRewardPayload.parse(payload, "voucher");
            case BUNDLE -> GiveRewardPayload.parse(payload, "bundle");
            default -> { /* other reward types have free-form payloads */ }
        }
        return new RewardLine(type, payload);
    }

    /** The advice for a chance written in another form, or an empty string when {@code text} has none. */
    private static String chanceHint(String text) {
        return CHANCE_LIKE.matcher(text.trim()).matches()
            ? "; write a chance as a number with a digit on each side of any dot, a percent sign and a space before"
                + " the type, such as 50% item: diamond or 0.5% item: diamond"
            : "";
    }

    private static void validateItemPayload(String payload) {
        RewardItemPayload parsed = RewardItemPayload.parse(payload);
        String reference = parsed.reference();
        if (parsed.isDefinedRef()) {
            return; // a defined-item reference; checked against the file's items map at load
        }
        if (ItemBuilder.isSerialized(reference)) {
            return; // a serialized item carries its own data and is decoded at runtime
        }
        if (reference.indexOf(':') < 0) {
            Materials.resolve(reference);   // throws for an unknown material
        } else {
            // Provider item: the prefix and syntax are checked here, the item's existence at runtime.
            CustomItemRef ref = CustomItemRef.parse(reference);
            if (!ref.hasKnownProvider()) {
                throw new IllegalArgumentException("unknown item provider '" + ref.providerHint() + "'");
            }
        }
    }

    /** Parses a line, returning {@code null} instead of throwing on a bad line. */
    @Nullable
    public static RewardLine parseOrNull(String line) {
        try {
            return parse(line);
        } catch (IllegalArgumentException ex) {
            return null;
        }
    }
}

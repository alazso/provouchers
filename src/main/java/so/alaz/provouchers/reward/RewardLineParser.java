package so.alaz.provouchers.reward;

import org.jetbrains.annotations.Nullable;
import so.alaz.provouchers.platform.ItemBuilder;
import so.alaz.provouchers.voucher.CustomItemRef;
import so.alaz.provouchers.voucher.Materials;

/**
 * Parses reward strings of the form {@code "<type>: <payload>"} into
 * {@link RewardLine}s. The keyword is everything before the first colon; the
 * payload is the remainder, with a single leading space trimmed. A provider
 * keyword (such as {@code itemsadder}) is folded into the item reference. Item,
 * currency, XP, group, permission, Discord, heal and feed payloads are validated,
 * so a bad value fails at load. A type whose value may be empty, such as
 * {@code heal}, can also be written as its keyword alone.
 */
public final class RewardLineParser {

    private RewardLineParser() {
    }

    /**
     * Parses a single reward line.
     *
     * @throws IllegalArgumentException if the line has no colon or an unknown keyword
     */
    public static RewardLine parse(String line) {
        if (line == null) {
            throw new IllegalArgumentException("Reward line must not be null");
        }
        int colon = line.indexOf(':');
        if (colon < 0) {
            RewardType bare = RewardType.fromKeyword(line);
            if (bare != null && bare.allowsEmptyValue()) {
                return new RewardLine(bare, "");
            }
            throw new IllegalArgumentException("Reward '" + line + "' is missing a '<type>: <value>' "
                + "separator");
        }
        String keyword = line.substring(0, colon);
        RewardType type = RewardType.fromKeyword(keyword);
        if (type == null) {
            throw new IllegalArgumentException("Unknown reward type '" + keyword.trim() + "' in '" + line
                + "'");
        }
        String payload = line.substring(colon + 1);
        if (payload.startsWith(" ")) {
            payload = payload.substring(1);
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
            default -> { /* other reward types have free-form payloads */ }
        }
        return new RewardLine(type, payload);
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

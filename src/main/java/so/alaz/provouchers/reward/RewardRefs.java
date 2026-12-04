package so.alaz.provouchers.reward;

import so.alaz.provouchers.voucher.DefinedItem;

import java.util.Map;

/**
 * The named entries of one voucher or code file that its reward lines refer to with {@code @<name>}, each keyed by
 * lower-cased name.
 *
 * @param items the {@code items:} map, for {@code item: @<name>}
 * @param webhooks the {@code discord-webhooks:} map, for {@code discord: @<name>}
 * @param locations the {@code locations:} map, for {@code teleport: @<name>}
 */
public record RewardRefs(Map<String, DefinedItem> items, Map<String, WebhookSpec> webhooks,
                         Map<String, LocationSpec> locations) {

    /** No named entries. */
    public static final RewardRefs NONE = new RewardRefs(Map.of(), Map.of(), Map.of());

    public RewardRefs {
        items = Map.copyOf(items);
        webhooks = Map.copyOf(webhooks);
        locations = Map.copyOf(locations);
    }
}

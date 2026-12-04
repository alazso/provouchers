package so.alaz.provouchers.reward;

import org.jetbrains.annotations.Nullable;

import java.util.EnumSet;
import java.util.Locale;
import java.util.Set;
import java.util.SortedSet;
import java.util.TreeSet;
import java.util.function.UnaryOperator;
import java.util.regex.Pattern;

/**
 * The payload of a {@code repair} reward, {@code "[targets...] [amount]"}.
 *
 * <p>The targets are {@code held} (both hands, the default), {@code hand}, {@code offhand}, {@code armor} and
 * {@code all}, in any combination. The amount is {@code full} (the default), a whole number of durability
 * points, or a percent of each item's maximum durability, rounded up. An amount that starts with {@code %} or
 * <code>{</code> is a placeholder, checked once it is filled in; it fills in the amount only, never a target.
 */
public record RepairRewardPayload(Set<Target> targets, String amount) {

    /** A group of player inventory slots. */
    public enum Target {
        /** The main hand and the off hand. */
        HELD,
        /** The main hand. */
        HAND,
        /** The off hand. */
        OFFHAND,
        /** The four armor slots. */
        ARMOR,
        /** Every slot: storage, armor and the off hand. */
        ALL
    }

    /** The first of the four armor slots in {@code PlayerInventory.getItem(int)}; the last is this plus 3. */
    public static final int FIRST_ARMOR_SLOT = 36;

    /** The off hand slot in {@code PlayerInventory.getItem(int)}. */
    public static final int OFFHAND_SLOT = 40;

    private static final Pattern AMOUNT_SHAPE = Pattern.compile("full|-?\\d[\\d.]*%?", Pattern.CASE_INSENSITIVE);

    public RepairRewardPayload {
        if (targets == null || targets.isEmpty()) {
            throw new IllegalArgumentException("repair reward is missing a target");
        }
        if (amount == null || amount.isBlank()) {
            throw new IllegalArgumentException("repair amount is empty");
        }
        targets = Set.copyOf(targets);
    }

    /**
     * Parses a payload.
     *
     * @throws IllegalArgumentException when a target is unknown or the amount is not valid
     */
    public static RepairRewardPayload parse(String payload) {
        String trimmed = payload == null ? "" : payload.strip();
        String[] tokens = trimmed.isEmpty() ? new String[0] : trimmed.split("\\s+");
        Set<Target> targets = EnumSet.noneOf(Target.class);
        String amount = null;
        for (int i = 0; i < tokens.length; i++) {
            Target target = target(tokens[i]);
            if (target != null) {
                targets.add(target);
            } else if (looksLikeAmount(tokens[i])) {
                if (i != tokens.length - 1) {
                    throw misplacedAmount(tokens, i);
                }
                amount = tokens[i];
            } else {
                throw new IllegalArgumentException("unknown repair target '" + tokens[i]
                    + "' (use held, hand, offhand, armor or all)");
            }
        }
        if (tokens.length == 0) {
            throw new IllegalArgumentException("repair amount is empty");
        }
        RepairRewardPayload parsed = new RepairRewardPayload(targets.isEmpty() ? EnumSet.of(Target.HELD) : targets,
            amount == null ? "full" : amount);
        if (!RestoreAmount.isDeferred(parsed.amount)) {
            parsed.restore();
        }
        return parsed;
    }

    /**
     * This payload with a placeholder amount filled in by {@code fill}, and the targets as written, so a placeholder
     * can never add a target. An amount with no placeholder is kept.
     *
     * @throws IllegalArgumentException when {@code fill} leaves the amount empty
     */
    public RepairRewardPayload withAmount(UnaryOperator<String> fill) {
        return RestoreAmount.isDeferred(amount) ? new RepairRewardPayload(targets, fill.apply(amount)) : this;
    }

    /**
     * The amount, once any placeholder is filled in.
     *
     * @throws IllegalArgumentException when it is not {@code full}, a whole number of points or a percent
     */
    public RestoreAmount restore() {
        RestoreAmount restore = RestoreAmount.parse(amount, "repair amount");
        if (restore.kind() == RestoreAmount.Kind.POINTS && restore.value() != Math.rint(restore.value())) {
            throw new IllegalArgumentException("repair amount must be a whole number of durability points, was '"
                + amount.strip() + "'");
        }
        return restore;
    }

    /**
     * The {@code PlayerInventory.getItem(int)} indexes the targets cover, in ascending order and each once.
     *
     * @param heldSlot the main hand's index, from 0 to 8
     */
    public SortedSet<Integer> slots(int heldSlot) {
        SortedSet<Integer> slots = new TreeSet<>();
        for (Target target : targets) {
            switch (target) {
                case HELD -> {
                    slots.add(heldSlot);
                    slots.add(OFFHAND_SLOT);
                }
                case HAND -> slots.add(heldSlot);
                case OFFHAND -> slots.add(OFFHAND_SLOT);
                case ARMOR -> {
                    for (int slot = FIRST_ARMOR_SLOT; slot < FIRST_ARMOR_SLOT + 4; slot++) {
                        slots.add(slot);
                    }
                }
                case ALL -> {
                    for (int slot = 0; slot <= OFFHAND_SLOT; slot++) {
                        slots.add(slot);
                    }
                }
            }
        }
        return slots;
    }

    /**
     * The damage an item has after the repair, from {@code damage} out of {@code maxDamage}: none for
     * {@code full}, otherwise the damage less the points, or less the percent of {@code maxDamage} rounded up,
     * never below zero. A damage above {@code maxDamage}, which an item can store, counts as {@code maxDamage}, as
     * the game reads it.
     */
    public int repairedDamage(int damage, int maxDamage) {
        damage = Math.min(damage, maxDamage);
        RestoreAmount restore = restore();
        double repaired = switch (restore.kind()) {
            case FULL -> damage;
            case POINTS -> restore.value();
            case PERCENT -> Math.ceil(restore.of(maxDamage));
        };
        return repaired >= damage ? 0 : (int) (damage - repaired);
    }

    /**
     * Whether an item is one a repair changes: it can break, it is not a voucher, it has durability and it is
     * damaged. Damage on an unbreakable item, which vouchers use for their look, is left alone.
     */
    public static boolean canRepair(boolean unbreakable, boolean voucher, int maxDamage, int damage) {
        return !unbreakable && !voucher && maxDamage > 0 && damage > 0;
    }

    private static @Nullable Target target(String token) {
        return switch (token.toLowerCase(Locale.ROOT)) {
            case "held" -> Target.HELD;
            case "hand" -> Target.HAND;
            case "offhand", "off-hand" -> Target.OFFHAND;
            case "armor", "armour" -> Target.ARMOR;
            case "all" -> Target.ALL;
            default -> null;
        };
    }

    /** The error for an amount-like token that is not the last one. */
    private static IllegalArgumentException misplacedAmount(String[] tokens, int index) {
        String token = tokens[index];
        if (!isAmount(token)) {
            return new IllegalArgumentException("unknown repair target '" + token
                + "' (use held, hand, offhand, armor or all)");
        }
        for (int i = index + 1; i < tokens.length; i++) {
            if (target(tokens[i]) != null) {
                return new IllegalArgumentException("repair amount '" + token + "' must come after the targets");
            }
        }
        return new IllegalArgumentException("repair takes one amount, found '" + token + "' and '"
            + tokens[index + 1] + "'");
    }

    /** Whether a token is written as an amount, valid or not: {@code full}, a placeholder, or a number. */
    private static boolean isAmount(String token) {
        return RestoreAmount.isDeferred(token) || AMOUNT_SHAPE.matcher(token).matches();
    }

    private static boolean looksLikeAmount(String token) {
        return token.equalsIgnoreCase("full") || RestoreAmount.isDeferred(token)
            || token.chars().anyMatch(Character::isDigit);
    }
}

package so.alaz.provouchers.redeem;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.logger.slf4j.ComponentLogger;
import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder;
import net.kyori.adventure.text.minimessage.tag.resolver.TagResolver;
import net.kyori.adventure.title.Title;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.NamespacedKey;
import org.bukkit.World;
import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeInstance;
import org.bukkit.entity.Player;
import org.bukkit.event.entity.EntityRegainHealthEvent;
import org.bukkit.event.player.PlayerTeleportEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.PlayerInventory;
import org.bukkit.inventory.meta.Damageable;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;
import org.jetbrains.annotations.Nullable;
import so.alaz.provouchers.reward.CurrencyRewardPayload;
import so.alaz.provouchers.reward.DiscordRewardPayload;
import so.alaz.provouchers.reward.FeedRewardPayload;
import so.alaz.provouchers.reward.GiveRewardPayload;
import so.alaz.provouchers.reward.HealRewardPayload;
import so.alaz.provouchers.reward.LocationSpec;
import so.alaz.provouchers.reward.WebhookPayload;
import so.alaz.provouchers.reward.WebhookSpec;
import so.alaz.provouchers.reward.GroupRewardPayload;
import so.alaz.provouchers.reward.PermissionRewardPayload;
import so.alaz.provouchers.reward.PotionEffectHints;
import so.alaz.provouchers.reward.PotionEffectRewardPayload;
import so.alaz.provouchers.reward.RepairRewardPayload;
import so.alaz.provouchers.reward.RewardItemPayload;
import so.alaz.provouchers.reward.RewardLine;
import so.alaz.provouchers.reward.RewardRefs;
import so.alaz.provouchers.reward.RewardResolutionException;
import so.alaz.provouchers.reward.RewardSet;
import so.alaz.provouchers.reward.RewardType;
import so.alaz.provouchers.reward.TeleportRewardPayload;
import so.alaz.provouchers.reward.XpRewardPayload;
import so.alaz.provouchers.util.Placeholders;
import so.alaz.provouchers.hook.EconomyHook;
import so.alaz.provouchers.metrics.ErrorReports;
import so.alaz.provouchers.hook.HookRegistry;
import so.alaz.provouchers.hook.ItemHook;
import so.alaz.provouchers.hook.PermissionHook;
import so.alaz.provouchers.limit.RewardCommands;
import so.alaz.provouchers.platform.DiscordWebhook;
import so.alaz.provouchers.platform.Items;
import so.alaz.provouchers.platform.PotionEffects;
import so.alaz.provouchers.platform.Scheduler;
import so.alaz.provouchers.platform.Sounds;
import so.alaz.provouchers.platform.Text;
import so.alaz.provouchers.antidupe.VoucherStamp;
import so.alaz.provouchers.give.BundleService;
import so.alaz.provouchers.give.VoucherGiveService;
import so.alaz.provouchers.voucher.DefinedItem;
import so.alaz.provouchers.voucher.ItemResolver;
import so.alaz.provouchers.voucher.Voucher;
import so.alaz.provouchers.voucher.VoucherItemFactory;
import so.alaz.provouchers.voucher.VoucherRegistry;

import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ThreadLocalRandom;
import java.util.function.Supplier;
import java.util.stream.Stream;

/**
 * Runs reward actions for a player. Must be called on the player's region thread: messages, titles,
 * action bars, sounds, item grants, health, food, potion effects and repairs act on the player
 * directly, while console commands and broadcasts are routed through the scheduler to stay Folia-safe, a
 * teleport moves the player on the player's next tick, and voucher and bundle rewards go through
 * {@link VoucherGiveService}, which delivers on the player's thread. Placeholders such as
 * {@code %player%}, {@code %arg%}, and {@code %random:min-max%} are substituted first, then
 * MiniMessage and PlaceholderAPI are resolved by the text renderer.
 *
 * <p>Each reward is executed independently: a single failing reward is logged
 * with its source and never aborts the others. A player command, a defined item or a teleport
 * still waiting for the player's thread when the player logs out is logged the
 * same way. A failure is also sent to {@link ErrorReports}, unless it is a
 * {@link RewardResolutionException}: a value of the reward, as configured or after its placeholders,
 * that is not valid or names nothing loaded.
 */
public final class RewardExecutor {

    private static final Title.Times TITLE_TIMES = Title.Times.times(
        Duration.ofMillis(500), Duration.ofSeconds(3), Duration.ofMillis(500));

    private final Scheduler scheduler;
    private final Text text;
    private final ItemResolver items;
    private final VoucherItemFactory factory;
    private final HookRegistry hooks;
    private final ComponentLogger logger;
    private final DiscordWebhook discord;
    private final VoucherStamp stamp;
    private final VoucherRegistry registry;
    private final VoucherGiveService gives;
    private final BundleService bundles;
    /** The teleport each player is waiting for; a newer one started before it ran replaces it. */
    private final Map<UUID, PendingTeleport> pendingTeleports = new ConcurrentHashMap<>();

    /** A resolved teleport waiting for the player's next tick. */
    private record PendingTeleport(Location target, String source, String payload) {
    }

    public RewardExecutor(Scheduler scheduler, Text text, ItemResolver items,
                          VoucherItemFactory factory, HookRegistry hooks, ComponentLogger logger,
                          DiscordWebhook discord, VoucherStamp stamp, VoucherRegistry registry,
                          VoucherGiveService gives, BundleService bundles) {
        this.scheduler = scheduler;
        this.text = text;
        this.items = items;
        this.factory = factory;
        this.hooks = hooks;
        this.logger = logger;
        this.discord = discord;
        this.stamp = stamp;
        this.registry = registry;
        this.gives = gives;
        this.bundles = bundles;
    }

    /**
     * Runs every reward line for {@code player}, substituting {@code arg}, in the order given except that a
     * teleport is resolved last, and moves the player on the player's next tick. A reward that fails is logged
     * against {@code source} (the voucher or code) and skipped.
     * {@code refs} resolves the {@code @name} references.
     */
    public void execute(Player player, String source, List<RewardLine> rewards, @Nullable String arg,
                        boolean quiet, RewardRefs refs) {
        Map<String, Long> namedRolls = new HashMap<>();
        for (RewardLine reward : inRunOrder(rewards)) {
            try {
                execute(player, source, reward, arg, quiet, namedRolls, refs);
            } catch (RuntimeException ex) {
                warn(source, reward.type().name().toLowerCase(Locale.ROOT), reward.payload(), ex.getMessage());
                if (!(ex instanceof RewardResolutionException)) {
                    ErrorReports.report("reward." + reward.type().name().toLowerCase(Locale.ROOT), ex);
                }
            }
        }
    }

    /** The lines in the order they run: as given, with each teleport moved to the end. */
    static List<RewardLine> inRunOrder(List<RewardLine> rewards) {
        List<RewardLine> ordered = new ArrayList<>(rewards.size());
        List<RewardLine> teleports = new ArrayList<>(1);
        for (RewardLine reward : rewards) {
            (reward.type() == RewardType.TELEPORT ? teleports : ordered).add(reward);
        }
        ordered.addAll(teleports);
        return ordered;
    }

    private void execute(Player player, String source, RewardLine reward, @Nullable String arg, boolean quiet,
                         Map<String, Long> namedRolls, RewardRefs refs) {
        if (quiet && isFeedbackOnly(reward.type())) {
            return;
        }
        // namedRolls is shared across the rewards, so %random:a-b:name% has the same value in each.
        String name = player.getName();
        String payload = resolved(() -> rendersArgument(reward.type())
            ? Placeholders.applyWithArgTag(reward.payload(), name, arg, ThreadLocalRandom.current(), namedRolls)
            : Placeholders.apply(reward.payload(), name, arg, ThreadLocalRandom.current(), namedRolls));
        TagResolver argTag = Placeholder.unparsed(Placeholders.ARG_TAG, arg == null ? "" : arg);
        // A switch expression, so the compiler rejects a RewardType without a case here.
        Runnable action = switch (reward.type()) {
            case CONSOLE_COMMAND -> () -> scheduler.global(() ->
                Bukkit.dispatchCommand(Bukkit.getConsoleSender(), payload));
            // RewardCommands marks the dispatch, so /voucher redeem does not charge it to the player's rate limit.
            case PLAYER_COMMAND -> () -> scheduler.entity(player,
                () -> RewardCommands.run(() -> player.performCommand(payload)),
                () -> warn(source, reward.type().name().toLowerCase(Locale.ROOT), payload,
                    "the player logged out before the command ran"));
            case MESSAGE -> () -> player.sendMessage(text.render(payload, player, argTag));
            case BROADCAST -> () -> {
                Component message = text.render(payload, player, argTag);
                scheduler.global(() -> Bukkit.broadcast(message));
            };
            case TITLE -> () -> {
                String[] parts = payload.split("\\|", 2);
                Component title = text.render(parts[0], player, argTag);
                Component subtitle = parts.length > 1 ? text.render(parts[1], player, argTag) : Component.empty();
                player.showTitle(Title.title(title, subtitle, TITLE_TIMES));
            };
            case ACTIONBAR -> () -> player.sendActionBar(text.render(payload, player, argTag));
            case SOUND -> () -> Sounds.play(player, payload);
            case ITEM -> () -> giveItem(player, source, payload, refs.items());
            case CURRENCY -> () -> applyCurrency(player, payload);
            case XP -> () -> giveXp(player, payload);
            case GROUP -> () -> applyGroup(player, source, payload);
            case PERMISSION -> () -> applyPermission(player, source, payload);
            case DISCORD -> () -> postDiscord(player, source, payload, arg, namedRolls, refs.webhooks());
            case HEAL -> () -> heal(player, maxHealth(player), payload);
            case FEED -> () -> feed(player, payload);
            case POTION_EFFECT -> () -> applyEffect(player, payload);
            case REPAIR -> () -> repair(player, resolved(() -> RepairRewardPayload.parse(reward.payload())
                .withAmount(raw -> Placeholders.apply(raw, name, arg, ThreadLocalRandom.current(), namedRolls))));
            case TELEPORT -> () -> teleport(player, source, reward.payload(),
                resolved(() -> TeleportRewardPayload.parse(reward.payload()).withPlaceholders(raw ->
                    Placeholders.apply(raw, name, arg, ThreadLocalRandom.current(), namedRolls))), refs.locations());
            case VOUCHER -> () -> giveVoucher(player, resolved(() -> GiveRewardPayload.parse(reward.payload(),
                "voucher").withPlaceholders(raw -> Placeholders.apply(raw, name, arg, ThreadLocalRandom.current(),
                namedRolls))));
            case BUNDLE -> () -> giveBundle(player, source, reward.payload(),
                resolved(() -> GiveRewardPayload.parse(reward.payload(), "bundle").withPlaceholders(raw ->
                    Placeholders.apply(raw, name, arg, ThreadLocalRandom.current(), namedRolls))));
        };
        action.run();
    }

    /**
     * Resolves the target now and moves the player on its next tick, after the redeem that called this has finished
     * on the player's thread. A world that is not loaded, a y outside the world's height or an unknown location name
     * throws. A player moved several times before that tick goes to the last target only.
     */
    private void teleport(Player player, String source, String payload, TeleportRewardPayload spec,
                          Map<String, LocationSpec> locations) {
        Location target = switch (spec.kind()) {
            case COORDINATES -> location(resolved(spec::location), player);
            case NAMED -> {
                LocationSpec named = locations.get(spec.target());
                if (named == null) {
                    throw new RewardResolutionException("no location named '" + spec.target() + "'");
                }
                yield location(named, player);
            }
            case SPAWN -> {
                World world = spec.target() == null ? Bukkit.getWorlds().getFirst() : loadedWorld(spec.target());
                yield world.getSpawnLocation().add(0.5, 0, 0.5);
            }
        };
        UUID id = player.getUniqueId();
        if (pendingTeleports.put(id, new PendingTeleport(target, source, payload)) != null) {
            return;
        }
        scheduler.entity(player, () -> {
            PendingTeleport pending = pendingTeleports.remove(id);
            if (pending != null) {
                move(player, pending);
            }
        }, () -> {
            PendingTeleport pending = pendingTeleports.remove(id);
            if (pending != null) {
                warn(pending.source(), "teleport", pending.payload(), "the player logged out before the teleport ran");
            }
        });
    }

    /**
     * Takes the player off any vehicle and out of bed, which Folia's teleport refuses, and moves them. A teleport
     * that is refused, cancelled or fails is logged.
     */
    private void move(Player player, PendingTeleport pending) {
        if (player.isInsideVehicle()) {
            player.leaveVehicle();
        }
        if (player.isSleeping()) {
            player.wakeup(false);
        }
        if (player.isInsideVehicle()) {
            warn(pending.source(), "teleport", pending.payload(), "the player could not leave their vehicle");
            return;
        }
        player.teleportAsync(pending.target(), PlayerTeleportEvent.TeleportCause.PLUGIN)
            .whenComplete((moved, error) -> {
                if (error != null) {
                    warn(pending.source(), "teleport", pending.payload(),
                        "the teleport failed (" + reason(error) + ")");
                } else if (!Boolean.TRUE.equals(moved)) {
                    warn(pending.source(), "teleport", pending.payload(), "the teleport was refused or cancelled");
                }
            });
    }

    private static Location location(LocationSpec spec, Player player) {
        World world = loadedWorld(spec.world());
        if (spec.y() < world.getMinHeight() || spec.y() > world.getMaxHeight()) {
            throw new RewardResolutionException("y " + spec.y() + " is outside world '" + world.getName() + "' ("
                + world.getMinHeight() + " to " + world.getMaxHeight() + ")");
        }
        Location current = player.getLocation();
        return new Location(world, spec.x(), spec.y(), spec.z(),
            spec.yaw() != null ? spec.yaw() : current.getYaw(),
            spec.pitch() != null ? spec.pitch() : current.getPitch());
    }

    /** The loaded world named {@code name}, by its Bukkit name or, when it holds a colon, by its key. */
    private static World loadedWorld(String name) {
        World world;
        if (name.indexOf(':') >= 0) {
            NamespacedKey key = NamespacedKey.fromString(name.toLowerCase(Locale.ROOT));
            world = key == null ? null : Bukkit.getWorld(key);
        } else {
            world = Bukkit.getWorld(name);
        }
        if (world == null) {
            throw new RewardResolutionException("world '" + name + "' is not loaded");
        }
        return world;
    }

    private void postDiscord(Player player, String source, String payload, @Nullable String arg,
                             Map<String, Long> namedRolls, Map<String, WebhookSpec> webhooks) {
        DiscordRewardPayload spec = resolved(() -> DiscordRewardPayload.parse(payload));
        if (spec.isNamedRef()) {
            WebhookSpec webhook = webhooks.get(spec.namedRef());
            if (webhook == null) {
                throw new RewardResolutionException("no webhook named '" + spec.namedRef() + "' is configured");
            }
            if (webhook.payload() != null) {
                // A payload template takes precedence: any message in the reward is ignored.
                String body = WebhookPayload.render(webhook.payload(), raw -> text.resolve(
                    Placeholders.apply(raw, player.getName(), arg, ThreadLocalRandom.current(), namedRolls),
                    player));
                discord.postBody(webhook.url(), body, reason -> warn(source, "discord", payload, reason));
                return;
            }
            if (!spec.hasMessage()) {
                throw new RewardResolutionException(
                    "webhook '" + spec.namedRef() + "' has no payload, so the reward must include a message");
            }
            discord.post(webhook.url(), text.plain(spec.message(), player),
                reason -> warn(source, "discord", payload, reason));
            return;
        }
        // Inline URL: parsing guarantees a message, already placeholder-substituted.
        discord.post(spec.target(), text.plain(spec.message(), player),
            reason -> warn(source, "discord", payload, reason));
    }

    private void giveItem(Player player, String source, String payload, Map<String, DefinedItem> definedItems) {
        RewardItemPayload spec = resolved(() -> RewardItemPayload.parse(payload));
        if (spec.isDefinedRef()) {
            DefinedItem defined = definedItems.get(spec.definedName());
            if (defined == null) {
                throw new RewardResolutionException("no defined item named '" + spec.definedName() + "'");
            }
            // Skull-based items may resolve off-thread, so delivery runs on the player's region thread.
            // A failed build or a logout before delivery is logged here, after this call returns.
            factory.createDefinedItem(defined, resolved(spec::resolveAmount), player)
                .thenAccept(item -> scheduler.entity(player, () -> deliverItem(player, item, source, payload),
                    () -> warn(source, "item", payload,
                        "the item was not delivered because the player logged out")))
                .exceptionally(error -> {
                    warn(source, "item", payload, reason(error));
                    return null;
                });
            return;
        }
        int amount = resolved(spec::resolveAmount);
        ItemStack item = resolved(() -> items.give(spec.reference(), amount));
        ItemMeta meta = item.getItemMeta();
        if (meta != null && (stamp.isVoucher(meta) || stamp.uid(meta) != null)) {
            // An item reward carries no voucher stamp; vouchers are given by the voucher reward.
            stamp.clear(meta);
            item.setItemMeta(meta);
        }
        deliverItem(player, item, source, payload);
    }

    private void deliverItem(Player player, ItemStack item, String source, String payload) {
        int notDropped = Items.giveOrDrop(player, item);
        if (notDropped > 0) {
            warn(source, "item", payload, notDropped + " items did not fit and were not dropped: at most "
                + Items.MAX_DROPPED_STACKS + " stacks drop at once");
        }
    }

    /** Gives the voucher through {@link VoucherGiveService}, as {@code /voucher give} does. */
    private void giveVoucher(Player player, GiveRewardPayload spec) {
        Voucher voucher = registry.getVoucher(spec.id())
            .orElseThrow(() -> new RewardResolutionException("no voucher '" + spec.id() + "' is loaded"));
        gives.give(player, voucher, resolved(spec::resolveAmount));
    }

    /**
     * Gives the vouchers of the bundle that are loaded and fit one give, and logs each part left out. An unknown or
     * disabled bundle throws.
     */
    private void giveBundle(Player player, String source, String payload, GiveRewardPayload spec) {
        for (String leftOut : bundles.giveAvailable(player, spec.id(), resolved(spec::resolveAmount))) {
            logger.warn("Reward 'bundle: {}' in {}: {}", payload, source, leftOut);
        }
    }

    /** The value of the player's maximum health attribute, with its modifiers. */
    private static double maxHealth(Player player) {
        AttributeInstance maxHealth = player.getAttribute(Attribute.MAX_HEALTH);
        if (maxHealth == null) {
            throw new IllegalStateException("the player has no max health attribute");
        }
        return maxHealth.getValue();
    }

    /**
     * Adds health up to {@code maxHealth} through {@link Player#heal}, which fires {@code EntityRegainHealthEvent}
     * with reason {@code CUSTOM}, so another plugin can cancel it. Does nothing to a dead player or one already at
     * {@code maxHealth}.
     */
    static void heal(Player player, double maxHealth, String payload) {
        double health = player.getHealth();
        double amount = resolved(() -> HealRewardPayload.parse(payload).healthToAdd(health, maxHealth));
        if (amount > 0 && !player.isDead()) {
            player.heal(amount, EntityRegainHealthEvent.RegainReason.CUSTOM);
        }
    }

    /** Sets the player's food, saturation and, for a full feed, exhaustion. Fires no event. */
    static void feed(Player player, String payload) {
        int food = player.getFoodLevel();
        float saturation = player.getSaturation();
        FeedRewardPayload.Fed fed = resolved(() -> FeedRewardPayload.parse(payload).feed(food, saturation));
        player.setFoodLevel(fed.food());
        player.setSaturation(fed.saturation());
        if (fed.clearExhaustion()) {
            player.setExhaustion(0f);
        }
    }

    /**
     * Adds the effect through {@link Player#addPotionEffect}, which fires {@code EntityPotionEffectEvent}. An
     * instant effect lasts one tick, since a longer one applies again on every tick. The result of
     * {@code addPotionEffect} is not checked.
     */
    private static void applyEffect(Player player, String payload) {
        PotionEffectRewardPayload effect = resolved(() -> PotionEffectRewardPayload.parse(payload));
        PotionEffectType type = PotionEffects.find(effect.key());
        if (type == null) {
            throw new RewardResolutionException("unknown potion effect '" + effect.key() + "'"
                + PotionEffectHints.didYouMean(effect.key(), PotionEffects::isKnown));
        }
        int ticks = resolved(effect::resolveTicks);
        int amplifier = resolved(effect::resolveAmplifier);
        player.addPotionEffect(new PotionEffect(type, type.isInstant() ? 1 : ticks, amplifier, effect.ambient(),
            !effect.hideParticles(), !effect.hideIcon()));
    }

    /**
     * Repairs every item in the target slots that {@link RepairRewardPayload#canRepair} accepts and no available
     * item hook keeps the durability of. A slot with nothing to repair is left as it is.
     */
    private void repair(Player player, RepairRewardPayload spec) {
        resolved(spec::restore);
        PlayerInventory inventory = player.getInventory();
        for (int slot : spec.slots(inventory.getHeldItemSlot())) {
            ItemStack item = inventory.getItem(slot);
            if (item != null && !item.isEmpty() && repairItem(item, spec)) {
                inventory.setItem(slot, item);
            }
        }
    }

    private boolean repairItem(ItemStack item, RepairRewardPayload spec) {
        if (!(item.getItemMeta() instanceof Damageable meta)) {
            return false;
        }
        int maxDamage = meta.hasMaxDamage() ? meta.getMaxDamage() : item.getType().getMaxDurability();
        int damage = meta.getDamage();
        if (!RepairRewardPayload.canRepair(meta.isUnbreakable(), stamp.isVoucher(meta), maxDamage, damage)
            || ownsDurability(item)) {
            return false;
        }
        meta.setDamage(spec.repairedDamage(damage, maxDamage));
        return item.setItemMeta(meta);
    }

    private boolean ownsDurability(ItemStack item) {
        for (ItemHook hook : hooks.all(ItemHook.class)) {
            if (hook.isAvailable() && hook.ownsDurability(item)) {
                return true;
            }
        }
        return false;
    }

    private void giveXp(Player player, String payload) {
        XpRewardPayload spec = resolved(() -> XpRewardPayload.parse(payload));
        int amount = resolved(spec::resolveAmount);
        if (spec.levels()) {
            player.giveExpLevels(amount);
        } else {
            player.giveExp(amount);
        }
    }

    private void applyCurrency(Player player, String payload) {
        CurrencyRewardPayload spec = resolved(() -> CurrencyRewardPayload.parse(payload));
        EconomyHook economy = hooks.get(EconomyHook.class);
        if (economy == null) {
            throw new IllegalStateException("no economy provider is installed");
        }
        double amount = resolved(spec::resolveAmount);
        boolean applied = switch (spec.action()) {
            case GIVE -> economy.deposit(player, amount);
            case TAKE -> economy.withdraw(player, amount);
        };
        if (!applied) {
            throw new IllegalStateException("economy transaction was rejected");
        }
    }

    private void applyGroup(Player player, String source, String payload) {
        GroupRewardPayload spec = resolved(() -> GroupRewardPayload.parse(payload));
        PermissionHook perms = hooks.get(PermissionHook.class);
        // Permission writes hit the data store, so they run off the main thread.
        scheduler.async(() -> {
            boolean applied = perms != null && switch (spec.action()) {
                case ADD -> spec.isTemporary()
                    ? perms.addTempGroup(player, spec.group(), spec.duration())
                    : perms.addGroup(player, spec.group());
                case REMOVE -> perms.removeGroup(player, spec.group());
            };
            if (!applied) {
                warn(source, "group", payload,
                    "no group-capable permission provider (LuckPerms), or no change");
            }
        });
    }

    private void applyPermission(Player player, String source, String payload) {
        PermissionRewardPayload spec = resolved(() -> PermissionRewardPayload.parse(payload));
        PermissionHook perms = hooks.get(PermissionHook.class);
        scheduler.async(() -> {
            boolean applied = perms != null && switch (spec.action()) {
                case SET -> perms.setPermission(player, spec.node(), spec.value());
                case UNSET -> perms.unsetPermission(player, spec.node());
            };
            if (!applied) {
                warn(source, "permission", payload,
                    "no write-capable permission provider (LuckPerms), or no change");
            }
        });
    }

    /**
     * Whether a reward of {@code type} renders its text as MiniMessage and so takes the argument as the
     * {@link Placeholders#ARG_TAG} tag, which inserts it as unparsed text.
     */
    static boolean rendersArgument(RewardType type) {
        return switch (type) {
            case MESSAGE, BROADCAST, TITLE, ACTIONBAR -> true;
            case CONSOLE_COMMAND, PLAYER_COMMAND, SOUND, ITEM, CURRENCY, XP, GROUP, PERMISSION, DISCORD, HEAL, FEED,
                 POTION_EFFECT, REPAIR, TELEPORT, VOUCHER, BUNDLE -> false;
        };
    }

    /**
     * Whether a code with these rewards takes {@code argument}, which a player typed: a
     * {@linkplain Placeholders#isWord word} always, and other text only when no reward inserts the argument into a
     * command, an amount, a key, a Discord post or the arguments of a MiniMessage tag. A {@code discord} line uses it
     * when the line names {@code %arg%} or names a webhook whose payload template does.
     */
    public static boolean acceptsArgument(String argument, List<RewardLine> rewards, List<RewardSet> randomRewards,
                                          Map<String, WebhookSpec> webhooks) {
        if (Placeholders.isWord(argument)) {
            return true;
        }
        return Stream.concat(rewards.stream(), randomRewards.stream().flatMap(set -> set.rewards().stream()))
            .noneMatch(line -> rendersArgument(line.type()) ? Placeholders.mentionsArgInsideTag(line.payload())
                : usesArgument(line, webhooks));
    }

    private static boolean usesArgument(RewardLine line, Map<String, WebhookSpec> webhooks) {
        if (Placeholders.mentionsArg(line.payload())) {
            return true;
        }
        if (line.type() != RewardType.DISCORD) {
            return false;
        }
        DiscordRewardPayload spec = DiscordRewardPayload.parse(line.payload());
        WebhookSpec webhook = spec.isNamedRef() ? webhooks.get(spec.namedRef()) : null;
        return webhook != null && webhook.payload() != null
            && WebhookPayload.anyString(webhook.payload(), Placeholders::mentionsArg);
    }

    /** Whether a reward only notifies and grants nothing; such rewards are skipped when quiet (batch open). */
    private static boolean isFeedbackOnly(RewardType type) {
        return switch (type) {
            case MESSAGE, BROADCAST, TITLE, ACTIONBAR, SOUND, DISCORD -> true;
            case CONSOLE_COMMAND, PLAYER_COMMAND, ITEM, CURRENCY, XP, GROUP, PERMISSION, HEAL, FEED,
                 POTION_EFFECT, REPAIR, TELEPORT, VOUCHER, BUNDLE -> false;
        };
    }

    /**
     * What {@code resolve} reads from a reward's value, as configured or after its placeholders. An
     * {@link IllegalArgumentException} it throws rejects that value and is thrown as a
     * {@link RewardResolutionException} with the same message.
     */
    private static <T> T resolved(Supplier<T> resolve) {
        try {
            return resolve.get();
        } catch (RewardResolutionException ex) {
            throw ex;
        } catch (IllegalArgumentException ex) {
            throw new RewardResolutionException(ex);
        }
    }

    private void warn(String source, String type, String payload, String reason) {
        logger.warn("Reward '{}: {}' in {} failed: {}", type, payload, source, reason);
    }

    /** Why a future failed: its underlying exception's message, or that exception's type when it has none. */
    private static String reason(Throwable error) {
        Throwable cause = error instanceof CompletionException && error.getCause() != null
            ? error.getCause() : error;
        return cause.getMessage() != null ? cause.getMessage() : cause.getClass().getSimpleName();
    }

}

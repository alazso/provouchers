package so.alaz.provouchers.command;

import com.mojang.brigadier.Command;
import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.builder.RequiredArgumentBuilder;
import com.mojang.brigadier.context.CommandContext;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import com.mojang.brigadier.suggestion.Suggestions;
import com.mojang.brigadier.suggestion.SuggestionsBuilder;
import com.mojang.brigadier.tree.LiteralCommandNode;
import io.papermc.paper.command.brigadier.CommandSourceStack;
import io.papermc.paper.command.brigadier.Commands;
import io.papermc.paper.command.brigadier.argument.ArgumentTypes;
import io.papermc.paper.command.brigadier.argument.resolvers.selector.PlayerSelectorArgumentResolver;
import io.papermc.paper.plugin.lifecycle.event.types.LifecycleEvents;
import net.kyori.adventure.text.minimessage.MiniMessage;
import org.bukkit.OfflinePlayer;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.plugin.Plugin;
import org.jetbrains.annotations.Nullable;
import so.alaz.provouchers.config.CodeBatches;
import so.alaz.provouchers.config.ConfigManager;
import so.alaz.provouchers.migrate.MigrationReport;
import so.alaz.provouchers.migrate.MigrationService;
import so.alaz.provouchers.migrate.Migrator;
import so.alaz.provouchers.give.BundlePlan;
import so.alaz.provouchers.give.BundleService;
import so.alaz.provouchers.give.VoucherGiveService;
import so.alaz.provouchers.gui.FromhandGui;
import so.alaz.provouchers.gui.PreviewGui;
import so.alaz.provouchers.limit.RewardCommands;
import so.alaz.provouchers.locale.Messages;
import so.alaz.provouchers.metrics.MetricCounters;
import so.alaz.provouchers.platform.ItemBuilder;
import so.alaz.provouchers.platform.Text;
import so.alaz.provouchers.platform.Scheduler;
import so.alaz.provouchers.redeem.RedeemHandler;
import so.alaz.provouchers.stash.StashService;
import so.alaz.provouchers.stash.StashSource;
import so.alaz.provouchers.storage.VoucherStorage;
import so.alaz.provouchers.voucher.Voucher;
import so.alaz.provouchers.voucher.VoucherBundle;
import so.alaz.provouchers.voucher.VoucherCode;
import so.alaz.provouchers.voucher.VoucherRegistry;

import java.sql.SQLException;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.function.Predicate;
import java.util.function.Supplier;
import java.util.regex.Pattern;
import java.util.stream.Stream;

/**
 * The {@code /voucher} command tree, built on Paper's Brigadier command API. Arguments
 * tab-complete against live data (voucher ids, predefined amounts, online players).
 */
public final class VoucherCommand {

    private static final int MAX_AMOUNT = VoucherBundle.MAX_AMOUNT;

    private static final List<String> AMOUNT_SUGGESTIONS = List.of("1", "16", "32", "64");

    private static final List<String> BUNDLE_AMOUNT_SUGGESTIONS = List.of("1", "2", "5", "10");

    private static final String PERM_GIVE = "provouchers.give";
    private static final String PERM_GIVEALL = "provouchers.giveall";
    private static final String PERM_REDEEM = "provouchers.redeem";
    private static final String PERM_PREVIEW = "provouchers.preview";
    private static final String PERM_LIST = "provouchers.list";
    private static final String PERM_RELOAD = "provouchers.reload";
    private static final String PERM_DOCTOR = "provouchers.doctor";
    private static final String PERM_RESETUSES = "provouchers.resetuses";
    private static final String PERM_FROMHAND = "provouchers.fromhand";
    private static final String PERM_GENCODES = "provouchers.gencodes";
    private static final String PERM_IMPORT = "provouchers.import";
    private static final String PERM_STASHGIVE = "provouchers.stashgive";

    /** Valid voucher ids for files created in-game: file-name safe, lower-cased on use. */
    private static final Pattern FILE_ID = Pattern.compile("[A-Za-z0-9_-]{1,64}");

    /** How many codes of a new batch {@code /voucher gencodes} lists in chat. */
    private static final int SHOWN_CODES = 10;

    /** A subcommand's help metadata: the line shows to a sender holding any of {@code permissions}, or to all. */
    private record Sub(String name, String usage, List<String> permissions) {

        Sub(String name, String usage, String permission) {
            this(name, usage, List.of(permission));
        }
    }

    /**
     * The help listing, in display order. Each line is shown only when the sender may use it, with its
     * description localized under {@code command.help.descriptions.<name>}.
     */
    private static final List<Sub> HELP = List.of(
        new Sub("give", "give <id> [amount] [player]", PERM_GIVE),
        new Sub("giveall", "giveall <id> [amount] [permission]", PERM_GIVEALL),
        new Sub("stashgive", "stashgive <player> <id> [amount] [argument]", PERM_STASHGIVE),
        new Sub("bundle", "bundle <give|giveall|stash> ...", List.of(PERM_GIVE, PERM_GIVEALL, PERM_STASHGIVE)),
        new Sub("redeem", "redeem <code> [argument]", PERM_REDEEM),
        new Sub("preview", "preview [id]", PERM_PREVIEW),
        new Sub("list", "list", PERM_LIST),
        new Sub("reload", "reload [id]", PERM_RELOAD),
        new Sub("resetuses", "resetuses <id> [player]", PERM_RESETUSES),
        new Sub("fromhand", "fromhand <id>", PERM_FROMHAND),
        new Sub("gencodes", "gencodes <batch> <amount> [template]", PERM_GENCODES),
        new Sub("import", "import <source>", PERM_IMPORT),
        new Sub("doctor", "doctor", PERM_DOCTOR),
        new Sub("help", "help", List.of()));

    /** The subcommand names the help listing shows, in display order. */
    static List<String> helpNames() {
        return HELP.stream().map(Sub::name).toList();
    }

    private final VoucherRegistry registry;
    private final VoucherGiveService giveService;
    private final RedeemHandler redeemHandler;
    private final ConfigManager configManager;
    private final PreviewGui previewGui;
    private final Text text;
    private final Messages messages;
    private final Diagnostics diagnostics;
    private final VoucherStorage storage;
    private final Scheduler scheduler;
    private final FromhandGui fromhandGui;
    private final MigrationService migrationService;
    private final StashService stashService;
    private final BundleService bundles;
    private final CodeBatches codeBatches;
    /** Runs after {@code /voucher reload} re-read config.yml. */
    private final BooleanSupplier configReloaded;
    /** The problems of the config.yml settings in effect, such as a shop listing that was skipped. */
    private final Supplier<List<String>> settingsProblems;
    private final MetricCounters counters;
    /** Set when the command is registered; used to re-read config.yml on reload. */
    private Plugin plugin;

    public VoucherCommand(
        VoucherRegistry registry,
        VoucherGiveService giveService,
        RedeemHandler redeemHandler,
        ConfigManager configManager,
        PreviewGui previewGui,
        Text text,
        Messages messages,
        Diagnostics diagnostics,
        VoucherStorage storage,
        Scheduler scheduler,
        FromhandGui fromhandGui,
        MigrationService migrationService,
        StashService stashService,
        BundleService bundles,
        CodeBatches codeBatches,
        BooleanSupplier configReloaded,
        Supplier<List<String>> settingsProblems,
        MetricCounters counters
    ) {
        this.registry = registry;
        this.giveService = giveService;
        this.redeemHandler = redeemHandler;
        this.configManager = configManager;
        this.previewGui = previewGui;
        this.text = text;
        this.messages = messages;
        this.diagnostics = diagnostics;
        this.storage = storage;
        this.scheduler = scheduler;
        this.fromhandGui = fromhandGui;
        this.migrationService = migrationService;
        this.stashService = stashService;
        this.bundles = bundles;
        this.codeBatches = codeBatches;
        this.configReloaded = configReloaded;
        this.settingsProblems = settingsProblems;
        this.counters = counters;
    }

    /** Builds and registers {@code /voucher} (with {@code aliases}) for {@code plugin}. Call during {@code onEnable}. */
    public void register(Plugin plugin, List<String> aliases) {
        this.plugin = plugin;
        List<String> names = CommandAliases.normalize(aliases, "voucher");
        plugin.getLifecycleManager().registerEventHandler(LifecycleEvents.COMMANDS, event ->
            event.registrar().register(buildTree(), "ProVouchers command", names));
    }

    private LiteralCommandNode<CommandSourceStack> buildTree() {
        return Commands.literal("voucher")
            .executes(run(ctx -> help(ctx.getSource())))
            .then(giveTree())
            .then(giveAllTree())
            .then(stashGiveTree())
            .then(bundleTree())
            .then(redeemTree())
            .then(Commands.literal("preview").requires(perm(PERM_PREVIEW))
                .executes(run(ctx -> preview(ctx.getSource())))
                .then(Commands.argument("id", StringArgumentType.word())
                    .suggests((ctx, builder) -> suggest(builder, registry.voucherIds()))
                    .executes(run(this::previewVoucher))))
            .then(Commands.literal("list").requires(perm(PERM_LIST))
                .executes(run(ctx -> list(ctx.getSource()))))
            .then(Commands.literal("reload").requires(perm(PERM_RELOAD))
                .executes(run(ctx -> reloadAll(ctx.getSource())))
                .then(Commands.argument("id", StringArgumentType.word())
                    .suggests((ctx, builder) -> suggest(builder, fileIds()))
                    .executes(run(ctx -> reloadOne(ctx.getSource(), StringArgumentType.getString(ctx, "id"))))))
            .then(Commands.literal("resetuses").requires(perm(PERM_RESETUSES))
                .then(Commands.argument("id", StringArgumentType.word())
                    .suggests((ctx, builder) -> suggest(builder, registry.voucherIds()))
                    .executes(run(ctx -> resetUses(ctx, false)))
                    .then(Commands.argument("target", ArgumentTypes.player())
                        .executes(run(ctx -> resetUses(ctx, true))))))
            .then(Commands.literal("fromhand").requires(perm(PERM_FROMHAND))
                .then(Commands.argument("id", StringArgumentType.word())
                    .executes(run(this::fromhand))))
            .then(Commands.literal("gencodes").requires(perm(PERM_GENCODES))
                .then(Commands.argument("batch", StringArgumentType.word())
                    .then(Commands.argument("amount", IntegerArgumentType.integer(1, CodeBatches.MAX_CODES))
                        .executes(run(ctx -> genCodes(ctx, false)))
                        .then(Commands.argument("template", StringArgumentType.word())
                            .suggests((ctx, builder) -> suggest(builder, registry.codeFileIds()))
                            .executes(run(ctx -> genCodes(ctx, true)))))))
            .then(Commands.literal("import").requires(perm(PERM_IMPORT))
                .then(Commands.argument("source", StringArgumentType.word())
                    .suggests((ctx, builder) -> suggest(builder, migrationService.presentIds()))
                    .executes(run(ctx ->
                        runImport(ctx.getSource(), StringArgumentType.getString(ctx, "source"))))))
            .then(Commands.literal("doctor").requires(perm(PERM_DOCTOR))
                .executes(run(ctx -> doctor(ctx.getSource()))))
            .then(Commands.literal("help")
                .executes(run(ctx -> help(ctx.getSource()))))
            .build();
    }

    private LiteralArgumentBuilder<CommandSourceStack> giveTree() {
        return Commands.literal("give").requires(perm(PERM_GIVE))
            .then(Commands.argument("id", StringArgumentType.word())
                .suggests((ctx, builder) -> suggest(builder, registry.voucherIds()))
                .executes(run(ctx -> give(ctx, 1, false)))
                .then(Commands.argument("amount", IntegerArgumentType.integer(1, MAX_AMOUNT))
                    .suggests((ctx, builder) -> suggest(builder, AMOUNT_SUGGESTIONS))
                    .executes(run(ctx -> give(ctx, IntegerArgumentType.getInteger(ctx, "amount"), false)))
                    .then(Commands.argument("target", ArgumentTypes.player())
                        .executes(run(ctx -> give(ctx, IntegerArgumentType.getInteger(ctx, "amount"), true))))));
    }

    private LiteralArgumentBuilder<CommandSourceStack> stashGiveTree() {
        return Commands.literal("stashgive").requires(perm(PERM_STASHGIVE))
            .then(Commands.argument("target", StringArgumentType.word())
                .suggests((ctx, builder) -> suggest(builder, onlineNames(ctx)))
                .then(Commands.argument("id", StringArgumentType.word())
                    .suggests((ctx, builder) -> suggest(builder, registry.voucherIds()))
                    .executes(run(ctx -> stashGive(ctx, 1, null)))
                    .then(Commands.argument("amount", IntegerArgumentType.integer(1, MAX_AMOUNT))
                        .suggests((ctx, builder) -> suggest(builder, AMOUNT_SUGGESTIONS))
                        .executes(run(ctx -> stashGive(ctx, IntegerArgumentType.getInteger(ctx, "amount"), null)))
                        .then(Commands.argument("argument", StringArgumentType.greedyString())
                            .executes(run(ctx -> stashGive(ctx, IntegerArgumentType.getInteger(ctx, "amount"),
                                StringArgumentType.getString(ctx, "argument"))))))));
    }

    /**
     * Queues a virtual voucher in the target's Stash. The target name resolves to an online player, else
     * to a cached offline player; a name never seen is reported.
     */
    void stashGive(CommandContext<CommandSourceStack> ctx, int amount, @Nullable String argument) {
        CommandSourceStack source = ctx.getSource();
        Player viewer = asPlayer(source);
        String id = StringArgumentType.getString(ctx, "id");
        Voucher voucher = registry.getVoucher(id).orElse(null);
        if (voucher == null) {
            reply(source, messages.get(viewer, "command.unknown-voucher", "id", id));
            return;
        }
        StashTarget target = stashTarget(ctx);
        if (target == null) {
            return;
        }
        stashService.stash(target.id(), voucher.id(), amount, argument, StashSource.ADMIN);
        reply(source, messages.get(viewer, "command.stashgive.success",
            "amount", amount, "voucher", voucher.id(), "target", target.name()));
    }

    /** A player named by a Stash command, with their name as the server knows it. */
    private record StashTarget(UUID id, String name) {
    }

    /**
     * Resolves the {@code target} argument to an online player, else to a cached offline player. Tells the sender
     * when no player by that name has joined, and returns {@code null}.
     */
    @Nullable
    private StashTarget stashTarget(CommandContext<CommandSourceStack> ctx) {
        CommandSourceStack source = ctx.getSource();
        String name = StringArgumentType.getString(ctx, "target");
        Player online = source.getSender().getServer().getPlayerExact(name);
        if (online != null) {
            return new StashTarget(online.getUniqueId(), online.getName());
        }
        OfflinePlayer cached = source.getSender().getServer().getOfflinePlayerIfCached(name);
        if (cached == null || cached.getName() == null) {
            reply(source, messages.get(asPlayer(source), "command.stashgive.unknown-target", "target", name));
            return null;
        }
        return new StashTarget(cached.getUniqueId(), cached.getName());
    }

    private LiteralArgumentBuilder<CommandSourceStack> bundleTree() {
        return Commands.literal("bundle")
            .requires(source -> {
                CommandSender sender = source.getSender();
                return sender.hasPermission(PERM_GIVE) || sender.hasPermission(PERM_GIVEALL)
                    || sender.hasPermission(PERM_STASHGIVE);
            })
            .then(Commands.literal("give").requires(perm(PERM_GIVE))
                .then(bundleArgument()
                    .executes(run(ctx -> bundleGive(ctx, 1, false)))
                    .then(bundleAmountArgument()
                        .executes(run(ctx -> bundleGive(ctx, IntegerArgumentType.getInteger(ctx, "amount"), false)))
                        .then(Commands.argument("target", ArgumentTypes.player())
                            .executes(run(ctx ->
                                bundleGive(ctx, IntegerArgumentType.getInteger(ctx, "amount"), true)))))))
            .then(Commands.literal("giveall").requires(perm(PERM_GIVEALL))
                .then(bundleArgument()
                    .executes(run(ctx -> bundleGiveAll(ctx, 1, false)))
                    .then(bundleAmountArgument()
                        .executes(run(ctx ->
                            bundleGiveAll(ctx, IntegerArgumentType.getInteger(ctx, "amount"), false)))
                        .then(Commands.argument("permission", StringArgumentType.word())
                            .executes(run(ctx ->
                                bundleGiveAll(ctx, IntegerArgumentType.getInteger(ctx, "amount"), true)))))))
            .then(Commands.literal("stash").requires(perm(PERM_STASHGIVE))
                .then(Commands.argument("target", StringArgumentType.word())
                    .suggests((ctx, builder) -> suggest(builder, onlineNames(ctx)))
                    .then(bundleArgument()
                        .executes(run(ctx -> bundleStash(ctx, 1)))
                        .then(bundleAmountArgument()
                            .executes(run(ctx -> bundleStash(ctx, IntegerArgumentType.getInteger(ctx, "amount"))))))));
    }

    private RequiredArgumentBuilder<CommandSourceStack, String> bundleArgument() {
        return Commands.argument("bundle", StringArgumentType.word())
            .suggests((ctx, builder) -> suggest(builder, registry.bundleIds()));
    }

    private static RequiredArgumentBuilder<CommandSourceStack, Integer> bundleAmountArgument() {
        return Commands.argument("amount", IntegerArgumentType.integer(1, MAX_AMOUNT))
            .suggests((ctx, builder) -> suggest(builder, BUNDLE_AMOUNT_SUGGESTIONS));
    }

    /**
     * Plans the bundle the {@code bundle} argument names, given {@code times} over. Tells the sender and returns
     * {@code null} when the bundle is unknown or disabled, lists a voucher that is not loaded, or would give more
     * of one voucher than {@link #MAX_AMOUNT}, so a bundle is never given in part.
     */
    @Nullable
    private BundlePlan bundlePlan(CommandContext<CommandSourceStack> ctx, int times) {
        CommandSourceStack source = ctx.getSource();
        Player viewer = asPlayer(source);
        String id = StringArgumentType.getString(ctx, "bundle");
        VoucherBundle bundle = registry.getBundle(id).orElse(null);
        if (bundle == null) {
            reply(source, messages.get(viewer, "command.unknown-bundle", "id", id));
            return null;
        }
        if (!bundle.enabled()) {
            reply(source, messages.get(viewer, "command.bundle.disabled", "bundle", bundleName(bundle)));
            return null;
        }
        BundlePlan plan = bundles.plan(bundle, times);
        if (!plan.unknownIds().isEmpty()) {
            reply(source, messages.get(viewer, "command.bundle.unknown-vouchers", "bundle", bundleName(bundle),
                "ids", MiniMessage.miniMessage().escapeTags(String.join(", ", plan.unknownIds()))));
            return null;
        }
        if (!plan.overLimit().isEmpty()) {
            String voucher = plan.overLimit().getFirst().voucherId();
            reply(source, messages.get(viewer, "command.bundle.too-many", "bundle", bundleName(bundle),
                "amount", times, "voucher", MiniMessage.miniMessage().escapeTags(voucher),
                "max", MAX_AMOUNT));
            return null;
        }
        return plan;
    }

    /** The bundle's display name as plain text, or else its id, with MiniMessage tags escaped. */
    private String bundleName(VoucherBundle bundle) {
        String name = bundle.displayName() == null ? bundle.id() : text.plain(bundle.displayName(), null);
        return MiniMessage.miniMessage().escapeTags(name);
    }

    private void bundleGive(CommandContext<CommandSourceStack> ctx, int times, boolean hasTarget) {
        CommandSourceStack source = ctx.getSource();
        Player viewer = asPlayer(source);
        BundlePlan plan = bundlePlan(ctx, times);
        if (plan == null) {
            return;
        }
        Player target;
        if (!hasTarget) {
            target = viewer;
            if (target == null) {
                reply(source, messages.get(viewer, "command.give.needs-target"));
                reply(source, messages.get(viewer, "command.bundle.give.usage"));
                return;
            }
        } else {
            target = firstTarget(ctx);
            if (target == null) {
                reply(source, messages.get(viewer, "command.give.no-target"));
                return;
            }
        }
        bundles.give(target, plan);
        reply(source, messages.get(viewer, "command.bundle.give.success",
            "amount", times, "bundle", bundleName(plan.bundle()), "target", target.getName()));
    }

    /** Gives a bundle to every online player, or only those holding {@code permission} when one is set. */
    private void bundleGiveAll(CommandContext<CommandSourceStack> ctx, int times, boolean hasPermission) {
        CommandSourceStack source = ctx.getSource();
        Player viewer = asPlayer(source);
        BundlePlan plan = bundlePlan(ctx, times);
        if (plan == null) {
            return;
        }
        String permission = hasPermission ? StringArgumentType.getString(ctx, "permission") : null;
        int count = 0;
        for (Player online : source.getSender().getServer().getOnlinePlayers()) {
            if (permission != null && !online.hasPermission(permission)) {
                continue;
            }
            bundles.give(online, plan);
            count++;
        }
        if (count == 0) {
            reply(source, messages.get(viewer, permission != null
                ? "command.giveall.none-matched" : "command.giveall.none-online"));
            return;
        }
        reply(source, messages.get(viewer, "command.bundle.giveall.success",
            "amount", times, "bundle", bundleName(plan.bundle()), "count", count));
    }

    /** Queues a bundle's vouchers in the target's Stash, resolving the target as {@code stashgive} does. */
    private void bundleStash(CommandContext<CommandSourceStack> ctx, int times) {
        CommandSourceStack source = ctx.getSource();
        Player viewer = asPlayer(source);
        BundlePlan plan = bundlePlan(ctx, times);
        if (plan == null) {
            return;
        }
        StashTarget target = stashTarget(ctx);
        if (target == null) {
            return;
        }
        bundles.stash(stashService, target.id(), plan, StashSource.ADMIN);
        reply(source, messages.get(viewer, "command.bundle.stash.success",
            "amount", times, "bundle", bundleName(plan.bundle()), "target", target.name()));
    }

    private static List<String> onlineNames(CommandContext<CommandSourceStack> ctx) {
        return ctx.getSource().getSender().getServer().getOnlinePlayers().stream()
            .map(Player::getName).toList();
    }

    private LiteralArgumentBuilder<CommandSourceStack> giveAllTree() {
        return Commands.literal("giveall").requires(perm(PERM_GIVEALL))
            .then(Commands.argument("id", StringArgumentType.word())
                .suggests((ctx, builder) -> suggest(builder, registry.voucherIds()))
                .executes(run(ctx -> giveAll(ctx, 1, false)))
                .then(Commands.argument("amount", IntegerArgumentType.integer(1, MAX_AMOUNT))
                    .suggests((ctx, builder) -> suggest(builder, AMOUNT_SUGGESTIONS))
                    .executes(run(ctx -> giveAll(ctx, IntegerArgumentType.getInteger(ctx, "amount"), false)))
                    .then(Commands.argument("permission", StringArgumentType.word())
                        .executes(run(ctx ->
                            giveAll(ctx, IntegerArgumentType.getInteger(ctx, "amount"), true))))));
    }

    private LiteralArgumentBuilder<CommandSourceStack> redeemTree() {
        // Codes are not suggested, so tab completion cannot reveal them to players.
        return Commands.literal("redeem").requires(perm(PERM_REDEEM))
            .then(Commands.argument("code", StringArgumentType.word())
                .executes(run(ctx -> redeem(ctx, false)))
                .then(Commands.argument("arg", StringArgumentType.greedyString())
                    .executes(run(ctx -> redeem(ctx, true)))));
    }

    private void help(CommandSourceStack source) {
        CommandSender sender = source.getSender();
        Player viewer = asPlayer(source);
        reply(source, messages.get(viewer, "command.help.heading"));
        for (Sub sub : HELP) {
            if (sub.permissions().isEmpty() || sub.permissions().stream().anyMatch(sender::hasPermission)) {
                reply(source, helpLine(viewer, sub));
            }
        }
    }

    /** A clickable, localized help line: clicking suggests the subcommand in the chat box. */
    private String helpLine(@Nullable Player viewer, Sub sub) {
        String hover = messages.get(viewer, "command.help.hover");
        String description = messages.get(viewer, "command.help.descriptions." + sub.name());
        return "<click:suggest_command:'/voucher " + sub.name() + " '>"
            + "<hover:show_text:'" + hover + "'>"
            + "<gold>/voucher " + sub.usage() + "</gold></hover></click>"
            + " <dark_gray>-</dark_gray> <gray>" + description + "</gray>";
    }

    /**
     * Gives {@code amount} of the voucher the {@code id} argument names to the player behind the source (the
     * executing entity, else the sender), or to the first player the {@code target} argument matches when
     * {@code hasTarget}, and tells the sender.
     */
    void give(CommandContext<CommandSourceStack> ctx, int amount, boolean hasTarget) {
        CommandSourceStack source = ctx.getSource();
        Player viewer = asPlayer(source);
        String id = StringArgumentType.getString(ctx, "id");
        Voucher voucher = registry.getVoucher(id).orElse(null);
        if (voucher == null) {
            reply(source, messages.get(viewer, "command.unknown-voucher", "id", id));
            return;
        }
        Player target;
        if (!hasTarget) {
            target = asPlayer(source);
            if (target == null) {
                reply(source, messages.get(viewer, "command.give.needs-target"));
                reply(source, messages.get(viewer, "command.give.usage"));
                return;
            }
        } else {
            target = firstTarget(ctx);
            if (target == null) {
                reply(source, messages.get(viewer, "command.give.no-target"));
                return;
            }
        }
        giveService.give(target, voucher, amount);
        reply(source, messages.get(viewer, "command.give.success",
            "amount", amount, "voucher", voucher.id(), "target", target.getName()));
    }

    /** Gives to every online player, or only those holding {@code permission} when one is set. */
    private void giveAll(CommandContext<CommandSourceStack> ctx, int amount, boolean hasPermission) {
        CommandSourceStack source = ctx.getSource();
        Player viewer = asPlayer(source);
        String id = StringArgumentType.getString(ctx, "id");
        Voucher voucher = registry.getVoucher(id).orElse(null);
        if (voucher == null) {
            reply(source, messages.get(viewer, "command.unknown-voucher", "id", id));
            return;
        }
        String permission = hasPermission ? StringArgumentType.getString(ctx, "permission") : null;
        int count = 0;
        for (Player online : source.getSender().getServer().getOnlinePlayers()) {
            if (permission != null && !online.hasPermission(permission)) {
                continue;
            }
            giveService.give(online, voucher, amount);
            count++;
        }
        if (count == 0) {
            reply(source, messages.get(viewer, permission != null
                ? "command.giveall.none-matched" : "command.giveall.none-online"));
            return;
        }
        reply(source, messages.get(viewer, "command.giveall.success",
            "amount", amount, "voucher", voucher.id(), "count", count));
    }

    private void redeem(CommandContext<CommandSourceStack> ctx, boolean hasArg) {
        CommandSourceStack source = ctx.getSource();
        Player player = asPlayer(source);
        if (player == null) {
            reply(source, messages.get(null, "command.redeem.players-only"));
            return;
        }
        String arg = hasArg ? StringArgumentType.getString(ctx, "arg") : null;
        // Only the player's own command counts toward the rate limit and the unknown-code limit: not the console, a
        // command block, another sender's execute as, or a player-command: reward line.
        boolean selfSent = source.getSender() instanceof Player sender
            && sender.getUniqueId().equals(player.getUniqueId())
            && !RewardCommands.running();
        redeemHandler.redeemCode(player, StringArgumentType.getString(ctx, "code"), arg, selfSent);
    }

    private void preview(CommandSourceStack source) {
        Player player = asPlayer(source);
        if (player == null) {
            reply(source, messages.get(null, "command.preview.players-only"));
            return;
        }
        previewGui.open(player);
    }

    private void previewVoucher(CommandContext<CommandSourceStack> ctx) {
        CommandSourceStack source = ctx.getSource();
        Player player = asPlayer(source);
        if (player == null) {
            reply(source, messages.get(null, "command.preview.players-only"));
            return;
        }
        String id = StringArgumentType.getString(ctx, "id");
        Voucher voucher = registry.getVoucher(id).orElse(null);
        if (voucher == null) {
            reply(source, messages.get(player, "command.unknown-voucher", "id", id));
            return;
        }
        previewGui.openVoucher(player, voucher);
    }

    private void list(CommandSourceStack source) {
        Player viewer = asPlayer(source);
        List<String> ids = registry.voucherIds();
        String idsList = ids.isEmpty()
            ? messages.get(viewer, "command.list.none")
            : "<yellow>" + String.join("<gray>, <yellow>", ids);
        reply(source, messages.get(viewer, "command.list.heading"));
        reply(source, messages.get(viewer, "command.list.vouchers", "count", ids.size(), "ids", idsList));
        reply(source, messages.get(viewer, "command.list.codes", "count", registry.codeCount()));
        List<String> bundleIds = registry.bundleIds();
        String bundleList = bundleIds.isEmpty()
            ? messages.get(viewer, "command.list.none")
            : "<yellow>" + String.join("<gray>, <yellow>", bundleIds);
        reply(source, messages.get(viewer, "command.list.bundles", "count", bundleIds.size(), "ids", bundleList));
    }

    private void reloadAll(CommandSourceStack source) {
        Player viewer = asPlayer(source);
        List<String> errors = new ArrayList<>();
        if (plugin != null) {
            if (configReloaded.getAsBoolean()) {
                errors.addAll(settingsProblems.get());
            } else {
                errors.add("config.yml could not be read, so the settings in effect are unchanged. "
                    + "The console says which line it is.");
            }
        }
        errors.addAll(messages.reload());
        errors.addAll(configManager.reload());
        if (errors.isEmpty()) {
            reply(source, messages.get(viewer, "command.reload.success",
                "vouchers", registry.voucherCount(), "codes", registry.codeCount(),
                "bundles", registry.bundleCount()));
            return;
        }
        reportReloadErrors(source, viewer, errors);
    }

    /** Reloads only the voucher, code and/or bundle file named {@code id}. */
    private void reloadOne(CommandSourceStack source, String id) {
        Player viewer = asPlayer(source);
        List<String> errors = configManager.reloadOne(id);
        if (errors == null) {
            reply(source, messages.get(viewer, "command.reload.unknown-file", "id", id));
            return;
        }
        if (errors.isEmpty()) {
            reply(source, messages.get(viewer, "command.reload.one-success", "id", id));
            return;
        }
        reportReloadErrors(source, viewer, errors);
    }

    private void reportReloadErrors(CommandSourceStack source, @Nullable Player viewer, List<String> errors) {
        reply(source, messages.get(viewer, "command.reload.errors", "errors", errors.size()));
        for (String error : errors) {
            reply(source, messages.get(viewer, "command.reload.error-line", "error", error));
        }
    }

    /**
     * Captures the held item as a new voucher file, behind a confirm GUI that renders the
     * item from its serialized form.
     */
    private void fromhand(CommandContext<CommandSourceStack> ctx) {
        CommandSourceStack source = ctx.getSource();
        Player admin = asPlayer(source);
        if (admin == null) {
            reply(source, messages.get(null, "command.fromhand.players-only"));
            return;
        }
        String id = StringArgumentType.getString(ctx, "id").toLowerCase(Locale.ROOT);
        if (!FILE_ID.matcher(id).matches()) {
            reply(source, messages.get(admin, "command.fromhand.bad-id", "id", id));
            return;
        }
        if (fromhandGui.fileExists(id) || registry.getVoucher(id).isPresent()) {
            reply(source, messages.get(admin, "command.fromhand.exists", "id", id));
            return;
        }
        ItemStack held = admin.getInventory().getItemInMainHand();
        if (held.getType().isAir()) {
            reply(source, messages.get(admin, "command.fromhand.empty-hand"));
            return;
        }
        String serialized;
        try {
            if (fromhandGui.holdsVoucher(held)) {
                reply(source, messages.get(admin, "command.fromhand.holds-voucher"));
                return;
            }
            serialized = fromhandGui.capture(held);
        } catch (RuntimeException ex) {
            reply(source, messages.get(admin, "command.fromhand.failed"));
            return;
        }
        ItemStack preview = ItemBuilder.deserialize(serialized);
        if (preview == null) {
            reply(source, messages.get(admin, "command.fromhand.failed"));
            return;
        }
        fromhandGui.open(admin, id, serialized, preview);
    }

    /**
     * Makes a batch of new codes into {@code codes/<batch>.yml} off the server thread, then loads that file on the
     * global thread and reports the codes. One batch is made at a time.
     */
    private void genCodes(CommandContext<CommandSourceStack> ctx, boolean hasTemplate) {
        CommandSourceStack source = ctx.getSource();
        Player viewer = asPlayer(source);
        String batch = StringArgumentType.getString(ctx, "batch").toLowerCase(Locale.ROOT);
        int amount = IntegerArgumentType.getInteger(ctx, "amount");
        if (!FILE_ID.matcher(batch).matches()) {
            reply(source, messages.get(viewer, "command.gencodes.bad-id", "id", batch));
            return;
        }
        List<String> codeFiles = registry.codeFileIds();
        if (codeBatches.exists(batch) || codeFiles.stream().anyMatch(batch::equalsIgnoreCase)) {
            reply(source, messages.get(viewer, "command.gencodes.exists", "id", batch));
            return;
        }
        String template = null;
        if (hasTemplate) {
            String typed = StringArgumentType.getString(ctx, "template");
            template = codeFiles.contains(typed) ? typed
                : codeFiles.stream().filter(typed::equalsIgnoreCase).findFirst().orElse(null);
            if (template == null) {
                reply(source, messages.get(viewer, "command.gencodes.unknown-template", "id", typed));
                return;
            }
        }
        if (!codeBatches.tryStart()) {
            reply(source, messages.get(viewer, "command.gencodes.busy"));
            return;
        }
        String from = template;
        try {
            scheduler.async(() -> {
                CodeBatches.Outcome made;
                try {
                    made = codeBatches.create(batch, amount, from);
                } catch (RuntimeException ex) {
                    made = new CodeBatches.Failed(ex.toString());
                }
                CodeBatches.Outcome outcome = made;
                try {
                    scheduler.global(() -> {
                        try {
                            reportBatch(source, viewer, batch, from, outcome);
                        } finally {
                            codeBatches.finish();
                        }
                    });
                } catch (RuntimeException ex) {
                    codeBatches.finish();
                }
            });
        } catch (RuntimeException ex) {
            codeBatches.finish();
            throw ex;
        }
    }

    private void reportBatch(CommandSourceStack source, @Nullable Player viewer, String batch,
                             @Nullable String template, CodeBatches.Outcome outcome) {
        switch (outcome) {
            case CodeBatches.Exists exists ->
                reply(source, messages.get(viewer, "command.gencodes.exists", "id", batch));
            case CodeBatches.BadTemplate bad ->
                reply(source, messages.get(viewer, "command.gencodes.bad-template", "problem", bad.problem()));
            case CodeBatches.Failed failed ->
                reply(source, messages.get(viewer, "command.gencodes.failed", "problem", failed.problem()));
            case CodeBatches.Created created -> reportCreated(source, viewer, batch, template, created);
        }
    }

    private void reportCreated(CommandSourceStack source, @Nullable Player viewer, String batch,
                               @Nullable String template, CodeBatches.Created created) {
        String file = "codes/" + batch + ".yml";
        List<String> errors = configManager.reloadCodeFile(batch);
        List<String> codes = created.codes();
        VoucherCode settings = created.settings();
        reply(source, messages.get(viewer, "command.gencodes.success", "count", codes.size(), "file", file));
        if (errors == null) {
            reply(source, messages.get(viewer, "command.reload.unknown-file", "id", batch));
        } else if (!errors.isEmpty()) {
            reportReloadErrors(source, viewer, errors);
        }
        reply(source, settings.hasGlobalLimit()
            ? messages.get(viewer, "command.gencodes.limits", "uses", settings.maxUses(),
                "per-player", settings.usesPerPlayer())
            : messages.get(viewer, "command.gencodes.limits-unlimited", "per-player", settings.usesPerPlayer()));
        for (String code : codes.subList(0, Math.min(SHOWN_CODES, codes.size()))) {
            reply(source, messages.get(viewer, "command.gencodes.code-line", "code", code));
        }
        String export = created.exportFile();
        if (codes.size() > SHOWN_CODES) {
            reply(source, messages.get(viewer, "command.gencodes.more", "count", codes.size() - SHOWN_CODES,
                "file", export == null ? file : export));
        }
        reply(source, export != null
            ? messages.get(viewer, "command.gencodes.export", "file", export)
            : messages.get(viewer, "command.gencodes.export-failed", "problem", created.exportProblem(),
                "file", file));
        if (!settings.enabled()) {
            reply(source, messages.get(viewer, "command.gencodes.disabled-note", "file", file, "id", batch));
        }
        if (created.templateRedeemable() && template != null) {
            String templateFile = registry.codeFileName(template);
            reply(source, messages.get(viewer, "command.gencodes.template-redeemable",
                "file", "codes/" + (templateFile == null ? template + ".yml" : templateFile)));
        }
    }

    /**
     * Clears the persistent use counters recorded for {@code id}, either for one player or
     * for everyone, under both the voucher key and the code key.
     */
    private void resetUses(CommandContext<CommandSourceStack> ctx, boolean hasTarget) {
        CommandSourceStack source = ctx.getSource();
        Player viewer = asPlayer(source);
        String id = StringArgumentType.getString(ctx, "id");
        Player target = hasTarget ? firstTarget(ctx) : null;
        if (hasTarget && target == null) {
            reply(source, messages.get(viewer, "command.give.no-target"));
            return;
        }
        scheduler.async(() -> {
            boolean ok = true;
            try {
                for (String key : new String[] {Voucher.voucherUseKey(id), id}) {
                    if (target != null) {
                        storage.clearUses(key, target.getUniqueId());
                    } else {
                        storage.clearUses(key);
                    }
                }
            } catch (SQLException | RuntimeException ex) {
                ok = false;
            }
            boolean finalOk = ok;
            scheduler.global(() -> reply(source, finalOk
                ? (target != null
                    ? messages.get(viewer, "command.resetuses.success-player", "id", id,
                        "target", target.getName())
                    : messages.get(viewer, "command.resetuses.success", "id", id))
                : messages.get(viewer, "command.resetuses.failed")));
        });
    }

    /** Imports from {@code sourceId}, reloads when anything landed, and reports the outcome. */
    private void runImport(CommandSourceStack source, String sourceId) {
        Player viewer = asPlayer(source);
        Migrator migrator = migrationService.byId(sourceId).orElse(null);
        if (migrator == null || !migrator.isPresent()) {
            reply(source, messages.get(viewer, "command.import.not-found"));
            return;
        }
        MigrationReport result = migrator.migrate();
        counters.recordImport(result);
        List<String> loadErrors = result.imported().isEmpty() ? List.of() : configManager.reload();
        reply(source, messages.get(viewer, "command.import.summary",
            "imported", result.imported().size(), "skipped", result.skipped().size()));
        reportLines(source, viewer, "command.import.skipped-line", result.skipped());
        reportLines(source, viewer, "command.import.warning-line", result.warnings());
        if (!loadErrors.isEmpty()) {
            reportReloadErrors(source, viewer, loadErrors);
        }
    }

    /** Reports every line, without truncation. */
    private void reportLines(CommandSourceStack source, @Nullable Player viewer, String key,
                             List<String> lines) {
        for (String line : lines) {
            reply(source, messages.get(viewer, key, "line", line));
        }
    }

    private void doctor(CommandSourceStack source) {
        Player viewer = asPlayer(source);
        reply(source, messages.get(viewer, "command.doctor.heading"));
        for (String line : diagnostics.report()) {
            reply(source, line);
        }
    }

    /** Resolves the first player matched by a {@code player()} selector argument, or {@code null}. */
    @Nullable
    private static Player firstTarget(CommandContext<CommandSourceStack> ctx) {
        try {
            List<Player> matched = ctx.getArgument("target", PlayerSelectorArgumentResolver.class)
                .resolve(ctx.getSource());
            return matched.isEmpty() ? null : matched.get(0);
        } catch (CommandSyntaxException ex) {
            return null;
        }
    }

    /** The player behind the source (execution entity, else sender), or {@code null} from the console. */
    @Nullable
    private static Player asPlayer(CommandSourceStack source) {
        Entity executor = source.getExecutor();
        if (executor instanceof Player player) {
            return player;
        }
        return source.getSender() instanceof Player player ? player : null;
    }

    private void reply(CommandSourceStack source, String miniMessage) {
        source.getSender().sendMessage(text.render(miniMessage));
    }

    /** Wraps a void handler as a Brigadier command returning success. */
    private static Command<CommandSourceStack> run(Consumer<CommandContext<CommandSourceStack>> handler) {
        return ctx -> {
            handler.accept(ctx);
            return Command.SINGLE_SUCCESS;
        };
    }

    private static Predicate<CommandSourceStack> perm(String node) {
        return source -> source.getSender().hasPermission(node);
    }

    /** The ids of the loaded voucher, code and bundle files, sorted, each once. */
    private List<String> fileIds() {
        return Stream.of(registry.voucherIds(), registry.codeFileIds(), registry.bundleIds())
            .flatMap(List::stream)
            .distinct().sorted().toList();
    }

    /** Offers the candidates that match what the player has typed so far, case-insensitively. */
    private static CompletableFuture<Suggestions> suggest(SuggestionsBuilder builder, Collection<String> candidates) {
        String typed = builder.getRemaining().toLowerCase(Locale.ROOT);
        for (String candidate : candidates) {
            if (candidate.toLowerCase(Locale.ROOT).startsWith(typed)) {
                builder.suggest(candidate);
            }
        }
        return builder.buildFuture();
    }
}

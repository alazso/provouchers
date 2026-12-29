package so.alaz.provouchers;

import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.plugin.Plugin;
import org.bukkit.plugin.ServicePriority;
import org.bukkit.plugin.java.JavaPlugin;
import so.alaz.provouchers.antidupe.DupeDetector;
import so.alaz.provouchers.antidupe.VoucherStamp;
import so.alaz.provouchers.api.VoucherService;
import so.alaz.provouchers.command.Diagnostics;
import so.alaz.provouchers.command.ShopCommand;
import so.alaz.provouchers.command.StashCommand;
import so.alaz.provouchers.command.VoucherCommand;
import so.alaz.provouchers.comficonf.ComfiConfIntegration;
import so.alaz.provouchers.condition.ConditionRegistry;
import so.alaz.provouchers.config.CodeBatches;
import so.alaz.provouchers.config.CodeGenerator;
import so.alaz.provouchers.config.ConfigFile;
import so.alaz.provouchers.config.ConfigManager;
import so.alaz.provouchers.config.LiveSettings;
import so.alaz.provouchers.config.StashExpiry;
import so.alaz.provouchers.migrate.CrazyVouchersMigrator;
import so.alaz.provouchers.migrate.MigrationService;
import so.alaz.provouchers.service.VoucherServiceImpl;
import org.bukkit.configuration.ConfigurationSection;
import so.alaz.provouchers.cooldown.CooldownService;
import so.alaz.provouchers.cooldown.CooldownTiers;
import so.alaz.provouchers.locale.Messages;
import so.alaz.provouchers.give.BundleService;
import so.alaz.provouchers.give.VoucherGiveService;
import so.alaz.provouchers.stash.StashService;
import so.alaz.provouchers.gui.GuiListener;
import so.alaz.provouchers.gui.GuiManager;
import so.alaz.provouchers.hook.EconomyHook;
import so.alaz.provouchers.hook.HeadDatabaseItemHook;
import so.alaz.provouchers.hook.Hook;
import so.alaz.provouchers.hook.HookRegistry;
import so.alaz.provouchers.hook.ItemHook;
import so.alaz.provouchers.hook.ItemsAdderItemHook;
import so.alaz.provouchers.hook.LuckPermsPermissionHook;
import so.alaz.provouchers.hook.NexoItemHook;
import so.alaz.provouchers.hook.OraxenItemHook;
import so.alaz.provouchers.hook.PermissionHook;
import so.alaz.provouchers.hook.PlaceholderHooks;
import so.alaz.provouchers.hook.RegionHook;
import so.alaz.provouchers.hook.VaultEconomyHook;
import so.alaz.provouchers.hook.WorldGuardRegionHook;
import so.alaz.provouchers.gui.ConfirmGui;
import so.alaz.provouchers.gui.FromhandGui;
import so.alaz.provouchers.gui.PreviewGui;
import so.alaz.provouchers.gui.RewardPreviewGui;
import so.alaz.provouchers.gui.ShopGui;
import so.alaz.provouchers.gui.StashGui;
import so.alaz.provouchers.gui.VoucherAdminMenu;
import so.alaz.provouchers.listener.CooldownLoadListener;
import so.alaz.provouchers.listener.FireworkGuardListener;
import so.alaz.provouchers.listener.FirstJoinListener;
import so.alaz.provouchers.listener.PlaceholderQuitListener;
import so.alaz.provouchers.listener.SoulboundListener;
import so.alaz.provouchers.listener.StashJoinListener;
import so.alaz.provouchers.listener.VoucherInteractListener;
import so.alaz.provouchers.listener.VoucherStationListener;
import so.alaz.provouchers.metrics.MetricCounters;
import so.alaz.provouchers.metrics.Metrics;
import so.alaz.provouchers.metrics.ErrorReports;
import so.alaz.provouchers.metrics.VoucherMetrics;
import so.alaz.provouchers.platform.CooldownManager;
import so.alaz.provouchers.platform.DiscordWebhook;
import so.alaz.provouchers.platform.PotionEffects;
import so.alaz.provouchers.platform.Scheduler;
import so.alaz.provouchers.platform.Text;
import so.alaz.provouchers.placeholder.VoucherPlaceholders;
import so.alaz.provouchers.redeem.RedeemHandler;
import so.alaz.provouchers.redeem.RewardExecutor;
import so.alaz.provouchers.shop.ShopService;
import so.alaz.provouchers.storage.Backend;
import so.alaz.provouchers.storage.SslMode;
import so.alaz.provouchers.storage.StorageConfig;
import so.alaz.provouchers.storage.StorageProvider;
import so.alaz.provouchers.storage.VoucherStorage;
import so.alaz.provouchers.voucher.ItemResolver;
import so.alaz.provouchers.voucher.VoucherItemFactory;
import so.alaz.provouchers.voucher.VoucherRegistry;

import java.io.File;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.function.Supplier;
import java.util.logging.Level;

import static net.kyori.adventure.text.Component.text;

/**
 * Plugin entry point. Verifies the Java 25 runtime requirement, opens storage,
 * loads voucher and code definitions, and wires up the redeem pipeline,
 * listeners, GUI, metrics, and command.
 */
public final class ProVouchersPlugin extends JavaPlugin {

    private static final int MINIMUM_JAVA_FEATURE = 25;

    /** How long disabling waits for the redeem verifications still touching storage, and again for Stash claims. */
    private static final Duration SETTLE_WAIT = Duration.ofSeconds(3);

    /** How long disabling waits for the storage pool to close. */
    private static final long STORAGE_CLOSE_TIMEOUT_SECONDS = 10;

    /** How long disabling waits for the final FastStats send, which a stalled network would otherwise hold open. */
    private static final Duration METRICS_SEND_WAIT = Duration.ofSeconds(5);

    /** Name of the ComfiConf bridge plugin. Written out here: the API's constant would load an API class. */
    private static final String COMFICONF = "ComfiConf";

    /** The SQLite database file in the plugin's data folder. */
    private static final String SQLITE_FILE = "data.db";

    /** The config.yml settings that apply without a restart; replaced on every reload. */
    private final AtomicReference<LiveSettings> liveSettings = new AtomicReference<>();

    private VoucherStorage storage;
    /** The ComfiConf registration of config.yml; null while none is registered. */
    private ComfiConfHook comfiConf;
    private Metrics metrics;
    private GuiManager guiManager;
    private DiscordWebhook discordWebhook;
    private VoucherGiveService giveService;
    private RedeemHandler redeemHandler;
    private StashService stashService;
    /** ProVouchers' own placeholders; null until registered. */
    private VoucherPlaceholders placeholders;
    /** Where the placeholders are registered; null until registered. */
    private PlaceholderHooks.Registration placeholderRegistration;
    /** Runs the storage reads behind the placeholder counts; null until the placeholders are created. */
    private ExecutorService placeholderReads;

    @Override
    public void onEnable() {
        if (Runtime.version().feature() < MINIMUM_JAVA_FEATURE) {
            disableWith("ProVouchers requires Java " + MINIMUM_JAVA_FEATURE + " or newer, but the server "
                + "is running Java " + Runtime.version().feature() + ".");
            return;
        }
        saveDefaultConfig();
        String unreadable = ConfigFile.unreadableReason(new File(getDataFolder(), "config.yml"));
        if (unreadable != null) {
            String reason = unreadable.strip();
            disableWith("config.yml could not be read: " + reason + (reason.endsWith(".") ? "" : "."));
            return;
        }
        String backendName = getConfig().getString("storage.backend", "sqlite");
        Backend backend = Backend.named(backendName);
        if (backend == null) {
            String reason = "storage.backend in config.yml is '" + backendName + "', which is not one of sqlite, "
                + "mysql, mariadb or postgres.";
            File sqliteFile = new File(getDataFolder(), SQLITE_FILE);
            if (sqliteFile.exists()) {
                reason += " If an older version of ProVouchers ran with this value, it used " + sqliteFile.getPath()
                    + " instead, so the data it recorded then is in that file: set storage.backend to sqlite to keep"
                    + " using it. Otherwise, set it to the backend this server uses.";
            }
            disableWith(reason);
            return;
        }
        SslMode sslMode = SslMode.PREFER;
        if (backend != Backend.SQLITE) {
            try {
                sslMode = SslMode.fromConfig(getConfig().get("storage.ssl-mode"));
                StorageConfig.requireValidServer(getConfig().getString("storage.host", "localhost"),
                    getConfig().getString("storage.database", "provouchers"));
            } catch (IllegalArgumentException problem) {
                disableWith(problem.getMessage());
                return;
            }
        }
        String storageSslMode = backend == Backend.SQLITE ? "none" : sslMode.configName();
        applyLiveSettings(LiveSettings.from(getConfig(), getLogger()::warning));
        saveResourceIfMissing("vouchers/example.yml");
        saveResourceIfMissing("codes/example.yml");
        saveResourceIfMissing("bundles/example.yml");

        storage = new VoucherStorage(new StorageProvider(buildStorageConfig(backend, sslMode)));
        storage.init().whenComplete((ignored, error) -> {
            if (error != null) {
                getComponentLogger().error(text("Failed to open ProVouchers storage; duplicate and code "
                    + "tracking will be unavailable until this is fixed.", NamedTextColor.RED), error);
            }
        });

        VoucherRegistry registry = new VoucherRegistry();
        Text text = new Text();
        for (String lang : new String[] {"en", "de", "fr", "es", "pl", "da", "nl"}) {
            saveResourceIfMissing("lang/" + lang + ".yml");
        }
        Messages messages = new Messages(getDataFolder(),
            getConfig().getString("locale.default", "en"),
            getConfig().getBoolean("locale.per-player", true));
        for (String problem : messages.startupProblems()) {
            getComponentLogger().warn(text("Language file error: " + problem, NamedTextColor.YELLOW));
        }
        HookRegistry hooks = buildHooks();
        ItemResolver itemResolver = new ItemResolver(hooks);
        ConditionRegistry conditionRegistry = new ConditionRegistry(text, hooks);
        ConfigManager configManager = new ConfigManager(getDataFolder(), registry, conditionRegistry, itemResolver,
            PotionEffects::isKnown, Material::isItem);
        reportErrors(configManager.reload());

        Scheduler scheduler = new Scheduler(this);
        guiManager = new GuiManager(this);

        VoucherStamp stamp = new VoucherStamp(this);
        VoucherItemFactory factory = new VoucherItemFactory(text, messages, stamp, itemResolver);
        discordWebhook = new DiscordWebhook();
        MetricCounters counters = new MetricCounters();
        giveService = new VoucherGiveService(factory, scheduler, getComponentLogger());
        BundleService bundleService = new BundleService(registry, giveService, counters);
        RewardExecutor rewardExecutor = new RewardExecutor(
            scheduler, text, itemResolver, factory, hooks,
            getComponentLogger(), discordWebhook, stamp, registry, giveService, bundleService);
        PreviewGui previewGui = new PreviewGui(registry, factory, giveService,
            new VoucherAdminMenu(text), guiManager, scheduler,
            text, getComponentLogger());
        RewardPreviewGui rewardPreviewGui = new RewardPreviewGui(factory, guiManager, scheduler, text, messages);

        CooldownService cooldowns = new CooldownService(
            new CooldownManager(), storage, scheduler);

        redeemHandler = new RedeemHandler(
            registry,
            stamp,
            new DupeDetector(storage),
            storage,
            rewardExecutor,
            scheduler,
            text,
            messages,
            cooldowns,
            conditionRegistry,
            counters,
            getComponentLogger(),
            loadCooldownTiers(),
            new ConfirmGui(factory, guiManager, scheduler, text, messages),
            liveSettings::get
        );
        scheduler.repeatingAsync(redeemHandler::purgeLimits, Duration.ofMinutes(1), Duration.ofMinutes(1));

        stashService = new StashService(storage, registry, redeemHandler, scheduler, text,
            messages, getLogger(), counters, StashExpiry.millis(getConfig(), getLogger()::warning));
        boolean stashEnabled = getConfig().getBoolean("stash.enabled", true);
        if (stashEnabled) {
            StashGui stashGui = new StashGui(stashService, registry, factory, guiManager, scheduler, text,
                messages, liveSettings::get, getComponentLogger());
            new StashCommand(stashGui, text, messages)
                .register(this, getConfig().getStringList("stash.command-aliases"));
            if (getConfig().getBoolean("stash.notify-on-join", true)) {
                getServer().getPluginManager().registerEvents(
                    new StashJoinListener(stashService, scheduler, text, messages), this);
            }
            scheduler.repeatingAsync(stashService::pruneExpired, Duration.ofMinutes(1), Duration.ofMinutes(10));
            // The overflow policy is read on every give, so /voucher reload applies a change.
            giveService.overflowPolicy(stashService,
                () -> "stash".equalsIgnoreCase(getConfig().getString("stash.overflow", "drop")));
        }
        boolean shopEnabled = getConfig().getBoolean("shop.enabled", false);
        if (shopEnabled) {
            ShopService shopService = new ShopService(registry, hooks, factory, giveService, scheduler,
                liveSettings::get, counters, text, messages, getComponentLogger());
            ShopGui shopGui = new ShopGui(shopService, registry, hooks, factory, guiManager, scheduler, text,
                messages, liveSettings::get, getComponentLogger());
            new ShopCommand(shopGui, text, messages)
                .register(this, getConfig().getStringList("shop.command-aliases"));
        }

        getServer().getPluginManager().registerEvents(
            new VoucherInteractListener(stamp, redeemHandler, registry, rewardPreviewGui,
                () -> liveSettings.get().leftClickPreview(),
                () -> liveSettings.get().blockEntityUse()), this);
        getServer().getPluginManager().registerEvents(new CooldownLoadListener(cooldowns), this);
        getServer().getPluginManager().registerEvents(new GuiListener(guiManager), this);
        getServer().getPluginManager().registerEvents(new VoucherStationListener(stamp), this);
        getServer().getPluginManager().registerEvents(new FireworkGuardListener(), this);
        getServer().getPluginManager().registerEvents(
            new SoulboundListener(stamp, registry, text, messages), this);
        List<String> firstJoin = getConfig().getStringList("auto-give.first-join");
        if (!firstJoin.isEmpty()) {
            getServer().getPluginManager().registerEvents(
                new FirstJoinListener(registry, giveService, bundleService, firstJoin, getComponentLogger()), this);
        }
        getServer().getOnlinePlayers().forEach(player -> cooldowns.hydrate(player.getUniqueId()));
        // The metrics handle is read live, since metrics start after the command is registered.
        Diagnostics diagnostics = new Diagnostics(this, storage, registry, hooks, messages,
            () -> backend.name().toLowerCase(Locale.ROOT)
                + (backend == Backend.SQLITE ? "" : ", ssl-mode " + storageSslMode),
            () -> metrics, this::comfiConfStatus, this::placeholderStatus,
            () -> shopEnabled
                ? ShopService.status(liveSettings.get().shop(), registry::getVoucher, hooks.get(EconomyHook.class),
                    Instant.now())
                : "<gray>off",
            getConfig().getBoolean("metrics.enabled", true));
        FromhandGui fromhandGui = new FromhandGui(guiManager, configManager, messages, text, stamp, getDataFolder());
        MigrationService migrationService = new MigrationService(
            new CrazyVouchersMigrator(getDataFolder(), registry,
                () -> getServer().getWorlds().stream().map(World::getName).toList(),
                getServer().getPluginManager()::isPluginEnabled));
        CodeBatches codeBatches = new CodeBatches(getDataFolder(), registry, new CodeGenerator(), Clock.systemUTC(),
            counters::recordCodesGenerated);
        new VoucherCommand(registry, giveService, redeemHandler, configManager, previewGui, text,
            messages, diagnostics, storage, scheduler, fromhandGui, migrationService, stashService, bundleService,
            codeBatches, this::onConfigReloaded, () -> liveSettings.get().shop().problems(), counters)
            .register(this, getConfig().getStringList("command-aliases"));

        getServer().getServicesManager().register(VoucherService.class,
            new VoucherServiceImpl(registry, giveService, stashService, bundleService), this,
            ServicePriority.Normal);

        metrics = VoucherMetrics.start(this, registry, counters,
            () -> backend.name().toLowerCase(Locale.ROOT), () -> storageSslMode, shopEnabled);
        ErrorReports.install(metrics != null ? metrics::report : null);

        hookComfiConf();
        registerPlaceholders(registry, cooldowns, messages, counters, stashEnabled);

        getComponentLogger().info(text("ProVouchers enabled with " + registry.voucherCount()
            + " voucher(s), " + registry.codeCount() + " code(s) and " + registry.bundleCount() + " bundle(s).",
            NamedTextColor.GOLD));
    }

    @Override
    public void onDisable() {
        // PlaceholderAPI keeps an expansion after its plugin disables, so this runs before anything it reads closes.
        PlaceholderHooks.Registration placeholderHooks = placeholderRegistration;
        if (placeholderHooks != null) {
            placeholderRegistration = null;
            closeQuietly("unregister the placeholders", placeholderHooks::unregister);
        }
        if (placeholders != null) {
            closeQuietly("clear the placeholder caches", placeholders::clear);
        }
        ExecutorService reads = placeholderReads;
        if (reads != null) {
            placeholderReads = null;
            closeQuietly("stop the placeholder reads", reads::shutdownNow);
        }
        ComfiConfHook registration = comfiConf;
        if (registration != null) {
            comfiConf = null;
            closeQuietly("unregister from ComfiConf", registration::close);
        }
        if (guiManager != null) {
            closeQuietly("close open menus", guiManager::closeAll);
        }
        // Settling pending work writes to storage, so it must run before storage closes.
        if (giveService != null) {
            closeQuietly("settle undelivered gives", giveService::settleForShutdown);
        }
        if (redeemHandler != null) {
            closeQuietly("settle pending redeems", () -> redeemHandler.settleForShutdown(SETTLE_WAIT));
        }
        if (stashService != null) {
            closeQuietly("settle pending Stash claims", () -> stashService.settleForShutdown(SETTLE_WAIT));
        }
        if (storage != null) {
            closeQuietly("close storage",
                () -> storage.shutdown().get(STORAGE_CLOSE_TIMEOUT_SECONDS, TimeUnit.SECONDS));
        }
        if (discordWebhook != null) {
            closeQuietly("close the webhook client", discordWebhook::close);
        }
        // Reporting stays on until here, so a failure in any step above reaches error tracking.
        ErrorReports.clear();
        if (metrics != null) {
            closeQuietly("stop metrics", () -> metrics.shutdown(METRICS_SEND_WAIT));
        }
        getComponentLogger().info(text("ProVouchers disabled.", NamedTextColor.GOLD));
    }

    /** One shutdown step, which may fail with any exception. */
    @FunctionalInterface
    private interface ShutdownStep {
        void run() throws Exception;
    }

    /** Runs a shutdown step, logging (not propagating) any failure so later steps still run. */
    private void closeQuietly(String what, ShutdownStep step) {
        try {
            step.run();
        } catch (Throwable t) {
            if (t instanceof InterruptedException) {
                Thread.currentThread().interrupt();
            }
            getLogger().log(Level.WARNING, "Failed to " + what + " during shutdown", t);
            ErrorReports.report("shutdown", t);
        }
    }

    /**
     * Registers every integration provider unconditionally. Each hook detects its backing plugin and
     * reports availability per call; a hook whose plugin is missing is skipped at resolution time.
     */
    private HookRegistry buildHooks() {
        HookRegistry hooks = new HookRegistry();
        register(hooks, EconomyHook.class, VaultEconomyHook::new);
        register(hooks, PermissionHook.class, LuckPermsPermissionHook::new);
        register(hooks, RegionHook.class, WorldGuardRegionHook::new);
        register(hooks, ItemHook.class, ItemsAdderItemHook::new);
        register(hooks, ItemHook.class, OraxenItemHook::new);
        register(hooks, ItemHook.class, NexoItemHook::new);
        register(hooks, ItemHook.class, HeadDatabaseItemHook::new);
        return hooks;
    }

    /**
     * Registers one provider, logging and skipping it when building it fails, so a broken third-party
     * plugin costs that integration rather than this plugin's enable.
     */
    private <T extends Hook> void register(HookRegistry hooks, Class<T> type, Supplier<T> provider) {
        try {
            hooks.register(type, provider.get());
        } catch (LinkageError | RuntimeException ex) {
            getComponentLogger().warn(text("ProVouchers: an integration provider for "
                + type.getSimpleName() + " could not be built and stays off: " + ex, NamedTextColor.RED));
        }
    }

    /**
     * Registers ProVouchers' own placeholders with PlaceholderAPI and MiniPlaceholders while
     * {@code placeholders.enabled} is true. Runs on the server thread.
     */
    private void registerPlaceholders(VoucherRegistry registry, CooldownService cooldowns, Messages messages,
                                      MetricCounters counters, boolean stashEnabled) {
        VoucherStorage store = storage;
        StashService stash = stashService;
        // Two threads bound the reads in flight. Each cached key has at most one read queued or running.
        ThreadPoolExecutor reads = new ThreadPoolExecutor(2, 2, 30, TimeUnit.SECONDS, new LinkedBlockingQueue<>(),
            runnable -> {
                Thread thread = new Thread(runnable, "provouchers-placeholders");
                thread.setDaemon(true);
                return thread;
            });
        reads.allowCoreThreadTimeOut(true);
        placeholderReads = reads;
        placeholders = new VoucherPlaceholders(registry::getVoucher,
            new VoucherPlaceholders.Cooldowns() {
                @Override
                public boolean isLoaded(UUID player) {
                    return cooldowns.isLoaded(player);
                }

                @Override
                public Duration remaining(UUID player, String voucherId) {
                    return cooldowns.remaining(player, voucherId);
                }
            },
            new VoucherPlaceholders.Counts() {
                @Override
                public boolean ready() {
                    return store.isReady();
                }

                @Override
                public long uses(String useKey, UUID player) throws Exception {
                    return store.codeUsesByPlayer(useKey, player);
                }

                @Override
                public long total(String useKey) throws Exception {
                    return store.codeUsesTotal(useKey);
                }

                @Override
                public int stash(UUID player) throws Exception {
                    return stash.cardCount(player);
                }
            },
            reads, messages::getForLocale, counters::recordPlaceholderRequest, stashEnabled, getLogger());
        placeholderRegistration = PlaceholderHooks.register(this, placeholders.placeholders(getLogger()),
            getConfig().getBoolean("placeholders.enabled", true));
        counters.placeholderBackends(placeholderRegistration.registeredWith());
        if (!placeholderRegistration.registeredWith().isEmpty()) {
            getServer().getPluginManager().registerEvents(new PlaceholderQuitListener(placeholders), this);
        }
    }

    /** Where ProVouchers' own placeholders are registered, for {@code /voucher doctor}. */
    private String placeholderStatus() {
        PlaceholderHooks.Registration registration = placeholderRegistration;
        if (registration == null) {
            return "<gray>not registered";
        }
        return String.join("<gray>, ", registration.statuses().stream().map(PlaceholderHooks.Status::describe)
            .toList());
    }

    /**
     * Registers config.yml with ComfiConf when its bridge is enabled. The plugin keeps working in every branch: no
     * class loaded before this call names a ComfiConf API type.
     */
    private void hookComfiConf() {
        if (!getServer().getPluginManager().isPluginEnabled(COMFICONF)) {
            getLogger().info("ComfiConf is not installed; settings are edited in config.yml only");
            return;
        }
        Path dataFolder = getDataFolder().toPath();
        try {
            comfiConf = ComfiConfIntegration.register(this, dataFolder.resolve("config.yml"),
                dataFolder.resolve("backups"), this::reloadMainConfig);
            getLogger().info("Registered " + comfiConf.resourceId() + " with ComfiConf");
        } catch (LinkageError e) {
            Plugin bridge = getServer().getPluginManager().getPlugin(COMFICONF);
            getLogger().warning(incompatibleBridgeMessage(
                bridge == null ? "?" : bridge.getPluginMeta().getVersion(), e));
        } catch (RuntimeException e) {
            getLogger().log(Level.WARNING, "Could not register with ComfiConf; continuing without it", e);
        }
    }

    /** Warning for an installed ComfiConf whose classes do not match the API this plugin was compiled against. */
    static String incompatibleBridgeMessage(String bridgeVersion, LinkageError error) {
        String missing = error.getMessage() == null
            ? error.getClass().getSimpleName()
            : "missing " + error.getMessage().replace('/', '.');
        return "The installed ComfiConf " + bridgeVersion + " does not include the ComfiConf API this plugin needs ("
            + missing + "). Update ComfiConf to the version this plugin was built for"
            + " (https://docs.comficonf.com/bridge/updating#when-a-plugin-needs-a-newer-bridge); settings are"
            + " edited in config.yml only until then.";
    }

    /**
     * Re-reads config.yml into the copy {@link #getConfig()} returns and applies the settings that need no restart,
     * logging their problems and a {@code stash.expire-after} that is not a lifetime.
     * Returns false and keeps the loaded copy when the file is missing or does not parse, which
     * {@link #reloadConfig()} alone would hide by loading an empty configuration. Runs on the server main thread.
     */
    private boolean reloadMainConfig() {
        String unreadable = ConfigFile.unreadableReason(new File(getDataFolder(), "config.yml"));
        if (unreadable != null) {
            getLogger().warning("config.yml could not be read, so the settings in effect stay active: " + unreadable);
            return false;
        }
        reloadConfig();
        applyLiveSettings(LiveSettings.from(getConfig(), getLogger()::warning));
        StashExpiry.checkReloaded(getConfig(), getLogger()::warning);
        return true;
    }

    /**
     * Puts {@code settings} in effect, counts each player's used redeems and unknown codes against its limits, and
     * logs the problems of its shop listings.
     */
    private void applyLiveSettings(LiveSettings settings) {
        liveSettings.set(settings);
        if (redeemHandler != null) {
            redeemHandler.rescaleLimits(settings.limits());
        }
        for (String problem : settings.shop().problems()) {
            getLogger().warning(problem);
        }
    }

    /**
     * What ComfiConf is doing, for {@code /voucher doctor}: the registered resource, the bridge installed without a
     * registration (its classes were unreachable at enable, or registering failed), or no bridge at all.
     */
    private String comfiConfStatus() {
        ComfiConfHook registration = comfiConf;
        if (registration != null && registration.isRegistered()) {
            return "<white>" + registration.resourceId() + " <green>(registered)";
        }
        return getServer().getPluginManager().isPluginEnabled(COMFICONF)
            ? "<yellow>installed, not registered"
            : "<gray>not installed";
    }

    /**
     * Applies config.yml for {@code /voucher reload}, then tells ComfiConf that the file changed outside it, so open
     * editors load the newer values. Returns false when the file could not be read and nothing was applied.
     */
    private boolean onConfigReloaded() {
        if (!reloadMainConfig()) {
            return false;
        }
        ComfiConfHook registration = comfiConf;
        if (registration != null) {
            registration.notifyChanged();
        }
        return true;
    }

    /** The {@code cooldown.tiers} config section as tier-name to multiplier; read once at enable. */
    private CooldownTiers loadCooldownTiers() {
        ConfigurationSection section = getConfig().getConfigurationSection("cooldown.tiers");
        if (section == null) {
            return CooldownTiers.none();
        }
        Map<String, Double> tiers = new HashMap<>();
        for (String tier : section.getKeys(false)) {
            tiers.put(tier.toLowerCase(Locale.ROOT), section.getDouble(tier, 1.0));
        }
        return new CooldownTiers(tiers);
    }

    private StorageConfig buildStorageConfig(Backend backend, SslMode sslMode) {
        if (backend == Backend.SQLITE) {
            return StorageConfig.sqlite(new File(getDataFolder(), SQLITE_FILE).getAbsolutePath());
        }
        String host = getConfig().getString("storage.host", "localhost");
        int port = StorageConfig.port(backend, getConfig().getInt("storage.port", 0));
        String database = getConfig().getString("storage.database", "provouchers");
        String username = getConfig().getString("storage.username", "provouchers");
        String password = getConfig().getString("storage.password", "");
        int poolSize = getConfig().getInt("storage.pool-size", 10);
        return switch (backend) {
            case MYSQL -> StorageConfig.mysql(host, port, database, username, password, sslMode, poolSize,
                "provouchers-mysql");
            case MARIADB -> StorageConfig.mariadb(host, port, database, username, password, sslMode, poolSize,
                "provouchers-mariadb");
            case POSTGRES -> StorageConfig.postgres(host, port, database, username, password, sslMode, poolSize,
                "provouchers-postgres");
            default -> StorageConfig.sqlite(new File(getDataFolder(), SQLITE_FILE).getAbsolutePath());
        };
    }

    /**
     * Writes a bundled resource to the data folder only when it is missing, since Bukkit's
     * {@code saveResource} logs a warning whenever the file already exists.
     */
    private void saveResourceIfMissing(String resourcePath) {
        if (!new File(getDataFolder(), resourcePath).exists()) {
            saveResource(resourcePath, false);
        }
    }

    private void reportErrors(List<String> errors) {
        for (String error : errors) {
            getComponentLogger().warn(text("Voucher load error: " + error, NamedTextColor.YELLOW));
        }
    }

    private void disableWith(String reason) {
        getComponentLogger().error(text(reason + " Disabling.", NamedTextColor.RED));
        getServer().getPluginManager().disablePlugin(this);
    }
}

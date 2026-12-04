package so.alaz.provouchers.hook;

import org.bukkit.plugin.Plugin;
import org.bukkit.plugin.PluginManager;
import org.jetbrains.annotations.Nullable;
import so.alaz.provouchers.metrics.ErrorReports;
import so.alaz.provouchers.placeholder.PlaceholderSet;
import so.alaz.provouchers.platform.Classes;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.function.Supplier;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * Registers a {@link PlaceholderSet} with PlaceholderAPI and MiniPlaceholders, each when the owner switched
 * placeholders on and it is installed, enabled and visible to this plugin. A backend that refuses the placeholders or
 * throws is logged as a warning and reported under {@code hook.placeholderapi} or {@code hook.miniplaceholders}, and
 * the other backend is still registered. One that is installed but not enabled, or whose API this plugin cannot see,
 * is skipped with a warning; one that is not installed is skipped silently.
 */
public final class PlaceholderHooks {

    /** What one backend is doing with the placeholders. */
    public enum State {
        /** The placeholders are registered with it. */
        ON,
        /** {@code placeholders.enabled} is false. */
        SWITCHED_OFF,
        /** It is not installed. */
        NOT_INSTALLED,
        /** It is installed but not enabled. */
        NOT_ENABLED,
        /** Its API classes are not visible to this plugin. */
        NO_API,
        /** It refused the placeholders or threw while registering them. */
        FAILED
    }

    /**
     * One backend's state.
     *
     * @param backend the backend's plugin name
     * @param state its state
     * @param reason why it failed, for {@link State#FAILED}; otherwise {@code null}
     */
    public record Status(String backend, State state, @Nullable String reason) {

        /** The state as {@code /voucher doctor} shows it, in MiniMessage. */
        public String describe() {
            return "<white>" + backend + " " + switch (state) {
                case ON -> "<green>on";
                case SWITCHED_OFF -> "<gray>off <dark_gray>(placeholders.enabled: false)";
                case NOT_INSTALLED -> "<gray>not installed";
                case NOT_ENABLED -> "<yellow>installed, not enabled";
                case NO_API -> "<yellow>installed, API not visible";
                case FAILED -> "<red>failed <dark_gray>(" + reason + ")";
            };
        }
    }

    private static final String PLACEHOLDERAPI = "PlaceholderAPI";
    private static final String MINIPLACEHOLDERS = "MiniPlaceholders";
    private static final String PLACEHOLDERAPI_PROBE = "me.clip.placeholderapi.expansion.PlaceholderExpansion";
    private static final String MINIPLACEHOLDERS_PROBE = "io.github.miniplaceholders.api.Expansion";

    private PlaceholderHooks() {
    }

    /**
     * Registers the placeholders with each backend, PlaceholderAPI first, as the class description states. Call on
     * the server thread, in {@code onEnable}: PlaceholderAPI fires a synchronous event when it registers.
     *
     * @param owner the plugin that owns the placeholders: its authors and version describe the expansion
     * @param placeholders the placeholders
     * @param switchedOn whether {@code placeholders.enabled} is true; {@code false} looks at neither backend
     * @return the registration, which the plugin unregisters first when it disables
     */
    public static Registration register(Plugin owner, PlaceholderSet placeholders, boolean switchedOn) {
        Logger logger = owner.getLogger();
        PluginManager plugins = owner.getServer().getPluginManager();
        String author = owner.getPluginMeta().getAuthors().isEmpty()
            ? owner.getName() : String.join(", ", owner.getPluginMeta().getAuthors());
        String version = owner.getPluginMeta().getVersion();
        Backend placeholderApi = backend(PLACEHOLDERAPI, PLACEHOLDERAPI_PROBE, switchedOn, plugins, logger,
            () -> PapiPlaceholderExpansion.register(placeholders, author, version), placeholders.identifier());
        Backend miniPlaceholders = backend(MINIPLACEHOLDERS, MINIPLACEHOLDERS_PROBE, switchedOn, plugins, logger,
            () -> MiniPlaceholderExpansion.register(placeholders, author, version), placeholders.identifier());
        return new Registration(List.of(placeholderApi, miniPlaceholders), plugins, logger);
    }

    private static Backend backend(String name, String probe, boolean switchedOn, PluginManager plugins,
                                   Logger logger, Supplier<@Nullable Runnable> register, String identifier) {
        if (!switchedOn) {
            return new Backend(new Status(name, State.SWITCHED_OFF, null), null);
        }
        Plugin plugin = plugins.getPlugin(name);
        if (plugin == null) {
            return new Backend(new Status(name, State.NOT_INSTALLED, null), null);
        }
        if (!plugin.isEnabled()) {
            logger.warning(name + " is installed but not enabled, so the placeholders are not registered with it.");
            return new Backend(new Status(name, State.NOT_ENABLED, null), null);
        }
        if (!Classes.present(probe, PlaceholderHooks.class)) {
            logger.warning(name + " is enabled, but its API is not visible to ProVouchers, so the placeholders are"
                + " not registered with it.");
            return new Backend(new Status(name, State.NO_API, null), null);
        }
        String source = "hook." + name.toLowerCase(Locale.ROOT);
        Runnable unregister;
        try {
            unregister = register.get();
        } catch (Exception | LinkageError failure) {
            String reason = name + " could not register the placeholders (" + failure + ").";
            logger.log(Level.WARNING, reason, failure);
            ErrorReports.report(source, failure);
            return new Backend(new Status(name, State.FAILED, reason), null);
        }
        if (unregister == null) {
            String reason = name + " refused the placeholders under the identifier " + identifier + ".";
            logger.warning(reason);
            ErrorReports.report(source, new IllegalStateException(reason));
            return new Backend(new Status(name, State.FAILED, reason), null);
        }
        return new Backend(new Status(name, State.ON, null), unregister);
    }

    private record Backend(Status status, @Nullable Runnable unregister) {
    }

    /**
     * The placeholders a {@link #register} call registered. {@link #statuses()} may be called from any thread;
     * {@link #unregister()} runs on the server thread, since PlaceholderAPI fires a synchronous event when it
     * unregisters.
     */
    public static final class Registration {

        private final List<Backend> backends;
        private final PluginManager plugins;
        private final Logger logger;
        private boolean unregistered;

        private Registration(List<Backend> backends, PluginManager plugins, Logger logger) {
            this.backends = backends;
            this.plugins = plugins;
            this.logger = logger;
        }

        /**
         * The state of each backend now, PlaceholderAPI first. A backend the placeholders were registered with reads
         * {@link State#NOT_ENABLED} while it is not enabled. {@link #unregister()} does not change the statuses.
         */
        public List<Status> statuses() {
            List<Status> statuses = new ArrayList<>(backends.size());
            for (Backend backend : backends) {
                Status status = backend.status();
                if (status.state() == State.ON && !plugins.isPluginEnabled(status.backend())) {
                    status = new Status(status.backend(), State.NOT_ENABLED, null);
                }
                statuses.add(status);
            }
            return statuses;
        }

        /** The names of the backends the placeholders were registered with. */
        public List<String> registeredWith() {
            return backends.stream().filter(backend -> backend.unregister() != null)
                .map(backend -> backend.status().backend()).toList();
        }

        /**
         * Unregisters the placeholders from each backend. An expansion that has since replaced them under the same
         * identifier stays registered. A failure is logged as a warning. A second call does nothing.
         */
        public synchronized void unregister() {
            if (unregistered) {
                return;
            }
            unregistered = true;
            for (Backend backend : backends) {
                Runnable action = backend.unregister();
                if (action == null) {
                    continue;
                }
                try {
                    action.run();
                } catch (Exception | LinkageError failure) {
                    logger.log(Level.WARNING, backend.status().backend() + " could not unregister the placeholders ("
                        + failure + ").", failure);
                }
            }
        }
    }
}

package dev.ninetwofive.livetowns;

import dev.ninetwofive.livetowns.command.CommandService;
import dev.ninetwofive.livetowns.command.LiveTownsCommands;
import dev.ninetwofive.livetowns.config.ConfigException;
import dev.ninetwofive.livetowns.config.ConfigManager;
import dev.ninetwofive.livetowns.config.Messages;
import dev.ninetwofive.livetowns.config.PluginSettings;
import dev.ninetwofive.livetowns.construction.ConstructionManager;
import dev.ninetwofive.livetowns.culture.BukkitBlockDataResolver;
import dev.ninetwofive.livetowns.culture.CultureRegistry;
import dev.ninetwofive.livetowns.gui.GuiListener;
import dev.ninetwofive.livetowns.gui.GuiService;
import dev.ninetwofive.livetowns.hook.LiveTownsExpansion;
import dev.ninetwofive.livetowns.hook.Placeholders;
import dev.ninetwofive.livetowns.npc.BukkitBlockClassifier;
import dev.ninetwofive.livetowns.npc.NpcDirectory;
import dev.ninetwofive.livetowns.npc.NpcService;
import dev.ninetwofive.livetowns.npc.packet.PacketEventsTransport;
import dev.ninetwofive.livetowns.protection.ProtectionListener;
import dev.ninetwofive.livetowns.protection.ProtectionService;
import dev.ninetwofive.livetowns.protection.VillageEntryNotifier;
import dev.ninetwofive.livetowns.scheduler.TaskScheduler;
import dev.ninetwofive.livetowns.scheduler.TaskSchedulers;
import dev.ninetwofive.livetowns.simulation.VillageSimulation;
import dev.ninetwofive.livetowns.simulation.VillageSimulationEngine;
import dev.ninetwofive.livetowns.storage.StorageException;
import dev.ninetwofive.livetowns.storage.StorageService;
import dev.ninetwofive.livetowns.trade.CurrencyResolver;
import dev.ninetwofive.livetowns.trade.TradeService;
import dev.ninetwofive.livetowns.village.PlayerPositionTracker;
import dev.ninetwofive.livetowns.village.VillageFactory;
import dev.ninetwofive.livetowns.village.VillageManager;
import io.papermc.paper.plugin.lifecycle.event.types.LifecycleEvents;
import java.time.Clock;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import java.util.Optional;
import java.util.logging.Level;
import org.bukkit.plugin.java.JavaPlugin;
import org.jetbrains.annotations.NotNull;

/**
 * LiveTowns entry point.
 *
 * <p>Wires up, in dependency order: the platform-aware {@link TaskScheduler}, the configuration
 * layer, the culture registry, the village manager, the database ({@link StorageService}, which
 * loads every saved village before anything else can touch them), the player position tracker, the
 * in-world {@link ConstructionManager}, the {@link VillageSimulationEngine}, protection, trading and
 * the menus. Later phases register their managers here and
 * tear them down in reverse order in {@link #onDisable()}.</p>
 */
public final class LiveTownsPlugin extends JavaPlugin {

    private TaskScheduler scheduler;
    private ConfigManager configManager;
    private CultureRegistry cultureRegistry;
    private VillageManager villageManager;
    private VillageFactory villageFactory;
    private PlayerPositionTracker playerTracker;
    private ConstructionManager constructionManager;
    private VillageSimulationEngine simulationEngine;
    private StorageService storage;
    private ProtectionService protection;
    private CurrencyResolver currencies;
    private TradeService trades;
    private GuiService guis;
    private NpcService npcs;

    @Override
    public void onEnable() {
        scheduler = TaskSchedulers.create(this);
        configManager = new ConfigManager(this);
        BukkitBlockDataResolver blockData = new BukkitBlockDataResolver(getServer());
        cultureRegistry = new CultureRegistry(this, blockData);
        villageManager = new VillageManager();
        try {
            ConfigManager.LoadResult result = configManager.load();
            getLogger().info("Configuration loaded in " + result.elapsedMs() + " ms"
                    + (result.warnings().isEmpty() ? "." : " with " + result.warnings().size() + " warning(s)."));
            CultureRegistry.LoadReport cultures = cultureRegistry.load(configManager.settings());
            getLogger().info("Loaded " + cultures.loaded().size() + " culture(s): " + String.join(", ", cultures.loaded())
                    + (cultures.problems().isEmpty() ? "" : " (" + cultures.problems().size() + " problem(s))"));
        } catch (ConfigException exception) {
            getLogger().log(Level.SEVERE, "Could not load the configuration; LiveTowns will be disabled.", exception);
            getServer().getPluginManager().disablePlugin(this);
            return;
        }

        Clock clock = Clock.systemUTC();
        try {
            storage = StorageService.open(scheduler, configManager, villageManager, getDataFolder().toPath(), clock,
                    getLogger());
            storage.loadInto();
        } catch (StorageException exception) {
            getLogger().log(Level.SEVERE, "Could not open the database; LiveTowns will be disabled. "
                    + "Check the database section of config.yml.", exception);
            // Unregister first so nothing half-loaded is written back.
            villageManager.clear();
            if (storage != null) {
                storage.shutdown();
                storage = null;
            }
            getServer().getPluginManager().disablePlugin(this);
            return;
        }
        VillageSimulation simulation = new VillageSimulation();
        villageFactory = new VillageFactory(villageManager, simulation);
        villageFactory.onFounded(storage::save);
        playerTracker = new PlayerPositionTracker(scheduler);
        playerTracker.addListener(new VillageEntryNotifier(configManager, villageManager, cultureRegistry));
        getServer().getPluginManager().registerEvents(playerTracker, this);
        playerTracker.trackOnline(getServer());

        protection = new ProtectionService(configManager, villageManager);
        getServer().getPluginManager().registerEvents(new ProtectionListener(protection), this);
        currencies = new CurrencyResolver(getServer(), configManager, getLogger());
        trades = new TradeService(configManager, currencies, clock);
        guis = new GuiService(getServer(), scheduler, configManager, cultureRegistry, villageManager, trades, clock);
        getServer().getPluginManager().registerEvents(new GuiListener(), this);
        startNpcs(blockData, clock);
        constructionManager = new ConstructionManager(getServer(), scheduler, configManager, cultureRegistry,
                villageManager, simulation, blockData, playerTracker, clock, getLogger());
        simulationEngine = new VillageSimulationEngine(scheduler, configManager, cultureRegistry, villageManager,
                simulation, constructionManager, playerTracker, clock, getLogger());
        simulationEngine.start();
        storage.start();
        registerCommands(clock);
        startHooks();

        getLogger().info("LiveTowns " + getPluginMeta().getVersion() + " enabled on "
                + getServer().getName() + " " + getServer().getMinecraftVersion()
                + " using the " + scheduler.platform() + " scheduler.");
        if (settings().general().debug()) {
            getLogger().info("Debug: " + settings());
        }
    }

    @Override
    public void onDisable() {
        // Each step is isolated: a failure in one must never skip the final save.
        shutdownStep("removing villager NPCs", () -> {
            if (npcs != null) {
                npcs.shutdown();
            }
        });
        shutdownStep("closing menus", () -> {
            if (guis != null) {
                guis.closeAll();
            }
        });
        shutdownStep("stopping the simulation", () -> {
            if (simulationEngine != null) {
                simulationEngine.stop();
            }
        });
        shutdownStep("stopping player tracking", () -> {
            if (playerTracker != null) {
                playerTracker.shutdown();
            }
        });
        // After the engine has stopped, so the final save holds every village's final state.
        shutdownStep("saving villages", () -> {
            if (storage != null) {
                storage.shutdown();
            }
        });
        shutdownStep("unloading villages", () -> {
            if (villageManager != null) {
                villageManager.clear();
            }
        });
        shutdownStep("stopping the scheduler", () -> {
            if (scheduler != null) {
                scheduler.shutdown();
            }
        });
    }

    /** Registers the PlaceholderAPI expansion when PlaceholderAPI is installed and hooks.placeholderapi is on. */
    private void startHooks() {
        if (!settings().hooks().placeholderApi()
                || !getServer().getPluginManager().isPluginEnabled("PlaceholderAPI")) {
            return;
        }
        try {
            Placeholders placeholders = new Placeholders(villageManager, playerTracker::position, this::settings,
                    cultureRegistry::get,
                    tier -> PlainTextComponentSerializer.plainText().serialize(messages().tierName(tier)),
                    text -> PlainTextComponentSerializer.plainText().serialize(Messages.miniMessage().deserialize(text)));
            if (LiveTownsExpansion.install(placeholders, getPluginMeta().getVersion(),
                    String.join(", ", getPluginMeta().getAuthors())) != null) {
                getLogger().info("Registered the %livetowns_...% PlaceholderAPI placeholders.");
            } else {
                getLogger().warning("PlaceholderAPI refused the livetowns placeholders.");
            }
        } catch (RuntimeException | LinkageError exception) {
            getLogger().log(Level.WARNING, "Could not hook into PlaceholderAPI", exception);
        }
    }

    private void registerCommands(Clock clock) {
        CommandService service = new CommandService(getServer(), scheduler, configManager, cultureRegistry,
                villageManager, villageFactory, constructionManager, storage, guis, this::reloadConfiguration, clock,
                getLogger(), getPluginMeta().getVersion());
        LiveTownsCommands commands = new LiveTownsCommands(service, configManager);
        getLifecycleManager().registerEventHandler(LifecycleEvents.COMMANDS,
                event -> commands.register(event.registrar()));
    }

    /**
     * Shows villagers as packet NPCs when PacketEvents is installed. PacketEvents types are only
     * touched after the plugin is known to be enabled, so the class is never loaded without it.
     */
    private void startNpcs(BukkitBlockDataResolver blockData, Clock clock) {
        if (!getServer().getPluginManager().isPluginEnabled("packetevents")) {
            getLogger().info("PacketEvents is not installed; villagers will not be shown as NPCs.");
            return;
        }
        try {
            if (!PacketEventsTransport.available()) {
                getLogger().warning("PacketEvents is installed but not initialised; villagers will not be shown.");
                return;
            }
            NpcDirectory directory = new NpcDirectory(PacketEventsTransport.entityIds(),
                    new BukkitBlockClassifier(blockData));
            NpcService service = new NpcService(getServer(), scheduler, configManager, cultureRegistry,
                    villageManager, guis, directory, clock, getLogger());
            getServer().getPluginManager().registerEvents(service, this);
            service.start(PacketEventsTransport.create(service, getLogger()));
            npcs = service;
        } catch (RuntimeException | LinkageError exception) {
            getLogger().log(Level.WARNING, "Could not hook into PacketEvents; villagers will not be shown. "
                    + "Is the installed PacketEvents version supported?", exception);
        }
    }

    private void shutdownStep(String what, Runnable step) {
        try {
            step.run();
        } catch (RuntimeException exception) {
            getLogger().log(Level.SEVERE, "Error while " + what + " during shutdown", exception);
        }
    }

    /**
     * Reloads {@code config.yml}, {@code messages.yml} and every culture file. If the configuration
     * fails, nothing changes; if only the cultures fail, the new configuration stays and the
     * previous cultures remain active.
     *
     * @return the configuration load result, including corrected problems
     * @throws ConfigException if a file could not be loaded
     */
    public @NotNull ConfigManager.LoadResult reloadConfiguration() throws ConfigException {
        ConfigManager.LoadResult result = configManager().load();
        cultureRegistry().load(configManager.settings());
        if (simulationEngine != null) {
            simulationEngine.reload();
        }
        if (storage != null) {
            storage.reload();
        }
        if (currencies != null) {
            currencies.reset();
        }
        if (npcs != null) {
            npcs.reload();
        }
        return result;
    }

    /**
     * @return the platform-aware scheduler; the only sanctioned way to schedule work
     */
    public @NotNull TaskScheduler scheduler() {
        return requireEnabled(scheduler);
    }

    /**
     * @return the configuration manager
     */
    public @NotNull ConfigManager configManager() {
        return requireEnabled(configManager);
    }

    /**
     * @return loaded cultures
     */
    public @NotNull CultureRegistry cultureRegistry() {
        return requireEnabled(cultureRegistry);
    }

    /**
     * @return registry and spatial index of loaded villages
     */
    public @NotNull VillageManager villageManager() {
        return requireEnabled(villageManager);
    }

    /**
     * @return founds new villages
     */
    public @NotNull VillageFactory villageFactory() {
        return requireEnabled(villageFactory);
    }

    /**
     * @return the in-world builder
     */
    public @NotNull ConstructionManager constructionManager() {
        return requireEnabled(constructionManager);
    }

    /**
     * @return the simulation engine
     */
    public @NotNull VillageSimulationEngine simulationEngine() {
        return requireEnabled(simulationEngine);
    }

    /**
     * @return the database: loading, auto-save, saving and deleting villages
     */
    public @NotNull StorageService storage() {
        return requireEnabled(storage);
    }

    /**
     * @return who may change what inside villages
     */
    public @NotNull ProtectionService protection() {
        return requireEnabled(protection);
    }

    /**
     * @return pricing and trades
     */
    public @NotNull TradeService trades() {
        return requireEnabled(trades);
    }

    /**
     * @return opens the village menus
     */
    public @NotNull GuiService guis() {
        return requireEnabled(guis);
    }

    /**
     * @return the villager NPC service, or empty when PacketEvents is not installed
     */
    public @NotNull Optional<NpcService> npcs() {
        return Optional.ofNullable(npcs);
    }

    /**
     * @return the active settings snapshot
     */
    public @NotNull PluginSettings settings() {
        return configManager().settings();
    }

    /**
     * @return the active messages snapshot
     */
    public @NotNull Messages messages() {
        return configManager().messages();
    }

    private static <T> T requireEnabled(T value) {
        if (value == null) {
            throw new IllegalStateException("LiveTowns is not enabled");
        }
        return value;
    }
}

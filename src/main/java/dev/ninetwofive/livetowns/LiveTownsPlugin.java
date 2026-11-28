package dev.ninetwofive.livetowns;

import dev.ninetwofive.livetowns.config.ConfigException;
import dev.ninetwofive.livetowns.config.ConfigManager;
import dev.ninetwofive.livetowns.config.Messages;
import dev.ninetwofive.livetowns.config.PluginSettings;
import dev.ninetwofive.livetowns.culture.BukkitBlockDataResolver;
import dev.ninetwofive.livetowns.culture.CultureRegistry;
import dev.ninetwofive.livetowns.scheduler.TaskScheduler;
import dev.ninetwofive.livetowns.scheduler.TaskSchedulers;
import dev.ninetwofive.livetowns.village.VillageManager;
import java.util.logging.Level;
import org.bukkit.plugin.java.JavaPlugin;
import org.jetbrains.annotations.NotNull;

/**
 * LiveTowns entry point.
 *
 * <p>Wires up, in dependency order: the platform-aware {@link TaskScheduler}, the configuration
 * layer, the culture registry and the village manager. Later phases register their managers here and
 * tear them down in reverse order in {@link #onDisable()}.</p>
 */
public final class LiveTownsPlugin extends JavaPlugin {

    private TaskScheduler scheduler;
    private ConfigManager configManager;
    private CultureRegistry cultureRegistry;
    private VillageManager villageManager;

    @Override
    public void onEnable() {
        scheduler = TaskSchedulers.create(this);
        configManager = new ConfigManager(this);
        cultureRegistry = new CultureRegistry(this, new BukkitBlockDataResolver(getServer()));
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

        getLogger().info("LiveTowns " + getPluginMeta().getVersion() + " enabled on "
                + getServer().getName() + " " + getServer().getMinecraftVersion()
                + " using the " + scheduler.platform() + " scheduler.");
        if (settings().general().debug()) {
            getLogger().info("Debug: " + settings());
        }
    }

    @Override
    public void onDisable() {
        if (villageManager != null) {
            villageManager.clear();
        }
        if (scheduler != null) {
            scheduler.shutdown();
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

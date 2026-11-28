package dev.ninetwofive.livetowns;

import dev.ninetwofive.livetowns.config.ConfigException;
import dev.ninetwofive.livetowns.config.ConfigManager;
import dev.ninetwofive.livetowns.config.Messages;
import dev.ninetwofive.livetowns.config.PluginSettings;
import dev.ninetwofive.livetowns.scheduler.TaskScheduler;
import dev.ninetwofive.livetowns.scheduler.TaskSchedulers;
import java.util.logging.Level;
import org.bukkit.plugin.java.JavaPlugin;
import org.jetbrains.annotations.NotNull;

/**
 * LiveTowns entry point.
 *
 * <p>Phase 1 wires up the platform-aware {@link TaskScheduler} and the configuration layer. Later
 * phases register their managers here in dependency order and tear them down in reverse order in
 * {@link #onDisable()}.</p>
 */
public final class LiveTownsPlugin extends JavaPlugin {

    private TaskScheduler scheduler;
    private ConfigManager configManager;

    @Override
    public void onEnable() {
        scheduler = TaskSchedulers.create(this);
        configManager = new ConfigManager(this);
        try {
            ConfigManager.LoadResult result = configManager.load();
            getLogger().info("Configuration loaded in " + result.elapsedMs() + " ms"
                    + (result.warnings().isEmpty() ? "." : " with " + result.warnings().size() + " warning(s)."));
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
        if (scheduler != null) {
            scheduler.shutdown();
        }
    }

    /**
     * Reloads {@code config.yml} and {@code messages.yml}. On failure the previous configuration
     * stays active.
     *
     * @return the load result, including corrected problems
     * @throws ConfigException if a file could not be loaded
     */
    public @NotNull ConfigManager.LoadResult reloadConfiguration() throws ConfigException {
        return configManager.load();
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

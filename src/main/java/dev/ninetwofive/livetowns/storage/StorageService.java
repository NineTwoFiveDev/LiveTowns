package dev.ninetwofive.livetowns.storage;

import dev.ninetwofive.livetowns.config.ConfigManager;
import dev.ninetwofive.livetowns.config.PluginSettings;
import dev.ninetwofive.livetowns.domain.village.Village;
import dev.ninetwofive.livetowns.scheduler.TaskHandle;
import dev.ninetwofive.livetowns.scheduler.TaskScheduler;
import dev.ninetwofive.livetowns.village.VillageManager;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.logging.Level;
import java.util.logging.Logger;
import org.bukkit.Material;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

/**
 * Owns the database for the plugin's lifetime: opens and migrates it, loads every village into the
 * {@link VillageManager} at startup, saves changed villages on a timer and writes everything on
 * shutdown.
 *
 * <p>Startup ({@link #open}, {@link #loadInto}) blocks the enabling thread on purpose: villages must
 * be registered, and therefore protected, before any player can join. Everything after that runs on
 * background threads through the {@link VillageRepository}.</p>
 *
 * <p>What a crash can lose: changes since the last auto-save. Blocks placed after that save are
 * placed again when the village next goes live, which is harmless because placing the same block
 * twice changes nothing.</p>
 */
public final class StorageService {

    private final TaskScheduler scheduler;
    private final ConfigManager config;
    private final VillageManager villages;
    private final Logger logger;
    private final Database database;
    private final SqlVillageRepository repository;
    private final PluginSettings.Database openedWith;

    private @Nullable TaskHandle autoSave;
    private @Nullable Duration autoSaveInterval;
    private volatile boolean closed;

    private StorageService(TaskScheduler scheduler, ConfigManager config, VillageManager villages, Logger logger,
                           Database database, SqlVillageRepository repository, PluginSettings.Database openedWith) {
        this.scheduler = scheduler;
        this.config = config;
        this.villages = villages;
        this.logger = logger;
        this.database = database;
        this.repository = repository;
        this.openedWith = openedWith;
    }

    /**
     * Connects to the configured database and brings its schema up to date. Blocking.
     *
     * @param scheduler  scheduler for background work
     * @param config     configuration
     * @param villages   village registry to load into and save from
     * @param dataFolder plugin data folder
     * @param clock      time source
     * @param logger     plugin logger
     * @return the open service
     * @throws StorageException if the database cannot be opened or migrated
     */
    public static @NotNull StorageService open(@NotNull TaskScheduler scheduler, @NotNull ConfigManager config,
                                               @NotNull VillageManager villages, @NotNull Path dataFolder,
                                               @NotNull Clock clock, @NotNull Logger logger) {
        PluginSettings.Database settings = config.settings().database();
        Database database = Database.open(settings, dataFolder);
        try {
            int from = new SchemaMigrator(database, logger).migrate();
            logger.info("Connected to " + database.description() + ", schema version "
                    + SchemaMigrator.latestVersion() + (from == 0 ? " (new database)." : "."));
        } catch (RuntimeException exception) {
            database.close();
            throw exception;
        }
        SqlVillageRepository repository = new SqlVillageRepository(database, scheduler, clock);
        return new StorageService(Objects.requireNonNull(scheduler, "scheduler"), Objects.requireNonNull(config, "config"),
                Objects.requireNonNull(villages, "villages"), Objects.requireNonNull(logger, "logger"), database,
                repository, settings);
    }

    /**
     * Loads every stored village and registers it. Blocking; call once, before the simulation
     * starts. Villages that cannot be registered (for example a name clash after manual database
     * edits) are reported and left untouched in the database.
     *
     * @return number of villages registered
     * @throws StorageException if the database cannot be read
     */
    public int loadInto() {
        long start = System.nanoTime();
        VillageRepository.LoadResult result = repository.loadAllNow();
        int registered = 0;
        for (VillageSnapshot snapshot : result.villages()) {
            try {
                Village village = snapshot.restore(Material::getMaterial,
                        problem -> logger.warning("Village '" + snapshot.name() + "': " + problem));
                villages.register(village);
                registered++;
            } catch (RuntimeException exception) {
                logger.warning("Village '" + snapshot.name() + "' (" + snapshot.id() + ") was not loaded: "
                        + exception.getMessage());
            }
        }
        result.problems().forEach(logger::warning);
        logger.info("Loaded " + registered + " village(s) in " + (System.nanoTime() - start) / 1_000_000L + " ms.");
        return registered;
    }

    /**
     * Starts the auto-save timer.
     */
    public synchronized void start() {
        if (closed) {
            throw new IllegalStateException("Storage is closed");
        }
        scheduleAutoSave(config.settings().database().autoSaveInterval());
    }

    /**
     * Applies a configuration reload: the auto-save interval takes effect immediately; connection
     * settings need a restart and only produce a warning.
     */
    public synchronized void reload() {
        if (closed) {
            return;
        }
        PluginSettings.Database current = config.settings().database();
        if (!sameConnection(current, openedWith)) {
            logger.warning("Database connection settings changed; restart the server to apply them.");
        }
        if (!current.autoSaveInterval().equals(autoSaveInterval)) {
            scheduleAutoSave(current.autoSaveInterval());
        }
    }

    /**
     * Saves every changed village now, in the background.
     *
     * @return what was written
     */
    public @NotNull CompletableFuture<VillageRepository.SaveResult> saveDirty() {
        return repository.saveDirty(villages.all()).whenComplete((result, error) -> report("Save", result, error));
    }

    /**
     * Saves one village now, in the background, e.g. right after founding it.
     *
     * @param village the village
     * @return what was written
     */
    public @NotNull CompletableFuture<VillageRepository.SaveResult> save(@NotNull Village village) {
        return repository.save(village).whenComplete((result, error) -> report("Save", result, error));
    }

    /**
     * Unregisters a village and deletes it from the database.
     *
     * @param villageId the village
     * @return {@code true} if it was stored
     */
    public @NotNull CompletableFuture<Boolean> delete(@NotNull UUID villageId) {
        villages.unregister(villageId);
        return repository.delete(villageId).whenComplete((deleted, error) -> {
            if (error != null) {
                logger.log(Level.SEVERE, "Could not delete village " + villageId, error);
            }
        });
    }

    /** @return the repository, for direct asynchronous access */
    public @NotNull VillageRepository repository() {
        return repository;
    }

    /** @return backend description, without credentials */
    public @NotNull String description() {
        return database.description();
    }

    /**
     * Stops auto-saving, writes every changed village and closes the database. Blocking; call
     * after everything that changes villages has stopped.
     */
    public synchronized void shutdown() {
        if (closed) {
            return;
        }
        closed = true;
        if (autoSave != null) {
            autoSave.cancel();
            autoSave = null;
        }
        try {
            VillageRepository.SaveResult result = repository.shutdown(villages.all());
            report("Final save", result, null);
        } catch (RuntimeException exception) {
            logger.log(Level.SEVERE, "The final save failed; changes since the last auto-save are lost.", exception);
        }
    }

    private void scheduleAutoSave(Duration interval) {
        if (autoSave != null) {
            autoSave.cancel();
        }
        autoSaveInterval = interval;
        autoSave = scheduler.runAsyncTimer(handle -> {
            if (closed) {
                return;
            }
            try {
                // Waiting here keeps one auto-save from piling up behind another on a slow database.
                saveDirty().join();
            } catch (RuntimeException exception) {
                // Already logged by saveDirty.
            }
        }, interval, interval);
    }

    private void report(String what, @Nullable VillageRepository.SaveResult result, @Nullable Throwable error) {
        if (error != null) {
            logger.log(Level.SEVERE, what + " failed; changed villages stay queued for the next save.", unwrap(error));
            return;
        }
        if (result == null) {
            return;
        }
        for (String message : result.errors()) {
            logger.severe(what + " failed for village " + message);
        }
        if (result.saved() > 0 && config.settings().general().debug()) {
            logger.info(what + ": wrote " + result.saved() + " village(s) in " + result.elapsedMs() + " ms.");
        }
    }

    private static Throwable unwrap(Throwable error) {
        Throwable current = error;
        while (current instanceof java.util.concurrent.CompletionException && current.getCause() != null) {
            current = current.getCause();
        }
        return current;
    }

    private static boolean sameConnection(PluginSettings.Database a, PluginSettings.Database b) {
        return a.type() == b.type() && a.tablePrefix().equals(b.tablePrefix()) && a.sqliteFile().equals(b.sqliteFile())
                && a.host().equals(b.host()) && a.port() == b.port() && a.databaseName().equals(b.databaseName())
                && a.username().equals(b.username()) && a.password().equals(b.password()) && a.useSsl() == b.useSsl()
                && a.pool().equals(b.pool());
    }
}

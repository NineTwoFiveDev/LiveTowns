package dev.ninetwofive.livetowns.scheduler;

import java.time.Duration;
import java.util.Objects;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;
import java.util.function.Consumer;
import java.util.function.Supplier;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.entity.Entity;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

/**
 * The only way LiveTowns code schedules work. Nothing outside this package may call
 * {@code Bukkit.getScheduler()} or the Folia schedulers directly.
 *
 * <p>Work is routed by <em>what it touches</em>:</p>
 * <ul>
 *   <li><b>Global</b> – server-wide state that belongs to no region (world time, weather, the
 *       global village registry tick). Runs on the global region thread on Folia and on the main
 *       thread on Paper.</li>
 *   <li><b>Location / chunk</b> – blocks, tile entities and anything else inside one region (for
 *       example, placing the next blocks of a building). Runs on the owning region thread on Folia
 *       and on the main thread on Paper.</li>
 *   <li><b>Entity</b> – a specific entity or player (teleports, inventories, titles). Follows the
 *       entity between regions on Folia. If the entity is removed before the task runs, the
 *       optional {@code retired} callback runs instead.</li>
 *   <li><b>Async</b> – anything that must not touch world state: database I/O, the unloaded
 *       village simulation maths, HTTP calls.</li>
 * </ul>
 *
 * <p>All delays and periods for synchronous work are in server ticks (1 tick = 50 ms). Values below
 * the platform minimum are clamped: a delay {@code <= 0} on a {@code ...Later} method runs the task
 * on the next opportunity, and a timer period {@code < 1} is treated as {@code 1}.</p>
 *
 * <p>After {@link #shutdown()} every scheduling method returns an already-cancelled handle instead
 * of throwing, so late callbacks during plugin disable are safe.</p>
 *
 * <p>Implementations are thread-safe.</p>
 */
public interface TaskScheduler {

    /**
     * @return the platform this scheduler was built for
     */
    @NotNull SchedulerPlatform platform();

    /**
     * @return {@code true} when running on Folia's regionised scheduler
     */
    default boolean isFolia() {
        return platform() == SchedulerPlatform.FOLIA;
    }

    // ------------------------------------------------------------------------------------------
    // Global
    // ------------------------------------------------------------------------------------------

    /**
     * Runs a task on the global tick thread on the next tick.
     *
     * @param task the task
     * @return a handle to the scheduled task
     */
    @NotNull TaskHandle runGlobal(@NotNull Runnable task);

    /**
     * Runs a task on the global tick thread after a delay.
     *
     * @param task       the task
     * @param delayTicks delay in ticks
     * @return a handle to the scheduled task
     */
    @NotNull TaskHandle runGlobalLater(@NotNull Runnable task, long delayTicks);

    /**
     * Runs a task repeatedly on the global tick thread.
     *
     * @param task        the task; receives its own handle so it can cancel itself
     * @param delayTicks  initial delay in ticks
     * @param periodTicks period in ticks
     * @return a handle to the scheduled task
     */
    @NotNull TaskHandle runGlobalTimer(@NotNull Consumer<TaskHandle> task, long delayTicks, long periodTicks);

    // ------------------------------------------------------------------------------------------
    // Region (location / chunk)
    // ------------------------------------------------------------------------------------------

    /**
     * Runs a task on the thread that owns the region containing {@code location}.
     *
     * @param location a location with a non-null world
     * @param task     the task
     * @return a handle to the scheduled task
     * @throws IllegalArgumentException if the location has no world
     */
    @NotNull TaskHandle runAtLocation(@NotNull Location location, @NotNull Runnable task);

    /**
     * Runs a task on the region owning {@code location} after a delay.
     *
     * @param location   a location with a non-null world
     * @param task       the task
     * @param delayTicks delay in ticks
     * @return a handle to the scheduled task
     * @throws IllegalArgumentException if the location has no world
     */
    @NotNull TaskHandle runAtLocationLater(@NotNull Location location, @NotNull Runnable task, long delayTicks);

    /**
     * Runs a task repeatedly on the region owning {@code location}.
     *
     * @param location    a location with a non-null world
     * @param task        the task; receives its own handle so it can cancel itself
     * @param delayTicks  initial delay in ticks
     * @param periodTicks period in ticks
     * @return a handle to the scheduled task
     * @throws IllegalArgumentException if the location has no world
     */
    @NotNull TaskHandle runAtLocationTimer(@NotNull Location location, @NotNull Consumer<TaskHandle> task,
                                           long delayTicks, long periodTicks);

    /**
     * Runs a task on the thread that owns the given chunk.
     *
     * @param world  the world
     * @param chunkX chunk X coordinate
     * @param chunkZ chunk Z coordinate
     * @param task   the task
     * @return a handle to the scheduled task
     */
    @NotNull TaskHandle runAtChunk(@NotNull World world, int chunkX, int chunkZ, @NotNull Runnable task);

    /**
     * Runs a task on the thread that owns the given chunk after a delay.
     *
     * @param world      the world
     * @param chunkX     chunk X coordinate
     * @param chunkZ     chunk Z coordinate
     * @param task       the task
     * @param delayTicks delay in ticks
     * @return a handle to the scheduled task
     */
    @NotNull TaskHandle runAtChunkLater(@NotNull World world, int chunkX, int chunkZ, @NotNull Runnable task,
                                        long delayTicks);

    /**
     * Runs a task repeatedly on the thread that owns the given chunk.
     *
     * @param world       the world
     * @param chunkX      chunk X coordinate
     * @param chunkZ      chunk Z coordinate
     * @param task        the task; receives its own handle so it can cancel itself
     * @param delayTicks  initial delay in ticks
     * @param periodTicks period in ticks
     * @return a handle to the scheduled task
     */
    @NotNull TaskHandle runAtChunkTimer(@NotNull World world, int chunkX, int chunkZ,
                                        @NotNull Consumer<TaskHandle> task, long delayTicks, long periodTicks);

    // ------------------------------------------------------------------------------------------
    // Entity
    // ------------------------------------------------------------------------------------------

    /**
     * Runs a task on the entity's scheduler on the next tick.
     *
     * <p>If the entity is already removed, or is removed before the task runs, {@code retired} is
     * invoked instead (on the entity's last owning thread on Folia, on the main thread on Paper)
     * and the returned handle is cancelled.</p>
     *
     * @param entity  the entity
     * @param task    the task
     * @param retired callback for a removed entity, or {@code null}
     * @return a handle to the scheduled task
     */
    @NotNull TaskHandle runAtEntity(@NotNull Entity entity, @NotNull Runnable task, @Nullable Runnable retired);

    /**
     * Runs a task on the entity's scheduler after a delay.
     *
     * @param entity     the entity
     * @param task       the task
     * @param retired    callback for a removed entity, or {@code null}
     * @param delayTicks delay in ticks
     * @return a handle to the scheduled task
     * @see #runAtEntity(Entity, Runnable, Runnable)
     */
    @NotNull TaskHandle runAtEntityLater(@NotNull Entity entity, @NotNull Runnable task, @Nullable Runnable retired,
                                         long delayTicks);

    /**
     * Runs a task repeatedly on the entity's scheduler until cancelled or the entity is removed.
     *
     * @param entity      the entity
     * @param task        the task; receives its own handle so it can cancel itself
     * @param retired     callback invoked once when the entity is removed, or {@code null}
     * @param delayTicks  initial delay in ticks
     * @param periodTicks period in ticks
     * @return a handle to the scheduled task
     */
    @NotNull TaskHandle runAtEntityTimer(@NotNull Entity entity, @NotNull Consumer<TaskHandle> task,
                                         @Nullable Runnable retired, long delayTicks, long periodTicks);

    // ------------------------------------------------------------------------------------------
    // Async
    // ------------------------------------------------------------------------------------------

    /**
     * Runs a task off any tick thread as soon as possible. The task must not touch world state.
     *
     * @param task the task
     * @return a handle to the scheduled task
     */
    @NotNull TaskHandle runAsync(@NotNull Runnable task);

    /**
     * Runs a task off any tick thread after a wall-clock delay.
     *
     * @param task  the task
     * @param delay the delay; zero or negative runs as soon as possible
     * @return a handle to the scheduled task
     */
    @NotNull TaskHandle runAsyncLater(@NotNull Runnable task, @NotNull Duration delay);

    /**
     * Runs a task repeatedly off any tick thread at a fixed wall-clock rate.
     *
     * @param task   the task; receives its own handle so it can cancel itself
     * @param delay  initial delay
     * @param period period between executions; must be positive
     * @return a handle to the scheduled task
     * @throws IllegalArgumentException if {@code period} is zero or negative
     */
    @NotNull TaskHandle runAsyncTimer(@NotNull Consumer<TaskHandle> task, @NotNull Duration delay,
                                      @NotNull Duration period);

    // ------------------------------------------------------------------------------------------
    // Thread ownership
    // ------------------------------------------------------------------------------------------

    /**
     * @return {@code true} if the current thread is the global tick thread (the main thread on
     *         Paper)
     */
    boolean isGlobalTickThread();

    /**
     * @param location a location with a non-null world
     * @return {@code true} if the current thread may safely read and modify the world at
     *         {@code location}
     */
    boolean isOwnedByCurrentRegion(@NotNull Location location);

    /**
     * @param world  the world
     * @param chunkX chunk X coordinate
     * @param chunkZ chunk Z coordinate
     * @return {@code true} if the current thread may safely read and modify the given chunk
     */
    boolean isOwnedByCurrentRegion(@NotNull World world, int chunkX, int chunkZ);

    /**
     * @param entity the entity
     * @return {@code true} if the current thread may safely read and modify {@code entity}
     */
    boolean isOwnedByCurrentRegion(@NotNull Entity entity);

    // ------------------------------------------------------------------------------------------
    // Convenience
    // ------------------------------------------------------------------------------------------

    /**
     * Runs {@code task} immediately if the current thread owns {@code location}, otherwise
     * schedules it on the owning region. Use this on hot paths that are usually already on the
     * right thread (event handlers, builder callbacks) to avoid a one-tick delay.
     *
     * @param location a location with a non-null world
     * @param task     the task
     */
    default void executeAtLocation(@NotNull Location location, @NotNull Runnable task) {
        if (isOwnedByCurrentRegion(location)) {
            task.run();
        } else {
            runAtLocation(location, task);
        }
    }

    /**
     * Runs {@code task} immediately if the current thread owns {@code entity}, otherwise schedules it
     * on the entity's scheduler.
     *
     * @param entity  the entity
     * @param task    the task
     * @param retired callback for a removed entity, or {@code null}
     */
    default void executeAtEntity(@NotNull Entity entity, @NotNull Runnable task, @Nullable Runnable retired) {
        if (isOwnedByCurrentRegion(entity)) {
            if (isEntitySchedulable(entity)) {
                task.run();
            } else if (retired != null) {
                retired.run();
            }
        } else {
            runAtEntity(entity, task, retired);
        }
    }

    /**
     * Computes a value on the global tick thread.
     *
     * @param supplier the computation
     * @param <T>      the result type
     * @return a future completed on the global tick thread with the result or the thrown exception;
     *         cancelled if the scheduler is shut down before it runs
     */
    default <T> @NotNull CompletableFuture<T> supplyGlobal(@NotNull Supplier<T> supplier) {
        CompletableFuture<T> future = new CompletableFuture<>();
        TaskHandle handle = runGlobal(() -> SchedulerFutures.complete(future, supplier));
        SchedulerFutures.cancelIfRejected(future, handle, isShutdown());
        return future;
    }

    /**
     * Computes a value on the region that owns {@code location}.
     *
     * @param location a location with a non-null world
     * @param supplier the computation
     * @param <T>      the result type
     * @return a future completed on the owning region thread
     */
    default <T> @NotNull CompletableFuture<T> supplyAtLocation(@NotNull Location location,
                                                               @NotNull Supplier<T> supplier) {
        CompletableFuture<T> future = new CompletableFuture<>();
        TaskHandle handle = runAtLocation(location, () -> SchedulerFutures.complete(future, supplier));
        SchedulerFutures.cancelIfRejected(future, handle, isShutdown());
        return future;
    }

    /**
     * Computes a value on the entity's scheduler.
     *
     * @param entity   the entity
     * @param supplier the computation
     * @param <T>      the result type
     * @return a future completed on the entity's owning thread, or completed exceptionally with
     *         {@link EntityRetiredException} if the entity was removed first
     */
    default <T> @NotNull CompletableFuture<T> supplyAtEntity(@NotNull Entity entity, @NotNull Supplier<T> supplier) {
        CompletableFuture<T> future = new CompletableFuture<>();
        TaskHandle handle = runAtEntity(entity,
                () -> SchedulerFutures.complete(future, supplier),
                () -> future.completeExceptionally(new EntityRetiredException(entity)));
        SchedulerFutures.cancelIfRejected(future, handle, isShutdown());
        return future;
    }

    /**
     * Computes a value asynchronously.
     *
     * @param supplier the computation; must not touch world state
     * @param <T>      the result type
     * @return a future completed on an async worker thread
     */
    default <T> @NotNull CompletableFuture<T> supplyAsync(@NotNull Supplier<T> supplier) {
        CompletableFuture<T> future = new CompletableFuture<>();
        TaskHandle handle = runAsync(() -> SchedulerFutures.complete(future, supplier));
        SchedulerFutures.cancelIfRejected(future, handle, isShutdown());
        return future;
    }

    /**
     * @return an {@link Executor} that submits to {@link #runAsync(Runnable)}, suitable for
     *         {@code CompletableFuture.*Async} chains
     */
    default @NotNull Executor asyncExecutor() {
        return command -> runAsync(Objects.requireNonNull(command, "command"));
    }

    /**
     * @param location a location with a non-null world
     * @return an {@link Executor} that runs commands on the region owning {@code location}
     */
    default @NotNull Executor locationExecutor(@NotNull Location location) {
        Location copy = location.clone();
        return command -> runAtLocation(copy, Objects.requireNonNull(command, "command"));
    }

    /**
     * Mirrors Folia's entity scheduler lifetime: a player stays schedulable while online (including
     * while dead on the respawn screen); any other entity until it is removed from the world (killed,
     * discarded or unloaded with its chunk).
     *
     * <p>{@link Entity#isValid()} is deliberately not used: it is also {@code false} for an entity that
     * was just spawned and is not yet tracked, or whose chunk is not entity-ticking yet, which would
     * retire tasks for perfectly healthy entities.</p>
     *
     * @param entity the entity
     * @return {@code true} if tasks for {@code entity} can still run
     */
    static boolean isEntitySchedulable(@NotNull Entity entity) {
        return entity instanceof org.bukkit.entity.Player player ? player.isOnline() : !entity.isDead();
    }

    // ------------------------------------------------------------------------------------------
    // Lifecycle
    // ------------------------------------------------------------------------------------------

    /**
     * @return the number of tasks scheduled through this instance that are still pending or
     *         repeating
     */
    int activeTaskCount();

    /**
     * Cancels every task scheduled through this instance. The scheduler stays usable.
     */
    void cancelAll();

    /**
     * Cancels every task and rejects all further submissions. Called from {@code onDisable}.
     */
    void shutdown();

    /**
     * @return {@code true} once {@link #shutdown()} has been called
     */
    boolean isShutdown();
}

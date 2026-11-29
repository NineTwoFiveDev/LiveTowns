package dev.ninetwofive.livetowns.scheduler;

import java.time.Duration;
import java.util.Objects;
import java.util.function.Consumer;
import org.bukkit.Location;
import org.bukkit.Server;
import org.bukkit.World;
import org.bukkit.entity.Entity;
import org.bukkit.plugin.Plugin;
import org.bukkit.scheduler.BukkitScheduler;
import org.bukkit.scheduler.BukkitTask;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

/**
 * {@link TaskScheduler} for single-threaded servers (Paper, Purpur and other Paper forks).
 *
 * <p>Global, region and entity work all run on the main server thread via the
 * {@link BukkitScheduler}; async work runs on the Bukkit async worker pool. This is the only class in
 * the plugin that touches the {@link BukkitScheduler}.</p>
 *
 * <p>Entity tasks emulate Folia's lifecycle: before every execution the entity is checked, and if it
 * has been removed (or the player has left) the task is cancelled and the {@code retired} callback
 * runs instead.</p>
 */
final class PaperTaskScheduler extends AbstractTaskScheduler {

    private final Server server;
    private final BukkitScheduler bukkitScheduler;

    /**
     * @param plugin the owning plugin
     */
    PaperTaskScheduler(@NotNull Plugin plugin) {
        super(plugin);
        this.server = plugin.getServer();
        this.bukkitScheduler = server.getScheduler();
    }

    @Override
    public @NotNull SchedulerPlatform platform() {
        return SchedulerPlatform.PAPER;
    }

    // ---------------------------------------------------------------- sync core

    private @NotNull TaskHandle syncLater(@NotNull Runnable task, long delayTicks, @NotNull String context) {
        Objects.requireNonNull(task, "task");
        SchedulerTaskHandle handle = newHandle(false);
        if (handle.isCancelled()) {
            return handle;
        }
        Runnable body = once(handle, task, context);
        long delay = clampDelay(delayTicks);
        BukkitTask scheduled = delay == 0L
                ? bukkitScheduler.runTask(plugin, body)
                : bukkitScheduler.runTaskLater(plugin, body, delay);
        handle.bind(scheduled::cancel);
        return handle;
    }

    private @NotNull TaskHandle syncTimer(@NotNull Consumer<TaskHandle> task, long delayTicks, long periodTicks,
                                          @NotNull String context) {
        Objects.requireNonNull(task, "task");
        SchedulerTaskHandle handle = newHandle(true);
        if (handle.isCancelled()) {
            return handle;
        }
        Runnable body = repeating(handle, task, context);
        BukkitTask scheduled = bukkitScheduler.runTaskTimer(plugin, body, clampDelay(delayTicks),
                clampPeriod(periodTicks));
        handle.bind(scheduled::cancel);
        return handle;
    }

    // ---------------------------------------------------------------- global

    @Override
    public @NotNull TaskHandle runGlobal(@NotNull Runnable task) {
        return syncLater(task, 0L, "global");
    }

    @Override
    public @NotNull TaskHandle runGlobalLater(@NotNull Runnable task, long delayTicks) {
        return syncLater(task, delayTicks, "global");
    }

    @Override
    public @NotNull TaskHandle runGlobalTimer(@NotNull Consumer<TaskHandle> task, long delayTicks, long periodTicks) {
        return syncTimer(task, delayTicks, periodTicks, "global timer");
    }

    // ---------------------------------------------------------------- region

    @Override
    public @NotNull TaskHandle runAtLocation(@NotNull Location location, @NotNull Runnable task) {
        requireWorld(location);
        return syncLater(task, 0L, "location");
    }

    @Override
    public @NotNull TaskHandle runAtLocationLater(@NotNull Location location, @NotNull Runnable task,
                                                  long delayTicks) {
        requireWorld(location);
        return syncLater(task, delayTicks, "location");
    }

    @Override
    public @NotNull TaskHandle runAtLocationTimer(@NotNull Location location, @NotNull Consumer<TaskHandle> task,
                                                  long delayTicks, long periodTicks) {
        requireWorld(location);
        return syncTimer(task, delayTicks, periodTicks, "location timer");
    }

    @Override
    public @NotNull TaskHandle runAtChunk(@NotNull World world, int chunkX, int chunkZ, @NotNull Runnable task) {
        Objects.requireNonNull(world, "world");
        return syncLater(task, 0L, "chunk");
    }

    @Override
    public @NotNull TaskHandle runAtChunkLater(@NotNull World world, int chunkX, int chunkZ, @NotNull Runnable task,
                                               long delayTicks) {
        Objects.requireNonNull(world, "world");
        return syncLater(task, delayTicks, "chunk");
    }

    @Override
    public @NotNull TaskHandle runAtChunkTimer(@NotNull World world, int chunkX, int chunkZ,
                                               @NotNull Consumer<TaskHandle> task, long delayTicks,
                                               long periodTicks) {
        Objects.requireNonNull(world, "world");
        return syncTimer(task, delayTicks, periodTicks, "chunk timer");
    }

    // ---------------------------------------------------------------- entity

    @Override
    public @NotNull TaskHandle runAtEntity(@NotNull Entity entity, @NotNull Runnable task, @Nullable Runnable retired) {
        return runAtEntityLater(entity, task, retired, 0L);
    }

    @Override
    public @NotNull TaskHandle runAtEntityLater(@NotNull Entity entity, @NotNull Runnable task,
                                                @Nullable Runnable retired, long delayTicks) {
        Objects.requireNonNull(entity, "entity");
        Objects.requireNonNull(task, "task");
        SchedulerTaskHandle handle = newHandle(false);
        if (handle.isCancelled()) {
            return handle;
        }
        String context = "entity " + entity.getUniqueId();
        Runnable onRetired = retiredCallback(handle, retired, context);
        if (!TaskScheduler.isEntitySchedulable(entity)) {
            runGlobal(onRetired);
            return handle;
        }
        Runnable body = once(handle, task, context);
        Runnable guarded = () -> {
            if (TaskScheduler.isEntitySchedulable(entity)) {
                body.run();
            } else {
                onRetired.run();
            }
        };
        long delay = clampDelay(delayTicks);
        BukkitTask scheduled = delay == 0L
                ? bukkitScheduler.runTask(plugin, guarded)
                : bukkitScheduler.runTaskLater(plugin, guarded, delay);
        handle.bind(scheduled::cancel);
        return handle;
    }

    @Override
    public @NotNull TaskHandle runAtEntityTimer(@NotNull Entity entity, @NotNull Consumer<TaskHandle> task,
                                                @Nullable Runnable retired, long delayTicks, long periodTicks) {
        Objects.requireNonNull(entity, "entity");
        Objects.requireNonNull(task, "task");
        SchedulerTaskHandle handle = newHandle(true);
        if (handle.isCancelled()) {
            return handle;
        }
        String context = "entity timer " + entity.getUniqueId();
        Runnable onRetired = retiredCallback(handle, retired, context);
        if (!TaskScheduler.isEntitySchedulable(entity)) {
            runGlobal(onRetired);
            return handle;
        }
        Runnable body = repeating(handle, task, context);
        Runnable guarded = () -> {
            if (TaskScheduler.isEntitySchedulable(entity)) {
                body.run();
            } else {
                onRetired.run();
            }
        };
        BukkitTask scheduled = bukkitScheduler.runTaskTimer(plugin, guarded, clampDelay(delayTicks),
                clampPeriod(periodTicks));
        handle.bind(scheduled::cancel);
        return handle;
    }

    // ---------------------------------------------------------------- async

    @Override
    public @NotNull TaskHandle runAsync(@NotNull Runnable task) {
        return runAsyncLater(task, Duration.ZERO);
    }

    @Override
    public @NotNull TaskHandle runAsyncLater(@NotNull Runnable task, @NotNull Duration delay) {
        Objects.requireNonNull(task, "task");
        Objects.requireNonNull(delay, "delay");
        SchedulerTaskHandle handle = newHandle(false);
        if (handle.isCancelled()) {
            return handle;
        }
        Runnable body = once(handle, task, "async");
        long ticks = toTicksCeil(delay);
        BukkitTask scheduled = ticks == 0L
                ? bukkitScheduler.runTaskAsynchronously(plugin, body)
                : bukkitScheduler.runTaskLaterAsynchronously(plugin, body, ticks);
        handle.bind(scheduled::cancel);
        return handle;
    }

    @Override
    public @NotNull TaskHandle runAsyncTimer(@NotNull Consumer<TaskHandle> task, @NotNull Duration delay,
                                             @NotNull Duration period) {
        Objects.requireNonNull(task, "task");
        Objects.requireNonNull(delay, "delay");
        requirePositive(period);
        SchedulerTaskHandle handle = newHandle(true);
        if (handle.isCancelled()) {
            return handle;
        }
        Runnable body = repeating(handle, task, "async timer");
        BukkitTask scheduled = bukkitScheduler.runTaskTimerAsynchronously(plugin, body, toTicksCeil(delay),
                Math.max(1L, toTicksCeil(period)));
        handle.bind(scheduled::cancel);
        return handle;
    }

    // ---------------------------------------------------------------- ownership

    @Override
    public boolean isGlobalTickThread() {
        return server.isPrimaryThread();
    }

    @Override
    public boolean isOwnedByCurrentRegion(@NotNull Location location) {
        requireWorld(location);
        return server.isPrimaryThread();
    }

    @Override
    public boolean isOwnedByCurrentRegion(@NotNull World world, int chunkX, int chunkZ) {
        Objects.requireNonNull(world, "world");
        return server.isPrimaryThread();
    }

    @Override
    public boolean isOwnedByCurrentRegion(@NotNull Entity entity) {
        Objects.requireNonNull(entity, "entity");
        return server.isPrimaryThread();
    }

    // ---------------------------------------------------------------- lifecycle

    @Override
    protected void cancelPlatformTasks() {
        bukkitScheduler.cancelTasks(plugin);
    }
}

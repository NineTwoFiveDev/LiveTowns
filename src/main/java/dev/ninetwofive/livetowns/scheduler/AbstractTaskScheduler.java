package dev.ninetwofive.livetowns.scheduler;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Consumer;
import java.util.logging.Level;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.plugin.Plugin;
import org.jetbrains.annotations.NotNull;

/**
 * Shared bookkeeping for the platform schedulers: handle creation and tracking, exception
 * isolation, argument validation and shutdown handling.
 */
public abstract class AbstractTaskScheduler implements TaskScheduler {

    /** Milliseconds per server tick at the nominal 20 TPS. */
    protected static final long MILLIS_PER_TICK = 50L;

    /** Owning plugin. */
    protected final Plugin plugin;

    private final Set<SchedulerTaskHandle> activeHandles = ConcurrentHashMap.newKeySet();
    private volatile boolean shutdown;

    /**
     * @param plugin the owning plugin
     */
    protected AbstractTaskScheduler(@NotNull Plugin plugin) {
        this.plugin = Objects.requireNonNull(plugin, "plugin");
    }

    /**
     * Creates and tracks a new handle.
     *
     * @param repeating whether the task repeats
     * @return the handle; already cancelled if the scheduler is shut down or the plugin is disabling
     *         (both platforms refuse new tasks from a disabled plugin by throwing, which would abort
     *         the rest of {@code onDisable}, including the final save)
     */
    protected final @NotNull SchedulerTaskHandle newHandle(boolean repeating) {
        SchedulerTaskHandle handle = new SchedulerTaskHandle(repeating, activeHandles::remove);
        if (shutdown || !plugin.isEnabled()) {
            handle.cancel();
            return handle;
        }
        activeHandles.add(handle);
        // Close the race with a concurrent shutdown() that iterated the set before the add.
        if (shutdown) {
            handle.cancel();
        }
        return handle;
    }

    /**
     * Wraps a one-shot task so that it honours cancellation, logs exceptions with context and is
     * untracked after running.
     */
    protected final @NotNull Runnable once(@NotNull SchedulerTaskHandle handle, @NotNull Runnable task,
                                           @NotNull String context) {
        return () -> {
            if (!handle.beginExecution()) {
                return;
            }
            try {
                task.run();
            } catch (Throwable throwable) {
                logFailure(context, throwable);
                rethrowIfFatal(throwable);
            } finally {
                handle.complete();
            }
        };
    }

    /**
     * Wraps a repeating task so that it honours cancellation and survives exceptions thrown by a
     * single execution (the timer keeps running; the failure is logged).
     */
    protected final @NotNull Runnable repeating(@NotNull SchedulerTaskHandle handle,
                                                @NotNull Consumer<TaskHandle> task, @NotNull String context) {
        return () -> {
            if (!handle.beginExecution()) {
                return;
            }
            try {
                task.accept(handle);
            } catch (Throwable throwable) {
                logFailure(context, throwable);
                rethrowIfFatal(throwable);
            }
        };
    }

    /**
     * Wraps an optional retired callback with the same exception isolation as task bodies. The
     * callback is skipped if the task was cancelled (by the caller or by shutdown) before the entity
     * was removed; otherwise the handle is cancelled (and untracked) and the callback runs.
     */
    protected final @NotNull Runnable retiredCallback(@NotNull SchedulerTaskHandle handle, Runnable retired,
                                                      @NotNull String context) {
        return () -> {
            if (handle.isCancelled()) {
                return;
            }
            handle.cancel();
            if (retired == null) {
                return;
            }
            try {
                retired.run();
            } catch (Throwable throwable) {
                logFailure(context + " (retired callback)", throwable);
                rethrowIfFatal(throwable);
            }
        };
    }

    /**
     * Returns an already-cancelled, untracked handle; used when a submission is rejected.
     */
    protected final @NotNull TaskHandle rejected(boolean repeating) {
        SchedulerTaskHandle handle = new SchedulerTaskHandle(repeating, ignored -> { });
        handle.cancel();
        return handle;
    }

    /**
     * @param location the location to check
     * @return the location's world
     * @throws IllegalArgumentException if the location has no world
     */
    protected static @NotNull World requireWorld(@NotNull Location location) {
        Objects.requireNonNull(location, "location");
        World world = location.getWorld();
        if (world == null) {
            throw new IllegalArgumentException("Location has no world: " + location);
        }
        return world;
    }

    /**
     * Clamps a delay for a "later" method; {@code 0} means "run on the next opportunity".
     */
    protected static long clampDelay(long delayTicks) {
        return Math.max(0L, delayTicks);
    }

    /**
     * Clamps a timer period to at least one tick.
     */
    protected static long clampPeriod(long periodTicks) {
        return Math.max(1L, periodTicks);
    }

    /**
     * Converts a wall-clock duration to whole server ticks, rounding up so a task never runs early.
     */
    protected static long toTicksCeil(@NotNull Duration duration) {
        long millis = Math.max(0L, duration.toMillis());
        return (millis + MILLIS_PER_TICK - 1) / MILLIS_PER_TICK;
    }

    /**
     * Validates a fixed-rate async period.
     */
    protected static void requirePositive(@NotNull Duration period) {
        Objects.requireNonNull(period, "period");
        if (period.isZero() || period.isNegative()) {
            throw new IllegalArgumentException("Timer period must be positive: " + period);
        }
    }

    @Override
    public int activeTaskCount() {
        return activeHandles.size();
    }

    @Override
    public void cancelAll() {
        List<SchedulerTaskHandle> snapshot = new ArrayList<>(activeHandles);
        for (SchedulerTaskHandle handle : snapshot) {
            handle.cancel();
        }
        cancelPlatformTasks();
    }

    @Override
    public void shutdown() {
        shutdown = true;
        cancelAll();
    }

    @Override
    public boolean isShutdown() {
        return shutdown;
    }

    /**
     * Cancels any remaining platform-level tasks owned by the plugin that are not tracked by a
     * handle.
     */
    protected abstract void cancelPlatformTasks();

    private void logFailure(String context, Throwable throwable) {
        plugin.getLogger().log(Level.SEVERE, "Uncaught exception in scheduled task [" + context + "]", throwable);
    }

    private static void rethrowIfFatal(Throwable throwable) {
        if (throwable instanceof VirtualMachineError error) {
            throw error;
        }
    }
}

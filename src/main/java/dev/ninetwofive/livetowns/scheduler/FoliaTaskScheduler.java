package dev.ninetwofive.livetowns.scheduler;

import io.papermc.paper.threadedregions.scheduler.AsyncScheduler;
import io.papermc.paper.threadedregions.scheduler.GlobalRegionScheduler;
import io.papermc.paper.threadedregions.scheduler.RegionScheduler;
import io.papermc.paper.threadedregions.scheduler.ScheduledTask;
import java.time.Duration;
import java.util.Objects;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;
import org.bukkit.Location;
import org.bukkit.Server;
import org.bukkit.World;
import org.bukkit.entity.Entity;
import org.bukkit.plugin.Plugin;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

/**
 * {@link TaskScheduler} backed by Folia's regionised
 * schedulers: {@link GlobalRegionScheduler}, {@link RegionScheduler}, the per-entity
 * {@link io.papermc.paper.threadedregions.scheduler.EntityScheduler} and {@link AsyncScheduler}.
 *
 * <p>Folia requires delays of at least one tick for delayed and fixed-rate region tasks; this
 * class maps a requested delay of {@code 0} to an immediate {@code run(...)} call and clamps timer
 * delays to one tick.</p>
 */
final class FoliaTaskScheduler extends AbstractTaskScheduler {

    private final Server server;
    private final GlobalRegionScheduler globalScheduler;
    private final RegionScheduler regionScheduler;
    private final AsyncScheduler asyncScheduler;

    /**
     * @param plugin the owning plugin
     */
    FoliaTaskScheduler(@NotNull Plugin plugin) {
        super(plugin);
        this.server = plugin.getServer();
        this.globalScheduler = server.getGlobalRegionScheduler();
        this.regionScheduler = server.getRegionScheduler();
        this.asyncScheduler = server.getAsyncScheduler();
    }

    @Override
    public @NotNull SchedulerPlatform platform() {
        return SchedulerPlatform.FOLIA;
    }

    // ---------------------------------------------------------------- global

    @Override
    public @NotNull TaskHandle runGlobal(@NotNull Runnable task) {
        return runGlobalLater(task, 0L);
    }

    @Override
    public @NotNull TaskHandle runGlobalLater(@NotNull Runnable task, long delayTicks) {
        Objects.requireNonNull(task, "task");
        var handle = newHandle(false);
        if (handle.isCancelled()) {
            return handle;
        }
        Runnable body = once(handle, task, "global");
        long delay = clampDelay(delayTicks);
        bindTo(handle, (delay == 0L
                ? globalScheduler.run(plugin, ignored -> body.run())
                : globalScheduler.runDelayed(plugin, ignored -> body.run(), delay)));
        return handle;
    }

    @Override
    public @NotNull TaskHandle runGlobalTimer(@NotNull Consumer<TaskHandle> task, long delayTicks, long periodTicks) {
        Objects.requireNonNull(task, "task");
        var handle = newHandle(true);
        if (handle.isCancelled()) {
            return handle;
        }
        Runnable body = repeating(handle, task, "global timer");
        bindTo(handle, (globalScheduler.runAtFixedRate(plugin, ignored -> body.run(),
                Math.max(1L, delayTicks), clampPeriod(periodTicks))));
        return handle;
    }

    // ---------------------------------------------------------------- region

    @Override
    public @NotNull TaskHandle runAtLocation(@NotNull Location location, @NotNull Runnable task) {
        return runAtLocationLater(location, task, 0L);
    }

    @Override
    public @NotNull TaskHandle runAtLocationLater(@NotNull Location location, @NotNull Runnable task,
                                                  long delayTicks) {
        World world = requireWorld(location);
        return runAtChunkLater(world, location.getBlockX() >> 4, location.getBlockZ() >> 4, task, delayTicks);
    }

    @Override
    public @NotNull TaskHandle runAtLocationTimer(@NotNull Location location, @NotNull Consumer<TaskHandle> task,
                                                  long delayTicks, long periodTicks) {
        World world = requireWorld(location);
        return runAtChunkTimer(world, location.getBlockX() >> 4, location.getBlockZ() >> 4, task,
                delayTicks, periodTicks);
    }

    @Override
    public @NotNull TaskHandle runAtChunk(@NotNull World world, int chunkX, int chunkZ, @NotNull Runnable task) {
        return runAtChunkLater(world, chunkX, chunkZ, task, 0L);
    }

    @Override
    public @NotNull TaskHandle runAtChunkLater(@NotNull World world, int chunkX, int chunkZ, @NotNull Runnable task,
                                               long delayTicks) {
        Objects.requireNonNull(world, "world");
        Objects.requireNonNull(task, "task");
        var handle = newHandle(false);
        if (handle.isCancelled()) {
            return handle;
        }
        Runnable body = once(handle, task, "region " + world.getName() + " [" + chunkX + ", " + chunkZ + "]");
        long delay = clampDelay(delayTicks);
        bindTo(handle, (delay == 0L
                ? regionScheduler.run(plugin, world, chunkX, chunkZ, ignored -> body.run())
                : regionScheduler.runDelayed(plugin, world, chunkX, chunkZ, ignored -> body.run(), delay)));
        return handle;
    }

    @Override
    public @NotNull TaskHandle runAtChunkTimer(@NotNull World world, int chunkX, int chunkZ,
                                               @NotNull Consumer<TaskHandle> task, long delayTicks,
                                               long periodTicks) {
        Objects.requireNonNull(world, "world");
        Objects.requireNonNull(task, "task");
        var handle = newHandle(true);
        if (handle.isCancelled()) {
            return handle;
        }
        Runnable body = repeating(handle, task,
                "region timer " + world.getName() + " [" + chunkX + ", " + chunkZ + "]");
        bindTo(handle, (regionScheduler.runAtFixedRate(plugin, world, chunkX, chunkZ, ignored -> body.run(),
                Math.max(1L, delayTicks), clampPeriod(periodTicks))));
        return handle;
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
        var handle = newHandle(false);
        if (handle.isCancelled()) {
            return handle;
        }
        String context = "entity " + entity.getUniqueId();
        Runnable body = once(handle, task, context);
        Runnable onRetired = retiredCallback(handle, retired, context);
        // Folia may still run a queued task in the same tick an entity was removed; never hand a
        // removed entity to the task body.
        Runnable guarded = () -> {
            if (TaskScheduler.isEntitySchedulable(entity)) {
                body.run();
            } else {
                onRetired.run();
            }
        };
        long delay = clampDelay(delayTicks);
        ScheduledTask scheduled = delay == 0L
                ? entity.getScheduler().run(plugin, ignored -> guarded.run(), onRetired)
                : entity.getScheduler().runDelayed(plugin, ignored -> guarded.run(), onRetired, delay);
        bindEntityTask(handle, scheduled, onRetired);
        return handle;
    }

    @Override
    public @NotNull TaskHandle runAtEntityTimer(@NotNull Entity entity, @NotNull Consumer<TaskHandle> task,
                                                @Nullable Runnable retired, long delayTicks, long periodTicks) {
        Objects.requireNonNull(entity, "entity");
        Objects.requireNonNull(task, "task");
        var handle = newHandle(true);
        if (handle.isCancelled()) {
            return handle;
        }
        String context = "entity timer " + entity.getUniqueId();
        Runnable body = repeating(handle, task, context);
        Runnable onRetired = retiredCallback(handle, retired, context);
        // Folia may run a queued execution in the same tick the entity was removed, and drops a
        // repeating task without invoking the retired callback if the entity is removed while the
        // timer's own body runs. Check before and after the body; the callback is idempotent.
        Runnable guarded = () -> {
            if (!TaskScheduler.isEntitySchedulable(entity)) {
                onRetired.run();
                return;
            }
            body.run();
            if (!handle.isCancelled() && !TaskScheduler.isEntitySchedulable(entity)) {
                onRetired.run();
            }
        };
        ScheduledTask scheduled = entity.getScheduler().runAtFixedRate(plugin, ignored -> guarded.run(), onRetired,
                Math.max(1L, delayTicks), clampPeriod(periodTicks));
        bindEntityTask(handle, scheduled, onRetired);
        return handle;
    }

    /**
     * Folia returns {@code null} from the entity scheduler when the entity is already retired and
     * never invokes the retired callback in that case. To keep semantics identical to Paper the
     * callback is dispatched on the global region instead.
     */
    private void bindEntityTask(SchedulerTaskHandle handle, @Nullable ScheduledTask scheduled, Runnable onRetired) {
        if (scheduled != null) {
            bindTo(handle, scheduled);
        } else {
            runGlobal(onRetired);
        }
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
        var handle = newHandle(false);
        if (handle.isCancelled()) {
            return handle;
        }
        Runnable body = once(handle, task, "async");
        long millis = Math.max(0L, delay.toMillis());
        bindTo(handle, (millis == 0L
                ? asyncScheduler.runNow(plugin, ignored -> body.run())
                : asyncScheduler.runDelayed(plugin, ignored -> body.run(), millis, TimeUnit.MILLISECONDS)));
        return handle;
    }

    @Override
    public @NotNull TaskHandle runAsyncTimer(@NotNull Consumer<TaskHandle> task, @NotNull Duration delay,
                                             @NotNull Duration period) {
        Objects.requireNonNull(task, "task");
        Objects.requireNonNull(delay, "delay");
        requirePositive(period);
        var handle = newHandle(true);
        if (handle.isCancelled()) {
            return handle;
        }
        Runnable body = repeating(handle, task, "async timer");
        // Folia's async fixed-rate scheduling requires a strictly positive initial delay.
        long initialMillis = Math.max(1L, delay.toMillis());
        long periodMillis = Math.max(1L, period.toMillis());
        bindTo(handle, (asyncScheduler.runAtFixedRate(plugin, ignored -> body.run(), initialMillis, periodMillis,
                TimeUnit.MILLISECONDS)));
        return handle;
    }

    // ---------------------------------------------------------------- ownership

    @Override
    public boolean isGlobalTickThread() {
        return server.isGlobalTickThread();
    }

    @Override
    public boolean isOwnedByCurrentRegion(@NotNull Location location) {
        requireWorld(location);
        return server.isOwnedByCurrentRegion(location);
    }

    @Override
    public boolean isOwnedByCurrentRegion(@NotNull World world, int chunkX, int chunkZ) {
        Objects.requireNonNull(world, "world");
        return server.isOwnedByCurrentRegion(world, chunkX, chunkZ);
    }

    @Override
    public boolean isOwnedByCurrentRegion(@NotNull Entity entity) {
        Objects.requireNonNull(entity, "entity");
        return server.isOwnedByCurrentRegion(entity);
    }

    // ---------------------------------------------------------------- lifecycle

    @Override
    protected void cancelPlatformTasks() {
        // Region and entity tasks have no bulk-cancel API on Folia; every one of them is tracked by a
        // handle and was cancelled by cancelAll(). Global and async tasks can additionally be swept.
        globalScheduler.cancelTasks(plugin);
        asyncScheduler.cancelTasks(plugin);
    }

    private static void bindTo(SchedulerTaskHandle handle, @Nullable ScheduledTask task) {
        handle.bind(task == null ? null : task::cancel);
    }
}

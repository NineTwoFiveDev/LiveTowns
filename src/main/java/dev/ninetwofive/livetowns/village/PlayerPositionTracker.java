package dev.ninetwofive.livetowns.village;

import dev.ninetwofive.livetowns.scheduler.TaskHandle;
import dev.ninetwofive.livetowns.scheduler.TaskScheduler;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import org.bukkit.Location;
import org.bukkit.Server;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

/**
 * Publishes every online player's block position into a concurrent map once per second, from each
 * player's own entity scheduler.
 *
 * <p>On Folia a player's location may only be read on the thread that owns the player, so global
 * and async systems (village activity, notifications) read these snapshots instead of calling
 * {@link Player#getLocation()} themselves.</p>
 */
public final class PlayerPositionTracker implements Listener {

    /** Refresh interval in ticks. */
    public static final long PERIOD_TICKS = 20L;

    /**
     * Where a player was at the last refresh.
     *
     * @param playerId player
     * @param worldId  world
     * @param x        block X
     * @param y        block Y
     * @param z        block Z
     */
    public record Position(@NotNull UUID playerId, @NotNull UUID worldId, int x, int y, int z) {
    }

    private final TaskScheduler scheduler;
    private final Map<UUID, Position> positions = new ConcurrentHashMap<>();
    private final Map<UUID, TaskHandle> timers = new ConcurrentHashMap<>();
    private final List<PositionListener> listeners = new CopyOnWriteArrayList<>();

    /**
     * Notified on each player's own thread every time that player's position is sampled.
     */
    public interface PositionListener {

        /**
         * @param player   the player (safe to use: this runs on their thread)
         * @param previous the previous sample, or {@code null} right after joining
         * @param current  the new sample
         */
        void sampled(@NotNull Player player, @Nullable Position previous, @NotNull Position current);

        /**
         * The player quit or was removed; their position is no longer tracked.
         *
         * @param playerId the player
         */
        default void untracked(@NotNull UUID playerId) {
        }
    }

    /**
     * Registers a listener. Listeners must be fast: they run on the player's tick thread once per
     * sample.
     *
     * @param listener the listener
     */
    public void addListener(@NotNull PositionListener listener) {
        listeners.add(Objects.requireNonNull(listener, "listener"));
    }

    /**
     * @param scheduler the scheduler
     */
    public PlayerPositionTracker(@NotNull TaskScheduler scheduler) {
        this.scheduler = Objects.requireNonNull(scheduler, "scheduler");
    }

    /**
     * Starts tracking players already online (plugin enable or reload).
     *
     * @param server the server
     */
    public void trackOnline(@NotNull Server server) {
        for (Player player : server.getOnlinePlayers()) {
            track(player);
        }
    }

    /**
     * Stops all tracking.
     */
    public void shutdown() {
        timers.values().forEach(TaskHandle::cancel);
        timers.clear();
        positions.clear();
    }

    /**
     * @param playerId a player
     * @return the player's last sampled position (at most {@link #PERIOD_TICKS} ticks old), if tracked;
     *         safe to call from any thread
     */
    public @NotNull java.util.Optional<Position> position(@NotNull UUID playerId) {
        return java.util.Optional.ofNullable(positions.get(playerId));
    }

    /**
     * @return snapshot of all known positions
     */
    public @NotNull Collection<Position> positions() {
        return List.copyOf(positions.values());
    }

    /**
     * @param worldId a world
     * @return positions of players in that world
     */
    public @NotNull List<Position> inWorld(@NotNull UUID worldId) {
        List<Position> result = new ArrayList<>();
        for (Position position : positions.values()) {
            if (position.worldId().equals(worldId)) {
                result.add(position);
            }
        }
        return result;
    }

    @EventHandler(priority = EventPriority.MONITOR)
    void onJoin(PlayerJoinEvent event) {
        track(event.getPlayer());
    }

    @EventHandler(priority = EventPriority.MONITOR)
    void onQuit(PlayerQuitEvent event) {
        UUID id = event.getPlayer().getUniqueId();
        TaskHandle timer = timers.remove(id);
        if (timer != null) {
            timer.cancel();
        }
        positions.remove(id);
        listeners.forEach(listener -> listener.untracked(id));
    }

    private void track(Player player) {
        UUID id = player.getUniqueId();
        TaskHandle previous = timers.remove(id);
        if (previous != null) {
            previous.cancel();
        }
        TaskHandle handle = scheduler.runAtEntityTimer(player, self -> {
            Location location = player.getLocation();
            Position current = new Position(id, location.getWorld().getUID(), location.getBlockX(),
                    location.getBlockY(), location.getBlockZ());
            Position last = positions.put(id, current);
            RuntimeException failure = null;
            for (PositionListener listener : listeners) {
                try {
                    listener.sampled(player, last, current);
                } catch (RuntimeException exception) {
                    // Keep notifying the others; the scheduler logs the first failure.
                    failure = failure == null ? exception : failure;
                }
            }
            if (failure != null) {
                throw failure;
            }
        }, () -> {
            positions.remove(id);
            timers.remove(id);
            listeners.forEach(listener -> listener.untracked(id));
        }, 1L, PERIOD_TICKS);
        timers.put(id, handle);
    }
}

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
import org.bukkit.Location;
import org.bukkit.Server;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.jetbrains.annotations.NotNull;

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
    }

    private void track(Player player) {
        UUID id = player.getUniqueId();
        TaskHandle previous = timers.remove(id);
        if (previous != null) {
            previous.cancel();
        }
        TaskHandle handle = scheduler.runAtEntityTimer(player, self -> {
            Location location = player.getLocation();
            positions.put(id, new Position(id, location.getWorld().getUID(), location.getBlockX(),
                    location.getBlockY(), location.getBlockZ()));
        }, () -> {
            positions.remove(id);
            timers.remove(id);
        }, 1L, PERIOD_TICKS);
        timers.put(id, handle);
    }
}

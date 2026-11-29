package dev.ninetwofive.livetowns.npc;

import com.destroystokyo.paper.event.player.PlayerPostRespawnEvent;
import dev.ninetwofive.livetowns.config.ConfigManager;
import dev.ninetwofive.livetowns.config.MessageKey;
import dev.ninetwofive.livetowns.config.PluginSettings;
import dev.ninetwofive.livetowns.culture.CultureRegistry;
import dev.ninetwofive.livetowns.domain.village.Village;
import dev.ninetwofive.livetowns.gui.GuiService;
import dev.ninetwofive.livetowns.scheduler.TaskHandle;
import dev.ninetwofive.livetowns.scheduler.TaskScheduler;
import dev.ninetwofive.livetowns.village.VillageManager;
import java.time.Clock;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicReference;
import java.util.logging.Level;
import java.util.logging.Logger;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder;
import org.bukkit.Location;
import org.bukkit.Server;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerChangedWorldEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.jetbrains.annotations.NotNull;

/**
 * Shows every village's villagers to nearby players as packet-only NPCs and turns clicks on them
 * into menus.
 *
 * <p>Threads: layouts are recomputed on an async timer into the {@link NpcDirectory}. Each online
 * player has a timer on its own entity scheduler that diffs what it should see against what it sees
 * ({@link NpcViewer}) and sends packets, so on Folia every player is handled by the region that owns
 * it and nothing touches another region's state. Clicks arrive on the network thread and are handed
 * to the clicking player's thread before anything is checked or opened.
 */
public final class NpcService implements Listener {

    /** How often layouts are recomputed from the villages. */
    public static final Duration REFRESH_PERIOD = Duration.ofSeconds(1);
    /** Clicks closer together than this are one click (the client sends several packets per use). */
    static final long CLICK_COOLDOWN_MS = 300L;
    /** World times between which villagers are at home. */
    static final long NIGHT_START = 13_000L;
    static final long NIGHT_END = 23_000L;

    /** Carries NPC packets to players; implemented with PacketEvents. */
    public interface Transport {

        /**
         * @param player a player
         * @return a sink sending to that player
         */
        @NotNull NpcPacketSink sink(@NotNull Player player);

        /** Stops receiving clicks. */
        void close();
    }

    /** Receives clicks from the transport, on the network thread. */
    public interface ClickHandler {

        /**
         * @param entityId an entity id a player clicked
         * @return whether it belongs to an NPC; the packet should then be dropped, because the
         *         server has no such entity
         */
        boolean isNpc(int entityId);

        /**
         * Called once per right click on an NPC (main hand, not the extra "interact at" packet).
         *
         * @param player   the player
         * @param entityId the NPC's entity id
         */
        void used(@NotNull Player player, int entityId);
    }

    private record ViewerState(@NotNull NpcViewer viewer, @NotNull NpcPacketSink sink, @NotNull TaskHandle timer) {
    }

    private final Server server;
    private final TaskScheduler scheduler;
    private final ConfigManager config;
    private final CultureRegistry cultures;
    private final VillageManager villages;
    private final GuiService guis;
    private final NpcDirectory directory;
    private final Clock clock;
    private final Logger logger;
    private final Map<UUID, ViewerState> viewers = new ConcurrentHashMap<>();
    private final Map<UUID, Long> lastClick = new ConcurrentHashMap<>();
    private volatile Transport transport;
    private volatile TaskHandle refreshTimer;
    private volatile boolean refreshFailureLogged;

    /**
     * @param server    the server
     * @param scheduler the scheduler
     * @param config    configuration
     * @param cultures  cultures
     * @param villages  loaded villages
     * @param guis      menus opened by clicks
     * @param directory NPC layouts
     * @param clock     clock for click cooldowns
     * @param logger    logger
     */
    public NpcService(@NotNull Server server, @NotNull TaskScheduler scheduler, @NotNull ConfigManager config,
                      @NotNull CultureRegistry cultures, @NotNull VillageManager villages, @NotNull GuiService guis,
                      @NotNull NpcDirectory directory, @NotNull Clock clock, @NotNull Logger logger) {
        this.server = Objects.requireNonNull(server, "server");
        this.scheduler = Objects.requireNonNull(scheduler, "scheduler");
        this.config = Objects.requireNonNull(config, "config");
        this.cultures = Objects.requireNonNull(cultures, "cultures");
        this.villages = Objects.requireNonNull(villages, "villages");
        this.guis = Objects.requireNonNull(guis, "guis");
        this.directory = Objects.requireNonNull(directory, "directory");
        this.clock = Objects.requireNonNull(clock, "clock");
        this.logger = Objects.requireNonNull(logger, "logger");
    }

    /**
     * Starts refreshing layouts and showing NPCs to every online player. Register this service as
     * a Bukkit listener as well, so players who join later are handled.
     *
     * @param transport how packets reach players
     */
    public void start(@NotNull Transport transport) {
        this.transport = Objects.requireNonNull(transport, "transport");
        refreshNow();
        refreshTimer = scheduler.runAsyncTimer(handle -> refreshNow(), REFRESH_PERIOD, REFRESH_PERIOD);
        for (Player player : server.getOnlinePlayers()) {
            watch(player);
        }
    }

    /**
     * Applies reloaded settings and cultures: blueprints may have changed, and so may the update
     * interval.
     */
    public void reload() {
        if (transport == null) {
            return;
        }
        directory.invalidateSpots();
        refreshNow();
        for (Player player : server.getOnlinePlayers()) {
            watch(player);
        }
    }

    /**
     * Stops every timer and removes the NPCs from clients. On Folia nothing can be scheduled while
     * the plugin disables and every player is already gone, so only the timers are stopped.
     */
    public void shutdown() {
        TaskHandle timer = refreshTimer;
        if (timer != null) {
            timer.cancel();
            refreshTimer = null;
        }
        Transport current = transport;
        transport = null;
        if (current != null) {
            try {
                current.close();
            } catch (RuntimeException exception) {
                logger.log(Level.WARNING, "Could not unregister the NPC click listener", exception);
            }
        }
        for (ViewerState state : viewers.values()) {
            state.timer().cancel();
            if (!scheduler.isFolia()) {
                try {
                    state.viewer().hideAll(state.sink());
                } catch (RuntimeException exception) {
                    // The player may be disconnecting; the client drops the NPCs with the connection.
                }
            }
        }
        viewers.clear();
        lastClick.clear();
        directory.clear();
    }

    /**
     * @return the NPC layouts
     */
    public @NotNull NpcDirectory directory() {
        return directory;
    }

    /**
     * @return the click handler to give the transport
     */
    public @NotNull ClickHandler clickHandler() {
        return new ClickHandler() {
            @Override
            public boolean isNpc(int entityId) {
                return directory.byEntityId(entityId) != null;
            }

            @Override
            public void used(@NotNull Player player, int entityId) {
                clicked(player, entityId);
            }
        };
    }

    /**
     * @param player a player
     * @return the ids of the NPCs the player currently sees; empty if none or not watched
     */
    public int @NotNull [] visibleTo(@NotNull Player player) {
        ViewerState state = viewers.get(player.getUniqueId());
        return state == null ? new int[0] : state.viewer().shownIds();
    }

    // ------------------------------------------------------------------ events

    @EventHandler(priority = EventPriority.MONITOR)
    void onJoin(PlayerJoinEvent event) {
        watch(event.getPlayer());
    }

    @EventHandler(priority = EventPriority.MONITOR)
    void onQuit(PlayerQuitEvent event) {
        UUID id = event.getPlayer().getUniqueId();
        ViewerState state = viewers.remove(id);
        if (state != null) {
            state.timer().cancel();
        }
        lastClick.remove(id);
    }

    @EventHandler(priority = EventPriority.MONITOR)
    void onRespawn(PlayerPostRespawnEvent event) {
        cleared(event.getPlayer());
    }

    @EventHandler(priority = EventPriority.MONITOR)
    void onWorldChange(PlayerChangedWorldEvent event) {
        cleared(event.getPlayer());
    }

    // ------------------------------------------------------------------ internals

    private void refreshNow() {
        try {
            directory.refresh(villages.all(), cultures::get);
            refreshFailureLogged = false;
        } catch (RuntimeException exception) {
            if (!refreshFailureLogged) {
                refreshFailureLogged = true;
                logger.log(Level.SEVERE, "Could not update villager NPCs", exception);
            }
        }
    }

    private void cleared(Player player) {
        ViewerState state = viewers.get(player.getUniqueId());
        if (state != null) {
            state.viewer().clientCleared();
        }
    }

    /** Starts, or restarts with the current interval, the given player's viewer timer. */
    private void watch(Player player) {
        Transport current = transport;
        if (current == null) {
            return;
        }
        UUID id = player.getUniqueId();
        ViewerState previous = viewers.get(id);
        if (previous != null) {
            previous.timer().cancel();
        }
        // A restarted timer keeps the old viewer: its NPCs are still on the client.
        NpcViewer viewer = previous != null ? previous.viewer() : new NpcViewer();
        NpcPacketSink sink = current.sink(player);
        AtomicReference<ViewerState> self = new AtomicReference<>();
        long period = config.settings().npcs().updateIntervalTicks();
        TaskHandle timer = scheduler.runAtEntityTimer(player, handle -> tick(player, viewer, sink), () -> {
            ViewerState state = self.get();
            if (state != null) {
                viewers.remove(id, state);
            }
        }, 1L, period);
        ViewerState state = new ViewerState(viewer, sink, timer);
        self.set(state);
        viewers.put(id, state);
    }

    private void tick(Player player, NpcViewer viewer, NpcPacketSink sink) {
        if (!player.isOnline()) {
            return;
        }
        PluginSettings settings = config.settings();
        PluginSettings.Npcs npcs = settings.npcs();
        if (!npcs.enabled()) {
            viewer.hideAll(sink);
            return;
        }
        Location location = player.getLocation();
        UUID worldId = location.getWorld().getUID();
        long time = location.getWorld().getTime() % 24_000L;
        boolean night = time >= NIGHT_START && time < NIGHT_END;
        NpcViewer.Observer observer = new NpcViewer.Observer(worldId, location.getX(), location.getY(),
                location.getZ(), player.getEyeLocation().getY(), night);
        int searchRadius = npcs.renderDistance() + settings.villages().maxRadius();
        List<VillageNpc> candidates = new ArrayList<>();
        for (Village village : villages.nearby(worldId, location.getBlockX(), location.getBlockZ(), searchRadius)) {
            candidates.addAll(directory.npcs(village.id()));
        }
        viewer.update(observer, candidates, npcs, sink);
    }

    private void clicked(Player player, int entityId) {
        if (directory.byEntityId(entityId) == null) {
            return;
        }
        long now = clock.millis();
        Long previous = lastClick.put(player.getUniqueId(), now);
        if (previous != null && now - previous < CLICK_COOLDOWN_MS) {
            return;
        }
        scheduler.executeAtEntity(player, () -> use(player, entityId), null);
    }

    /** Runs on the player's thread. */
    private void use(Player player, int entityId) {
        ViewerState state = viewers.get(player.getUniqueId());
        if (state == null || !player.isOnline()) {
            return;
        }
        NpcViewer.Shown shown = state.viewer().shown(entityId);
        if (shown == null) {
            return;
        }
        Location location = player.getLocation();
        if (!location.getWorld().getUID().equals(shown.npc().worldId())) {
            return;
        }
        int reach = config.settings().npcs().interactDistance();
        if (shown.spot().distanceSquared(location.getX(), location.getY(), location.getZ()) > (double) reach * reach) {
            return;
        }
        Village village = villages.byId(shown.npc().villageId()).orElse(null);
        if (village == null) {
            return;
        }
        if (player.isSneaking()) {
            guis.openInfo(player, village);
        } else {
            guis.openTrade(player, village);
        }
    }

    /**
     * Renders an NPC's name tag.
     *
     * @param npc an NPC
     * @return its name, as configured in messages.yml
     */
    public @NotNull Component name(@NotNull VillageNpc npc) {
        String villageName = villages.byId(npc.villageId()).map(Village::name).orElse("");
        return config.messages().render(MessageKey.NPC_NAME,
                Placeholder.unparsed("name", npc.name()),
                Placeholder.parsed("role", npc.roleName()),
                Placeholder.unparsed("village", villageName));
    }

    /**
     * @return whether name tags are shown at all times
     */
    public boolean alwaysShowNames() {
        return config.settings().npcs().alwaysShowNames();
    }
}

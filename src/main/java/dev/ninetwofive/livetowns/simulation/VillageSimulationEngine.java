package dev.ninetwofive.livetowns.simulation;

import dev.ninetwofive.livetowns.config.ConfigManager;
import dev.ninetwofive.livetowns.config.PluginSettings;
import dev.ninetwofive.livetowns.construction.ConstructionManager;
import dev.ninetwofive.livetowns.culture.CultureRegistry;
import dev.ninetwofive.livetowns.domain.culture.Culture;
import dev.ninetwofive.livetowns.domain.village.Village;
import dev.ninetwofive.livetowns.domain.village.VillageActivity;
import dev.ninetwofive.livetowns.scheduler.TaskHandle;
import dev.ninetwofive.livetowns.scheduler.TaskScheduler;
import dev.ninetwofive.livetowns.village.PlayerPositionTracker;
import dev.ninetwofive.livetowns.village.VillageManager;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.logging.Level;
import java.util.logging.Logger;
import org.jetbrains.annotations.NotNull;

/**
 * Drives every village over time, entirely off the tick threads.
 *
 * <ul>
 *   <li><b>Activity</b> (every second): a village is live while any player is within
 *       {@code simulation.active-radius-chunks} of its edge. Becoming live first catches the village
 *       up to the present, then starts its in-world builder; becoming idle stops the builder. A
 *       short grace period stops villages flickering when a player walks along the edge.</li>
 *   <li><b>Live economy</b> (every {@code active-tick-interval-ticks}): production and growth for
 *       live villages; construction is done by the builder.</li>
 *   <li><b>Idle economy</b> (every {@code idle-interval-seconds}): production, growth, planning and
 *       construction labour for idle villages, purely in memory. No chunk is ever loaded.</li>
 * </ul>
 * <p>All three loops run on the async scheduler and read player positions from
 * {@link PlayerPositionTracker} snapshots, so they are safe on Folia.</p>
 */
public final class VillageSimulationEngine {

    /** How long a live village stays live after the last player left its range. */
    public static final Duration LIVE_GRACE = Duration.ofSeconds(10);

    private final TaskScheduler scheduler;
    private final ConfigManager config;
    private final CultureRegistry cultures;
    private final VillageManager villages;
    private final VillageSimulation simulation;
    private final ConstructionManager construction;
    private final PlayerPositionTracker players;
    private final Clock clock;
    private final Logger logger;
    private final Map<UUID, Instant> lastSeen = new ConcurrentHashMap<>();
    private final List<TaskHandle> timers = new ArrayList<>();

    /**
     * @param scheduler    the scheduler
     * @param config       configuration
     * @param cultures     culture registry
     * @param villages     village manager
     * @param simulation   the simulation maths
     * @param construction the in-world builder
     * @param players      player position snapshots
     * @param clock        time source
     * @param logger       plugin logger
     */
    public VillageSimulationEngine(@NotNull TaskScheduler scheduler, @NotNull ConfigManager config,
                                   @NotNull CultureRegistry cultures, @NotNull VillageManager villages,
                                   @NotNull VillageSimulation simulation, @NotNull ConstructionManager construction,
                                   @NotNull PlayerPositionTracker players, @NotNull Clock clock,
                                   @NotNull Logger logger) {
        this.scheduler = Objects.requireNonNull(scheduler, "scheduler");
        this.config = Objects.requireNonNull(config, "config");
        this.cultures = Objects.requireNonNull(cultures, "cultures");
        this.villages = Objects.requireNonNull(villages, "villages");
        this.simulation = Objects.requireNonNull(simulation, "simulation");
        this.construction = Objects.requireNonNull(construction, "construction");
        this.players = Objects.requireNonNull(players, "players");
        this.clock = Objects.requireNonNull(clock, "clock");
        this.logger = Objects.requireNonNull(logger, "logger");
    }

    /**
     * Starts the three loops with the current settings.
     */
    public synchronized void start() {
        stopTimers();
        PluginSettings.Simulation rules = config.settings().simulation();
        timers.add(scheduler.runAsyncTimer(self -> guarded("activity", this::updateActivity),
                Duration.ofSeconds(1), Duration.ofSeconds(1)));
        Duration live = Duration.ofMillis(rules.activeTickIntervalTicks() * 50L);
        timers.add(scheduler.runAsyncTimer(self -> guarded("live economy", () -> tick(VillageActivity.LIVE)),
                live, live));
        timers.add(scheduler.runAsyncTimer(self -> guarded("idle economy", () -> tick(VillageActivity.IDLE)),
                rules.idleInterval(), rules.idleInterval()));
    }

    /**
     * Stops the loops, brings every village up to date and marks all villages idle.
     */
    public synchronized void stop() {
        stopTimers();
        construction.stopAll();
        Instant now = clock.instant();
        for (Village village : villages.all()) {
            advance(village, now, village.activity());
            village.setActivity(VillageActivity.IDLE);
        }
        lastSeen.clear();
    }

    /**
     * Restarts the loops after a reload (intervals may have changed).
     */
    public synchronized void reload() {
        start();
        construction.reload();
    }

    /**
     * Advances one village to the present right now, on the calling thread. Used by admin commands
     * and before saving.
     *
     * @param village the village
     * @return what happened
     */
    public @NotNull SimulationReport catchUp(@NotNull Village village) {
        return advance(village, clock.instant(), village.activity());
    }

    // ------------------------------------------------------------------ loops

    private void updateActivity() {
        PluginSettings settings = config.settings();
        int rangeBlocks = settings.simulation().activeRadiusChunks() * 16;
        Instant now = clock.instant();
        for (Village village : villages.all()) {
            boolean nearby = false;
            int reach = rangeBlocks + village.bounds().radius();
            long reachSq = (long) reach * reach;
            for (PlayerPositionTracker.Position position : players.inWorld(village.bounds().worldId())) {
                long dx = (long) position.x() - village.bounds().center().x();
                long dz = (long) position.z() - village.bounds().center().z();
                if (dx * dx + dz * dz <= reachSq) {
                    nearby = true;
                    break;
                }
            }
            if (nearby) {
                lastSeen.put(village.id(), now);
                if (village.activity() == VillageActivity.IDLE) {
                    // Catch up everything that happened while nobody watched, then go live.
                    advance(village, now, VillageActivity.IDLE);
                    village.setActivity(VillageActivity.LIVE);
                    construction.start(village);
                    debug(village.name() + " is now live");
                }
            } else if (village.activity() == VillageActivity.LIVE) {
                Instant seen = lastSeen.getOrDefault(village.id(), Instant.MIN);
                if (Duration.between(seen, now).compareTo(LIVE_GRACE) >= 0) {
                    advance(village, now, VillageActivity.LIVE);
                    construction.stop(village.id());
                    village.setActivity(VillageActivity.IDLE);
                    lastSeen.remove(village.id());
                    debug(village.name() + " is now idle");
                }
            }
        }
        lastSeen.keySet().removeIf(id -> villages.byId(id).isEmpty());
    }

    private void tick(VillageActivity activity) {
        Instant now = clock.instant();
        for (Village village : villages.all()) {
            if (village.activity() == activity) {
                advance(village, now, activity);
            }
        }
    }

    private SimulationReport advance(Village village, Instant now, VillageActivity activity) {
        Optional<Culture> culture = cultures.get(village.cultureId());
        if (culture.isEmpty()) {
            return SimulationReport.EMPTY;
        }
        VillageSimulation.Mode mode = activity == VillageActivity.LIVE
                ? VillageSimulation.Mode.LIVE
                : VillageSimulation.Mode.IDLE;
        SimulationReport report = simulation.advance(village, culture.get(), config.settings(), now, mode,
                radius -> villages.canResize(village, radius),
                radius -> villages.resize(village, radius, false).isEmpty());
        if (!report.isEmpty() && config.settings().general().debug()) {
            debug(village.name() + " (" + mode + ") simulated " + report.simulated().toSeconds() + "s"
                    + (report.skipped().isZero() ? "" : " (skipped " + report.skipped().toHours() + "h)")
                    + ": +" + report.produced() + " -" + report.consumed() + ", " + report.blocksSimulated()
                    + " blocks, " + report.newVillagers().size() + " new villagers, " + report.tasksStarted().size()
                    + " projects started");
        }
        return report;
    }

    private void guarded(String loop, Runnable body) {
        try {
            body.run();
        } catch (RuntimeException exception) {
            logger.log(Level.SEVERE, "Village " + loop + " loop failed; it will retry next run", exception);
        }
    }

    private void debug(String message) {
        if (config.settings().general().debug()) {
            logger.info(message);
        }
    }

    private void stopTimers() {
        timers.forEach(TaskHandle::cancel);
        timers.clear();
    }
}

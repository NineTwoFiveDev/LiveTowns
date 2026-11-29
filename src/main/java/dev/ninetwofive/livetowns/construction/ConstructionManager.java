package dev.ninetwofive.livetowns.construction;

import dev.ninetwofive.livetowns.config.ConfigManager;
import dev.ninetwofive.livetowns.config.MessageKey;
import dev.ninetwofive.livetowns.config.PluginSettings;
import dev.ninetwofive.livetowns.culture.BukkitBlockDataResolver;
import dev.ninetwofive.livetowns.culture.CultureRegistry;
import dev.ninetwofive.livetowns.domain.BlockPos;
import dev.ninetwofive.livetowns.domain.culture.BlueprintBlock;
import dev.ninetwofive.livetowns.domain.culture.BuildingBlueprint;
import dev.ninetwofive.livetowns.domain.culture.Culture;
import dev.ninetwofive.livetowns.domain.village.ConstructionState;
import dev.ninetwofive.livetowns.domain.village.ConstructionTask;
import dev.ninetwofive.livetowns.domain.village.PlacedBuilding;
import dev.ninetwofive.livetowns.domain.village.Village;
import dev.ninetwofive.livetowns.domain.village.VillageActivity;
import dev.ninetwofive.livetowns.scheduler.TaskHandle;
import dev.ninetwofive.livetowns.scheduler.TaskScheduler;
import dev.ninetwofive.livetowns.simulation.VillageSimulation;
import dev.ninetwofive.livetowns.village.PlayerPositionTracker;
import dev.ninetwofive.livetowns.village.VillageManager;
import java.time.Clock;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.logging.Logger;
import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder;
import net.kyori.adventure.text.minimessage.tag.resolver.TagResolver;
import org.bukkit.HeightMap;
import org.bukkit.Location;
import org.bukkit.Particle;
import org.bukkit.Server;
import org.bukkit.SoundCategory;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.data.BlockData;
import org.bukkit.block.structure.StructureRotation;
import org.bukkit.entity.Player;
import org.jetbrains.annotations.NotNull;

/**
 * Builds villages block by block while players are nearby.
 *
 * <p>Each live village gets one repeating task on the region that owns its centre. Every cycle it:</p>
 * <ol>
 *   <li>pauses if the server (Paper) or this region (Folia) is overloaded;</li>
 *   <li>plans the next project if the queue is empty, using real ground height;</li>
 *   <li>places blocks the background simulation already paid for ("reconciling"), at the fast
 *       reconcile rate;</li>
 *   <li>performs and pays for new labour at the configured build speed, then places it.</li>
 * </ol>
 * <p>Every placement draws from a shared {@link BlockBudget} (per village, per region thread and
 * server-wide caps). A block is only placed if its chunk is loaded and owned by the current region:
 * construction never loads chunks and never touches another region's blocks. Blocks are placed
 * without physics so half-built structures never drop items or trigger block updates.</p>
 */
public final class ConstructionManager {

    /** Weight of the newest sample in the exponential moving average of measured tick time. */
    private static final double LAG_EMA_WEIGHT = 0.2;

    /** Lowest lag threshold usable on Folia, where lag is measured from the region's tick interval. */
    private static final double FOLIA_MIN_THRESHOLD_MS = 55.0D;

    private final Server server;
    private final Logger logger;
    private final TaskScheduler scheduler;
    private final ConfigManager config;
    private final CultureRegistry cultures;
    private final VillageManager villages;
    private final VillageSimulation simulation;
    private final BukkitBlockDataResolver blocks;
    private final PlayerPositionTracker players;
    private final Clock clock;
    private final Map<UUID, Builder> builders = new ConcurrentHashMap<>();
    private volatile BlockBudget budget;

    /**
     * Per-village builder state, only touched from the builder's own region thread.
     */
    private static final class Builder {
        private final UUID villageId;
        private volatile TaskHandle handle;
        private double labourCredit;
        private long lastRunNanos;
        private double averageMspt;
        private boolean pausedForLag;

        private Builder(UUID villageId) {
            this.villageId = villageId;
        }
    }

    /**
     * @param server     the server
     * @param scheduler  the scheduler
     * @param config     configuration
     * @param cultures   culture registry
     * @param villages   village manager
     * @param simulation village simulation (labour payment and planning)
     * @param blocks     block data parser
     * @param players    player position snapshots for notifications
     * @param clock      time source
     * @param logger     plugin logger
     */
    public ConstructionManager(@NotNull Server server, @NotNull TaskScheduler scheduler, @NotNull ConfigManager config,
                               @NotNull CultureRegistry cultures, @NotNull VillageManager villages,
                               @NotNull VillageSimulation simulation, @NotNull BukkitBlockDataResolver blocks,
                               @NotNull PlayerPositionTracker players, @NotNull Clock clock,
                               @NotNull Logger logger) {
        this.server = Objects.requireNonNull(server, "server");
        this.logger = Objects.requireNonNull(logger, "logger");
        this.scheduler = Objects.requireNonNull(scheduler, "scheduler");
        this.config = Objects.requireNonNull(config, "config");
        this.cultures = Objects.requireNonNull(cultures, "cultures");
        this.villages = Objects.requireNonNull(villages, "villages");
        this.simulation = Objects.requireNonNull(simulation, "simulation");
        this.blocks = Objects.requireNonNull(blocks, "blocks");
        this.players = Objects.requireNonNull(players, "players");
        this.clock = Objects.requireNonNull(clock, "clock");
        this.budget = BlockBudget.perCycle(config.settings().construction().intervalTicks());
    }

    /**
     * Starts the builder for a village that just became live. Does nothing if one is running.
     *
     * @param village the village
     */
    public void start(@NotNull Village village) {
        Builder builder = new Builder(village.id());
        if (builders.putIfAbsent(village.id(), builder) != null) {
            return;
        }
        World world = server.getWorld(village.bounds().worldId());
        if (world == null) {
            builders.remove(village.id());
            return;
        }
        BlockPos center = village.bounds().center();
        int interval = config.settings().construction().intervalTicks();
        builder.handle = scheduler.runAtLocationTimer(new Location(world, center.x(), center.y(), center.z()),
                self -> cycle(builder, world), interval, interval);
    }

    /**
     * Stops a village's builder (it became idle or was removed).
     *
     * @param villageId the village
     */
    public void stop(@NotNull UUID villageId) {
        Builder builder = builders.remove(villageId);
        if (builder != null && builder.handle != null) {
            builder.handle.cancel();
        }
    }

    /**
     * Stops every builder.
     */
    public void stopAll() {
        for (UUID id : builders.keySet()) {
            stop(id);
        }
    }

    /**
     * Applies new settings after a reload: running builders restart with the new interval.
     */
    public void reload() {
        budget = BlockBudget.perCycle(config.settings().construction().intervalTicks());
        for (UUID id : builders.keySet()) {
            stop(id);
            villages.byId(id).filter(v -> v.activity() == VillageActivity.LIVE).ifPresent(this::start);
        }
    }

    /**
     * @return number of running builders
     */
    public int activeBuilders() {
        return builders.size();
    }

    // ------------------------------------------------------------------ cycle

    private void cycle(Builder builder, World world) {
        PluginSettings settings = config.settings();
        PluginSettings.Construction rules = settings.construction();
        Optional<Village> found = villages.byId(builder.villageId);
        if (found.isEmpty() || found.get().activity() != VillageActivity.LIVE) {
            stop(builder.villageId);
            return;
        }
        Village village = found.get();
        if (!rules.enabled() || village.constructionPaused()) {
            return;
        }
        Optional<Culture> culture = cultures.get(village.cultureId());
        if (culture.isEmpty()) {
            return;
        }
        if (overloaded(builder, rules, village)) {
            return;
        }

        Optional<ConstructionTask> next = village.nextToPlace();
        if (next.isEmpty()) {
            planLive(village, culture.get(), settings, world);
            return;
        }
        ConstructionTask task = next.get();
        Optional<BuildingBlueprint> blueprint = culture.get().building(task.blueprintId());
        if (blueprint.isEmpty()) {
            village.cancelTask(task.id());
            return;
        }
        if (task.state() == ConstructionState.PAUSED) {
            return;
        }

        // Labour credit at the configured pace, capped so a long pause doesn't burst.
        double perCycle = rules.buildSpeedPerMinute() * rules.intervalTicks() / 1200.0D;
        builder.labourCredit = Math.min(builder.labourCredit + perCycle, Math.max(perCycle, rules.blocksPerVillage()));

        int reconcileWanted = Math.min(task.pendingPlacements(), rules.reconcileBlocksPerTick() * rules.intervalTicks());
        int labourWanted = Math.min((int) builder.labourCredit,
                Math.min(rules.blocksPerVillage(), task.totalBlocks() - task.simulatedProgress()));
        int granted = budget.acquire(reconcileWanted + labourWanted, rules.maxBlocksPerServer(),
                rules.maxBlocksPerRegion());
        if (granted == 0) {
            return;
        }
        boolean starting = task.placedProgress() == 0;

        int reconcile = Math.min(granted, reconcileWanted);
        int placed = place(world, village, task, blueprint.get(), reconcile, rules.effects());

        int labour = Math.min(granted - reconcile, labourWanted);
        if (placed == reconcile && labour > 0) {
            int paid = VillageSimulation.payAndAdvance(village, blueprint.get(), task, labour,
                    rules.requireResources(), null);
            builder.labourCredit -= paid;
            placed += place(world, village, task, blueprint.get(), paid, rules.effects());
        }
        budget.release(granted - placed);

        if (starting && task.placedProgress() > 0) {
            notifyVillage(village, MessageKey.CONSTRUCTION_STARTED, blueprint.get());
        }
        if (task.isFullyPlaced()) {
            complete(village, culture.get(), task, blueprint.get());
        }
    }

    /**
     * Places up to {@code limit} already-simulated blocks of {@code task} in build order.
     *
     * @return blocks placed (fewer if a chunk is unloaded or owned by another region)
     */
    private int place(World world, Village village, ConstructionTask task, BuildingBlueprint blueprint, int limit,
                      boolean effects) {
        int placed = 0;
        Block lastBlock = null;
        BlockData lastData = null;
        while (placed < limit && task.placedProgress() < task.simulatedProgress()) {
            int index = task.placedProgress();
            BlockPos pos = blueprint.worldPosition(task.origin(), task.rotation(), index);
            int chunkX = pos.x() >> 4;
            int chunkZ = pos.z() >> 4;
            if (!scheduler.isOwnedByCurrentRegion(world, chunkX, chunkZ) || !world.isChunkLoaded(chunkX, chunkZ)) {
                break;
            }
            if (pos.y() >= world.getMinHeight() && pos.y() < world.getMaxHeight()) {
                BlueprintBlock entry = blueprint.blocks().get(index);
                Optional<BlockData> data = blocks.blockData(entry.blockData());
                if (data.isPresent()) {
                    BlockData rotated = data.get();
                    rotated.rotate(toStructureRotation(task));
                    Block block = world.getBlockAt(pos.x(), pos.y(), pos.z());
                    if (!block.getBlockData().matches(rotated)) {
                        block.setBlockData(rotated, false);
                        lastBlock = block;
                        lastData = rotated;
                    }
                }
            }
            village.runLocked(() -> task.advancePlaced(1));
            placed++;
        }
        if (effects && lastBlock != null && !lastData.getMaterial().isAir()) {
            Location at = lastBlock.getLocation().add(0.5, 0.5, 0.5);
            world.spawnParticle(Particle.BLOCK, at, 8, 0.3, 0.3, 0.3, lastData);
            world.playSound(at, lastData.getSoundGroup().getPlaceSound(), SoundCategory.BLOCKS, 0.6F, 1.0F);
        }
        return placed;
    }

    private void complete(Village village, Culture culture, ConstructionTask task, BuildingBlueprint blueprint) {
        PlacedBuilding building = village.completeTask(task.id(), clock.instant());
        village.withLedger(ledger -> {
            ledger.setCapacityPerResource(VillageSimulation.ledgerCapacity(village, culture));
            return null;
        });
        if (config.settings().general().debug()) {
            logger.info(village.name() + " completed " + blueprint.id() + " at "
                    + building.origin().serialize());
        }
        notifyVillage(village, MessageKey.CONSTRUCTION_COMPLETED, blueprint);
    }

    private void planLive(Village village, Culture culture, PluginSettings settings, World world) {
        BlockPos center = village.bounds().center();
        simulation.planAndQueue(village, culture, settings, (x, z) -> groundY(world, x, z, center.y()),
                radius -> villages.canResize(village, radius),
                radius -> villages.resize(village, radius, false).isEmpty());
    }

    /**
     * Ground height for a new site: the first free block above the surface if the column is loaded
     * and owned by this region, otherwise the village centre height (never loads chunks).
     */
    private int groundY(World world, int x, int z, int fallback) {
        int chunkX = x >> 4;
        int chunkZ = z >> 4;
        if (!scheduler.isOwnedByCurrentRegion(world, chunkX, chunkZ) || !world.isChunkLoaded(chunkX, chunkZ)) {
            return fallback;
        }
        int y = world.getHighestBlockYAt(x, z, HeightMap.MOTION_BLOCKING_NO_LEAVES) + 1;
        // Don't follow cliffs and pits too far from the village level.
        return Math.max(fallback - 6, Math.min(fallback + 6, y));
    }

    /**
     * TPS protection. On Paper the server's real average tick time (MSPT) is compared with
     * {@code pause-above-mspt}. Folia has no global MSPT, so each builder measures its own region's
     * tick interval instead; that can only show lag once the region drops below 20 TPS, so on Folia
     * the effective threshold is at least {@value #FOLIA_MIN_THRESHOLD_MS} ms per tick.
     */
    private boolean overloaded(Builder builder, PluginSettings.Construction rules, Village village) {
        long now = System.nanoTime();
        if (builder.lastRunNanos != 0) {
            double perTick = (now - builder.lastRunNanos) / 1_000_000.0D / rules.intervalTicks();
            builder.averageMspt = builder.averageMspt == 0
                    ? perTick
                    : builder.averageMspt * (1 - LAG_EMA_WEIGHT) + perTick * LAG_EMA_WEIGHT;
        }
        builder.lastRunNanos = now;
        if (!rules.msptGuardEnabled()) {
            return false;
        }
        double mspt;
        double threshold;
        if (scheduler.isFolia()) {
            mspt = builder.averageMspt;
            threshold = Math.max(rules.pauseAboveMspt(), FOLIA_MIN_THRESHOLD_MS);
        } else {
            mspt = server.getAverageTickTime();
            threshold = rules.pauseAboveMspt();
        }
        boolean overloaded = mspt > threshold;
        if (overloaded != builder.pausedForLag) {
            builder.pausedForLag = overloaded;
            if (config.settings().general().debug()) {
                logger.info("Construction in " + village.name() + (overloaded ? " paused" : " resumed")
                        + String.format(" (%.1f ms per tick)", mspt));
            }
        }
        return overloaded;
    }

    private void notifyVillage(Village village, MessageKey key, BuildingBlueprint blueprint) {
        var messages = config.messages();
        TagResolver placeholders = TagResolver.resolver(
                Placeholder.unparsed("village", village.name()),
                Placeholder.component("building", messages.deserialize(blueprint.displayName())));
        for (PlayerPositionTracker.Position position : players.inWorld(village.bounds().worldId())) {
            if (!village.bounds().contains(position.worldId(), position.x(), position.z())) {
                continue;
            }
            Player player = server.getPlayer(position.playerId());
            if (player != null) {
                scheduler.runAtEntity(player, () -> messages.send(player, key, placeholders), null);
            }
        }
    }

    private static StructureRotation toStructureRotation(ConstructionTask task) {
        return switch (task.rotation()) {
            case NONE -> StructureRotation.NONE;
            case CLOCKWISE_90 -> StructureRotation.CLOCKWISE_90;
            case CLOCKWISE_180 -> StructureRotation.CLOCKWISE_180;
            case COUNTERCLOCKWISE_90 -> StructureRotation.COUNTERCLOCKWISE_90;
        };
    }
}

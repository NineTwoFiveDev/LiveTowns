package dev.ninetwofive.livetowns.storage;

import dev.ninetwofive.livetowns.domain.BlockPos;
import dev.ninetwofive.livetowns.domain.BuildRotation;
import dev.ninetwofive.livetowns.domain.VillageBounds;
import dev.ninetwofive.livetowns.domain.village.ConstructionState;
import dev.ninetwofive.livetowns.domain.village.ConstructionTask;
import dev.ninetwofive.livetowns.domain.village.PlacedBuilding;
import dev.ninetwofive.livetowns.domain.village.ReputationStanding;
import dev.ninetwofive.livetowns.domain.village.SimulationCarry;
import dev.ninetwofive.livetowns.domain.village.Village;
import dev.ninetwofive.livetowns.domain.village.VillagerProfile;
import java.time.Instant;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.function.Consumer;
import java.util.function.Function;
import org.bukkit.Material;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

/**
 * An immutable copy of everything about a village that survives a restart.
 *
 * <p>A snapshot is taken in one step under the village lock ({@link #capture(Village)}), so it is
 * always internally consistent, and it is then written by a database thread without touching the
 * live village again. The live/idle state is not included: every village starts idle and the
 * simulation engine decides from player positions.</p>
 *
 * @param id                village id
 * @param name              display name
 * @param cultureId         culture id
 * @param bounds            protected area
 * @param foundedAt         founding time
 * @param lastSimulated     time up to which the village has been simulated
 * @param ledgerCapacity    ledger capacity per resource
 * @param resources         stored amounts by material name
 * @param buildings         completed buildings, in completion order
 * @param construction      construction queue, in queue order
 * @param villagers         villagers, in arrival order
 * @param stock             recorded market stock by trade offer id
 * @param reputations       player standings
 * @param roleCarry         partial work-cycle time per role, in milliseconds
 * @param carryConstruction partial construction labour time, in milliseconds
 * @param carryGrowth       partial growth time, in milliseconds
 * @param carryRestock      time since the market last restocked, in milliseconds
 * @param constructionPaused whether an admin paused construction
 */
public record VillageSnapshot(
        @NotNull UUID id,
        @NotNull String name,
        @NotNull String cultureId,
        @NotNull VillageBounds bounds,
        @NotNull Instant foundedAt,
        @NotNull Instant lastSimulated,
        long ledgerCapacity,
        @NotNull Map<String, Long> resources,
        @NotNull List<PlacedBuilding> buildings,
        @NotNull List<TaskRow> construction,
        @NotNull List<VillagerProfile> villagers,
        @NotNull Map<String, Integer> stock,
        @NotNull List<ReputationRow> reputations,
        @NotNull Map<String, Long> roleCarry,
        long carryConstruction,
        long carryGrowth,
        long carryRestock,
        boolean constructionPaused) {

    /**
     * A construction task's stored state.
     *
     * @param id                task id
     * @param blueprintId       blueprint id
     * @param origin            building origin
     * @param rotation          building rotation
     * @param totalBlocks       blocks in the blueprint when the task was queued
     * @param createdAt         queue time
     * @param replacesBuilding  building this task upgrades, if any
     * @param state             task state
     * @param simulatedProgress blocks of labour done
     * @param placedProgress    blocks placed in the world
     * @param resourcesPaid     whether an up-front cost was paid
     */
    public record TaskRow(@NotNull UUID id, @NotNull String blueprintId, @NotNull BlockPos origin,
                          @NotNull BuildRotation rotation, int totalBlocks, @NotNull Instant createdAt,
                          @Nullable UUID replacesBuilding, @NotNull ConstructionState state,
                          int simulatedProgress, int placedProgress, boolean resourcesPaid) {

        /**
         * @param task a live task; call under the village lock
         * @return its stored state
         */
        public static @NotNull TaskRow of(@NotNull ConstructionTask task) {
            return new TaskRow(task.id(), task.blueprintId(), task.origin(), task.rotation(), task.totalBlocks(),
                    task.createdAt(), task.replacesBuilding(), task.state(), task.simulatedProgress(),
                    task.placedProgress(), task.resourcesPaid());
        }

        /** @return a new live task with this state */
        public @NotNull ConstructionTask toTask() {
            return new ConstructionTask(id, blueprintId, origin, rotation, totalBlocks, createdAt, replacesBuilding,
                    state, simulatedProgress, placedProgress, resourcesPaid);
        }
    }

    /**
     * A player's stored standing with the village.
     *
     * @param playerId        player
     * @param value           reputation value
     * @param lastInteraction last time the value changed through play
     * @param lastDecay       last time decay was applied
     */
    public record ReputationRow(@NotNull UUID playerId, int value, @NotNull Instant lastInteraction,
                                @NotNull Instant lastDecay) {
    }

    /**
     * Validates and copies the collections.
     */
    public VillageSnapshot {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(name, "name");
        Objects.requireNonNull(cultureId, "cultureId");
        Objects.requireNonNull(bounds, "bounds");
        Objects.requireNonNull(foundedAt, "foundedAt");
        Objects.requireNonNull(lastSimulated, "lastSimulated");
        resources = Map.copyOf(resources);
        buildings = List.copyOf(buildings);
        construction = List.copyOf(construction);
        villagers = List.copyOf(villagers);
        stock = Map.copyOf(stock);
        reputations = List.copyOf(reputations);
        roleCarry = Map.copyOf(roleCarry);
    }

    /**
     * Copies a village's persistent state atomically.
     *
     * @param village the village
     * @return the snapshot
     */
    public static @NotNull VillageSnapshot capture(@NotNull Village village) {
        Objects.requireNonNull(village, "village");
        return village.withLock(() -> {
            Map<String, Long> resources = new LinkedHashMap<>();
            village.ledgerSnapshot().forEach((material, amount) -> resources.put(material.name(), amount));
            List<TaskRow> tasks = new ArrayList<>();
            for (ConstructionTask task : village.constructionQueue()) {
                tasks.add(TaskRow.of(task));
            }
            List<ReputationRow> reputations = new ArrayList<>();
            for (ReputationStanding standing : village.reputationStandings()) {
                reputations.add(new ReputationRow(standing.playerId(), standing.value(), standing.lastInteraction(),
                        standing.lastDecay()));
            }
            SimulationCarry carry = village.simulationCarry();
            return new VillageSnapshot(village.id(), village.name(), village.cultureId(), village.bounds(),
                    village.foundedAt(), village.lastSimulated(), village.ledgerCapacity(), resources,
                    village.buildings(), tasks, village.villagers(), village.stockSnapshot(), reputations,
                    carry.roleMillisSnapshot(), carry.constructionMillis(), carry.growthMillis(),
                    carry.restockMillis(), village.constructionPaused());
        });
    }

    /**
     * Rebuilds a live village. Materials that no longer exist (for example after a Minecraft update
     * removed or renamed them) are dropped and reported; everything else is restored exactly. The
     * returned village is not dirty.
     *
     * @param materials resolves a stored material name, returning {@code null} if unknown
     * @param problems  receives a message for each dropped entry
     * @return the village
     */
    public @NotNull Village restore(@NotNull Function<String, Material> materials, @NotNull Consumer<String> problems) {
        Objects.requireNonNull(materials, "materials");
        Objects.requireNonNull(problems, "problems");
        Village village = new Village(id, name, cultureId, bounds, foundedAt, lastSimulated, ledgerCapacity);
        Map<Material, Long> ledger = new EnumMap<>(Material.class);
        resources.forEach((materialName, amount) -> {
            Material material = materials.apply(materialName);
            if (material == null) {
                problems.accept("dropped " + amount + " of unknown material '" + materialName + "'");
            } else {
                ledger.merge(material, amount, Long::sum);
            }
        });
        village.runLocked(() -> {
            village.withLedger(stored -> {
                stored.replaceWith(ledger);
                return null;
            });
            buildings.forEach(village::addBuilding);
            construction.forEach(row -> village.enqueue(row.toTask()));
            villagers.forEach(village::putVillager);
            stock.forEach(village::setStock);
            List<ReputationStanding> standings = new ArrayList<>(reputations.size());
            for (ReputationRow row : reputations) {
                standings.add(new ReputationStanding(row.playerId(), row.value(), row.lastInteraction(), row.lastDecay()));
            }
            village.restoreReputations(standings);
            SimulationCarry carry = village.simulationCarry();
            roleCarry.forEach(carry::setRoleMillis);
            carry.setConstructionMillis(carryConstruction);
            carry.setGrowthMillis(carryGrowth);
            carry.setRestockMillis(carryRestock);
            village.setConstructionPaused(constructionPaused);
            village.clearDirty();
        });
        return village;
    }
}

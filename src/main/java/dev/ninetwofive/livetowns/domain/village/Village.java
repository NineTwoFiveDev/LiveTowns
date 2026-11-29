package dev.ninetwofive.livetowns.domain.village;

import dev.ninetwofive.livetowns.config.PluginSettings;
import dev.ninetwofive.livetowns.domain.ResourceLedger;
import dev.ninetwofive.livetowns.domain.VillageBounds;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Function;
import java.util.function.Supplier;
import org.bukkit.Material;
import org.jetbrains.annotations.NotNull;

/**
 * A village: its identity, area, stored resources, buildings, construction queue, villagers, market
 * stock and player reputations.
 *
 * <h2>Thread safety</h2>
 * <p>A village is touched by its region thread (live ticks, construction, protection checks), by
 * async workers (background simulation, saving) and by command handlers. All mutable state is
 * guarded by one internal lock; every public method acquires it, so each call is atomic. For
 * compound read-modify-write sequences across several calls, use {@link #withLock(Supplier)} or
 * {@link #runLocked(Runnable)} (the lock is re-entrant). The lock is never held while calling into Bukkit.</p>
 *
 * <p>{@link #bounds()}, {@link #name()} and {@link #activity()} are additionally published through
 * volatile fields so the hot protection path can read them without locking.</p>
 *
 * <p>{@link ConstructionTask} and {@link ReputationStanding} objects returned by this class are
 * live, mutable views; mutate them only inside {@link #withLock(Supplier)}.</p>
 */
public final class Village {

    private final UUID id;
    private final String cultureId;
    private final Instant foundedAt;
    private final Object lock = new Object();
    private final AtomicBoolean dirty = new AtomicBoolean();

    private volatile String name;
    private volatile VillageBounds bounds;
    private volatile VillageActivity activity = VillageActivity.IDLE;
    private volatile boolean constructionPaused;

    private Instant lastSimulated;
    private final ResourceLedger ledger;
    private final Map<UUID, PlacedBuilding> buildings = new LinkedHashMap<>();
    private final List<ConstructionTask> construction = new ArrayList<>();
    private final Map<UUID, VillagerProfile> villagers = new LinkedHashMap<>();
    private final Map<String, Integer> marketStock = new HashMap<>();
    private final Map<UUID, ReputationStanding> reputations = new HashMap<>();
    private final SimulationCarry carry = new SimulationCarry();

    /**
     * @param id                 village id
     * @param name               display name (plain text)
     * @param cultureId          culture id
     * @param bounds             protected area
     * @param foundedAt          founding time
     * @param lastSimulated      time up to which the village has been simulated
     * @param ledgerCapacity     ledger capacity per resource
     */
    public Village(@NotNull UUID id, @NotNull String name, @NotNull String cultureId, @NotNull VillageBounds bounds,
                   @NotNull Instant foundedAt, @NotNull Instant lastSimulated, long ledgerCapacity) {
        this.id = Objects.requireNonNull(id, "id");
        this.name = requireName(name);
        this.cultureId = Objects.requireNonNull(cultureId, "cultureId");
        this.bounds = Objects.requireNonNull(bounds, "bounds");
        this.foundedAt = Objects.requireNonNull(foundedAt, "foundedAt");
        this.lastSimulated = Objects.requireNonNull(lastSimulated, "lastSimulated");
        this.ledger = new ResourceLedger(ledgerCapacity);
    }

    // ------------------------------------------------------------------ locking & persistence

    /**
     * Runs {@code action} while holding the village lock.
     *
     * @param action the action; must not call into Bukkit or block
     * @param <T>    result type
     * @return the action's result
     */
    public <T> T withLock(@NotNull Supplier<T> action) {
        synchronized (lock) {
            return action.get();
        }
    }

    /**
     * Runs {@code action} while holding the village lock.
     *
     * @param action the action; must not call into Bukkit or block
     */
    public void runLocked(@NotNull Runnable action) {
        synchronized (lock) {
            action.run();
        }
    }

    /**
     * Flags the village as changed since the last save.
     */
    public void markDirty() {
        dirty.set(true);
    }

    /**
     * @return {@code true} if there are unsaved changes
     */
    public boolean isDirty() {
        return dirty.get();
    }

    /**
     * Clears the dirty flag; called by the repository right before it snapshots the village.
     *
     * @return whether the village was dirty
     */
    public boolean clearDirty() {
        return dirty.getAndSet(false);
    }

    // ------------------------------------------------------------------ identity

    /** @return village id */
    public @NotNull UUID id() {
        return id;
    }

    /** @return culture id */
    public @NotNull String cultureId() {
        return cultureId;
    }

    /** @return founding time */
    public @NotNull Instant foundedAt() {
        return foundedAt;
    }

    /** @return display name (lock-free read) */
    public @NotNull String name() {
        return name;
    }

    /**
     * Renames the village. Callers must go through the village manager so the name index stays in
     * sync.
     *
     * @param newName new name
     */
    public void rename(@NotNull String newName) {
        synchronized (lock) {
            this.name = requireName(newName);
            markDirty();
        }
    }

    /** @return protected area (lock-free read) */
    public @NotNull VillageBounds bounds() {
        return bounds;
    }

    /**
     * Changes the protected area. Callers must go through the village manager so the spatial index
     * stays in sync.
     *
     * @param newBounds new area
     */
    public void setBounds(@NotNull VillageBounds newBounds) {
        Objects.requireNonNull(newBounds, "newBounds");
        synchronized (lock) {
            if (!newBounds.worldId().equals(bounds.worldId())) {
                throw new IllegalArgumentException("A village cannot move to another world");
            }
            this.bounds = newBounds;
            markDirty();
        }
    }

    /** @return live/idle state (lock-free read) */
    public @NotNull VillageActivity activity() {
        return activity;
    }

    /**
     * @param newActivity new live/idle state (transient, not persisted)
     */
    public void setActivity(@NotNull VillageActivity newActivity) {
        this.activity = Objects.requireNonNull(newActivity, "newActivity");
    }

    /**
     * @return whether an admin paused construction: nothing is planned, simulated or placed
     */
    public boolean constructionPaused() {
        return constructionPaused;
    }

    /**
     * Pauses or resumes construction. Marks the village dirty when the value changes.
     *
     * @param paused the new state
     * @return whether the state changed
     */
    public boolean setConstructionPaused(boolean paused) {
        if (constructionPaused == paused) {
            return false;
        }
        constructionPaused = paused;
        markDirty();
        return true;
    }

    /** @return time up to which the village has been simulated */
    public @NotNull Instant lastSimulated() {
        synchronized (lock) {
            return lastSimulated;
        }
    }

    /**
     * @param time time up to which the village has now been simulated; never moves backwards
     */
    public void setLastSimulated(@NotNull Instant time) {
        Objects.requireNonNull(time, "time");
        synchronized (lock) {
            if (time.isAfter(lastSimulated)) {
                lastSimulated = time;
                markDirty();
            }
        }
    }

    // ------------------------------------------------------------------ ledger

    /**
     * Runs {@code action} against the ledger under the village lock. Marks the village dirty.
     *
     * @param action ledger operation
     * @param <T>    result type
     * @return the action's result
     */
    public <T> T withLedger(@NotNull Function<ResourceLedger, T> action) {
        synchronized (lock) {
            T result = action.apply(ledger);
            markDirty();
            return result;
        }
    }

    /**
     * @param material a resource
     * @return stored amount
     */
    public long stored(@NotNull Material material) {
        synchronized (lock) {
            return ledger.get(material);
        }
    }

    /**
     * @return the ledger's current capacity per resource
     */
    public long ledgerCapacity() {
        synchronized (lock) {
            return ledger.capacityPerResource();
        }
    }

    /**
     * @return immutable copy of the ledger
     */
    public @NotNull Map<Material, Long> ledgerSnapshot() {
        synchronized (lock) {
            return ledger.snapshot();
        }
    }

    // ------------------------------------------------------------------ buildings

    /**
     * @return completed buildings, in completion order
     */
    public @NotNull List<PlacedBuilding> buildings() {
        synchronized (lock) {
            return List.copyOf(buildings.values());
        }
    }

    /**
     * @param buildingId a building id
     * @return the building, if it exists
     */
    public @NotNull Optional<PlacedBuilding> building(@NotNull UUID buildingId) {
        synchronized (lock) {
            return Optional.ofNullable(buildings.get(buildingId));
        }
    }

    /**
     * @param blueprintId a blueprint id
     * @return how many completed buildings use that blueprint
     */
    public int countBuildings(@NotNull String blueprintId) {
        synchronized (lock) {
            int count = 0;
            for (PlacedBuilding building : buildings.values()) {
                if (building.blueprintId().equals(blueprintId)) {
                    count++;
                }
            }
            return count;
        }
    }

    /**
     * Adds a completed building (used when loading and by {@link #completeTask}).
     *
     * @param building the building
     */
    public void addBuilding(@NotNull PlacedBuilding building) {
        Objects.requireNonNull(building, "building");
        synchronized (lock) {
            buildings.put(building.id(), building);
            markDirty();
        }
    }

    /**
     * Removes a building and clears it as home/workplace of any villager.
     *
     * @param buildingId a building id
     * @return the removed building, if it existed
     */
    public @NotNull Optional<PlacedBuilding> removeBuilding(@NotNull UUID buildingId) {
        synchronized (lock) {
            PlacedBuilding removed = buildings.remove(buildingId);
            if (removed != null) {
                villagers.replaceAll((villagerId, profile) -> {
                    VillagerProfile updated = profile;
                    if (buildingId.equals(updated.homeBuilding())) {
                        updated = updated.withHome(null);
                    }
                    if (buildingId.equals(updated.workBuilding())) {
                        updated = updated.withWork(null);
                    }
                    return updated;
                });
                markDirty();
            }
            return Optional.ofNullable(removed);
        }
    }

    // ------------------------------------------------------------------ construction

    /**
     * @return all construction tasks (including paused), in queue order; live objects
     */
    public @NotNull List<ConstructionTask> constructionQueue() {
        synchronized (lock) {
            return List.copyOf(construction);
        }
    }

    /**
     * @return the first active task whose simulated progress is incomplete: the one village labour
     *         (and resources) currently go into
     */
    public @NotNull Optional<ConstructionTask> nextToSimulate() {
        synchronized (lock) {
            for (ConstructionTask task : construction) {
                if (isActive(task) && task.simulatedProgress() < task.totalBlocks()) {
                    return Optional.of(task);
                }
            }
            return Optional.empty();
        }
    }

    /**
     * @return the first active task with blocks still to place in the world: the one the in-world
     *         builder works on (reconciling simulated progress first)
     */
    public @NotNull Optional<ConstructionTask> nextToPlace() {
        synchronized (lock) {
            for (ConstructionTask task : construction) {
                if (isActive(task) && !task.isFullyPlaced()) {
                    return Optional.of(task);
                }
            }
            return Optional.empty();
        }
    }

    /**
     * Blueprint ids of the buildings the village effectively has: completed buildings, plus tasks
     * whose simulated progress is complete (they exist "on paper" until a player comes close and
     * the builder places them), minus buildings those tasks replace.
     *
     * @return one entry per effective building
     */
    public @NotNull List<String> effectiveBlueprints() {
        synchronized (lock) {
            List<String> result = new ArrayList<>();
            Set<UUID> replaced = new HashSet<>();
            for (ConstructionTask task : construction) {
                if (!task.state().isTerminal() && task.simulatedProgress() == task.totalBlocks()) {
                    result.add(task.blueprintId());
                    if (task.replacesBuilding() != null) {
                        replaced.add(task.replacesBuilding());
                    }
                }
            }
            for (PlacedBuilding building : buildings.values()) {
                if (!replaced.contains(building.id())) {
                    result.add(building.blueprintId());
                }
            }
            return result;
        }
    }

    /**
     * @return persistent fractional progress of the background simulation; mutate only inside
     *         {@link #withLock(Supplier)}
     */
    public @NotNull SimulationCarry simulationCarry() {
        return carry;
    }

    private static boolean isActive(ConstructionTask task) {
        return !task.state().isTerminal() && task.state() != ConstructionState.PAUSED;
    }

    /**
     * @param blueprintId a blueprint id
     * @return {@code true} if a non-terminal task for that blueprint is queued
     */
    public boolean isQueued(@NotNull String blueprintId) {
        synchronized (lock) {
            for (ConstructionTask task : construction) {
                if (!task.state().isTerminal() && task.blueprintId().equals(blueprintId)) {
                    return true;
                }
            }
            return false;
        }
    }

    /**
     * Appends a task to the queue.
     *
     * @param task the task
     */
    public void enqueue(@NotNull ConstructionTask task) {
        Objects.requireNonNull(task, "task");
        synchronized (lock) {
            for (ConstructionTask existing : construction) {
                if (existing.id().equals(task.id())) {
                    throw new IllegalArgumentException("Task " + task.id() + " is already queued");
                }
            }
            construction.add(task);
            markDirty();
        }
    }

    /**
     * Completes a fully placed task: removes it from the queue, removes the building it replaces (if
     * any) and records the new building. Villagers living or working in the replaced building move
     * to the new one.
     *
     * @param taskId the task
     * @param now    completion time
     * @return the new building
     * @throws IllegalStateException if the task is unknown or not fully placed
     */
    public @NotNull PlacedBuilding completeTask(@NotNull UUID taskId, @NotNull Instant now) {
        synchronized (lock) {
            ConstructionTask task = findTask(taskId)
                    .orElseThrow(() -> new IllegalStateException("Unknown task " + taskId));
            if (!task.isFullyPlaced()) {
                throw new IllegalStateException("Task " + taskId + " is not fully placed: " + task);
            }
            task.setState(ConstructionState.COMPLETED);
            construction.remove(task);
            PlacedBuilding building = new PlacedBuilding(UUID.randomUUID(), task.blueprintId(), task.origin(),
                    task.rotation(), now);
            UUID replaced = task.replacesBuilding();
            if (replaced != null && buildings.remove(replaced) != null) {
                villagers.replaceAll((villagerId, profile) -> {
                    VillagerProfile updated = profile;
                    if (replaced.equals(updated.homeBuilding())) {
                        updated = updated.withHome(building.id());
                    }
                    if (replaced.equals(updated.workBuilding())) {
                        updated = updated.withWork(building.id());
                    }
                    return updated;
                });
            }
            buildings.put(building.id(), building);
            markDirty();
            return building;
        }
    }

    /**
     * Cancels and removes a task.
     *
     * @param taskId the task
     * @return {@code true} if it was queued
     */
    public boolean cancelTask(@NotNull UUID taskId) {
        synchronized (lock) {
            Optional<ConstructionTask> task = findTask(taskId);
            if (task.isEmpty()) {
                return false;
            }
            if (!task.get().state().isTerminal()) {
                task.get().setState(ConstructionState.CANCELLED);
            }
            construction.remove(task.get());
            markDirty();
            return true;
        }
    }

    /**
     * @param taskId a task id
     * @return the task, if queued
     */
    public @NotNull Optional<ConstructionTask> findTask(@NotNull UUID taskId) {
        synchronized (lock) {
            for (ConstructionTask task : construction) {
                if (task.id().equals(taskId)) {
                    return Optional.of(task);
                }
            }
            return Optional.empty();
        }
    }

    // ------------------------------------------------------------------ villagers

    /**
     * @return villagers in arrival order
     */
    public @NotNull List<VillagerProfile> villagers() {
        synchronized (lock) {
            return List.copyOf(villagers.values());
        }
    }

    /**
     * @return number of villagers
     */
    public int population() {
        synchronized (lock) {
            return villagers.size();
        }
    }

    /**
     * @param roleId a role id
     * @return villagers with that role
     */
    public int countRole(@NotNull String roleId) {
        synchronized (lock) {
            int count = 0;
            for (VillagerProfile profile : villagers.values()) {
                if (profile.roleId().equals(roleId)) {
                    count++;
                }
            }
            return count;
        }
    }

    /**
     * Adds or replaces a villager.
     *
     * @param profile the villager
     */
    public void putVillager(@NotNull VillagerProfile profile) {
        Objects.requireNonNull(profile, "profile");
        synchronized (lock) {
            villagers.put(profile.id(), profile);
            markDirty();
        }
    }

    /**
     * @param villagerId a villager id
     * @return the villager, if present
     */
    public @NotNull Optional<VillagerProfile> villager(@NotNull UUID villagerId) {
        synchronized (lock) {
            return Optional.ofNullable(villagers.get(villagerId));
        }
    }

    /**
     * @param villagerId a villager id
     * @return {@code true} if removed
     */
    public boolean removeVillager(@NotNull UUID villagerId) {
        synchronized (lock) {
            boolean removed = villagers.remove(villagerId) != null;
            if (removed) {
                markDirty();
            }
            return removed;
        }
    }

    // ------------------------------------------------------------------ market

    /**
     * @param offerId   a trade offer id
     * @param baseStock stock to report if the offer has no recorded stock yet
     * @return current stock
     */
    public int stock(@NotNull String offerId, int baseStock) {
        synchronized (lock) {
            return marketStock.getOrDefault(offerId, baseStock);
        }
    }

    /**
     * @param offerId a trade offer id
     * @param stock   new stock, clamped to {@code >= 0}
     */
    public void setStock(@NotNull String offerId, int stock) {
        Objects.requireNonNull(offerId, "offerId");
        synchronized (lock) {
            marketStock.put(offerId, Math.max(0, stock));
            markDirty();
        }
    }

    /**
     * Atomically takes {@code amount} from an offer's stock.
     *
     * @param offerId   a trade offer id
     * @param baseStock stock assumed if none is recorded
     * @param amount    amount to take, {@code > 0}
     * @return {@code true} if enough stock was available and it was taken
     */
    public boolean takeStock(@NotNull String offerId, int baseStock, int amount) {
        if (amount <= 0) {
            throw new IllegalArgumentException("amount must be > 0");
        }
        synchronized (lock) {
            int current = marketStock.getOrDefault(offerId, baseStock);
            if (current < amount) {
                return false;
            }
            marketStock.put(offerId, current - amount);
            markDirty();
            return true;
        }
    }

    /**
     * @return immutable copy of recorded stock levels
     */
    public @NotNull Map<String, Integer> stockSnapshot() {
        synchronized (lock) {
            return Map.copyOf(marketStock);
        }
    }

    // ------------------------------------------------------------------ reputation

    /**
     * @param playerId a player
     * @param settings reputation settings
     * @return the player's current value, or the configured default if they never interacted
     */
    public int reputation(@NotNull UUID playerId, @NotNull PluginSettings.Reputation settings) {
        synchronized (lock) {
            ReputationStanding standing = reputations.get(playerId);
            return standing == null ? settings.defaultValue() : standing.value();
        }
    }

    /**
     * @param playerId a player
     * @param settings reputation settings
     * @return the player's current tier
     */
    public @NotNull PluginSettings.ReputationTier tier(@NotNull UUID playerId,
                                                       @NotNull PluginSettings.Reputation settings) {
        return settings.tierFor(reputation(playerId, settings));
    }

    /**
     * Applies pending decay, then adds {@code delta}.
     *
     * @param playerId a player
     * @param delta    change, may be negative
     * @param settings reputation settings
     * @param now      current time
     * @return the overall change (decay plus delta)
     */
    public @NotNull ReputationStanding.Change adjustReputation(@NotNull UUID playerId, int delta,
                                                               @NotNull PluginSettings.Reputation settings,
                                                               @NotNull Instant now) {
        synchronized (lock) {
            ReputationStanding standing = reputations.computeIfAbsent(playerId,
                    key -> ReputationStanding.initial(key, settings, now));
            ReputationStanding.Change decay = standing.applyDecay(settings, now);
            ReputationStanding.Change change = standing.adjust(delta, settings, now);
            markDirty();
            return new ReputationStanding.Change(decay.oldValue(), change.newValue(), decay.oldTierId(),
                    change.newTierId());
        }
    }

    /**
     * Applies pending decay to every standing (background simulation).
     *
     * @param settings reputation settings
     * @param now      current time
     * @return changes for players whose value moved
     */
    public @NotNull Map<UUID, ReputationStanding.Change> decayReputations(@NotNull PluginSettings.Reputation settings,
                                                                         @NotNull Instant now) {
        synchronized (lock) {
            Map<UUID, ReputationStanding.Change> changes = new HashMap<>();
            for (ReputationStanding standing : reputations.values()) {
                ReputationStanding.Change change = standing.applyDecay(settings, now);
                if (change.delta() != 0) {
                    changes.put(standing.playerId(), change);
                }
            }
            if (!changes.isEmpty()) {
                markDirty();
            }
            return changes;
        }
    }

    /**
     * @return copies of all standings, for saving and leaderboards
     */
    public @NotNull List<ReputationStanding> reputationStandings() {
        synchronized (lock) {
            List<ReputationStanding> copies = new ArrayList<>(reputations.size());
            for (ReputationStanding standing : reputations.values()) {
                copies.add(new ReputationStanding(standing.playerId(), standing.value(), standing.lastInteraction(),
                        standing.lastDecay()));
            }
            return copies;
        }
    }

    /**
     * Replaces all standings, for loading from storage.
     *
     * @param standings standings to restore
     */
    public void restoreReputations(@NotNull Collection<ReputationStanding> standings) {
        synchronized (lock) {
            reputations.clear();
            for (ReputationStanding standing : standings) {
                reputations.put(standing.playerId(), standing);
            }
        }
    }

    // ------------------------------------------------------------------ misc

    private static String requireName(String name) {
        Objects.requireNonNull(name, "name");
        String trimmed = name.strip();
        if (trimmed.isEmpty() || trimmed.length() > 32) {
            throw new IllegalArgumentException("Village names must be 1-32 characters: '" + name + "'");
        }
        return trimmed;
    }

    @Override
    public String toString() {
        return "Village[" + id + ", '" + name + "', " + cultureId + ", " + bounds.center().serialize()
                + " r=" + bounds.radius() + ']';
    }
}

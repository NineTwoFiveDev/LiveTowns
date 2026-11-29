package dev.ninetwofive.livetowns.npc;

import dev.ninetwofive.livetowns.domain.culture.BuildingBlueprint;
import dev.ninetwofive.livetowns.domain.culture.Culture;
import dev.ninetwofive.livetowns.domain.village.PlacedBuilding;
import dev.ninetwofive.livetowns.domain.village.Village;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.function.IntSupplier;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

/**
 * The current NPC layout of every loaded village.
 *
 * <p>{@link #refresh} recomputes the layouts from the villages, off the main thread, and publishes
 * them as one immutable snapshot; readers on any thread (region threads rendering NPCs, the network
 * thread resolving clicks) see either the old or the new snapshot, never a mix. Standing spots are
 * cached per placed building, so a refresh of an unchanged village only re-reads its villagers.
 */
public final class NpcDirectory {

    private record Snapshot(@NotNull Map<UUID, List<VillageNpc>> byVillage,
                            @NotNull Map<Integer, VillageNpc> byEntity) {
    }

    private final IntSupplier entityIdAllocator;
    private final BlockClassifier classifier;
    private final Object refreshLock = new Object();
    /** Guarded by {@link #refreshLock}. */
    private final Map<UUID, Integer> entityIds = new HashMap<>();
    /** Guarded by {@link #refreshLock}. */
    private Map<PlacedBuilding, List<NpcSpot>> spotCache = new HashMap<>();
    private volatile Snapshot snapshot = new Snapshot(Map.of(), Map.of());

    /**
     * @param entityIdAllocator hands out client entity ids that no real entity will ever use
     * @param classifier        what blueprint blocks are like to stand on
     */
    public NpcDirectory(@NotNull IntSupplier entityIdAllocator, @NotNull BlockClassifier classifier) {
        this.entityIdAllocator = Objects.requireNonNull(entityIdAllocator, "entityIdAllocator");
        this.classifier = Objects.requireNonNull(classifier, "classifier");
    }

    /**
     * Recomputes every village's layout. Villages whose culture is unknown get no NPCs. Thread-safe;
     * concurrent calls run one after another.
     *
     * @param villages every loaded village
     * @param cultures culture lookup by id
     */
    public void refresh(@NotNull Collection<Village> villages,
                        @NotNull Function<String, Optional<Culture>> cultures) {
        Objects.requireNonNull(villages, "villages");
        Objects.requireNonNull(cultures, "cultures");
        synchronized (refreshLock) {
            Map<PlacedBuilding, List<NpcSpot>> usedSpots = new HashMap<>();
            Set<UUID> liveVillagers = new HashSet<>();
            Map<UUID, List<VillageNpc>> byVillage = new HashMap<>();
            Map<Integer, VillageNpc> byEntity = new HashMap<>();
            for (Village village : villages) {
                Culture culture = cultures.apply(village.cultureId()).orElse(null);
                if (culture == null) {
                    continue;
                }
                List<VillageNpc> npcs = NpcLayout.compute(village, culture,
                        (building, blueprint) -> spots(building, blueprint, usedSpots),
                        villagerId -> {
                            liveVillagers.add(villagerId);
                            return entityIds.computeIfAbsent(villagerId, id -> entityIdAllocator.getAsInt());
                        });
                byVillage.put(village.id(), npcs);
                for (VillageNpc npc : npcs) {
                    byEntity.put(npc.entityId(), npc);
                }
            }
            entityIds.keySet().retainAll(liveVillagers);
            spotCache = usedSpots;
            snapshot = new Snapshot(Map.copyOf(byVillage), Map.copyOf(byEntity));
        }
    }

    /**
     * Forgets cached standing spots, for example after cultures were reloaded and blueprints may
     * have changed. The next {@link #refresh} recomputes them.
     */
    public void invalidateSpots() {
        synchronized (refreshLock) {
            spotCache = new HashMap<>();
        }
    }

    /** Drops every layout; viewers then remove all NPCs. */
    public void clear() {
        synchronized (refreshLock) {
            snapshot = new Snapshot(Map.of(), Map.of());
            spotCache = new HashMap<>();
        }
    }

    /**
     * @param villageId a village
     * @return its NPCs as of the last refresh; empty if it has none or is unknown
     */
    public @NotNull List<VillageNpc> npcs(@NotNull UUID villageId) {
        return snapshot.byVillage().getOrDefault(villageId, List.of());
    }

    /**
     * @param entityId a client entity id
     * @return the NPC using it, or {@code null}
     */
    public @Nullable VillageNpc byEntityId(int entityId) {
        return snapshot.byEntity().get(entityId);
    }

    /**
     * @return how many NPCs exist across all villages
     */
    public int size() {
        return snapshot.byEntity().size();
    }

    private List<NpcSpot> spots(PlacedBuilding building, BuildingBlueprint blueprint,
                                Map<PlacedBuilding, List<NpcSpot>> used) {
        List<NpcSpot> cached = used.get(building);
        if (cached == null) {
            cached = spotCache.get(building);
        }
        if (cached == null) {
            cached = StandingSpots.find(blueprint, building.origin(), building.rotation(), classifier);
        }
        used.put(building, cached);
        return cached;
    }
}

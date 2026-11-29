package dev.ninetwofive.livetowns.npc;

import dev.ninetwofive.livetowns.domain.BlockPos;
import dev.ninetwofive.livetowns.domain.culture.BuildingCategory;
import dev.ninetwofive.livetowns.domain.culture.BuildingBlueprint;
import dev.ninetwofive.livetowns.domain.culture.Culture;
import dev.ninetwofive.livetowns.domain.culture.VillagerRole;
import dev.ninetwofive.livetowns.domain.village.PlacedBuilding;
import dev.ninetwofive.livetowns.domain.village.Village;
import dev.ninetwofive.livetowns.domain.village.VillagerProfile;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.function.ToIntFunction;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

/**
 * Decides where each villager of a village stands and how it looks.
 *
 * <p>By day a villager stands in its workplace, at night in its home. A villager missing either
 * building uses the other, then the town hall, then the village centre. Villagers sharing a
 * building take its standing spots in turn, ordered by villager id so the result is stable.
 */
public final class NpcLayout {

    /** Profession shown for a villager whose role is no longer in the culture. */
    public static final String DEFAULT_PROFESSION = "minecraft:none";
    /** Villager type shown for a villager whose role is no longer in the culture. */
    public static final String DEFAULT_TYPE = "minecraft:plains";

    /** Standing spots of a placed building. */
    @FunctionalInterface
    public interface SpotSource {

        /**
         * @param building  a placed building
         * @param blueprint its blueprint
         * @return its standing spots, best first; may be empty
         */
        @NotNull List<NpcSpot> spots(@NotNull PlacedBuilding building, @NotNull BuildingBlueprint blueprint);
    }

    private NpcLayout() {
    }

    /**
     * @param village   the village
     * @param culture   its culture
     * @param spots     standing spots per building
     * @param entityIds entity id for a villager id; must return the same id for the same villager
     * @return one NPC per villager, ordered by villager id
     */
    public static @NotNull List<VillageNpc> compute(@NotNull Village village, @NotNull Culture culture,
                                                    @NotNull SpotSource spots,
                                                    @NotNull ToIntFunction<UUID> entityIds) {
        Objects.requireNonNull(village, "village");
        Objects.requireNonNull(culture, "culture");
        Objects.requireNonNull(spots, "spots");
        Objects.requireNonNull(entityIds, "entityIds");

        Map<UUID, List<NpcSpot>> spotsByBuilding = new HashMap<>();
        UUID townHall = null;
        for (PlacedBuilding building : village.buildings()) {
            BuildingBlueprint blueprint = culture.building(building.blueprintId()).orElse(null);
            if (blueprint == null) {
                continue;
            }
            List<NpcSpot> found = spots.spots(building, blueprint);
            if (found.isEmpty()) {
                continue;
            }
            spotsByBuilding.put(building.id(), found);
            if (townHall == null && blueprint.category() == BuildingCategory.TOWN_HALL) {
                townHall = building.id();
            }
        }
        BlockPos center = village.bounds().center();
        NpcSpot centerSpot = new NpcSpot(center.x() + 0.5, center.y(), center.z() + 0.5, 0.0F);

        List<VillagerProfile> villagers = new ArrayList<>(village.villagers());
        villagers.sort(Comparator.comparing(VillagerProfile::id));
        Map<UUID, Integer> workTurns = new HashMap<>();
        Map<UUID, Integer> homeTurns = new HashMap<>();
        List<VillageNpc> result = new ArrayList<>(villagers.size());
        for (VillagerProfile villager : villagers) {
            UUID workId = pick(spotsByBuilding, townHall, villager.workBuilding(), villager.homeBuilding());
            UUID homeId = pick(spotsByBuilding, townHall, villager.homeBuilding(), villager.workBuilding());
            NpcSpot work = take(spotsByBuilding, workTurns, workId, centerSpot);
            NpcSpot home = take(spotsByBuilding, homeTurns, homeId, centerSpot);

            VillagerRole role = culture.role(villager.roleId()).orElse(null);
            String roleName = role == null ? villager.roleId() : role.displayName();
            String profession = role == null ? DEFAULT_PROFESSION : role.appearance().profession();
            String type = role == null ? DEFAULT_TYPE : role.appearance().type();
            String heldItem = role == null ? null : role.appearance().heldItem();
            result.add(new VillageNpc(entityIds.applyAsInt(villager.id()), villager.id(), village.id(),
                    village.bounds().worldId(), villager.name(), villager.roleId(), roleName, profession, type,
                    heldItem, work, home));
        }
        return List.copyOf(result);
    }

    private static @Nullable UUID pick(Map<UUID, List<NpcSpot>> spots, @Nullable UUID townHall,
                                       @Nullable UUID preferred, @Nullable UUID second) {
        if (preferred != null && spots.containsKey(preferred)) {
            return preferred;
        }
        if (second != null && spots.containsKey(second)) {
            return second;
        }
        return townHall;
    }

    private static NpcSpot take(Map<UUID, List<NpcSpot>> spots, Map<UUID, Integer> turns, @Nullable UUID building,
                                NpcSpot fallback) {
        if (building == null) {
            return fallback;
        }
        List<NpcSpot> available = spots.get(building);
        int turn = turns.merge(building, 1, Integer::sum) - 1;
        return available.get(turn % available.size());
    }
}

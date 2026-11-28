package dev.ninetwofive.livetowns.domain.village;

import java.util.Objects;
import java.util.UUID;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

/**
 * A persistent villager of a village. Villagers are data first: the packet NPC renderer shows them
 * to nearby players, but they keep working while nobody is around.
 *
 * @param id           stable villager id (also used as the NPC's UUID)
 * @param name         display name (plain text)
 * @param roleId       culture role id
 * @param homeBuilding id of the {@link PlacedBuilding} the villager lives in, or {@code null}
 * @param workBuilding id of the {@link PlacedBuilding} the villager works in, or {@code null}
 */
public record VillagerProfile(@NotNull UUID id, @NotNull String name, @NotNull String roleId,
                              @Nullable UUID homeBuilding, @Nullable UUID workBuilding) {

    /** Canonical constructor; validates arguments. */
    public VillagerProfile {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(name, "name");
        Objects.requireNonNull(roleId, "roleId");
    }

    /**
     * @param building new home, or {@code null}
     * @return a copy with a different home
     */
    public @NotNull VillagerProfile withHome(@Nullable UUID building) {
        return new VillagerProfile(id, name, roleId, building, workBuilding);
    }

    /**
     * @param building new workplace, or {@code null}
     * @return a copy with a different workplace
     */
    public @NotNull VillagerProfile withWork(@Nullable UUID building) {
        return new VillagerProfile(id, name, roleId, homeBuilding, building);
    }
}

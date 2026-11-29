package dev.ninetwofive.livetowns.npc;

import java.util.Objects;
import java.util.UUID;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

/**
 * Everything needed to show one villager to a player. Immutable: when a village changes, a new
 * instance replaces the old one and viewers re-send anything that differs.
 *
 * @param entityId   client-side entity id, stable for the villager's lifetime
 * @param villagerId the villager's profile id, also used as the entity UUID
 * @param villageId  the village the villager lives in
 * @param worldId    the village's world
 * @param name       the villager's name
 * @param roleId     the villager's role id
 * @param roleName   the role's display name (MiniMessage)
 * @param profession vanilla villager profession key, for example {@code minecraft:farmer}
 * @param type       vanilla villager type key, for example {@code minecraft:plains}
 * @param heldItem   item key shown in the villager's crossed arms, or {@code null}
 * @param work       where the villager stands by day
 * @param home       where the villager stands at night
 */
public record VillageNpc(
        int entityId,
        @NotNull UUID villagerId,
        @NotNull UUID villageId,
        @NotNull UUID worldId,
        @NotNull String name,
        @NotNull String roleId,
        @NotNull String roleName,
        @NotNull String profession,
        @NotNull String type,
        @Nullable String heldItem,
        @NotNull NpcSpot work,
        @NotNull NpcSpot home) {

    /** Canonical constructor; rejects {@code null} components. */
    public VillageNpc {
        Objects.requireNonNull(villagerId, "villagerId");
        Objects.requireNonNull(villageId, "villageId");
        Objects.requireNonNull(worldId, "worldId");
        Objects.requireNonNull(name, "name");
        Objects.requireNonNull(roleId, "roleId");
        Objects.requireNonNull(roleName, "roleName");
        Objects.requireNonNull(profession, "profession");
        Objects.requireNonNull(type, "type");
        Objects.requireNonNull(work, "work");
        Objects.requireNonNull(home, "home");
    }

    /**
     * @param night whether it is night in the villager's world
     * @return where the villager stands at that time of day
     */
    public @NotNull NpcSpot spot(boolean night) {
        return night ? home : work;
    }

    /**
     * @param other another description of the same villager
     * @return whether a viewer showing this description must re-spawn the entity to show {@code other}
     *         (anything but the standing spots changed)
     */
    public boolean looksDifferent(@NotNull VillageNpc other) {
        return entityId != other.entityId
                || !name.equals(other.name)
                || !roleName.equals(other.roleName)
                || !profession.equals(other.profession)
                || !type.equals(other.type)
                || !Objects.equals(heldItem, other.heldItem);
    }
}

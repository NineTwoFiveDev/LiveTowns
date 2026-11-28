package dev.ninetwofive.livetowns.domain.culture;

import dev.ninetwofive.livetowns.domain.ResourceStack;
import java.util.List;
import java.util.Objects;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

/**
 * A profession villagers of a culture can have.
 *
 * <p>Production and consumption are expressed per <em>work cycle</em>; the simulation engine runs
 * one cycle every {@code cycleSeconds} for every villager with this role that has a workplace,
 * whether the village is live or simulated in the background.</p>
 *
 * @param id             culture-unique id (lower-case)
 * @param displayName    MiniMessage display name
 * @param workplace      category of building the role works in, or {@code null} for roles that work
 *                       anywhere (for example a chief)
 * @param produces       resources added to the ledger per cycle
 * @param consumes       resources removed from the ledger per cycle; if unavailable, the cycle
 *                       produces nothing
 * @param cycleSeconds   length of one work cycle in seconds
 * @param maxPerVillage  cap on villagers with this role, at least 1
 * @param appearance     NPC appearance used by the packet NPC renderer
 */
public record VillagerRole(
        @NotNull String id,
        @NotNull String displayName,
        @Nullable BuildingCategory workplace,
        @NotNull List<ResourceStack> produces,
        @NotNull List<ResourceStack> consumes,
        int cycleSeconds,
        int maxPerVillage,
        @NotNull Appearance appearance) {

    /** Canonical constructor; validates and defensively copies. */
    public VillagerRole {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(displayName, "displayName");
        Objects.requireNonNull(appearance, "appearance");
        produces = List.copyOf(produces);
        consumes = List.copyOf(consumes);
        if (cycleSeconds < 1) {
            throw new IllegalArgumentException("cycleSeconds must be >= 1");
        }
        if (maxPerVillage < 1) {
            throw new IllegalArgumentException("maxPerVillage must be >= 1");
        }
    }

    /**
     * How a villager with this role looks to clients.
     *
     * @param profession vanilla villager profession key (for example {@code minecraft:farmer})
     * @param type       vanilla villager biome type key (for example {@code minecraft:plains})
     * @param heldItem   item shown in the NPC's hand, or {@code null}
     */
    public record Appearance(@NotNull String profession, @NotNull String type, @Nullable String heldItem) {

        /** Canonical constructor; validates arguments. */
        public Appearance {
            Objects.requireNonNull(profession, "profession");
            Objects.requireNonNull(type, "type");
        }
    }
}

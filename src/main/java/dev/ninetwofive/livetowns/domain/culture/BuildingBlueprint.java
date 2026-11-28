package dev.ninetwofive.livetowns.domain.culture;

import dev.ninetwofive.livetowns.domain.BlockPos;
import dev.ninetwofive.livetowns.domain.BuildRotation;
import dev.ninetwofive.livetowns.domain.ResourceStack;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

/**
 * Immutable definition of a building a culture can construct.
 *
 * <p>Blocks are stored in build order: bottom layer first, and within a layer air (clearing)
 * before solid blocks, so construction looks natural and never leaves floating blocks.</p>
 *
 * @param id                 culture-unique id (lower-case)
 * @param displayName        MiniMessage display name
 * @param category           functional category
 * @param tier               upgrade tier, starting at 1
 * @param upgradesFrom       id of the blueprint this one replaces when upgrading, or {@code null}
 * @param requiredBuildings  blueprint ids that must be completed in the village first
 * @param minPopulation      villagers needed before this building is planned
 * @param housing            villagers this building houses
 * @param storageCapacity    ledger capacity per resource this building adds
 * @param roles              villager role ids this building provides workplaces for
 * @param maxPerVillage      how many of this building a village may have, at least 1
 * @param sizeX              footprint width (X)
 * @param sizeY              height (Y)
 * @param sizeZ              footprint depth (Z)
 * @param blocks             blocks in build order
 * @param cost               resources consumed over the whole construction
 */
public record BuildingBlueprint(
        @NotNull String id,
        @NotNull String displayName,
        @NotNull BuildingCategory category,
        int tier,
        @Nullable String upgradesFrom,
        @NotNull Set<String> requiredBuildings,
        int minPopulation,
        int housing,
        int storageCapacity,
        @NotNull List<String> roles,
        int maxPerVillage,
        int sizeX,
        int sizeY,
        int sizeZ,
        @NotNull List<BlueprintBlock> blocks,
        @NotNull List<ResourceStack> cost) {

    /** Canonical constructor; validates and defensively copies. */
    public BuildingBlueprint {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(displayName, "displayName");
        Objects.requireNonNull(category, "category");
        requiredBuildings = Set.copyOf(requiredBuildings);
        roles = List.copyOf(roles);
        blocks = List.copyOf(blocks);
        cost = List.copyOf(cost);
        if (tier < 1) {
            throw new IllegalArgumentException("tier must be >= 1");
        }
        if (maxPerVillage < 1) {
            throw new IllegalArgumentException("maxPerVillage must be >= 1");
        }
        if (sizeX < 1 || sizeY < 1 || sizeZ < 1) {
            throw new IllegalArgumentException("size must be positive: " + sizeX + "x" + sizeY + "x" + sizeZ);
        }
        if (blocks.isEmpty()) {
            throw new IllegalArgumentException("blueprint '" + id + "' has no blocks");
        }
        for (BlueprintBlock block : blocks) {
            if (block.dx() >= sizeX || block.dy() >= sizeY || block.dz() >= sizeZ) {
                throw new IllegalArgumentException("block " + block + " is outside the blueprint size");
            }
        }
    }

    /**
     * @return number of block operations (placements and clearings)
     */
    public int blockCount() {
        return blocks.size();
    }

    /**
     * Resolves the world position of a blueprint block.
     *
     * @param origin   world position the blueprint's minimum corner maps to
     * @param rotation rotation around the origin
     * @param index    block index in build order
     * @return the world position
     */
    public @NotNull BlockPos worldPosition(@NotNull BlockPos origin, @NotNull BuildRotation rotation, int index) {
        BlueprintBlock block = blocks.get(index);
        BlockPos offset = rotation.apply(block.dx(), block.dy(), block.dz());
        return origin.offset(offset.x(), offset.y(), offset.z());
    }

    /**
     * @param rotation a rotation
     * @return footprint width along world X after rotation
     */
    public int footprintX(@NotNull BuildRotation rotation) {
        return rotation.swapsAxes() ? sizeZ : sizeX;
    }

    /**
     * @param rotation a rotation
     * @return footprint depth along world Z after rotation
     */
    public int footprintZ(@NotNull BuildRotation rotation) {
        return rotation.swapsAxes() ? sizeX : sizeZ;
    }
}

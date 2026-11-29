package dev.ninetwofive.livetowns.domain.culture;

import java.util.Objects;
import org.jetbrains.annotations.NotNull;

/**
 * One block of a blueprint, relative to the blueprint origin (its minimum corner).
 *
 * @param dx        X offset, {@code 0 <= dx < sizeX}
 * @param dy        Y offset, {@code 0 <= dy < sizeY}
 * @param dz        Z offset, {@code 0 <= dz < sizeZ}
 * @param blockData Bukkit block data string, for example {@code minecraft:oak_stairs[facing=north]};
 *                  validated when the culture is loaded
 */
public record BlueprintBlock(int dx, int dy, int dz, @NotNull String blockData) {

    /** Canonical constructor; validates arguments. */
    public BlueprintBlock {
        Objects.requireNonNull(blockData, "blockData");
        if (dx < 0 || dy < 0 || dz < 0) {
            throw new IllegalArgumentException("Offsets must be non-negative: " + dx + "," + dy + "," + dz);
        }
    }

    /**
     * @return {@code true} if this entry clears the space (air) rather than placing a block
     */
    public boolean isAir() {
        String id = blockData.startsWith("minecraft:") ? blockData.substring("minecraft:".length()) : blockData;
        return id.equals("air") || id.equals("cave_air") || id.equals("void_air");
    }
}

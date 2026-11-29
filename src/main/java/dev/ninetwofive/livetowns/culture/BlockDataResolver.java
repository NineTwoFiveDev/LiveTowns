package dev.ninetwofive.livetowns.culture;

import java.util.Optional;
import org.bukkit.Material;
import org.jetbrains.annotations.NotNull;

/**
 * Validates blueprint block data strings and maps them to the item a village must spend to place
 * them. Abstracted so culture parsing can be unit-tested without a running server.
 */
public interface BlockDataResolver {

    /**
     * @param blockData a block data string such as {@code minecraft:oak_stairs[facing=north]}
     * @return {@code true} if the server can parse it
     */
    boolean isValid(@NotNull String blockData);

    /**
     * @param blockData a valid block data string
     * @return the item consumed to place it, or empty for blocks that cost nothing (air, fluids,
     *         fire, the second half of doors and beds)
     */
    @NotNull Optional<Material> costItem(@NotNull String blockData);
}

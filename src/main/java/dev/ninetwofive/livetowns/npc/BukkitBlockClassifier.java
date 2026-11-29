package dev.ninetwofive.livetowns.npc;

import dev.ninetwofive.livetowns.culture.BukkitBlockDataResolver;
import java.util.Objects;
import org.bukkit.Material;
import org.bukkit.block.data.BlockData;
import org.jetbrains.annotations.NotNull;

/**
 * Classifies blueprint blocks with Bukkit's material properties. Unparseable block strings are
 * treated as neither floor nor passable, so NPCs never stand in or on them.
 */
public final class BukkitBlockClassifier implements BlockClassifier {

    private final BukkitBlockDataResolver resolver;

    /**
     * @param resolver the shared, cached block-data parser
     */
    public BukkitBlockClassifier(@NotNull BukkitBlockDataResolver resolver) {
        this.resolver = Objects.requireNonNull(resolver, "resolver");
    }

    @Override
    public boolean isFloor(@NotNull String blockData) {
        return resolver.blockData(blockData).map(BlockData::getMaterial)
                .map(material -> material.isSolid() && !isLiquid(material))
                .orElse(false);
    }

    @Override
    public boolean isPassable(@NotNull String blockData) {
        return resolver.blockData(blockData).map(BlockData::getMaterial)
                .map(material -> material.isAir() || (!material.isSolid() && !isLiquid(material)))
                .orElse(false);
    }

    private static boolean isLiquid(Material material) {
        return material == Material.WATER || material == Material.LAVA
                || material == Material.BUBBLE_COLUMN;
    }
}

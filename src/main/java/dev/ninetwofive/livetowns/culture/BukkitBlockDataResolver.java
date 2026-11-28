package dev.ninetwofive.livetowns.culture;

import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import org.bukkit.Material;
import org.bukkit.Server;
import org.bukkit.block.data.BlockData;
import org.bukkit.block.data.Bisected;
import org.bukkit.block.data.type.Bed;
import org.jetbrains.annotations.NotNull;

/**
 * {@link BlockDataResolver} backed by the server's block registry. Results are cached because
 * blueprints repeat the same palette entries many times.
 */
public final class BukkitBlockDataResolver implements BlockDataResolver {

    private final Server server;
    private final Map<String, Optional<BlockData>> parsed = new ConcurrentHashMap<>();

    /**
     * @param server the server
     */
    public BukkitBlockDataResolver(@NotNull Server server) {
        this.server = server;
    }

    @Override
    public boolean isValid(@NotNull String blockData) {
        return parse(blockData).isPresent();
    }

    @Override
    public @NotNull Optional<Material> costItem(@NotNull String blockData) {
        Optional<BlockData> data = parse(blockData);
        if (data.isEmpty()) {
            return Optional.empty();
        }
        BlockData value = data.get();
        if (value instanceof Bisected bisected && bisected.getHalf() == Bisected.Half.TOP) {
            return Optional.empty();
        }
        if (value instanceof Bed bed && bed.getPart() == Bed.Part.HEAD) {
            return Optional.empty();
        }
        Material material = value.getMaterial();
        if (material.isAir()) {
            return Optional.empty();
        }
        Material placement = value.getPlacementMaterial();
        if (placement.isAir() || !placement.isItem()) {
            return Optional.empty();
        }
        return Optional.of(placement);
    }

    /**
     * @param blockData a block data string
     * @return a fresh, mutable copy of the parsed block data, or empty if invalid
     */
    public @NotNull Optional<BlockData> blockData(@NotNull String blockData) {
        return parse(blockData).map(BlockData::clone);
    }

    private Optional<BlockData> parse(String blockData) {
        return parsed.computeIfAbsent(blockData, key -> {
            try {
                return Optional.of(server.createBlockData(key));
            } catch (IllegalArgumentException exception) {
                return Optional.empty();
            }
        });
    }
}

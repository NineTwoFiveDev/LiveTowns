package dev.ninetwofive.livetowns.culture;

import java.util.Optional;
import org.bukkit.Material;

/**
 * Server-free resolver for tests: validates the block id against {@link Material} names and treats the
 * block material itself as the cost item, except air, fluids and upper/head halves.
 */
public final class FakeBlockDataResolver implements BlockDataResolver {

    @Override
    public boolean isValid(String blockData) {
        return material(blockData) != null;
    }

    @Override
    public Optional<Material> costItem(String blockData) {
        Material material = material(blockData);
        if (material == null || material == Material.AIR || material == Material.WATER
                || blockData.contains("half=upper") || blockData.contains("part=head")) {
            return Optional.empty();
        }
        return Optional.of(material);
    }

    private static Material material(String blockData) {
        int bracket = blockData.indexOf('[');
        String id = bracket >= 0 ? blockData.substring(0, bracket) : blockData;
        Material material = Material.matchMaterial(id);
        return material;
    }
}

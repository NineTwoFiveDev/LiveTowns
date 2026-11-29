package dev.ninetwofive.livetowns.domain;

import java.util.Objects;
import java.util.UUID;
import org.jetbrains.annotations.NotNull;

/**
 * Protected area of a village: a vertical cylinder of {@code radius} blocks around the centre,
 * spanning the full world height.
 *
 * @param worldId world UUID
 * @param center  village centre (usually the town hall origin)
 * @param radius  horizontal radius in blocks, at least 1
 */
public record VillageBounds(@NotNull UUID worldId, @NotNull BlockPos center, int radius) {

    /** Canonical constructor; validates arguments. */
    public VillageBounds {
        Objects.requireNonNull(worldId, "worldId");
        Objects.requireNonNull(center, "center");
        if (radius < 1) {
            throw new IllegalArgumentException("radius must be >= 1: " + radius);
        }
    }

    /**
     * Hot-path containment check; allocation free.
     *
     * @param world  world UUID
     * @param blockX block X
     * @param blockZ block Z
     * @return {@code true} if the column is inside the village
     */
    public boolean contains(@NotNull UUID world, int blockX, int blockZ) {
        if (!worldId.equals(world)) {
            return false;
        }
        long dx = (long) blockX - center.x();
        long dz = (long) blockZ - center.z();
        return dx * dx + dz * dz <= (long) radius * radius;
    }

    /**
     * @return smallest chunk X touched by the bounds
     */
    public int minChunkX() {
        return (center.x() - radius) >> 4;
    }

    /**
     * @return largest chunk X touched by the bounds
     */
    public int maxChunkX() {
        return (center.x() + radius) >> 4;
    }

    /**
     * @return smallest chunk Z touched by the bounds
     */
    public int minChunkZ() {
        return (center.z() - radius) >> 4;
    }

    /**
     * @return largest chunk Z touched by the bounds
     */
    public int maxChunkZ() {
        return (center.z() + radius) >> 4;
    }

    /**
     * @param other other bounds
     * @return {@code true} if both are in the same world and their circles overlap
     */
    public boolean overlaps(@NotNull VillageBounds other) {
        if (!worldId.equals(other.worldId)) {
            return false;
        }
        long reach = (long) radius + other.radius;
        return center.horizontalDistanceSquared(other.center) <= reach * reach;
    }

    /**
     * @param newRadius the new radius
     * @return a copy with a different radius
     */
    public @NotNull VillageBounds withRadius(int newRadius) {
        return new VillageBounds(worldId, center, newRadius);
    }
}

package dev.ninetwofive.livetowns.simulation;

import dev.ninetwofive.livetowns.domain.BlockPos;
import dev.ninetwofive.livetowns.domain.BuildRotation;
import dev.ninetwofive.livetowns.domain.culture.BuildingBlueprint;
import org.jetbrains.annotations.NotNull;

/**
 * Horizontal axis-aligned area a building occupies, inclusive on all sides.
 *
 * @param minX minimum X
 * @param minZ minimum Z
 * @param maxX maximum X
 * @param maxZ maximum Z
 */
public record Footprint(int minX, int minZ, int maxX, int maxZ) {

    /**
     * @param blueprint blueprint
     * @param origin    world origin
     * @param rotation  rotation around the origin
     * @return the area the rotated blueprint covers
     */
    public static @NotNull Footprint of(@NotNull BuildingBlueprint blueprint, @NotNull BlockPos origin,
                                        @NotNull BuildRotation rotation) {
        BlockPos a = rotation.apply(0, 0, 0);
        BlockPos b = rotation.apply(blueprint.sizeX() - 1, 0, blueprint.sizeZ() - 1);
        return new Footprint(origin.x() + Math.min(a.x(), b.x()), origin.z() + Math.min(a.z(), b.z()),
                origin.x() + Math.max(a.x(), b.x()), origin.z() + Math.max(a.z(), b.z()));
    }

    /**
     * @param other  another footprint
     * @param margin free blocks required between the two
     * @return {@code true} if the areas (grown by {@code margin}) intersect
     */
    public boolean intersects(@NotNull Footprint other, int margin) {
        return minX - margin <= other.maxX && maxX + margin >= other.minX
                && minZ - margin <= other.maxZ && maxZ + margin >= other.minZ;
    }

    /**
     * @param centerX circle centre X
     * @param centerZ circle centre Z
     * @return the smallest radius (in blocks) of a circle around the centre containing every corner
     */
    public int radiusNeeded(int centerX, int centerZ) {
        long worst = 0;
        for (int x : new int[] {minX, maxX}) {
            for (int z : new int[] {minZ, maxZ}) {
                long dx = (long) x - centerX;
                long dz = (long) z - centerZ;
                worst = Math.max(worst, dx * dx + dz * dz);
            }
        }
        return (int) Math.ceil(Math.sqrt(worst));
    }
}

package dev.ninetwofive.livetowns.domain;

import java.util.Locale;
import org.jetbrains.annotations.NotNull;

/**
 * Clockwise rotation of a blueprint around its origin, viewed from above. Matches the values of
 * Bukkit's {@code StructureRotation} so block states can be rotated with the same constant.
 */
public enum BuildRotation {

    /** No rotation. */
    NONE,
    /** 90 degrees clockwise. */
    CLOCKWISE_90,
    /** 180 degrees. */
    CLOCKWISE_180,
    /** 270 degrees clockwise (90 counter-clockwise). */
    COUNTERCLOCKWISE_90;

    /**
     * Rotates a blueprint-relative offset.
     *
     * @param dx X offset
     * @param dy Y offset (unchanged)
     * @param dz Z offset
     * @return the rotated offset
     */
    public @NotNull BlockPos apply(int dx, int dy, int dz) {
        return switch (this) {
            case NONE -> new BlockPos(dx, dy, dz);
            case CLOCKWISE_90 -> new BlockPos(-dz, dy, dx);
            case CLOCKWISE_180 -> new BlockPos(-dx, dy, -dz);
            case COUNTERCLOCKWISE_90 -> new BlockPos(dz, dy, -dx);
        };
    }

    /**
     * @return {@code true} if X and Z extents swap under this rotation
     */
    public boolean swapsAxes() {
        return this == CLOCKWISE_90 || this == COUNTERCLOCKWISE_90;
    }

    /**
     * Lenient parser accepting enum names and degrees ({@code 0}, {@code 90}, {@code 180},
     * {@code 270}).
     *
     * @param text the value
     * @return the rotation
     * @throws IllegalArgumentException if unrecognised
     */
    public static @NotNull BuildRotation parse(@NotNull String text) {
        String value = text.trim().toUpperCase(Locale.ROOT);
        return switch (value) {
            case "0", "NONE" -> NONE;
            case "90", "CLOCKWISE_90" -> CLOCKWISE_90;
            case "180", "CLOCKWISE_180" -> CLOCKWISE_180;
            case "270", "-90", "COUNTERCLOCKWISE_90" -> COUNTERCLOCKWISE_90;
            default -> throw new IllegalArgumentException("Unknown rotation '" + text + "'");
        };
    }
}

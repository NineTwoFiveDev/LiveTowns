package dev.ninetwofive.livetowns.domain;

import org.jetbrains.annotations.NotNull;

/**
 * Immutable integer block position, independent of any world. Cheap to hash and safe to share
 * between threads, unlike {@link org.bukkit.Location}.
 *
 * @param x block X
 * @param y block Y
 * @param z block Z
 */
public record BlockPos(int x, int y, int z) {

    /**
     * @return the chunk containing this position
     */
    public @NotNull ChunkPos chunk() {
        return new ChunkPos(x >> 4, z >> 4);
    }

    /**
     * @param dx X offset
     * @param dy Y offset
     * @param dz Z offset
     * @return a new position offset by the given amounts
     */
    public @NotNull BlockPos offset(int dx, int dy, int dz) {
        return new BlockPos(x + dx, y + dy, z + dz);
    }

    /**
     * @param other another position
     * @return squared horizontal (XZ) distance, as a long to avoid overflow
     */
    public long horizontalDistanceSquared(@NotNull BlockPos other) {
        long dx = (long) x - other.x;
        long dz = (long) z - other.z;
        return dx * dx + dz * dz;
    }

    /**
     * @return {@code "x,y,z"}, the format accepted by {@link #parse(String)}
     */
    public @NotNull String serialize() {
        return x + "," + y + "," + z;
    }

    /**
     * @param text {@code "x,y,z"}
     * @return the parsed position
     * @throws IllegalArgumentException if the text is malformed
     */
    public static @NotNull BlockPos parse(@NotNull String text) {
        String[] parts = text.split(",");
        if (parts.length != 3) {
            throw new IllegalArgumentException("Expected 'x,y,z' but got '" + text + "'");
        }
        try {
            return new BlockPos(Integer.parseInt(parts[0].trim()), Integer.parseInt(parts[1].trim()),
                    Integer.parseInt(parts[2].trim()));
        } catch (NumberFormatException exception) {
            throw new IllegalArgumentException("Expected 'x,y,z' but got '" + text + "'", exception);
        }
    }
}

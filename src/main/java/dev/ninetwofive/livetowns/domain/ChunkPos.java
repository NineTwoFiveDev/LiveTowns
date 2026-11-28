package dev.ninetwofive.livetowns.domain;

/**
 * Immutable chunk coordinate pair.
 *
 * @param x chunk X ({@code blockX >> 4})
 * @param z chunk Z ({@code blockZ >> 4})
 */
public record ChunkPos(int x, int z) {

    /**
     * @return the chunk packed into one long, matching Paper's {@code Chunk#getChunkKey()} layout
     */
    public long key() {
        return key(x, z);
    }

    /**
     * @param chunkX chunk X
     * @param chunkZ chunk Z
     * @return the packed key
     */
    public static long key(int chunkX, int chunkZ) {
        return ((long) chunkZ << 32) | (chunkX & 0xFFFFFFFFL);
    }

    /**
     * @param blockX block X
     * @param blockZ block Z
     * @return the chunk containing the block
     */
    public static ChunkPos ofBlock(int blockX, int blockZ) {
        return new ChunkPos(blockX >> 4, blockZ >> 4);
    }
}

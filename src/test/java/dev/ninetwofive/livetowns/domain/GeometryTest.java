package dev.ninetwofive.livetowns.domain;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.UUID;
import org.junit.jupiter.api.Test;

class GeometryTest {

    private static final UUID WORLD = UUID.randomUUID();

    @Test
    void rotationIsAQuarterTurnGroup() {
        BlockPos offset = new BlockPos(3, 1, 2);
        BlockPos once = BuildRotation.CLOCKWISE_90.apply(offset.x(), offset.y(), offset.z());
        assertEquals(new BlockPos(-2, 1, 3), once);
        BlockPos back = BuildRotation.COUNTERCLOCKWISE_90.apply(once.x(), once.y(), once.z());
        assertEquals(offset, back);
        assertEquals(new BlockPos(-3, 1, -2), BuildRotation.CLOCKWISE_180.apply(3, 1, 2));
        assertEquals(BuildRotation.CLOCKWISE_90, BuildRotation.parse("90"));
        assertThrows(IllegalArgumentException.class, () -> BuildRotation.parse("45"));
    }

    @Test
    void boundsContainmentAndOverlap() {
        VillageBounds bounds = new VillageBounds(WORLD, new BlockPos(100, 64, -50), 10);
        assertTrue(bounds.contains(WORLD, 110, -50));
        assertFalse(bounds.contains(WORLD, 111, -50));
        assertFalse(bounds.contains(UUID.randomUUID(), 100, -50));
        assertTrue(bounds.overlaps(new VillageBounds(WORLD, new BlockPos(120, 0, -50), 10)));
        assertFalse(bounds.overlaps(new VillageBounds(WORLD, new BlockPos(121, 0, -50), 10)));
        assertEquals((90) >> 4, bounds.minChunkX());
        assertEquals((-60) >> 4, bounds.minChunkZ());
    }

    @Test
    void chunkKeysAreUniqueForNegativeCoordinates() {
        assertFalse(ChunkPos.key(-1, 0) == ChunkPos.key(0, -1));
        assertEquals(new ChunkPos(-1, -1), ChunkPos.ofBlock(-1, -16));
        assertEquals(new BlockPos(1, -2, 3), BlockPos.parse(" 1, -2 ,3"));
    }
}

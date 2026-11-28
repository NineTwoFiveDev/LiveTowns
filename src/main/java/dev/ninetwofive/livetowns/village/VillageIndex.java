package dev.ninetwofive.livetowns.village;

import dev.ninetwofive.livetowns.domain.ChunkPos;
import dev.ninetwofive.livetowns.domain.VillageBounds;
import dev.ninetwofive.livetowns.domain.village.Village;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

/**
 * Spatial index answering "which village is at this block?" in O(1) for the protection hot path.
 *
 * <p>Every village is registered in each chunk its bounds touch. Each chunk bucket is an immutable
 * array replaced on write (copy-on-write), held in a {@link ConcurrentHashMap} per world, so lookups
 * from any region thread are lock-free and allocation-free. Writes (founding, removal, growth) are
 * rare and serialised on the index.</p>
 */
public final class VillageIndex {

    private static final Village[] EMPTY = new Village[0];

    private final Map<UUID, ConcurrentHashMap<Long, Village[]>> worlds = new ConcurrentHashMap<>();
    /** Bounds each village is currently indexed under; guarded by {@code this}. */
    private final Map<UUID, VillageBounds> indexedBounds = new HashMap<>();

    /**
     * Adds a village, or re-indexes it if its bounds changed since it was added.
     *
     * @param village the village
     */
    public synchronized void index(@NotNull Village village) {
        Objects.requireNonNull(village, "village");
        VillageBounds previous = indexedBounds.get(village.id());
        VillageBounds current = village.bounds();
        if (current.equals(previous)) {
            return;
        }
        if (previous != null) {
            removeFromChunks(village.id(), previous);
        }
        ConcurrentHashMap<Long, Village[]> chunks = worlds.computeIfAbsent(current.worldId(),
                key -> new ConcurrentHashMap<>());
        for (int cx = current.minChunkX(); cx <= current.maxChunkX(); cx++) {
            for (int cz = current.minChunkZ(); cz <= current.maxChunkZ(); cz++) {
                if (!chunkTouchesCircle(current, cx, cz)) {
                    continue;
                }
                chunks.merge(ChunkPos.key(cx, cz), new Village[] {village}, VillageIndex::append);
            }
        }
        indexedBounds.put(village.id(), current);
    }

    /**
     * Removes a village.
     *
     * @param villageId the village id
     * @return {@code true} if it was indexed
     */
    public synchronized boolean remove(@NotNull UUID villageId) {
        VillageBounds previous = indexedBounds.remove(villageId);
        if (previous == null) {
            return false;
        }
        removeFromChunks(villageId, previous);
        return true;
    }

    /**
     * Removes everything.
     */
    public synchronized void clear() {
        worlds.clear();
        indexedBounds.clear();
    }

    /**
     * Hot-path lookup. Lock-free and allocation-free.
     *
     * @param worldId world
     * @param blockX  block X
     * @param blockZ  block Z
     * @return the village whose bounds contain the column, or {@code null}; if bounds overlap (only
     *         possible with admin overrides) the earliest indexed village wins
     */
    public @Nullable Village villageAt(@NotNull UUID worldId, int blockX, int blockZ) {
        ConcurrentHashMap<Long, Village[]> chunks = worlds.get(worldId);
        if (chunks == null) {
            return null;
        }
        Village[] bucket = chunks.get(ChunkPos.key(blockX >> 4, blockZ >> 4));
        if (bucket == null) {
            return null;
        }
        for (Village village : bucket) {
            if (village.bounds().contains(worldId, blockX, blockZ)) {
                return village;
            }
        }
        return null;
    }

    /**
     * @param worldId world
     * @param chunkX  chunk X
     * @param chunkZ  chunk Z
     * @return villages whose bounds touch the chunk (possibly empty)
     */
    public @NotNull List<Village> villagesInChunk(@NotNull UUID worldId, int chunkX, int chunkZ) {
        ConcurrentHashMap<Long, Village[]> chunks = worlds.get(worldId);
        if (chunks == null) {
            return List.of();
        }
        Village[] bucket = chunks.getOrDefault(ChunkPos.key(chunkX, chunkZ), EMPTY);
        return List.of(bucket);
    }

    /**
     * Finds villages whose centre lies within {@code radius} blocks of a point.
     *
     * @param worldId world
     * @param blockX  block X
     * @param blockZ  block Z
     * @param radius  search radius in blocks, {@code >= 0}
     * @param all     every registered village to scan (the index only stores chunk buckets); the
     *                manager passes its world list
     * @return matching villages sorted by distance, nearest first
     */
    static @NotNull List<Village> nearestCentres(@NotNull UUID worldId, int blockX, int blockZ, int radius,
                                                 @NotNull Iterable<Village> all) {
        long maxSq = (long) radius * radius;
        List<Village> result = new ArrayList<>();
        for (Village village : all) {
            VillageBounds bounds = village.bounds();
            if (!bounds.worldId().equals(worldId)) {
                continue;
            }
            long dx = (long) bounds.center().x() - blockX;
            long dz = (long) bounds.center().z() - blockZ;
            if (dx * dx + dz * dz <= maxSq) {
                result.add(village);
            }
        }
        result.sort((a, b) -> Long.compare(distanceSq(a, blockX, blockZ), distanceSq(b, blockX, blockZ)));
        return result;
    }

    /**
     * @return number of indexed villages
     */
    public synchronized int size() {
        return indexedBounds.size();
    }

    private void removeFromChunks(UUID villageId, VillageBounds bounds) {
        ConcurrentHashMap<Long, Village[]> chunks = worlds.get(bounds.worldId());
        if (chunks == null) {
            return;
        }
        for (int cx = bounds.minChunkX(); cx <= bounds.maxChunkX(); cx++) {
            for (int cz = bounds.minChunkZ(); cz <= bounds.maxChunkZ(); cz++) {
                chunks.computeIfPresent(ChunkPos.key(cx, cz), (key, bucket) -> without(bucket, villageId));
            }
        }
        if (chunks.isEmpty()) {
            worlds.remove(bounds.worldId(), chunks);
        }
    }

    private static Village[] append(Village[] existing, Village[] addition) {
        for (Village village : existing) {
            if (village.id().equals(addition[0].id())) {
                return existing;
            }
        }
        Village[] result = Arrays.copyOf(existing, existing.length + 1);
        result[existing.length] = addition[0];
        return result;
    }

    /** Returns {@code null} when the bucket becomes empty, which removes the map entry. */
    private static Village[] without(Village[] bucket, UUID villageId) {
        int index = -1;
        for (int i = 0; i < bucket.length; i++) {
            if (bucket[i].id().equals(villageId)) {
                index = i;
                break;
            }
        }
        if (index < 0) {
            return bucket;
        }
        if (bucket.length == 1) {
            return null;
        }
        Village[] result = new Village[bucket.length - 1];
        System.arraycopy(bucket, 0, result, 0, index);
        System.arraycopy(bucket, index + 1, result, index, bucket.length - index - 1);
        return result;
    }

    private static boolean chunkTouchesCircle(VillageBounds bounds, int chunkX, int chunkZ) {
        int minX = chunkX << 4;
        int minZ = chunkZ << 4;
        long nearestX = Math.max(minX, Math.min(bounds.center().x(), minX + 15));
        long nearestZ = Math.max(minZ, Math.min(bounds.center().z(), minZ + 15));
        long dx = nearestX - bounds.center().x();
        long dz = nearestZ - bounds.center().z();
        return dx * dx + dz * dz <= (long) bounds.radius() * bounds.radius();
    }

    private static long distanceSq(Village village, int x, int z) {
        long dx = (long) village.bounds().center().x() - x;
        long dz = (long) village.bounds().center().z() - z;
        return dx * dx + dz * dz;
    }
}

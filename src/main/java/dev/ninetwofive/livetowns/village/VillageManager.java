package dev.ninetwofive.livetowns.village;

import dev.ninetwofive.livetowns.config.PluginSettings;
import dev.ninetwofive.livetowns.domain.BlockPos;
import dev.ninetwofive.livetowns.domain.VillageBounds;
import dev.ninetwofive.livetowns.domain.village.Village;
import java.util.Collection;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import org.bukkit.Location;
import org.bukkit.World;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

/**
 * Registry of all loaded villages with lookup by id, by name (case-insensitive) and by position.
 *
 * <p>Reads are lock-free and safe from any thread. Mutations (register, remove, rename, resize) are
 * serialised on the manager so the id, name and spatial indexes always agree.</p>
 */
public final class VillageManager {

    private final Map<UUID, Village> byId = new ConcurrentHashMap<>();
    private final Map<String, Village> byName = new ConcurrentHashMap<>();
    private final Map<UUID, Set<Village>> byWorld = new ConcurrentHashMap<>();
    private final VillageIndex index = new VillageIndex();

    // ------------------------------------------------------------------ mutation

    /**
     * Registers a loaded or newly founded village.
     *
     * @param village the village
     * @throws IllegalArgumentException if a village with the same id or name is already registered
     */
    public synchronized void register(@NotNull Village village) {
        Objects.requireNonNull(village, "village");
        if (byId.containsKey(village.id())) {
            throw new IllegalArgumentException("Village " + village.id() + " is already registered");
        }
        String nameKey = nameKey(village.name());
        if (byName.containsKey(nameKey)) {
            throw new IllegalArgumentException("A village named '" + village.name() + "' already exists");
        }
        byId.put(village.id(), village);
        byName.put(nameKey, village);
        byWorld.computeIfAbsent(village.bounds().worldId(), key -> ConcurrentHashMap.newKeySet()).add(village);
        index.index(village);
    }

    /**
     * Removes a village from all indexes.
     *
     * @param villageId the village id
     * @return the removed village, if it was registered
     */
    public synchronized @NotNull Optional<Village> unregister(@NotNull UUID villageId) {
        Village village = byId.remove(villageId);
        if (village == null) {
            return Optional.empty();
        }
        byName.remove(nameKey(village.name()), village);
        Set<Village> world = byWorld.get(village.bounds().worldId());
        if (world != null) {
            world.remove(village);
            if (world.isEmpty()) {
                byWorld.remove(village.bounds().worldId(), world);
            }
        }
        index.remove(villageId);
        return Optional.of(village);
    }

    /**
     * Removes every village (plugin disable / full reload).
     */
    public synchronized void clear() {
        byId.clear();
        byName.clear();
        byWorld.clear();
        index.clear();
    }

    /**
     * Renames a village, keeping the name index consistent.
     *
     * @param village the village
     * @param newName new name
     * @return {@code false} if another village already uses that name
     */
    public synchronized boolean rename(@NotNull Village village, @NotNull String newName) {
        requireRegistered(village);
        String newKey = nameKey(newName);
        Village holder = byName.get(newKey);
        if (holder != null && holder != village) {
            return false;
        }
        byName.remove(nameKey(village.name()), village);
        village.rename(newName);
        byName.put(nameKey(village.name()), village);
        return true;
    }

    /**
     * Changes a village's radius and re-indexes it.
     *
     * @param village       the village
     * @param newRadius     new radius
     * @param allowOverlap  {@code true} to skip the overlap check (admin override)
     * @return the village it would overlap, if the change was refused; empty on success
     */
    public synchronized @NotNull Optional<Village> resize(@NotNull Village village, int newRadius,
                                                          boolean allowOverlap) {
        requireRegistered(village);
        VillageBounds proposed = village.bounds().withRadius(newRadius);
        if (!allowOverlap) {
            Optional<Village> conflict = overlapping(proposed, village.id());
            if (conflict.isPresent()) {
                return conflict;
            }
        }
        village.setBounds(proposed);
        index.index(village);
        return Optional.empty();
    }

    /**
     * @param village   the village
     * @param newRadius proposed radius
     * @return {@code true} if the village could grow to {@code newRadius} without overlapping another
     *         village or exceeding nothing else; does not change anything
     */
    public boolean canResize(@NotNull Village village, int newRadius) {
        return newRadius >= 1 && overlapping(village.bounds().withRadius(newRadius), village.id()).isEmpty();
    }

    // ------------------------------------------------------------------ lookup

    /**
     * @param villageId a village id
     * @return the village, if registered
     */
    public @NotNull Optional<Village> byId(@NotNull UUID villageId) {
        return Optional.ofNullable(byId.get(villageId));
    }

    /**
     * @param name a village name (case-insensitive, surrounding whitespace ignored)
     * @return the village, if registered
     */
    public @NotNull Optional<Village> byName(@NotNull String name) {
        return Optional.ofNullable(byName.get(nameKey(name)));
    }

    /**
     * @return all registered villages (unmodifiable snapshot)
     */
    public @NotNull Collection<Village> all() {
        return List.copyOf(byId.values());
    }

    /**
     * @return number of registered villages
     */
    public int size() {
        return byId.size();
    }

    /**
     * @param worldId a world
     * @return villages in that world (unmodifiable snapshot)
     */
    public @NotNull List<Village> inWorld(@NotNull UUID worldId) {
        Set<Village> world = byWorld.get(worldId);
        return world == null ? List.of() : List.copyOf(world);
    }

    /**
     * Hot-path lookup; lock-free and allocation-free.
     *
     * @param worldId world
     * @param blockX  block X
     * @param blockZ  block Z
     * @return the village containing the column, or {@code null}
     */
    public @Nullable Village villageAt(@NotNull UUID worldId, int blockX, int blockZ) {
        return index.villageAt(worldId, blockX, blockZ);
    }

    /**
     * @param location a location
     * @return the village containing the location, or {@code null} (also for a location without a
     *         world)
     */
    public @Nullable Village villageAt(@NotNull Location location) {
        World world = location.getWorld();
        if (world == null) {
            return null;
        }
        return index.villageAt(world.getUID(), location.getBlockX(), location.getBlockZ());
    }

    /**
     * @param worldId world
     * @param chunkX  chunk X
     * @param chunkZ  chunk Z
     * @return villages whose bounds touch the chunk
     */
    public @NotNull List<Village> villagesInChunk(@NotNull UUID worldId, int chunkX, int chunkZ) {
        return index.villagesInChunk(worldId, chunkX, chunkZ);
    }

    /**
     * @param worldId world
     * @param blockX  block X
     * @param blockZ  block Z
     * @param radius  search radius in blocks
     * @return villages whose centre is within {@code radius}, nearest first
     */
    public @NotNull List<Village> nearby(@NotNull UUID worldId, int blockX, int blockZ, int radius) {
        if (radius < 0) {
            throw new IllegalArgumentException("radius must be >= 0");
        }
        Set<Village> world = byWorld.get(worldId);
        return world == null ? List.of() : VillageIndex.nearestCentres(worldId, blockX, blockZ, radius, world);
    }

    /**
     * @param worldId world
     * @param blockX  block X
     * @param blockZ  block Z
     * @return the village with the nearest centre in the world, if any
     */
    public @NotNull Optional<Village> nearest(@NotNull UUID worldId, int blockX, int blockZ) {
        Set<Village> world = byWorld.get(worldId);
        if (world == null || world.isEmpty()) {
            return Optional.empty();
        }
        return VillageIndex.nearestCentres(worldId, blockX, blockZ, Integer.MAX_VALUE, world).stream().findFirst();
    }

    // ------------------------------------------------------------------ founding rules

    /**
     * Checks the configured founding rules. This does not reserve anything; call {@link #register}
     * under the same conditions right after (both are cheap) and handle its exception for the rare
     * race where two villages are founded at once.
     *
     * @param worldId   world
     * @param worldName world name (for the disabled-world list)
     * @param center    proposed centre
     * @param radius    proposed radius
     * @param name      proposed name
     * @param settings  current settings
     * @return the verdict
     */
    public @NotNull FoundingCheck checkFounding(@NotNull UUID worldId, @NotNull String worldName,
                                                @NotNull BlockPos center, int radius, @NotNull String name,
                                                @NotNull PluginSettings settings) {
        if (settings.general().isWorldDisabled(worldName)) {
            return new FoundingCheck(FoundingCheck.Result.WORLD_DISABLED, null);
        }
        if (byName.containsKey(nameKey(name))) {
            return new FoundingCheck(FoundingCheck.Result.NAME_TAKEN, byName.get(nameKey(name)));
        }
        List<Village> world = inWorld(worldId);
        int maxPerWorld = settings.villages().maxPerWorld();
        if (maxPerWorld > 0 && world.size() >= maxPerWorld) {
            return new FoundingCheck(FoundingCheck.Result.WORLD_LIMIT_REACHED, null);
        }
        long minDistanceSq = (long) settings.villages().minDistance() * settings.villages().minDistance();
        for (Village village : world) {
            if (village.bounds().center().horizontalDistanceSquared(center) < minDistanceSq) {
                return new FoundingCheck(FoundingCheck.Result.TOO_CLOSE, village);
            }
        }
        Optional<Village> overlap = overlapping(new VillageBounds(worldId, center, radius), null);
        return overlap.map(village -> new FoundingCheck(FoundingCheck.Result.OVERLAPS, village))
                .orElse(FoundingCheck.ALLOWED);
    }

    private Optional<Village> overlapping(VillageBounds bounds, @Nullable UUID ignore) {
        for (Village village : inWorld(bounds.worldId())) {
            if (!village.id().equals(ignore) && village.bounds().overlaps(bounds)) {
                return Optional.of(village);
            }
        }
        return Optional.empty();
    }

    private void requireRegistered(Village village) {
        Objects.requireNonNull(village, "village");
        if (byId.get(village.id()) != village) {
            throw new IllegalArgumentException("Village " + village.id() + " is not registered");
        }
    }

    private static String nameKey(String name) {
        return name.strip().toLowerCase(Locale.ROOT);
    }
}

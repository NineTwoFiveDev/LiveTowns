package dev.ninetwofive.livetowns.npc;

import dev.ninetwofive.livetowns.domain.BlockPos;
import dev.ninetwofive.livetowns.domain.BuildRotation;
import dev.ninetwofive.livetowns.domain.culture.BlueprintBlock;
import dev.ninetwofive.livetowns.domain.culture.BuildingBlueprint;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import org.jetbrains.annotations.NotNull;

/**
 * Finds places inside a building where an NPC can stand, from the blueprint alone. Reading the world
 * would need the building's region thread and loaded chunks; the blueprint is what the construction
 * system placed, so it is good enough and can be computed on any thread.
 *
 * <p>A spot is a blueprint column whose block is a floor with two passable blocks above it. Each
 * column contributes only its lowest spot. Spots under a roof come first (so villagers stand inside
 * rather than on top), then lower floors, then those nearest the middle of the footprint.
 */
public final class StandingSpots {

    private StandingSpots() {
    }

    /**
     * @param blueprint  the building's blueprint
     * @param origin     world position of the blueprint's (0, 0, 0) block
     * @param rotation   how the building was rotated
     * @param classifier what each block is like
     * @return standing spots in world coordinates, best first; empty if the building has none
     */
    public static @NotNull List<NpcSpot> find(@NotNull BuildingBlueprint blueprint, @NotNull BlockPos origin,
                                              @NotNull BuildRotation rotation, @NotNull BlockClassifier classifier) {
        Objects.requireNonNull(blueprint, "blueprint");
        Objects.requireNonNull(origin, "origin");
        Objects.requireNonNull(rotation, "rotation");
        Objects.requireNonNull(classifier, "classifier");
        int sizeX = blueprint.sizeX();
        int sizeY = blueprint.sizeY();
        int sizeZ = blueprint.sizeZ();
        // Column-major grid of block strings; null means the blueprint leaves that block untouched.
        String[] grid = new String[sizeX * sizeY * sizeZ];
        for (BlueprintBlock block : blueprint.blocks()) {
            grid[index(block.dx(), block.dy(), block.dz(), sizeY, sizeZ)] = block.blockData();
        }
        Map<String, Boolean> floors = new HashMap<>();
        Map<String, Boolean> passables = new HashMap<>();
        double centerX = (sizeX - 1) / 2.0;
        double centerZ = (sizeZ - 1) / 2.0;

        List<Candidate> candidates = new ArrayList<>();
        for (int dx = 0; dx < sizeX; dx++) {
            for (int dz = 0; dz < sizeZ; dz++) {
                for (int dy = 0; dy < sizeY; dy++) {
                    String floor = grid[index(dx, dy, dz, sizeY, sizeZ)];
                    if (floor == null || !floors.computeIfAbsent(floor, classifier::isFloor)) {
                        continue;
                    }
                    if (!passable(grid, dx, dy + 1, dz, sizeY, sizeZ, classifier, passables)
                            || !passable(grid, dx, dy + 2, dz, sizeY, sizeZ, classifier, passables)) {
                        continue;
                    }
                    boolean covered = false;
                    for (int above = dy + 3; above < sizeY && !covered; above++) {
                        String roof = grid[index(dx, above, dz, sizeY, sizeZ)];
                        covered = roof != null && floors.computeIfAbsent(roof, classifier::isFloor);
                    }
                    double ox = dx - centerX;
                    double oz = dz - centerZ;
                    candidates.add(new Candidate(dx, dy, dz, covered, ox * ox + oz * oz));
                    break;
                }
            }
        }
        candidates.sort(Comparator.comparing((Candidate c) -> !c.covered)
                .thenComparingInt(c -> c.dy)
                .thenComparingDouble(c -> c.centerDistance)
                .thenComparingInt(c -> c.dx)
                .thenComparingInt(c -> c.dz));

        BlockPos centerOffset = rotation.apply((int) Math.floor(centerX), 0, (int) Math.floor(centerZ));
        double worldCenterX = origin.x() + centerOffset.x() + 0.5;
        double worldCenterZ = origin.z() + centerOffset.z() + 0.5;
        float doorYaw = yawOf(rotation.apply(0, 0, 1));
        List<NpcSpot> spots = new ArrayList<>(candidates.size());
        for (Candidate candidate : candidates) {
            BlockPos offset = rotation.apply(candidate.dx, candidate.dy, candidate.dz);
            double x = origin.x() + offset.x() + 0.5;
            double y = origin.y() + offset.y() + 1.0;
            double z = origin.z() + offset.z() + 0.5;
            double towardsX = worldCenterX - x;
            double towardsZ = worldCenterZ - z;
            float yaw = towardsX * towardsX + towardsZ * towardsZ < 0.25
                    ? doorYaw
                    : yaw(towardsX, towardsZ);
            spots.add(new NpcSpot(x, y, z, yaw));
        }
        return List.copyOf(spots);
    }

    /**
     * @param dx X component of a direction
     * @param dz Z component of a direction
     * @return the Minecraft yaw, in degrees within [-180, 180), that faces along the direction
     */
    public static float yaw(double dx, double dz) {
        float yaw = (float) Math.toDegrees(Math.atan2(-dx, dz));
        return wrap(yaw);
    }

    /**
     * @param degrees any angle
     * @return the same angle within [-180, 180)
     */
    public static float wrap(float degrees) {
        float wrapped = degrees % 360.0F;
        if (wrapped >= 180.0F) {
            wrapped -= 360.0F;
        } else if (wrapped < -180.0F) {
            wrapped += 360.0F;
        }
        return wrapped;
    }

    private static float yawOf(BlockPos direction) {
        return yaw(direction.x(), direction.z());
    }

    private static boolean passable(String[] grid, int dx, int dy, int dz, int sizeY, int sizeZ,
                                    BlockClassifier classifier, Map<String, Boolean> cache) {
        if (dy >= sizeY) {
            // Above the blueprint: open air in a finished village.
            return true;
        }
        String block = grid[index(dx, dy, dz, sizeY, sizeZ)];
        return block == null || cache.computeIfAbsent(block, classifier::isPassable);
    }

    private static int index(int dx, int dy, int dz, int sizeY, int sizeZ) {
        return (dx * sizeZ + dz) * sizeY + dy;
    }

    private record Candidate(int dx, int dy, int dz, boolean covered, double centerDistance) {
    }
}

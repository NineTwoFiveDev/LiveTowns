package dev.ninetwofive.livetowns.domain.village;

import dev.ninetwofive.livetowns.domain.BlockPos;
import dev.ninetwofive.livetowns.domain.BuildRotation;
import dev.ninetwofive.livetowns.domain.ResourceStack;
import dev.ninetwofive.livetowns.domain.culture.BuildingBlueprint;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

/**
 * Progress of one building project in a village.
 *
 * <p>Progress is split in two cursors so the unloaded simulation and the in-world builder can work
 * independently:</p>
 * <ul>
 *   <li>{@link #simulatedProgress()} – how many blocks the village has "built" according to the
 *       simulation (resources consumed, labour spent). Advances while the village is idle.</li>
 *   <li>{@link #placedProgress()} – how many of those blocks exist in the world. Only the builder
 *       advances it, on the owning region thread, and never past the simulated progress.</li>
 * </ul>
 * <p>When an idle village becomes live, the builder reconciles by placing blocks from
 * {@code placedProgress} up to {@code simulatedProgress} at the reconcile rate.</p>
 *
 * <p>Not thread-safe on its own; owned and guarded by its {@link Village}.</p>
 */
public final class ConstructionTask {

    private final UUID id;
    private final String blueprintId;
    private final BlockPos origin;
    private final BuildRotation rotation;
    private final int totalBlocks;
    private final Instant createdAt;
    private final @Nullable UUID replacesBuilding;
    private ConstructionState state;
    private int simulatedProgress;
    private int placedProgress;
    private boolean resourcesPaid;

    /**
     * Creates a new, queued task.
     *
     * @param blueprint        what to build
     * @param origin           world position of the blueprint origin
     * @param rotation         rotation around the origin
     * @param replacesBuilding building being upgraded (removed on completion), or {@code null}
     * @param now              creation time
     * @return the task
     */
    public static @NotNull ConstructionTask create(@NotNull BuildingBlueprint blueprint, @NotNull BlockPos origin,
                                                   @NotNull BuildRotation rotation,
                                                   @Nullable UUID replacesBuilding, @NotNull Instant now) {
        return new ConstructionTask(UUID.randomUUID(), blueprint.id(), origin, rotation, blueprint.blockCount(),
                now, replacesBuilding, ConstructionState.QUEUED, 0, 0, false);
    }

    /**
     * Restores a task from storage.
     *
     * @param id                task id
     * @param blueprintId       blueprint id
     * @param origin            origin
     * @param rotation          rotation
     * @param totalBlocks       block count of the blueprint when the task was created
     * @param createdAt         creation time
     * @param replacesBuilding  building being upgraded, or {@code null}
     * @param state             state
     * @param simulatedProgress simulated cursor
     * @param placedProgress    placed cursor
     * @param resourcesPaid     whether the up-front cost has been paid
     */
    public ConstructionTask(@NotNull UUID id, @NotNull String blueprintId, @NotNull BlockPos origin,
                            @NotNull BuildRotation rotation, int totalBlocks, @NotNull Instant createdAt,
                            @Nullable UUID replacesBuilding, @NotNull ConstructionState state,
                            int simulatedProgress, int placedProgress, boolean resourcesPaid) {
        this.id = Objects.requireNonNull(id, "id");
        this.blueprintId = Objects.requireNonNull(blueprintId, "blueprintId");
        this.origin = Objects.requireNonNull(origin, "origin");
        this.rotation = Objects.requireNonNull(rotation, "rotation");
        this.createdAt = Objects.requireNonNull(createdAt, "createdAt");
        this.state = Objects.requireNonNull(state, "state");
        if (totalBlocks < 1) {
            throw new IllegalArgumentException("totalBlocks must be >= 1");
        }
        this.totalBlocks = totalBlocks;
        this.replacesBuilding = replacesBuilding;
        this.simulatedProgress = clamp(simulatedProgress, 0, totalBlocks);
        this.placedProgress = clamp(placedProgress, 0, this.simulatedProgress);
        this.resourcesPaid = resourcesPaid;
    }

    /** @return task id */
    public @NotNull UUID id() {
        return id;
    }

    /** @return blueprint id */
    public @NotNull String blueprintId() {
        return blueprintId;
    }

    /** @return world origin */
    public @NotNull BlockPos origin() {
        return origin;
    }

    /** @return rotation */
    public @NotNull BuildRotation rotation() {
        return rotation;
    }

    /** @return number of block operations */
    public int totalBlocks() {
        return totalBlocks;
    }

    /** @return creation time */
    public @NotNull Instant createdAt() {
        return createdAt;
    }

    /** @return building being upgraded, or {@code null} */
    public @Nullable UUID replacesBuilding() {
        return replacesBuilding;
    }

    /** @return current state */
    public @NotNull ConstructionState state() {
        return state;
    }

    /** @return blocks completed by the simulation */
    public int simulatedProgress() {
        return simulatedProgress;
    }

    /** @return blocks present in the world */
    public int placedProgress() {
        return placedProgress;
    }

    /** @return blocks simulated but not yet placed in the world */
    public int pendingPlacements() {
        return simulatedProgress - placedProgress;
    }

    /** @return whether the up-front resource cost has been paid */
    public boolean resourcesPaid() {
        return resourcesPaid;
    }

    /** @return simulated progress in {@code [0, 1]} */
    public double fraction() {
        return (double) simulatedProgress / totalBlocks;
    }

    /**
     * Moves to a new state.
     *
     * @param next new state
     * @throws IllegalStateException if the task is already terminal
     */
    public void setState(@NotNull ConstructionState next) {
        Objects.requireNonNull(next, "next");
        if (state.isTerminal() && next != state) {
            throw new IllegalStateException("Task " + id + " is " + state + " and cannot become " + next);
        }
        state = next;
    }

    /**
     * Marks the up-front cost as paid.
     */
    public void markResourcesPaid() {
        resourcesPaid = true;
    }

    /**
     * Advances the simulated cursor.
     *
     * @param blocks blocks to add, {@code >= 0}
     * @return blocks actually added
     */
    public int advanceSimulated(int blocks) {
        if (blocks < 0) {
            throw new IllegalArgumentException("blocks must be >= 0");
        }
        int added = Math.min(blocks, totalBlocks - simulatedProgress);
        simulatedProgress += added;
        return added;
    }

    /**
     * Records that the next {@code blocks} placements happened in the world. If the simulation is
     * behind (live building), it is pulled forward with it.
     *
     * @param blocks blocks placed, {@code >= 0}
     * @return blocks actually recorded
     */
    public int advancePlaced(int blocks) {
        if (blocks < 0) {
            throw new IllegalArgumentException("blocks must be >= 0");
        }
        int added = Math.min(blocks, totalBlocks - placedProgress);
        placedProgress += added;
        simulatedProgress = Math.max(simulatedProgress, placedProgress);
        if (placedProgress == totalBlocks) {
            state = ConstructionState.COMPLETED;
        }
        return added;
    }

    /**
     * @return {@code true} once every block has been placed in the world
     */
    public boolean isFullyPlaced() {
        return placedProgress == totalBlocks;
    }

    /**
     * Resources still owed for the blocks not yet simulated, assuming the cost is spread evenly
     * over the build. Used for "pay as you build" mode.
     *
     * @param blueprint the task's blueprint
     * @param blocks    blocks about to be simulated
     * @return resources for those blocks (each stack at least 1 if the share is non-zero)
     */
    public @NotNull List<ResourceStack> costFor(@NotNull BuildingBlueprint blueprint, int blocks) {
        if (blocks <= 0) {
            return List.of();
        }
        int from = simulatedProgress;
        int to = Math.min(totalBlocks, simulatedProgress + blocks);
        List<ResourceStack> result = new ArrayList<>();
        for (ResourceStack stack : blueprint.cost()) {
            // Amount owed for [from, to): difference of cumulative shares, so rounding never drifts.
            long before = (long) stack.amount() * from / totalBlocks;
            long after = (long) stack.amount() * to / totalBlocks;
            long owed = after - before;
            if (owed > 0) {
                result.add(new ResourceStack(stack.material(), (int) owed));
            }
        }
        return result;
    }

    private static int clamp(int value, int min, int max) {
        return Math.max(min, Math.min(max, value));
    }

    @Override
    public String toString() {
        return "ConstructionTask[" + blueprintId + " @ " + origin.serialize() + ", " + state + ", "
                + placedProgress + '/' + simulatedProgress + '/' + totalBlocks + ']';
    }
}

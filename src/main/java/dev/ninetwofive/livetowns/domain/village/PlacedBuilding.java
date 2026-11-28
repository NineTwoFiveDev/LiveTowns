package dev.ninetwofive.livetowns.domain.village;

import dev.ninetwofive.livetowns.domain.BlockPos;
import dev.ninetwofive.livetowns.domain.BuildRotation;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;
import org.jetbrains.annotations.NotNull;

/**
 * A completed building standing in a village.
 *
 * @param id          stable building id
 * @param blueprintId culture blueprint id
 * @param origin      world position of the blueprint origin
 * @param rotation    rotation it was built with
 * @param completedAt when construction finished
 */
public record PlacedBuilding(@NotNull UUID id, @NotNull String blueprintId, @NotNull BlockPos origin,
                             @NotNull BuildRotation rotation, @NotNull Instant completedAt) {

    /** Canonical constructor; validates arguments. */
    public PlacedBuilding {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(blueprintId, "blueprintId");
        Objects.requireNonNull(origin, "origin");
        Objects.requireNonNull(rotation, "rotation");
        Objects.requireNonNull(completedAt, "completedAt");
    }
}

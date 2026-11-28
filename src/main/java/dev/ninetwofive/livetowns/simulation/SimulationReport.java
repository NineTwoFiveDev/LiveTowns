package dev.ninetwofive.livetowns.simulation;

import dev.ninetwofive.livetowns.domain.village.ConstructionTask;
import dev.ninetwofive.livetowns.domain.village.VillagerProfile;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import org.bukkit.Material;
import org.jetbrains.annotations.NotNull;

/**
 * What one simulation call did, for notifications, debug logging and tests.
 *
 * @param simulated       game time simulated (after the catch-up cap)
 * @param skipped         time dropped by the catch-up cap
 * @param produced        resources added
 * @param consumed        resources removed (work inputs, construction, growth)
 * @param blocksSimulated construction blocks completed by labour
 * @param newVillagers    villagers that joined
 * @param tasksStarted    projects planned and queued
 * @param tasksFinished   projects whose simulated progress reached 100%
 */
public record SimulationReport(@NotNull Duration simulated, @NotNull Duration skipped,
                               @NotNull Map<Material, Long> produced, @NotNull Map<Material, Long> consumed,
                               int blocksSimulated, @NotNull List<VillagerProfile> newVillagers,
                               @NotNull List<ConstructionTask> tasksStarted,
                               @NotNull List<ConstructionTask> tasksFinished) {

    /** Report for a call that did nothing. */
    public static final SimulationReport EMPTY = new SimulationReport(Duration.ZERO, Duration.ZERO, Map.of(), Map.of(),
            0, List.of(), List.of(), List.of());

    /** Canonical constructor; defensively copies. */
    public SimulationReport {
        produced = Map.copyOf(produced);
        consumed = Map.copyOf(consumed);
        newVillagers = List.copyOf(newVillagers);
        tasksStarted = List.copyOf(tasksStarted);
        tasksFinished = List.copyOf(tasksFinished);
    }

    /**
     * @return {@code true} if nothing changed
     */
    public boolean isEmpty() {
        return produced.isEmpty() && consumed.isEmpty() && blocksSimulated == 0 && newVillagers.isEmpty()
                && tasksStarted.isEmpty() && tasksFinished.isEmpty();
    }
}

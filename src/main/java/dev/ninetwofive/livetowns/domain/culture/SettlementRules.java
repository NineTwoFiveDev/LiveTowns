package dev.ninetwofive.livetowns.domain.culture;

import dev.ninetwofive.livetowns.domain.ResourceStack;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import org.jetbrains.annotations.NotNull;

/**
 * How a culture's villages start and grow.
 *
 * @param villagerNames     pool of villager names; never empty
 * @param startingResources ledger contents of a newly founded village
 * @param startingVillagers role id to number of villagers a new village starts with
 * @param growthInterval    how often a village with free housing may gain a villager
 * @param growthFood        resources consumed for each new villager; growth stalls without them
 */
public record SettlementRules(@NotNull List<String> villagerNames, @NotNull List<ResourceStack> startingResources,
                              @NotNull Map<String, Integer> startingVillagers, @NotNull Duration growthInterval,
                              @NotNull List<ResourceStack> growthFood) {

    /** Default names used when a culture defines none. */
    public static final List<String> DEFAULT_NAMES = List.of("Alda", "Bertram", "Cecily", "Drogo", "Emma",
            "Fulk", "Gisela", "Hugh", "Isabel", "Jocelyn", "Lambert", "Matilda", "Odo", "Petronilla", "Rainald",
            "Sibyl", "Tancred", "Walter");

    /** Canonical constructor; validates and defensively copies. */
    public SettlementRules {
        villagerNames = List.copyOf(villagerNames.isEmpty() ? DEFAULT_NAMES : villagerNames);
        startingResources = List.copyOf(startingResources);
        startingVillagers = Map.copyOf(startingVillagers);
        growthFood = List.copyOf(growthFood);
        Objects.requireNonNull(growthInterval, "growthInterval");
        if (growthInterval.isNegative() || growthInterval.isZero()) {
            throw new IllegalArgumentException("growthInterval must be positive");
        }
        for (Map.Entry<String, Integer> entry : startingVillagers.entrySet()) {
            if (entry.getValue() < 1) {
                throw new IllegalArgumentException("starting villagers for '" + entry.getKey() + "' must be >= 1");
            }
        }
    }

    /**
     * @return rules with default names, no starting resources or villagers, and 10-minute growth
     *         without food
     */
    public static @NotNull SettlementRules defaults() {
        return new SettlementRules(DEFAULT_NAMES, List.of(), Map.of(), Duration.ofMinutes(10), List.of());
    }
}

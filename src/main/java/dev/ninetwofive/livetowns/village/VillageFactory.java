package dev.ninetwofive.livetowns.village;

import dev.ninetwofive.livetowns.config.PluginSettings;
import dev.ninetwofive.livetowns.domain.BlockPos;
import dev.ninetwofive.livetowns.domain.ResourceStack;
import dev.ninetwofive.livetowns.domain.VillageBounds;
import dev.ninetwofive.livetowns.domain.culture.Culture;
import dev.ninetwofive.livetowns.domain.culture.VillagerRole;
import dev.ninetwofive.livetowns.domain.village.Village;
import dev.ninetwofive.livetowns.simulation.VillageSimulation;
import java.time.Instant;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.function.Consumer;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

/**
 * Founds new villages: checks the founding rules, creates the village with its culture's starting
 * resources and villagers, queues the town hall and registers it.
 */
public final class VillageFactory {

    private final VillageManager manager;
    private final VillageSimulation simulation;
    private volatile Consumer<Village> foundedListener = village -> { };

    /**
     * Outcome of a founding attempt.
     *
     * @param check   the rule check
     * @param village the new village if founding succeeded, otherwise {@code null}
     */
    public record Result(@NotNull FoundingCheck check, @Nullable Village village) {

        /** @return {@code true} if a village was founded */
        public boolean success() {
            return village != null;
        }
    }

    /**
     * @param manager    the village manager
     * @param simulation the simulation (used to plan the town hall)
     */
    public VillageFactory(@NotNull VillageManager manager, @NotNull VillageSimulation simulation) {
        this.manager = Objects.requireNonNull(manager, "manager");
        this.simulation = Objects.requireNonNull(simulation, "simulation");
    }

    /**
     * Sets the callback run after each successful founding, once the village is registered. The
     * plugin uses it to save new villages straight away instead of waiting for the next auto-save.
     *
     * @param listener the callback; must not block
     */
    public void onFounded(@NotNull Consumer<Village> listener) {
        this.foundedListener = Objects.requireNonNull(listener, "listener");
    }

    /**
     * Founds a village.
     *
     * @param culture   its culture
     * @param name      name, or {@code null} to pick an unused one from the culture
     * @param worldId   world
     * @param worldName world name
     * @param center    town hall centre (ground level)
     * @param settings  current settings
     * @param now       founding time
     * @return the outcome
     */
    public synchronized @NotNull Result found(@NotNull Culture culture, @Nullable String name, @NotNull UUID worldId,
                                              @NotNull String worldName, @NotNull BlockPos center,
                                              @NotNull PluginSettings settings, @NotNull Instant now) {
        String chosen = name == null || name.isBlank() ? pickName(culture) : name.strip();
        int radius = settings.villages().defaultRadius();
        FoundingCheck check = manager.checkFounding(worldId, worldName, center, radius, chosen, settings);
        if (!check.allowed()) {
            return new Result(check, null);
        }
        Village village = new Village(UUID.randomUUID(), chosen, culture.id(), new VillageBounds(worldId, center, radius),
                now, now, VillageSimulation.BASE_LEDGER_CAPACITY);
        village.runLocked(() -> {
            village.withLedger(ledger -> {
                ledger.setCapacityPerResource(VillageSimulation.ledgerCapacity(village, culture)
                        + culture.townHall().storageCapacity());
                for (ResourceStack stack : culture.settlement().startingResources()) {
                    ledger.add(stack.material(), stack.amount());
                }
                return null;
            });
            for (Map.Entry<String, Integer> entry : culture.settlement().startingVillagers().entrySet()) {
                VillagerRole role = culture.roles().get(entry.getKey());
                for (int i = 0; i < entry.getValue(); i++) {
                    village.putVillager(VillageSimulation.newVillager(village, culture, role));
                }
            }
            simulation.planAndQueue(village, culture, settings, (x, z) -> center.y(), r -> false, r -> false);
        });
        try {
            manager.register(village);
        } catch (IllegalArgumentException race) {
            return new Result(new FoundingCheck(FoundingCheck.Result.NAME_TAKEN, null), null);
        }
        foundedListener.accept(village);
        return new Result(FoundingCheck.ALLOWED, village);
    }

    private String pickName(Culture culture) {
        for (String candidate : culture.villageNames()) {
            if (manager.byName(candidate).isEmpty()) {
                return candidate;
            }
        }
        String base = culture.villageNames().getFirst();
        for (int i = 2; ; i++) {
            String candidate = base + " " + toRoman(i);
            if (manager.byName(candidate).isEmpty()) {
                return candidate;
            }
        }
    }

    private static String toRoman(int value) {
        int[] numbers = {1000, 900, 500, 400, 100, 90, 50, 40, 10, 9, 5, 4, 1};
        String[] letters = {"M", "CM", "D", "CD", "C", "XC", "L", "XL", "X", "IX", "V", "IV", "I"};
        StringBuilder result = new StringBuilder();
        int remaining = value;
        for (int i = 0; i < numbers.length; i++) {
            while (remaining >= numbers[i]) {
                result.append(letters[i]);
                remaining -= numbers[i];
            }
        }
        return result.toString();
    }
}

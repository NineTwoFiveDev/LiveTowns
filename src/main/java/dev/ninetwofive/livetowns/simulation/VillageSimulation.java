package dev.ninetwofive.livetowns.simulation;

import dev.ninetwofive.livetowns.config.PluginSettings;
import dev.ninetwofive.livetowns.domain.ResourceLedger;
import dev.ninetwofive.livetowns.domain.ResourceStack;
import dev.ninetwofive.livetowns.domain.culture.BuildingBlueprint;
import dev.ninetwofive.livetowns.domain.culture.Culture;
import dev.ninetwofive.livetowns.domain.culture.SettlementRules;
import dev.ninetwofive.livetowns.domain.culture.TradeOffer;
import dev.ninetwofive.livetowns.domain.culture.VillagerRole;
import dev.ninetwofive.livetowns.domain.village.ConstructionState;
import dev.ninetwofive.livetowns.domain.village.ConstructionTask;
import dev.ninetwofive.livetowns.domain.village.PlacedBuilding;
import dev.ninetwofive.livetowns.domain.village.SimulationCarry;
import dev.ninetwofive.livetowns.domain.village.Village;
import dev.ninetwofive.livetowns.domain.village.VillagerProfile;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Random;
import java.util.UUID;
import java.util.function.IntPredicate;
import org.bukkit.Material;
import org.jetbrains.annotations.NotNull;

/**
 * The village economy as pure maths: work cycles, population growth, construction labour and
 * planning. It never touches the world, so it runs on async workers for idle villages.
 *
 * <p>Fractional progress is carried in {@link SimulationCarry}, so slicing time differently gives
 * the same totals: simulating in calls that are multiples of {@link #MAX_STEP} is exact, and finer
 * slices only change the order in which production and construction share scarce resources.</p>
 *
 * <p>Long absences are simulated in steps of at most {@link #MAX_STEP}, so production made early in
 * the absence can pay for construction later in it, and are capped at
 * {@code simulation.max-catch-up-hours}.</p>
 *
 * <p>Every method locks the village for its whole duration, so a step is atomic with respect to
 * the builder, commands and saving.</p>
 */
public final class VillageSimulation {

    /** Longest slice of time simulated in one step. */
    public static final Duration MAX_STEP = Duration.ofMinutes(5);

    /** Ledger capacity per resource before any storage building. */
    public static final long BASE_LEDGER_CAPACITY = 256;

    /** Safety cap on villagers gained in one step. */
    private static final int MAX_GROWTH_PER_STEP = 8;

    private final BuildingPlanner planner = new BuildingPlanner();

    /**
     * Who builds blocks for the village during a simulation call.
     */
    public enum Mode {
        /** Nobody is near: the simulation also performs construction labour and planning. */
        IDLE,
        /** Players are near: the in-world builder does construction; the simulation only produces and grows. */
        LIVE
    }

    /**
     * Advances a village from its {@code lastSimulated} time to {@code now}.
     *
     * @param village   the village
     * @param culture   its culture
     * @param settings  current settings
     * @param now       target time
     * @param mode      who does construction
     * @param canGrowTo whether the village may grow to a radius (idle planning only)
     * @param onGrow    applies a radius change through the village manager (idle planning only)
     * @return what happened
     */
    public @NotNull SimulationReport advance(@NotNull Village village, @NotNull Culture culture,
                                             @NotNull PluginSettings settings, @NotNull Instant now,
                                             @NotNull Mode mode, @NotNull IntPredicate canGrowTo,
                                             @NotNull IntPredicate onGrow) {
        Objects.requireNonNull(now, "now");
        return village.withLock(() -> {
            Instant from = village.lastSimulated();
            if (!now.isAfter(from)) {
                return SimulationReport.EMPTY;
            }
            Duration elapsed = Duration.between(from, now);
            Duration cap = settings.simulation().maxCatchUp();
            Duration skipped = Duration.ZERO;
            if (mode == Mode.IDLE && elapsed.compareTo(cap) > 0) {
                skipped = elapsed.minus(cap);
                elapsed = cap;
            }
            Accumulator acc = new Accumulator();
            double multiplier = mode == Mode.IDLE ? settings.simulation().idleProductionMultiplier() : 1.0D;
            Duration remaining = elapsed;
            while (!remaining.isZero() && !remaining.isNegative()) {
                Duration step = remaining.compareTo(MAX_STEP) > 0 ? MAX_STEP : remaining;
                long stepMillis = step.toMillis();
                updateCapacity(village, culture);
                produce(village, culture, stepMillis, multiplier, acc);
                grow(village, culture, settings, stepMillis, acc);
                restock(village, culture, settings, stepMillis);
                if (mode == Mode.IDLE && settings.construction().enabled() && !village.constructionPaused()) {
                    construct(village, culture, settings, stepMillis, canGrowTo, onGrow, acc);
                }
                remaining = remaining.minus(step);
            }
            assignBuildings(village, culture);
            village.setLastSimulated(now);
            village.decayReputations(settings.reputation(), now);
            return new SimulationReport(elapsed, skipped, acc.produced, acc.consumed, acc.blocks, acc.villagers,
                    acc.started, acc.finished);
        });
    }

    private static void updateCapacity(Village village, Culture culture) {
        long capacity = ledgerCapacity(village, culture);
        village.withLedger(ledger -> {
            if (ledger.capacityPerResource() != capacity) {
                ledger.setCapacityPerResource(capacity);
            }
            return null;
        });
    }

    // ------------------------------------------------------------------ market

    /**
     * Moves every trade offer's stock back towards its base stock, a quarter of the base (at least
     * one trade) per {@code trading.restock-interval}. An offer tied to a role only restocks while
     * the village has a villager in that role: no smith, no iron for sale.
     */
    private static void restock(Village village, Culture culture, PluginSettings settings, long millis) {
        SimulationCarry carry = village.simulationCarry();
        long interval = settings.trading().restockInterval().toMillis();
        long progress = carry.restockMillis() + millis;
        long rounds = progress / interval;
        carry.setRestockMillis(progress % interval);
        if (rounds == 0) {
            return;
        }
        for (TradeOffer offer : culture.trades().values()) {
            if (offer.role() != null && village.countRole(offer.role()) == 0) {
                continue;
            }
            int current = village.stock(offer.id(), offer.baseStock());
            if (current >= offer.baseStock()) {
                continue;
            }
            long step = Math.max(1, (offer.baseStock() + 3) / 4);
            village.setStock(offer.id(), (int) Math.min(offer.baseStock(), current + step * rounds));
        }
    }

    // ------------------------------------------------------------------ production

    private static void produce(Village village, Culture culture, long millis, double multiplier, Accumulator acc) {
        SimulationCarry carry = village.simulationCarry();
        Map<String, Integer> slots = workplaceSlots(village, culture);
        for (VillagerRole role : culture.roles().values()) {
            int workers = Math.min(village.countRole(role.id()), slots.getOrDefault(role.id(), 0));
            if (workers == 0 || role.produces().isEmpty()) {
                carry.setRoleMillis(role.id(), 0);
                continue;
            }
            long cycleMillis = role.cycleSeconds() * 1000L;
            long progress = carry.roleMillis(role.id()) + millis;
            long cycles = progress / cycleMillis;
            carry.setRoleMillis(role.id(), progress % cycleMillis);
            if (cycles == 0) {
                continue;
            }
            long runs = cycles * workers;
            long affordable = runs;
            for (ResourceStack input : role.consumes()) {
                affordable = Math.min(affordable, village.stored(input.material()) / input.amount());
            }
            if (affordable <= 0) {
                continue;
            }
            final long work = affordable;
            village.withLedger(ledger -> {
                for (ResourceStack input : role.consumes()) {
                    long removed = ledger.removeUpTo(input.material(), input.amount() * work);
                    acc.consumed.merge(input.material(), removed, Long::sum);
                }
                for (ResourceStack output : role.produces()) {
                    long amount = (long) Math.floor(output.amount() * work * multiplier);
                    long added = ledger.add(output.material(), amount);
                    if (added > 0) {
                        acc.produced.merge(output.material(), added, Long::sum);
                    }
                }
                return null;
            });
        }
    }

    /**
     * Number of workers each role can employ: one per effective building hosting the role, capped by
     * the role's maximum; roles without a workplace may always employ their maximum.
     *
     * @param village the village
     * @param culture its culture
     * @return role id to slots
     */
    public static @NotNull Map<String, Integer> workplaceSlots(@NotNull Village village, @NotNull Culture culture) {
        Map<String, Integer> slots = new HashMap<>();
        for (String blueprintId : village.effectiveBlueprints()) {
            culture.building(blueprintId).ifPresent(blueprint -> {
                for (String role : blueprint.roles()) {
                    slots.merge(role, 1, Integer::sum);
                }
            });
        }
        for (VillagerRole role : culture.roles().values()) {
            int available = role.workplace() == null ? role.maxPerVillage() : slots.getOrDefault(role.id(), 0);
            slots.put(role.id(), Math.min(available, role.maxPerVillage()));
        }
        return slots;
    }

    /**
     * @param village the village
     * @param culture its culture
     * @return villagers the effective buildings can house
     */
    public static int housingCapacity(@NotNull Village village, @NotNull Culture culture) {
        int housing = 0;
        for (String blueprintId : village.effectiveBlueprints()) {
            housing += culture.building(blueprintId).map(BuildingBlueprint::housing).orElse(0);
        }
        return housing;
    }

    /**
     * @param village the village
     * @param culture its culture
     * @return per-resource ledger capacity: {@value #BASE_LEDGER_CAPACITY} plus the storage of every
     *         effective building
     */
    public static long ledgerCapacity(@NotNull Village village, @NotNull Culture culture) {
        long capacity = BASE_LEDGER_CAPACITY;
        for (String blueprintId : village.effectiveBlueprints()) {
            capacity += culture.building(blueprintId).map(BuildingBlueprint::storageCapacity).orElse(0);
        }
        return capacity;
    }

    // ------------------------------------------------------------------ homes and workplaces

    /**
     * Gives every villager a home and a place of work: any building whose blueprint lists the
     * villager's role (the chief works in the town hall, farmers on a field). Villagers keep
     * valid assignments; the others move into the building with the most free room (homes: by
     * housing, workplaces: the hosting building with the fewest workers). Buildings are compared by
     * id on ties so the result does not depend on iteration order.
     *
     * @param village the village; call while holding its lock or from its owning thread
     * @param culture its culture
     * @return how many villagers changed
     */
    public static int assignBuildings(@NotNull Village village, @NotNull Culture culture) {
        List<PlacedBuilding> buildings = new ArrayList<>(village.buildings());
        buildings.sort(java.util.Comparator.comparing(PlacedBuilding::id));
        Map<UUID, Integer> housingFree = new HashMap<>();
        Map<UUID, BuildingBlueprint> blueprints = new HashMap<>();
        for (PlacedBuilding building : buildings) {
            culture.building(building.blueprintId()).ifPresent(blueprint -> {
                blueprints.put(building.id(), blueprint);
                if (blueprint.housing() > 0) {
                    housingFree.put(building.id(), blueprint.housing());
                }
            });
        }
        Map<UUID, Integer> workers = new HashMap<>();
        List<VillagerProfile> villagers = new ArrayList<>(village.villagers());
        villagers.sort(java.util.Comparator.comparing(VillagerProfile::id));
        // First pass: keep what is still valid, so nobody is evicted by a newcomer.
        List<VillagerProfile> homeless = new ArrayList<>();
        List<VillagerProfile> jobless = new ArrayList<>();
        for (VillagerProfile villager : villagers) {
            UUID home = villager.homeBuilding();
            Integer free = home == null ? null : housingFree.get(home);
            if (free != null && free > 0) {
                housingFree.put(home, free - 1);
            } else {
                homeless.add(villager);
            }
            UUID work = villager.workBuilding();
            if (work != null && hosts(blueprints.get(work), villager.roleId())) {
                workers.merge(work, 1, Integer::sum);
            } else {
                jobless.add(villager);
            }
        }
        Map<UUID, VillagerProfile> changed = new HashMap<>();
        for (VillagerProfile villager : homeless) {
            UUID best = null;
            int bestFree = 0;
            for (PlacedBuilding building : buildings) {
                int free = housingFree.getOrDefault(building.id(), 0);
                if (free > bestFree) {
                    best = building.id();
                    bestFree = free;
                }
            }
            if (best != null) {
                housingFree.put(best, bestFree - 1);
            }
            if (!java.util.Objects.equals(best, villager.homeBuilding())) {
                changed.put(villager.id(), villager.withHome(best));
            }
        }
        for (VillagerProfile villager : jobless) {
            UUID best = null;
            int fewest = Integer.MAX_VALUE;
            for (PlacedBuilding building : buildings) {
                if (!hosts(blueprints.get(building.id()), villager.roleId())) {
                    continue;
                }
                int count = workers.getOrDefault(building.id(), 0);
                if (count < fewest) {
                    best = building.id();
                    fewest = count;
                }
            }
            if (best != null) {
                workers.merge(best, 1, Integer::sum);
            }
            VillagerProfile current = changed.getOrDefault(villager.id(), villager);
            if (!java.util.Objects.equals(best, current.workBuilding())) {
                changed.put(villager.id(), current.withWork(best));
            }
        }
        changed.values().forEach(village::putVillager);
        return changed.size();
    }

    private static boolean hosts(BuildingBlueprint blueprint, String roleId) {
        return blueprint != null && blueprint.roles().contains(roleId);
    }

    // ------------------------------------------------------------------ growth

    private static void grow(Village village, Culture culture, PluginSettings settings, long millis, Accumulator acc) {
        SettlementRules rules = culture.settlement();
        SimulationCarry carry = village.simulationCarry();
        long interval = rules.growthInterval().toMillis();
        long progress = carry.growthMillis() + millis;
        int grown = 0;
        while (progress >= interval && grown < MAX_GROWTH_PER_STEP) {
            progress -= interval;
            int limit = Math.min(housingCapacity(village, culture), settings.villages().maxPopulation());
            if (village.population() >= limit) {
                progress = Math.min(progress, interval);
                break;
            }
            Optional<VillagerRole> role = openRole(village, culture);
            if (role.isEmpty()) {
                break;
            }
            boolean fed = village.withLedger(ledger -> ledger.removeAll(rules.growthFood()));
            if (!fed) {
                break;
            }
            for (ResourceStack food : rules.growthFood()) {
                acc.consumed.merge(food.material(), (long) food.amount(), Long::sum);
            }
            VillagerProfile villager = newVillager(village, culture, role.get());
            village.putVillager(villager);
            acc.villagers.add(villager);
            grown++;
        }
        carry.setGrowthMillis(Math.min(progress, interval));
    }

    /**
     * @param village the village
     * @param culture its culture
     * @return the role with the most open positions, if any role has one
     */
    public static @NotNull Optional<VillagerRole> openRole(@NotNull Village village, @NotNull Culture culture) {
        Map<String, Integer> slots = workplaceSlots(village, culture);
        VillagerRole best = null;
        int bestFree = 0;
        for (VillagerRole role : culture.roles().values()) {
            int free = slots.getOrDefault(role.id(), 0) - village.countRole(role.id());
            if (free > bestFree) {
                best = role;
                bestFree = free;
            }
        }
        return Optional.ofNullable(best);
    }

    /**
     * Creates a villager with a deterministic name for the village and its current population.
     *
     * @param village the village
     * @param culture its culture
     * @param role    the role
     * @return the villager (not yet added)
     */
    public static @NotNull VillagerProfile newVillager(@NotNull Village village, @NotNull Culture culture,
                                                       @NotNull VillagerRole role) {
        List<String> names = culture.settlement().villagerNames();
        Random random = new Random(village.id().getLeastSignificantBits() * 31 + village.population());
        String name = names.get(random.nextInt(names.size()));
        UUID work = null;
        if (role.workplace() != null) {
            for (PlacedBuilding building : village.buildings()) {
                if (culture.building(building.blueprintId()).map(b -> b.roles().contains(role.id())).orElse(false)) {
                    work = building.id();
                    break;
                }
            }
        }
        return new VillagerProfile(new UUID(random.nextLong(), random.nextLong()), name, role.id(), null, work);
    }

    // ------------------------------------------------------------------ construction

    private void construct(Village village, Culture culture, PluginSettings settings, long millis,
                           IntPredicate canGrowTo, IntPredicate onGrow, Accumulator acc) {
        SimulationCarry carry = village.simulationCarry();
        long millisPerBlock = Math.max(1L, 60_000L / settings.construction().buildSpeedPerMinute());
        long labour = carry.constructionMillis() + millis;
        int blocks = (int) Math.min(Integer.MAX_VALUE, labour / millisPerBlock);
        carry.setConstructionMillis(labour % millisPerBlock);

        int plansLeft = 4;
        while (blocks > 0) {
            Optional<ConstructionTask> next = village.nextToSimulate();
            if (next.isEmpty()) {
                if (plansLeft-- == 0 || planAndQueue(village, culture, settings,
                        (x, z) -> village.bounds().center().y(), canGrowTo, onGrow, acc).isEmpty()) {
                    // Nothing to build: idle labour is not banked.
                    carry.setConstructionMillis(0);
                    return;
                }
                continue;
            }
            ConstructionTask task = next.get();
            Optional<BuildingBlueprint> blueprint = culture.building(task.blueprintId());
            if (blueprint.isEmpty()) {
                // The culture no longer defines this building.
                village.cancelTask(task.id());
                continue;
            }
            int want = Math.min(blocks, task.totalBlocks() - task.simulatedProgress());
            int done = payAndAdvance(village, blueprint.get(), task, want, settings.construction().requireResources(),
                    acc.consumed);
            acc.blocks += done;
            blocks -= done;
            if (task.simulatedProgress() == task.totalBlocks()) {
                acc.finished.add(task);
            }
            if (done < want) {
                carry.setConstructionMillis(0);
                return;
            }
        }
    }

    /**
     * Plans the next project and queues it, growing the village if the site needs it.
     *
     * @param village   the village
     * @param culture   its culture
     * @param settings  current settings
     * @param ground    origin height for new sites
     * @param canGrowTo whether the village may grow to a radius
     * @param onGrow    applies a radius change; returns {@code false} if refused
     * @return the queued task, if any
     */
    public @NotNull Optional<ConstructionTask> planAndQueue(@NotNull Village village, @NotNull Culture culture,
                                                            @NotNull PluginSettings settings,
                                                            @NotNull BuildingPlanner.GroundHeight ground,
                                                            @NotNull IntPredicate canGrowTo,
                                                            @NotNull IntPredicate onGrow) {
        return planAndQueue(village, culture, settings, ground, canGrowTo, onGrow, null);
    }

    private Optional<ConstructionTask> planAndQueue(Village village, Culture culture, PluginSettings settings,
                                                    BuildingPlanner.GroundHeight ground, IntPredicate canGrowTo,
                                                    IntPredicate onGrow, Accumulator acc) {
        return village.withLock(() -> {
            Optional<BuildingPlanner.Plan> plan = planner.next(village, culture, settings, ground, canGrowTo);
            if (plan.isEmpty()) {
                return Optional.<ConstructionTask>empty();
            }
            BuildingPlanner.Plan chosen = plan.get();
            if (chosen.requiredRadius() > village.bounds().radius() && !onGrow.test(chosen.requiredRadius())) {
                return Optional.<ConstructionTask>empty();
            }
            ConstructionTask task = ConstructionTask.create(chosen.blueprint(), chosen.origin(), chosen.rotation(),
                    chosen.replaces(), village.lastSimulated());
            village.enqueue(task);
            if (acc != null) {
                acc.started.add(task);
            }
            return Optional.of(task);
        });
    }

    /**
     * Performs up to {@code want} blocks of labour on a task, paying their share of the cost from
     * the ledger first. Shared by the background simulation and the in-world builder.
     *
     * @param village          the village
     * @param blueprint        the task's blueprint
     * @param task             the task
     * @param want             blocks to advance
     * @param requireResources whether the cost must be paid
     * @param consumed         receives the resources spent, may be {@code null}
     * @return blocks actually advanced (fewer than {@code want} if resources ran out)
     */
    public static int payAndAdvance(@NotNull Village village, @NotNull BuildingBlueprint blueprint,
                                    @NotNull ConstructionTask task, int want, boolean requireResources,
                                    Map<Material, Long> consumed) {
        if (want <= 0) {
            return 0;
        }
        return village.withLock(() -> {
            int affordable = want;
            if (requireResources) {
                affordable = village.withLedger(ledger -> largestAffordable(ledger, blueprint, task, want));
                if (affordable > 0) {
                    List<ResourceStack> cost = task.costFor(blueprint, affordable);
                    village.withLedger(ledger -> ledger.removeAll(cost));
                    if (consumed != null) {
                        for (ResourceStack stack : cost) {
                            consumed.merge(stack.material(), (long) stack.amount(), Long::sum);
                        }
                    }
                }
            }
            int advanced = task.advanceSimulated(affordable);
            if (advanced > 0) {
                task.markResourcesPaid();
            }
            if (!task.state().isTerminal() && task.state() != ConstructionState.PAUSED) {
                task.setState(advanced < want && task.simulatedProgress() < task.totalBlocks()
                        ? ConstructionState.WAITING_FOR_RESOURCES
                        : ConstructionState.BUILDING);
            }
            village.markDirty();
            return advanced;
        });
    }

    /** Binary search for the largest block count whose cost share is in the ledger. */
    private static int largestAffordable(ResourceLedger ledger, BuildingBlueprint blueprint, ConstructionTask task,
                                         int want) {
        if (ledger.hasAll(task.costFor(blueprint, want))) {
            return want;
        }
        int low = 0;
        int high = want;
        while (low < high) {
            int mid = (low + high + 1) >>> 1;
            if (ledger.hasAll(task.costFor(blueprint, mid))) {
                low = mid;
            } else {
                high = mid - 1;
            }
        }
        return low;
    }

    private static final class Accumulator {
        private final Map<Material, Long> produced = new EnumMap<>(Material.class);
        private final Map<Material, Long> consumed = new EnumMap<>(Material.class);
        private final List<VillagerProfile> villagers = new ArrayList<>();
        private final List<ConstructionTask> started = new ArrayList<>();
        private final List<ConstructionTask> finished = new ArrayList<>();
        private int blocks;
    }
}

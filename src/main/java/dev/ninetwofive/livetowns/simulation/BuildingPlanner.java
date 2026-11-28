package dev.ninetwofive.livetowns.simulation;

import dev.ninetwofive.livetowns.config.PluginSettings;
import dev.ninetwofive.livetowns.domain.BlockPos;
import dev.ninetwofive.livetowns.domain.BuildRotation;
import dev.ninetwofive.livetowns.domain.culture.BuildingBlueprint;
import dev.ninetwofive.livetowns.domain.culture.BuildingCategory;
import dev.ninetwofive.livetowns.domain.culture.Culture;
import dev.ninetwofive.livetowns.domain.village.ConstructionTask;
import dev.ninetwofive.livetowns.domain.village.PlacedBuilding;
import dev.ninetwofive.livetowns.domain.village.Village;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.IntPredicate;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

/**
 * Decides what a village builds next and where. Pure logic: it reads the village and culture and
 * never touches the world, so it runs equally in the background simulation and on a region thread.
 *
 * <h2>Priorities</h2>
 * <ol>
 *   <li>the town hall, if the village has none;</li>
 *   <li>the culture's starting buildings, in order;</li>
 *   <li>upgrades of existing buildings whose requirements are met;</li>
 *   <li>housing, once the village is (almost) full;</li>
 *   <li>everything else the village may build, fewest-built first.</li>
 * </ol>
 * <p>Only one project is planned at a time: nothing is planned while a task still needs labour.</p>
 *
 * <h2>Sites</h2>
 * <p>New buildings go on a grid of plots around the town hall, nearest first, facing the centre,
 * with at least {@value #MARGIN} free blocks between buildings. If no plot fits inside the current
 * radius, the planner proposes growing the village (up to the configured maximum) as long as
 * {@code canGrowTo} allows it.</p>
 */
public final class BuildingPlanner {

    /** Free blocks kept between buildings. */
    public static final int MARGIN = 2;

    /**
     * Height lookup for a new site.
     */
    @FunctionalInterface
    public interface GroundHeight {
        /**
         * @param x block X
         * @param z block Z
         * @return the Y a building origin at that column should use
         */
        int originY(int x, int z);
    }

    /**
     * A planned project.
     *
     * @param blueprint      what to build
     * @param origin         blueprint origin
     * @param rotation       rotation
     * @param replaces       building being upgraded, or {@code null}
     * @param requiredRadius radius the village needs for the site (its current radius if no growth)
     */
    public record Plan(@NotNull BuildingBlueprint blueprint, @NotNull BlockPos origin,
                       @NotNull BuildRotation rotation, @Nullable UUID replaces, int requiredRadius) {
    }

    /**
     * @param village   the village
     * @param culture   its culture
     * @param settings  current settings
     * @param ground    origin height for new sites
     * @param canGrowTo whether the village may grow to a given radius (no overlap with neighbours)
     * @return the next project, or empty if the village is busy or has nothing to build
     */
    public @NotNull Optional<Plan> next(@NotNull Village village, @NotNull Culture culture,
                                        @NotNull PluginSettings settings, @NotNull GroundHeight ground,
                                        @NotNull IntPredicate canGrowTo) {
        return village.withLock(() -> plan(village, culture, settings, ground, canGrowTo));
    }

    private Optional<Plan> plan(Village village, Culture culture, PluginSettings settings, GroundHeight ground,
                                IntPredicate canGrowTo) {
        if (village.nextToSimulate().isPresent()) {
            return Optional.empty();
        }
        List<String> effective = village.effectiveBlueprints();
        Map<String, Integer> counts = new HashMap<>();
        for (String id : effective) {
            counts.merge(id, 1, Integer::sum);
        }
        int population = village.population();

        // 1. Town hall.
        boolean hasHall = false;
        for (String id : effective) {
            if (culture.building(id).map(b -> b.category() == BuildingCategory.TOWN_HALL).orElse(false)) {
                hasHall = true;
                break;
            }
        }
        if (!hasHall) {
            BuildingBlueprint hall = culture.townHall();
            BlockPos center = village.bounds().center();
            BlockPos origin = new BlockPos(center.x() - hall.sizeX() / 2, center.y(), center.z() - hall.sizeZ() / 2);
            return Optional.of(new Plan(hall, origin, BuildRotation.NONE, null, village.bounds().radius()));
        }

        // 2. Starting buildings.
        for (String id : culture.startingBuildings()) {
            if (counts.getOrDefault(id, 0) == 0) {
                Optional<Plan> plan = site(village, culture, settings, culture.buildings().get(id), ground, canGrowTo);
                if (plan.isPresent()) {
                    return plan;
                }
            }
        }

        // 3. Upgrades (only of buildings that physically exist, so the new one can replace them).
        Set<UUID> beingReplaced = new HashSet<>();
        for (ConstructionTask task : village.constructionQueue()) {
            if (task.replacesBuilding() != null) {
                beingReplaced.add(task.replacesBuilding());
            }
        }
        for (PlacedBuilding building : village.buildings()) {
            if (beingReplaced.contains(building.id())) {
                continue;
            }
            for (BuildingBlueprint upgrade : culture.upgradesOf(building.blueprintId())) {
                if (requirementsMet(upgrade, counts, population)
                        && counts.getOrDefault(upgrade.id(), 0) < upgrade.maxPerVillage()) {
                    return Optional.of(new Plan(upgrade, building.origin(), building.rotation(), building.id(),
                            village.bounds().radius()));
                }
            }
        }

        // 4. Housing.
        int housing = 0;
        for (String id : effective) {
            housing += culture.building(id).map(BuildingBlueprint::housing).orElse(0);
        }
        if (population >= housing - 1 && population < settings.villages().maxPopulation()) {
            List<BuildingBlueprint> houses = new ArrayList<>();
            for (BuildingBlueprint blueprint : culture.buildings().values()) {
                if (blueprint.category() == BuildingCategory.HOUSE && blueprint.upgradesFrom() == null
                        && isBuildable(blueprint, counts, population)) {
                    houses.add(blueprint);
                }
            }
            houses.sort(Comparator.comparingInt(BuildingBlueprint::tier));
            for (BuildingBlueprint house : houses) {
                Optional<Plan> plan = site(village, culture, settings, house, ground, canGrowTo);
                if (plan.isPresent()) {
                    return plan;
                }
            }
        }

        // 5. Everything else, fewest built first.
        List<BuildingBlueprint> others = new ArrayList<>();
        for (BuildingBlueprint blueprint : culture.buildings().values()) {
            if (blueprint.category() != BuildingCategory.TOWN_HALL && blueprint.category() != BuildingCategory.HOUSE
                    && blueprint.upgradesFrom() == null && isBuildable(blueprint, counts, population)) {
                others.add(blueprint);
            }
        }
        others.sort(Comparator.comparingInt(blueprint -> counts.getOrDefault(blueprint.id(), 0)));
        for (BuildingBlueprint blueprint : others) {
            Optional<Plan> plan = site(village, culture, settings, blueprint, ground, canGrowTo);
            if (plan.isPresent()) {
                return plan;
            }
        }
        return Optional.empty();
    }

    private static boolean isBuildable(BuildingBlueprint blueprint, Map<String, Integer> counts, int population) {
        return counts.getOrDefault(blueprint.id(), 0) < blueprint.maxPerVillage()
                && requirementsMet(blueprint, counts, population);
    }

    private static boolean requirementsMet(BuildingBlueprint blueprint, Map<String, Integer> counts, int population) {
        if (population < blueprint.minPopulation()) {
            return false;
        }
        for (String required : blueprint.requiredBuildings()) {
            if (counts.getOrDefault(required, 0) == 0) {
                return false;
            }
        }
        return true;
    }

    /**
     * Finds the nearest free plot for {@code blueprint}.
     */
    private Optional<Plan> site(Village village, Culture culture, PluginSettings settings, BuildingBlueprint blueprint,
                                GroundHeight ground, IntPredicate canGrowTo) {
        BlockPos center = village.bounds().center();
        int currentRadius = village.bounds().radius();
        int maxRadius = Math.max(currentRadius, settings.villages().maxRadius());

        int largest = 1;
        for (BuildingBlueprint candidate : culture.buildings().values()) {
            largest = Math.max(largest, Math.max(candidate.sizeX(), candidate.sizeZ()));
        }
        int cell = largest + MARGIN + 1;
        List<Footprint> taken = occupied(village, culture);

        int rings = maxRadius / cell + 1;
        for (int ring = 1; ring <= rings; ring++) {
            List<int[]> cells = new ArrayList<>();
            for (int i = -ring; i <= ring; i++) {
                for (int j = -ring; j <= ring; j++) {
                    if (Math.max(Math.abs(i), Math.abs(j)) == ring) {
                        cells.add(new int[] {i, j});
                    }
                }
            }
            cells.sort(Comparator.comparingInt(c -> c[0] * c[0] + c[1] * c[1]));
            for (int[] c : cells) {
                int cellX = center.x() + c[0] * cell;
                int cellZ = center.z() + c[1] * cell;
                BuildRotation rotation = facingCenter(c[0], c[1]);
                Footprint unshifted = Footprint.of(blueprint, new BlockPos(0, 0, 0), rotation);
                int width = unshifted.maxX() - unshifted.minX() + 1;
                int depth = unshifted.maxZ() - unshifted.minZ() + 1;
                int originX = cellX - width / 2 - unshifted.minX();
                int originZ = cellZ - depth / 2 - unshifted.minZ();
                BlockPos origin = new BlockPos(originX, ground.originY(cellX, cellZ), originZ);
                Footprint footprint = Footprint.of(blueprint, origin, rotation);
                int needed = footprint.radiusNeeded(center.x(), center.z());
                if (needed > maxRadius) {
                    continue;
                }
                boolean free = true;
                for (Footprint other : taken) {
                    if (footprint.intersects(other, MARGIN)) {
                        free = false;
                        break;
                    }
                }
                if (!free) {
                    continue;
                }
                int radius = Math.max(currentRadius, needed);
                if (radius > currentRadius && !canGrowTo.test(radius)) {
                    continue;
                }
                return Optional.of(new Plan(blueprint, origin, rotation, null, radius));
            }
        }
        return Optional.empty();
    }

    private static List<Footprint> occupied(Village village, Culture culture) {
        List<Footprint> result = new ArrayList<>();
        for (PlacedBuilding building : village.buildings()) {
            result.add(culture.building(building.blueprintId())
                    .map(blueprint -> Footprint.of(blueprint, building.origin(), building.rotation()))
                    .orElse(new Footprint(building.origin().x(), building.origin().z(), building.origin().x(),
                            building.origin().z())));
        }
        for (ConstructionTask task : village.constructionQueue()) {
            if (!task.state().isTerminal()) {
                culture.building(task.blueprintId())
                        .ifPresent(blueprint -> result.add(Footprint.of(blueprint, task.origin(), task.rotation())));
            }
        }
        return result;
    }

    /**
     * Blueprints face north (their row {@code z = 0} is the front). Rotate so the front faces the
     * village centre from a plot in grid direction {@code (i, j)}.
     */
    static BuildRotation facingCenter(int i, int j) {
        if (Math.abs(i) > Math.abs(j)) {
            return i > 0 ? BuildRotation.COUNTERCLOCKWISE_90 : BuildRotation.CLOCKWISE_90;
        }
        return j > 0 ? BuildRotation.NONE : BuildRotation.CLOCKWISE_180;
    }
}

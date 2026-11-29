package dev.ninetwofive.livetowns.simulation;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.dejvokep.boostedyaml.YamlDocument;
import dev.ninetwofive.livetowns.config.PluginSettings;
import dev.ninetwofive.livetowns.config.TestSettings;
import dev.ninetwofive.livetowns.culture.CultureParser;
import dev.ninetwofive.livetowns.culture.FakeBlockDataResolver;
import dev.ninetwofive.livetowns.domain.BlockPos;
import dev.ninetwofive.livetowns.domain.culture.BuildingBlueprint;
import dev.ninetwofive.livetowns.domain.culture.Culture;
import dev.ninetwofive.livetowns.domain.village.ConstructionTask;
import dev.ninetwofive.livetowns.domain.village.Village;
import dev.ninetwofive.livetowns.village.VillageFactory;
import dev.ninetwofive.livetowns.village.VillageManager;
import java.io.InputStream;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.bukkit.Material;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import dev.ninetwofive.livetowns.domain.village.VillagerProfile;
import dev.ninetwofive.livetowns.domain.village.PlacedBuilding;
import dev.ninetwofive.livetowns.domain.BuildRotation;

class VillageSimulationTest {

    private static final UUID WORLD = UUID.randomUUID();
    private static final Instant T0 = Instant.parse("2026-03-01T12:00:00Z");
    private static Culture culture;
    private final PluginSettings settings = TestSettings.defaults();
    private final VillageSimulation simulation = new VillageSimulation();

    @BeforeAll
    static void loadCulture() throws Exception {
        try (InputStream in = VillageSimulationTest.class.getClassLoader().getResourceAsStream("cultures/norman.yml")) {
            assertNotNull(in);
            culture = new CultureParser(new FakeBlockDataResolver()).parse(YamlDocument.create(in), "norman",
                    new ArrayList<>());
        }
    }

    private Village found(VillageManager manager, int x) {
        VillageFactory factory = new VillageFactory(manager, simulation);
        VillageFactory.Result result = factory.found(culture, null, WORLD, "world", new BlockPos(x, 64, 0), settings, T0);
        assertTrue(result.success(), () -> "founding failed: " + result.check());
        return result.village();
    }

    private SimulationReport idle(VillageManager manager, Village village, Instant until) {
        return simulation.advance(village, culture, settings, until, VillageSimulation.Mode.IDLE,
                radius -> manager.canResize(village, radius), radius -> manager.resize(village, radius, false).isEmpty());
    }

    @Test
    void foundingQueuesTownHallWithStartingSupplies() {
        VillageManager manager = new VillageManager();
        Village village = found(manager, 0);
        assertEquals("Bayeux", village.name());
        assertEquals(3, village.population());
        assertEquals(160, village.stored(Material.OAK_PLANKS));
        ConstructionTask hall = village.nextToSimulate().orElseThrow();
        assertEquals("town_hall", hall.blueprintId());
        assertEquals(new BlockPos(-3, 64, -3), hall.origin());
        assertEquals("Falaise", found(manager, 5000).name());
    }

    @Test
    void villagersGetHomesAndWorkplacesWithinCapacity() {
        VillageManager manager = new VillageManager();
        Village village = found(manager, 0);
        PlacedBuilding hall = new PlacedBuilding(UUID.randomUUID(), "town_hall", new BlockPos(-3, 64, -3),
                BuildRotation.NONE, T0);
        PlacedBuilding house = new PlacedBuilding(UUID.randomUUID(), "house_small", new BlockPos(10, 64, 0),
                BuildRotation.NONE, T0);
        PlacedBuilding farm = new PlacedBuilding(UUID.randomUUID(), "farm", new BlockPos(-15, 64, 0),
                BuildRotation.NONE, T0);
        village.addBuilding(hall);
        village.addBuilding(house);
        village.addBuilding(farm);

        assertEquals(3, VillageSimulation.assignBuildings(village, culture));
        java.util.Map<UUID, Integer> residents = new java.util.HashMap<>();
        for (VillagerProfile villager : village.villagers()) {
            assertNotNull(villager.homeBuilding(), villager.toString());
            residents.merge(villager.homeBuilding(), 1, Integer::sum);
            UUID expectedWork = villager.roleId().equals("chief") ? hall.id() : farm.id();
            assertEquals(expectedWork, villager.workBuilding(), villager.toString());
        }
        assertTrue(residents.getOrDefault(hall.id(), 0) <= 2);
        assertTrue(residents.getOrDefault(house.id(), 0) <= 3);
        // Stable: a second pass changes nothing.
        assertEquals(0, VillageSimulation.assignBuildings(village, culture));

        // The field is gone: removing it already cleared the farmers' workplace, and with no other
        // field there is nothing to reassign. Nobody loses a home.
        village.removeBuilding(farm.id());
        assertEquals(0, VillageSimulation.assignBuildings(village, culture));
        for (VillagerProfile villager : village.villagers()) {
            assertNotNull(villager.homeBuilding());
            if (villager.roleId().equals("farmer")) {
                assertNull(villager.workBuilding());
            }
        }
    }

    @Test
    void idleVillageBuildsItsStartingBuildingsWithoutPlacingBlocks() {
        VillageManager manager = new VillageManager();
        Village village = found(manager, 0);
        SimulationReport report = idle(manager, village, T0.plus(Duration.ofHours(2)));

        List<String> effective = village.effectiveBlueprints();
        assertTrue(effective.containsAll(List.of("town_hall", "house_small", "farm")), effective::toString);
        assertTrue(report.blocksSimulated() > 0);
        assertTrue(village.buildings().isEmpty(), "nothing is placed in the world while idle");
        for (ConstructionTask task : village.constructionQueue()) {
            assertEquals(0, task.placedProgress());
        }
        assertTrue(report.produced().getOrDefault(Material.WHEAT, 0L) > 0, "farmers work once the field exists");
        assertEquals(T0.plus(Duration.ofHours(2)), village.lastSimulated());
    }

    @Test
    void resultIsIndependentOfHowTimeIsSliced() {
        VillageManager oneManager = new VillageManager();
        Village one = found(oneManager, 0);
        VillageManager manyManager = new VillageManager();
        Village many = found(manyManager, 0);

        VillageManager fineManager = new VillageManager();
        Village fine = found(fineManager, 0);

        idle(oneManager, one, T0.plus(Duration.ofHours(3)));
        for (int minutes = 5; minutes <= 180; minutes += 5) {
            idle(manyManager, many, T0.plus(Duration.ofMinutes(minutes)));
        }
        for (int minute = 1; minute <= 180; minute++) {
            idle(fineManager, fine, T0.plus(Duration.ofMinutes(minute)));
        }
        // Slices that are multiples of the step are exact.
        assertEquals(one.ledgerSnapshot(), many.ledgerSnapshot());
        assertEquals(one.effectiveBlueprints(), many.effectiveBlueprints());
        assertEquals(one.population(), many.population());
        assertEquals(progress(one), progress(many));
        // Finer slices may reorder spending but reach the same village.
        assertEquals(one.effectiveBlueprints().stream().sorted().toList(),
                fine.effectiveBlueprints().stream().sorted().toList());
        assertEquals(one.population(), fine.population());
    }

    @Test
    void catchUpIsCappedAndLiveModeDoesNoConstruction() {
        VillageManager manager = new VillageManager();
        Village village = found(manager, 0);
        SimulationReport live = simulation.advance(village, culture, settings, T0.plus(Duration.ofMinutes(30)),
                VillageSimulation.Mode.LIVE, r -> true, r -> true);
        assertEquals(0, live.blocksSimulated());
        assertEquals(0, village.nextToSimulate().orElseThrow().simulatedProgress());

        SimulationReport idle = idle(manager, village, T0.plus(Duration.ofHours(200)));
        assertEquals(settings.simulation().maxCatchUp(), idle.simulated());
        assertEquals(Duration.ofHours(200).minus(Duration.ofMinutes(30)).minus(settings.simulation().maxCatchUp()),
                idle.skipped());
    }

    @Test
    void plannedSitesStayInsideTheVillageAndNeverOverlap() {
        VillageManager manager = new VillageManager();
        Village village = found(manager, 0);
        idle(manager, village, T0.plus(Duration.ofHours(48)));
        List<Footprint> footprints = new ArrayList<>();
        for (ConstructionTask task : village.constructionQueue()) {
            BuildingBlueprint blueprint = culture.building(task.blueprintId()).orElseThrow();
            Footprint footprint = Footprint.of(blueprint, task.origin(), task.rotation());
            assertTrue(footprint.radiusNeeded(0, 0) <= village.bounds().radius(), task::toString);
            if (task.replacesBuilding() == null && !blueprint.id().equals("town_hall_2")) {
                for (Footprint other : footprints) {
                    assertFalse(footprint.intersects(other, 0), () -> "overlap: " + task);
                }
                footprints.add(footprint);
            }
        }
        assertTrue(village.constructionQueue().size() >= 4, () -> "queue: " + village.constructionQueue());
    }

    @Test
    void plotsFaceTheCentre() {
        assertEquals(dev.ninetwofive.livetowns.domain.BuildRotation.NONE, BuildingPlanner.facingCenter(0, 1));
        assertEquals(dev.ninetwofive.livetowns.domain.BuildRotation.CLOCKWISE_180, BuildingPlanner.facingCenter(0, -1));
        assertEquals(dev.ninetwofive.livetowns.domain.BuildRotation.COUNTERCLOCKWISE_90,
                BuildingPlanner.facingCenter(2, 1));
        assertEquals(dev.ninetwofive.livetowns.domain.BuildRotation.CLOCKWISE_90, BuildingPlanner.facingCenter(-2, 0));
    }

    private static List<Integer> progress(Village village) {
        List<Integer> result = new ArrayList<>();
        for (ConstructionTask task : village.constructionQueue()) {
            result.add(task.simulatedProgress());
        }
        return result;
    }
}

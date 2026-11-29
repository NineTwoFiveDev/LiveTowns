package dev.ninetwofive.livetowns.npc;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.dejvokep.boostedyaml.YamlDocument;
import dev.ninetwofive.livetowns.config.PluginSettings;
import dev.ninetwofive.livetowns.config.TestSettings;
import dev.ninetwofive.livetowns.culture.CultureParser;
import dev.ninetwofive.livetowns.culture.FakeBlockDataResolver;
import dev.ninetwofive.livetowns.domain.BlockPos;
import dev.ninetwofive.livetowns.domain.BuildRotation;
import dev.ninetwofive.livetowns.domain.culture.BlueprintBlock;
import dev.ninetwofive.livetowns.domain.culture.BuildingBlueprint;
import dev.ninetwofive.livetowns.domain.culture.BuildingCategory;
import dev.ninetwofive.livetowns.domain.culture.Culture;
import dev.ninetwofive.livetowns.domain.village.PlacedBuilding;
import dev.ninetwofive.livetowns.domain.village.Village;
import dev.ninetwofive.livetowns.domain.village.VillagerProfile;
import dev.ninetwofive.livetowns.simulation.Footprint;
import dev.ninetwofive.livetowns.simulation.VillageSimulation;
import dev.ninetwofive.livetowns.village.VillageFactory;
import dev.ninetwofive.livetowns.village.VillageManager;
import java.io.InputStream;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import org.jetbrains.annotations.NotNull;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

class NpcTest {

    private static final UUID WORLD = UUID.randomUUID();
    private static final Instant T0 = Instant.parse("2026-03-01T12:00:00Z");
    private static Culture culture;

    /** Air, torches and crops are passable; doors, liquids and panes block; the rest is floor. */
    static final BlockClassifier CLASSIFIER = new BlockClassifier() {
        @Override
        public boolean isFloor(@NotNull String blockData) {
            String id = id(blockData);
            return !passableId(id) && !id.contains("door") && !id.equals("water") && !id.contains("bed");
        }

        @Override
        public boolean isPassable(@NotNull String blockData) {
            return passableId(id(blockData));
        }

        private boolean passableId(String id) {
            return id.equals("air") || id.contains("torch") || id.equals("wheat") || id.equals("carrots");
        }

        private String id(String blockData) {
            String id = blockData.startsWith("minecraft:") ? blockData.substring(10) : blockData;
            int state = id.indexOf('[');
            return state < 0 ? id : id.substring(0, state);
        }
    };

    private final PluginSettings settings = TestSettings.defaults();

    @BeforeAll
    static void loadCulture() throws Exception {
        try (InputStream in = NpcTest.class.getClassLoader().getResourceAsStream("cultures/norman.yml")) {
            assertNotNull(in);
            culture = new CultureParser(new FakeBlockDataResolver()).parse(YamlDocument.create(in), "norman",
                    new ArrayList<>());
        }
    }

    // ------------------------------------------------------------------ standing spots

    @Test
    void townHallSpotsAreInsideOnTheGroundFloor() {
        BuildingBlueprint hall = culture.townHall();
        BlockPos origin = new BlockPos(100, 64, -50);
        for (BuildRotation rotation : BuildRotation.values()) {
            List<NpcSpot> spots = StandingSpots.find(hall, origin, rotation, CLASSIFIER);
            assertFalse(spots.isEmpty(), rotation.name());
            Footprint footprint = Footprint.of(hall, origin, rotation);
            for (NpcSpot spot : spots.subList(0, 10)) {
                int x = (int) Math.floor(spot.x());
                int z = (int) Math.floor(spot.z());
                // Interior only: never in the outer ring of walls.
                assertTrue(x > footprint.minX() && x < footprint.maxX(), rotation + " " + spot);
                assertTrue(z > footprint.minZ() && z < footprint.maxZ(), rotation + " " + spot);
                assertEquals(65.0, spot.y(), rotation + " " + spot);
            }
            // The best spot is the middle of the hall.
            NpcSpot best = spots.get(0);
            assertEquals((footprint.minX() + footprint.maxX()) / 2 + 0.5, best.x(), 1e-9, rotation.name());
            assertEquals((footprint.minZ() + footprint.maxZ()) / 2 + 0.5, best.z(), 1e-9, rotation.name());
        }
    }

    @Test
    void spotsAvoidFurnitureAndWater() {
        BlockPos origin = new BlockPos(0, 70, 0);
        Set<String> taken = new HashSet<>();
        for (NpcSpot spot : StandingSpots.find(culture.townHall(), origin, BuildRotation.NONE, CLASSIFIER)) {
            if (spot.y() == 71.0) {
                taken.add((int) Math.floor(spot.x()) + "," + (int) Math.floor(spot.z()));
            }
        }
        // Nobody stands in the chest at (3, 1, 5) or the doorway at (3, 1, 0).
        assertFalse(taken.contains("3,5"));
        assertFalse(taken.contains("3,0"));

        BuildingBlueprint farm = culture.building("farm").orElseThrow();
        List<NpcSpot> field = StandingSpots.find(farm, origin, BuildRotation.NONE, CLASSIFIER);
        assertFalse(field.isEmpty());
        for (NpcSpot spot : field) {
            assertFalse(Math.floor(spot.x()) == 3 && Math.floor(spot.z()) == 3, "stood in the water");
            assertEquals(71.0, spot.y());
        }
    }

    @Test
    void coveredSpotsComeBeforeRooftops() {
        // A 3x3 hut: floor, two layers of walls with an open middle, and a roof.
        List<BlueprintBlock> blocks = new ArrayList<>();
        for (int x = 0; x < 3; x++) {
            for (int z = 0; z < 3; z++) {
                blocks.add(new BlueprintBlock(x, 0, z, "minecraft:stone"));
                boolean middle = x == 1 && z == 1;
                blocks.add(new BlueprintBlock(x, 1, z, middle ? "minecraft:air" : "minecraft:stone"));
                blocks.add(new BlueprintBlock(x, 2, z, middle ? "minecraft:air" : "minecraft:stone"));
                blocks.add(new BlueprintBlock(x, 3, z, "minecraft:stone"));
            }
        }
        BuildingBlueprint hut = new BuildingBlueprint("hut", "Hut", BuildingCategory.HOUSE, 1, null, Set.of(), 0, 1,
                0, List.of(), 1, 3, 4, 3, blocks, List.of());
        List<NpcSpot> spots = StandingSpots.find(hut, new BlockPos(0, 0, 0), BuildRotation.NONE, CLASSIFIER);
        // The middle of the floor first, then the eight roof blocks over the walls.
        assertEquals(9, spots.size());
        assertEquals(new NpcSpot(1.5, 1.0, 1.5, spots.get(0).yaw()), spots.get(0));
        for (NpcSpot roof : spots.subList(1, 9)) {
            assertEquals(4.0, roof.y());
        }
    }

    @Test
    void yawFollowsMinecraftConventions() {
        assertEquals(0.0F, StandingSpots.yaw(0, 1), 1e-4);    // south
        assertEquals(90.0F, StandingSpots.yaw(-1, 0), 1e-4);  // west
        assertEquals(-90.0F, StandingSpots.yaw(1, 0), 1e-4);  // east
        assertEquals(-180.0F, StandingSpots.yaw(0, -1), 1e-4); // north
        assertEquals(-170.0F, StandingSpots.wrap(190.0F), 1e-4);
    }

    // ------------------------------------------------------------------ layout

    private Village village() {
        VillageFactory.Result result = new VillageFactory(new VillageManager(), new VillageSimulation())
                .found(culture, null, WORLD, "world", new BlockPos(0, 64, 0), settings, T0);
        assertTrue(result.success());
        return result.village();
    }

    private static PlacedBuilding place(Village village, String blueprint, BlockPos origin) {
        PlacedBuilding building = new PlacedBuilding(UUID.randomUUID(), blueprint, origin, BuildRotation.NONE, T0);
        village.addBuilding(building);
        return building;
    }

    private static boolean inside(Footprint footprint, NpcSpot spot) {
        int x = (int) Math.floor(spot.x());
        int z = (int) Math.floor(spot.z());
        return x >= footprint.minX() && x <= footprint.maxX() && z >= footprint.minZ() && z <= footprint.maxZ();
    }

    @Test
    void villagersWorkByDayAndGoHomeAtNight() {
        Village village = village();
        village.buildings().forEach(building -> village.removeBuilding(building.id()));
        PlacedBuilding hall = place(village, "town_hall", new BlockPos(-3, 64, -3));
        PlacedBuilding farm = place(village, "farm", new BlockPos(10, 64, 10));
        PlacedBuilding house = place(village, "house_small", new BlockPos(-15, 64, 5));
        for (VillagerProfile villager : village.villagers()) {
            if (villager.roleId().equals("farmer")) {
                village.putVillager(villager.withHome(house.id()).withWork(farm.id()));
            } else {
                village.putVillager(villager.withHome(null).withWork(null));
            }
        }
        AtomicInteger ids = new AtomicInteger(1000);
        NpcDirectory directory = new NpcDirectory(ids::getAndIncrement, CLASSIFIER);
        directory.refresh(List.of(village), id -> Optional.of(culture));
        List<VillageNpc> npcs = directory.npcs(village.id());
        assertEquals(village.population(), npcs.size());

        Footprint hallPrint = Footprint.of(culture.townHall(), hall.origin(), hall.rotation());
        Footprint farmPrint = Footprint.of(culture.building("farm").orElseThrow(), farm.origin(), farm.rotation());
        Footprint housePrint = Footprint.of(culture.building("house_small").orElseThrow(), house.origin(),
                house.rotation());
        Set<String> farmSpots = new HashSet<>();
        for (VillageNpc npc : npcs) {
            assertEquals(WORLD, npc.worldId());
            assertEquals(npc, directory.byEntityId(npc.entityId()));
            if (npc.roleId().equals("farmer")) {
                assertTrue(inside(farmPrint, npc.work()), npc.toString());
                assertTrue(inside(housePrint, npc.home()), npc.toString());
                assertEquals("minecraft:farmer", npc.profession());
                assertEquals("minecraft:iron_hoe", npc.heldItem());
                farmSpots.add(npc.work().x() + "," + npc.work().z());
            } else {
                // No buildings of its own: the town hall day and night.
                assertTrue(inside(hallPrint, npc.work()), npc.toString());
                assertEquals(npc.work(), npc.home());
            }
        }
        // Two farmers share the field but not a spot.
        assertEquals(2, farmSpots.size());
    }

    @Test
    void entityIdsAreStableAndReleasedWithTheVillager() {
        Village village = village();
        AtomicInteger ids = new AtomicInteger(1);
        NpcDirectory directory = new NpcDirectory(ids::getAndIncrement, CLASSIFIER);
        directory.refresh(List.of(village), id -> Optional.of(culture));
        Map<UUID, Integer> first = new java.util.HashMap<>();
        directory.npcs(village.id()).forEach(npc -> first.put(npc.villagerId(), npc.entityId()));

        directory.refresh(List.of(village), id -> Optional.of(culture));
        directory.npcs(village.id()).forEach(npc -> assertEquals(first.get(npc.villagerId()), npc.entityId()));

        VillagerProfile gone = village.villagers().get(0);
        int goneId = first.get(gone.id());
        assertTrue(village.removeVillager(gone.id()));
        directory.refresh(List.of(village), id -> Optional.of(culture));
        assertNull(directory.byEntityId(goneId));
        assertEquals(village.population(), directory.size());

        // An unknown culture shows nothing.
        directory.refresh(List.of(village), id -> Optional.empty());
        assertEquals(0, directory.size());
        assertTrue(directory.npcs(village.id()).isEmpty());
    }

    // ------------------------------------------------------------------ viewer

    /** Records packets. */
    static final class RecordingSink implements NpcPacketSink {
        final List<Integer> spawned = new ArrayList<>();
        final List<int[]> destroyed = new ArrayList<>();
        final List<Integer> rotated = new ArrayList<>();
        float lastYaw;

        @Override
        public void spawn(@NotNull VillageNpc npc, @NotNull NpcSpot spot, float yaw, float pitch) {
            spawned.add(npc.entityId());
            lastYaw = yaw;
        }

        @Override
        public void destroy(int @NotNull [] entityIds) {
            destroyed.add(entityIds.clone());
        }

        @Override
        public void rotate(int entityId, float yaw, float pitch) {
            rotated.add(entityId);
            lastYaw = yaw;
        }

        void reset() {
            spawned.clear();
            destroyed.clear();
            rotated.clear();
        }
    }

    private static VillageNpc npc(int id, double x, double z) {
        return npc(id, new NpcSpot(x, 64, z, 0.0F), new NpcSpot(x, 64, z, 0.0F));
    }

    private static VillageNpc npc(int id, NpcSpot work, NpcSpot home) {
        return new VillageNpc(id, new UUID(0, id), new UUID(1, 1), WORLD, "Npc" + id, "farmer", "Farmer",
                "minecraft:farmer", "minecraft:plains", null, work, home);
    }

    private static PluginSettings.Npcs npcSettings(int range, int cap, boolean look) {
        return new PluginSettings.Npcs(true, range, cap, 4, look, 8, false, 6);
    }

    private static NpcViewer.Observer at(double x, double z, boolean night) {
        return new NpcViewer.Observer(WORLD, x, 64, z, 65.62, night);
    }

    @Test
    void viewerShowsTheClosestNpcsInRangeUpToTheCap() {
        List<VillageNpc> npcs = List.of(npc(1, 5, 0), npc(2, 10, 0), npc(3, 20, 0), npc(4, 60, 0),
                new VillageNpc(5, new UUID(0, 5), new UUID(1, 1), UUID.randomUUID(), "Elsewhere", "farmer",
                        "Farmer", "minecraft:farmer", "minecraft:plains", null, new NpcSpot(1, 64, 0, 0),
                        new NpcSpot(1, 64, 0, 0)));
        NpcViewer viewer = new NpcViewer();
        RecordingSink sink = new RecordingSink();
        viewer.update(at(0, 0, false), npcs, npcSettings(48, 2, false), sink);
        assertEquals(List.of(1, 2), sink.spawned.stream().sorted().toList());
        assertTrue(sink.destroyed.isEmpty());

        // Nothing changed: no packets at all.
        sink.reset();
        viewer.update(at(0, 0, false), npcs, npcSettings(48, 2, false), sink);
        assertTrue(sink.spawned.isEmpty() && sink.destroyed.isEmpty() && sink.rotated.isEmpty());

        // Walking east: 1 falls behind 2 and 3, and 4 comes into range but past the cap.
        sink.reset();
        viewer.update(at(16, 0, false), npcs, npcSettings(48, 2, false), sink);
        assertEquals(List.of(3), sink.spawned);
        assertEquals(1, sink.destroyed.size());
        assertArrayEquals(new int[] {1}, sink.destroyed.get(0));
        int[] visible = viewer.shownIds();
        java.util.Arrays.sort(visible);
        assertArrayEquals(new int[] {2, 3}, visible);

        sink.reset();
        viewer.hideAll(sink);
        assertEquals(1, sink.destroyed.size());
        assertEquals(0, viewer.shownIds().length);
    }

    @Test
    void viewerMovesNpcsHomeAtNightAndRespawnsChangedOnes() {
        VillageNpc farmer = npc(7, new NpcSpot(5, 64, 0, 0), new NpcSpot(-5, 64, 0, 90));
        NpcViewer viewer = new NpcViewer();
        RecordingSink sink = new RecordingSink();
        PluginSettings.Npcs settings = npcSettings(48, 10, false);
        viewer.update(at(0, 0, false), List.of(farmer), settings, sink);
        assertEquals(5.0, viewer.shown(7).spot().x());

        sink.reset();
        viewer.update(at(0, 0, true), List.of(farmer), settings, sink);
        assertEquals(1, sink.destroyed.size());
        assertEquals(List.of(7), sink.spawned);
        assertEquals(-5.0, viewer.shown(7).spot().x());
        assertEquals(90.0F, sink.lastYaw);

        // A renamed villager is re-spawned so the new name shows.
        VillageNpc renamed = new VillageNpc(7, farmer.villagerId(), farmer.villageId(), WORLD, "Renamed", "farmer",
                "Farmer", "minecraft:farmer", "minecraft:plains", null, farmer.work(), farmer.home());
        sink.reset();
        viewer.update(at(0, 0, true), List.of(renamed), settings, sink);
        assertEquals(List.of(7), sink.spawned);
        assertEquals("Renamed", viewer.shown(7).npc().name());

        // After a respawn the client has nothing: spawn again without a destroy.
        sink.reset();
        viewer.clientCleared();
        viewer.update(at(0, 0, true), List.of(renamed), settings, sink);
        assertEquals(List.of(7), sink.spawned);
        assertTrue(sink.destroyed.isEmpty());
    }

    @Test
    void npcsTurnTowardsPlayersWithinLookDistance() {
        VillageNpc npc = npc(9, 0, 0);
        NpcViewer viewer = new NpcViewer();
        RecordingSink sink = new RecordingSink();
        PluginSettings.Npcs settings = npcSettings(48, 10, true);
        // Far away: resting yaw.
        viewer.update(at(0, 30, false), List.of(npc), settings, sink);
        assertEquals(0.0F, sink.lastYaw);
        assertTrue(sink.rotated.isEmpty());

        // East of the NPC and close: it turns east (-90).
        sink.reset();
        viewer.update(at(4, 0.5, false), List.of(npc), settings, sink);
        assertEquals(List.of(9), sink.rotated);
        assertEquals(-90.0F, sink.lastYaw, 8.0F);

        // A tiny step is not worth a packet.
        sink.reset();
        viewer.update(at(4, 0.52, false), List.of(npc), settings, sink);
        assertTrue(sink.rotated.isEmpty());

        // Walking away again: back to the resting yaw.
        viewer.update(at(0, 30, false), List.of(npc), settings, sink);
        assertEquals(List.of(9), sink.rotated);
        assertEquals(0.0F, sink.lastYaw);
        assertNotEquals(0, viewer.shownIds().length);
    }
}

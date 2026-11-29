package dev.ninetwofive.livetowns.village;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.ninetwofive.livetowns.config.PluginSettings;
import dev.ninetwofive.livetowns.config.TestSettings;
import dev.ninetwofive.livetowns.domain.BlockPos;
import dev.ninetwofive.livetowns.domain.BuildRotation;
import dev.ninetwofive.livetowns.domain.ResourceStack;
import dev.ninetwofive.livetowns.domain.VillageBounds;
import dev.ninetwofive.livetowns.domain.culture.BlueprintBlock;
import dev.ninetwofive.livetowns.domain.culture.BuildingBlueprint;
import dev.ninetwofive.livetowns.domain.culture.BuildingCategory;
import dev.ninetwofive.livetowns.domain.culture.TradeOffer;
import dev.ninetwofive.livetowns.domain.village.ConstructionState;
import dev.ninetwofive.livetowns.domain.village.ConstructionTask;
import dev.ninetwofive.livetowns.domain.village.PlacedBuilding;
import dev.ninetwofive.livetowns.domain.village.ReputationStanding;
import dev.ninetwofive.livetowns.domain.village.Village;
import dev.ninetwofive.livetowns.domain.village.VillagerProfile;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.bukkit.Material;
import org.junit.jupiter.api.Test;

class VillageDomainTest {

    private static final UUID WORLD = UUID.randomUUID();
    private static final Instant T0 = Instant.parse("2026-01-01T00:00:00Z");
    private final PluginSettings settings = TestSettings.defaults();

    private static Village village(String name, int x, int z, int radius) {
        return new Village(UUID.randomUUID(), name, "norman", new VillageBounds(WORLD, new BlockPos(x, 64, z), radius),
                T0, T0, 512);
    }

    private static BuildingBlueprint blueprint(String id, int blocks, List<ResourceStack> cost) {
        List<BlueprintBlock> list = new ArrayList<>();
        for (int i = 0; i < blocks; i++) {
            list.add(new BlueprintBlock(i, 0, 0, "minecraft:stone"));
        }
        return new BuildingBlueprint(id, id, BuildingCategory.HOUSE, 1, null, Set.of(), 0, 2, 0, List.of(), 4,
                blocks, 1, 1, list, cost);
    }

    @Test
    void reputationAdjustsClampsChangesTierAndDecays() {
        Village village = village("Rep", 0, 0, 32);
        UUID player = UUID.randomUUID();
        PluginSettings.Reputation rep = settings.reputation();
        assertEquals(rep.defaultValue(), village.reputation(player, rep));

        ReputationStanding.Change change = village.adjustReputation(player, 200, rep, T0);
        assertEquals("NEUTRAL", change.oldTierId());
        assertEquals("FRIENDLY", change.newTierId());
        assertTrue(change.tierChanged());

        village.adjustReputation(player, 1_000_000, rep, T0);
        assertEquals(rep.max(), village.reputation(player, rep));

        // 10 days at 5/day drift 50 points towards the default.
        village.decayReputations(rep, T0.plus(Duration.ofDays(10)).plusSeconds(3600));
        assertEquals(rep.max() - 50, village.reputation(player, rep));
    }

    @Test
    void tradePricesFollowScarcityAndReputation() {
        TradeOffer sell = new TradeOffer("bread", TradeOffer.Direction.SELL, new ResourceStack(Material.BREAD, 4),
                10.0, 20, null, null);
        assertEquals(10.0, sell.price(20, 0.15, 0.5, 3.0, 1.0));
        assertEquals(16.0, sell.price(0, 0.15, 0.5, 3.0, 1.0));
        assertEquals(12.8, sell.price(0, 0.15, 0.5, 3.0, 0.8));
        assertEquals(30.0, sell.price(0, 10.0, 0.5, 3.0, 1.0), "clamped to max multiplier");

        TradeOffer buy = new TradeOffer("wheat", TradeOffer.Direction.BUY, new ResourceStack(Material.WHEAT, 16),
                10.0, 20, null, null);
        assertTrue(buy.price(0, 0.15, 0.5, 3.0, 1.0) < 10.0, "no remaining demand pays less");
        assertEquals(12.5, buy.price(20, 0.15, 0.5, 3.0, 0.8), "good reputation pays more");
    }

    @Test
    void constructionCursorsAndSpreadCostAddUp() {
        BuildingBlueprint house = blueprint("house", 7, List.of(new ResourceStack(Material.OAK_PLANKS, 10),
                new ResourceStack(Material.GLASS, 3)));
        ConstructionTask task = ConstructionTask.create(house, new BlockPos(0, 64, 0), BuildRotation.NONE, null, T0);
        int planks = 0;
        int glass = 0;
        for (int i = 0; i < 7; i++) {
            for (ResourceStack stack : task.costFor(house, 1)) {
                if (stack.material() == Material.OAK_PLANKS) {
                    planks += stack.amount();
                } else {
                    glass += stack.amount();
                }
            }
            task.advanceSimulated(1);
        }
        assertEquals(10, planks);
        assertEquals(3, glass);
        assertEquals(7, task.pendingPlacements());
        task.advancePlaced(100);
        assertTrue(task.isFullyPlaced());
        assertEquals(ConstructionState.COMPLETED, task.state());
        assertThrows(IllegalStateException.class, () -> task.setState(ConstructionState.BUILDING));
        assertEquals(new BlockPos(-0, 64, 3), house.worldPosition(new BlockPos(0, 64, 0), BuildRotation.CLOCKWISE_90, 3));
    }

    @Test
    void completingAnUpgradeMovesVillagersToTheNewBuilding() {
        Village village = village("Upgrade", 0, 0, 32);
        BuildingBlueprint hall = blueprint("hall", 2, List.of());
        PlacedBuilding old = new PlacedBuilding(UUID.randomUUID(), "hall", new BlockPos(0, 64, 0), BuildRotation.NONE, T0);
        village.addBuilding(old);
        VillagerProfile chief = new VillagerProfile(UUID.randomUUID(), "Rollo", "chief", old.id(), old.id());
        village.putVillager(chief);

        ConstructionTask task = ConstructionTask.create(hall, old.origin(), BuildRotation.NONE, old.id(), T0);
        village.enqueue(task);
        assertTrue(village.nextToPlace().isPresent());
        assertThrows(IllegalStateException.class, () -> village.completeTask(task.id(), T0));
        village.runLocked(() -> task.advancePlaced(2));
        PlacedBuilding built = village.completeTask(task.id(), T0);

        assertEquals(1, village.buildings().size());
        assertFalse(village.building(old.id()).isPresent());
        VillagerProfile moved = village.villager(chief.id()).orElseThrow();
        assertEquals(built.id(), moved.homeBuilding());
        assertEquals(built.id(), moved.workBuilding());
        assertTrue(village.constructionQueue().isEmpty());
        assertTrue(village.isDirty());
    }

    @Test
    void indexFindsVillagesAndFollowsResizeAndRemoval() {
        VillageManager manager = new VillageManager();
        Village a = village("Alpha", 0, 0, 20);
        Village b = village("Beta", 300, -300, 40);
        manager.register(a);
        manager.register(b);

        assertEquals(a, manager.villageAt(WORLD, 14, 14));
        assertEquals(null, manager.villageAt(WORLD, 15, 15), "corner outside the circle");
        assertEquals(b, manager.villageAt(WORLD, 300, -339));
        assertEquals(null, manager.villageAt(UUID.randomUUID(), 0, 0));
        assertEquals(a, manager.byName(" alpha ").orElseThrow());
        assertThrows(IllegalArgumentException.class, () -> manager.register(village("ALPHA", 900, 900, 5)));

        assertTrue(manager.resize(a, 60, false).isEmpty());
        assertEquals(a, manager.villageAt(WORLD, 55, 0));
        assertEquals(b, manager.resize(a, 400, false).orElseThrow(), "would overlap Beta");
        assertEquals(60, a.bounds().radius());

        assertTrue(manager.rename(a, "Gamma"));
        assertTrue(manager.byName("alpha").isEmpty());
        assertFalse(manager.rename(b, "gamma"));

        assertEquals(List.of(a, b), manager.nearby(WORLD, 0, 0, 1000));
        manager.unregister(a.id());
        assertEquals(null, manager.villageAt(WORLD, 0, 0));
        assertEquals(1, manager.size());
    }

    @Test
    void foundingRulesAreEnforced() {
        VillageManager manager = new VillageManager();
        manager.register(village("Alpha", 0, 0, 64));
        BlockPos near = new BlockPos(200, 64, 0);
        assertEquals(FoundingCheck.Result.TOO_CLOSE,
                manager.checkFounding(WORLD, "world", near, 64, "New", settings).result());
        assertEquals(FoundingCheck.Result.NAME_TAKEN,
                manager.checkFounding(WORLD, "world", new BlockPos(5000, 64, 0), 64, "alpha", settings).result());
        assertEquals(FoundingCheck.Result.WORLD_DISABLED,
                manager.checkFounding(WORLD, "World_The_End", new BlockPos(5000, 64, 0), 64, "New", settings).result());
        assertTrue(manager.checkFounding(WORLD, "world", new BlockPos(5000, 64, 0), 64, "New", settings).allowed());
    }
}

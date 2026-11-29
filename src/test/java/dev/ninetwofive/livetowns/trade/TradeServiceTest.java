package dev.ninetwofive.livetowns.trade;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.dejvokep.boostedyaml.YamlDocument;
import dev.ninetwofive.livetowns.config.PluginSettings;
import dev.ninetwofive.livetowns.config.TestSettings;
import dev.ninetwofive.livetowns.culture.CultureParser;
import dev.ninetwofive.livetowns.culture.FakeBlockDataResolver;
import dev.ninetwofive.livetowns.domain.BlockPos;
import dev.ninetwofive.livetowns.domain.ResourceStack;
import dev.ninetwofive.livetowns.domain.culture.Culture;
import dev.ninetwofive.livetowns.domain.culture.TradeOffer;
import dev.ninetwofive.livetowns.domain.village.Village;
import dev.ninetwofive.livetowns.simulation.VillageSimulation;
import dev.ninetwofive.livetowns.village.VillageFactory;
import dev.ninetwofive.livetowns.village.VillageManager;
import java.io.InputStream;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import net.kyori.adventure.text.Component;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.jetbrains.annotations.NotNull;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

class TradeServiceTest {

    private static final UUID WORLD = UUID.randomUUID();
    private static final Instant T0 = Instant.parse("2026-03-01T12:00:00Z");
    private static Culture culture;

    private final PluginSettings settings = TestSettings.defaults();
    private final UUID player = UUID.randomUUID();

    /** Pays exact amounts, so tests see the raw price. */
    private static final Currency EXACT = new Currency() {
        @Override
        public double settle(double price, boolean playerPays) {
            return price;
        }

        @Override
        public boolean has(@NotNull Player player, double amount) {
            return true;
        }

        @Override
        public boolean canReceive(@NotNull Player player, double amount) {
            return true;
        }

        @Override
        public boolean withdraw(@NotNull Player player, double amount) {
            return true;
        }

        @Override
        public boolean deposit(@NotNull Player player, double amount) {
            return true;
        }

        @Override
        public @NotNull Component format(double amount) {
            return Component.text(amount);
        }
    };

    @BeforeAll
    static void loadCulture() throws Exception {
        try (InputStream in = TradeServiceTest.class.getClassLoader().getResourceAsStream("cultures/norman.yml")) {
            assertNotNull(in);
            culture = new CultureParser(new FakeBlockDataResolver()).parse(YamlDocument.create(in), "norman",
                    new ArrayList<>());
        }
    }

    private Village village() {
        VillageFactory.Result result = new VillageFactory(new VillageManager(), new VillageSimulation())
                .found(culture, null, WORLD, "world", new BlockPos(0, 64, 0), settings, T0);
        assertTrue(result.success());
        return result.village();
    }

    private TradeService.Quote quote(Village village, String offerId) {
        return TradeService.quote(player, village, culture.trades().get(offerId), EXACT, settings);
    }

    @Test
    void onlyOffersWhoseRoleLivesInTheVillageAreMade() {
        Village village = village();
        List<String> offered = culture.trades().values().stream()
                .filter(offer -> TradeService.isOffered(village, offer)).map(TradeOffer::id).toList();
        // A new village has a chief and two farmers: farm goods and role-less offers only.
        assertEquals(List.of("bread", "carrots", "buy_wheat"), offered);
    }

    @Test
    void pricesFollowStockAndReputation() {
        Village village = village();
        assertEquals(3.0D, quote(village, "bread").price(), 1e-9);

        for (int i = 0; i < 32; i++) {
            assertTrue(village.takeStock("bread", 32, 1));
        }
        TradeService.Quote soldOut = quote(village, "bread");
        assertEquals(0, soldOut.stock());
        // Full scarcity: 1 + elasticity 0.15 x 4 = 1.6 times the base price.
        assertEquals(4.8D, soldOut.price(), 1e-9);

        village.adjustReputation(player, 850, settings.reputation(), T0);
        // HONORED buys at 0.8 and is paid 1 / 0.8 for what it sells.
        assertEquals(Math.round(4.8D * 0.8D * 100) / 100.0D, quote(village, "bread").price(), 1e-9);
        assertEquals(5.0D, quote(village, "buy_wheat").price(), 1e-9);
    }

    @Test
    void reputationGatesUseTheStricterTier() {
        Village village = village();
        assertTrue(quote(village, "bread").unlocked());
        village.adjustReputation(player, -400, settings.reputation(), T0);
        TradeService.Quote hostile = quote(village, "bread");
        assertFalse(hostile.unlocked());
        assertEquals("UNFRIENDLY", hostile.requiredTier());

        TradeOffer guarded = new TradeOffer("guarded", TradeOffer.Direction.SELL,
                new ResourceStack(Material.DIAMOND, 1), 10, 4, "FRIENDLY", null);
        TradeService.Quote quote = TradeService.quote(UUID.randomUUID(), village, guarded, EXACT, settings);
        assertEquals("FRIENDLY", quote.requiredTier());
        assertFalse(quote.unlocked());
    }

    @Test
    void marketsRestockOverTimeOnlyWhileTheRoleIsPresent() {
        Village village = village();
        for (int i = 0; i < 10; i++) {
            village.takeStock("bread", 32, 1);
        }
        village.setStock("logs", 0);
        VillageSimulation simulation = new VillageSimulation();
        Duration interval = settings.trading().restockInterval();
        simulation.advance(village, culture, settings, T0.plus(interval), VillageSimulation.Mode.LIVE, r -> true, r -> true);
        assertEquals(22 + 8, village.stock("bread", 32), "a quarter of the base stock per interval");
        simulation.advance(village, culture, settings, T0.plus(interval.multipliedBy(2)), VillageSimulation.Mode.LIVE,
                r -> true, r -> true);
        assertEquals(32, village.stock("bread", 32), "never above the base stock");
        assertEquals(0, village.stock("logs", 12), "no woodcutter, no logs");
    }
}

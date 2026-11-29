package dev.ninetwofive.livetowns.hook;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.dejvokep.boostedyaml.YamlDocument;
import dev.ninetwofive.livetowns.config.PluginSettings;
import dev.ninetwofive.livetowns.config.TestSettings;
import dev.ninetwofive.livetowns.culture.CultureParser;
import dev.ninetwofive.livetowns.culture.FakeBlockDataResolver;
import dev.ninetwofive.livetowns.domain.BlockPos;
import dev.ninetwofive.livetowns.domain.culture.Culture;
import dev.ninetwofive.livetowns.domain.village.Village;
import dev.ninetwofive.livetowns.simulation.VillageSimulation;
import dev.ninetwofive.livetowns.village.PlayerPositionTracker;
import dev.ninetwofive.livetowns.village.VillageFactory;
import dev.ninetwofive.livetowns.village.VillageManager;
import java.io.InputStream;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class PlaceholdersTest {

    private static final UUID WORLD = UUID.randomUUID();
    private static final Instant T0 = Instant.parse("2026-03-01T12:00:00Z");

    @Test
    void resolvesFromTheSampledPosition() throws Exception {
        Culture culture;
        try (InputStream in = getClass().getClassLoader().getResourceAsStream("cultures/norman.yml")) {
            assertNotNull(in);
            culture = new CultureParser(new FakeBlockDataResolver()).parse(YamlDocument.create(in), "norman",
                    new ArrayList<>());
        }
        PluginSettings settings = TestSettings.defaults();
        VillageManager manager = new VillageManager();
        VillageFactory factory = new VillageFactory(manager, new VillageSimulation());
        Village village = factory.found(culture, "New Town", WORLD, "world", new BlockPos(0, 64, 0), settings, T0)
                .village();
        assertNotNull(village);
        Culture normans = culture;
        UUID player = UUID.randomUUID();
        Map<UUID, PlayerPositionTracker.Position> positions = new HashMap<>();
        Placeholders placeholders = new Placeholders(manager, id -> Optional.ofNullable(positions.get(id)),
                () -> settings, id -> id.equals("norman") ? Optional.of(normans) : Optional.empty(),
                tier -> "T:" + tier, text -> text.replaceAll("<[^>]+>", ""));

        assertEquals("1", placeholders.resolve(null, "villages"));
        assertNull(placeholders.resolve(null, "village"));
        assertNull(placeholders.resolve(player, "no_such_placeholder"));
        // Not tracked yet: empty, not an error.
        assertEquals("", placeholders.resolve(player, "village"));
        assertEquals("false", placeholders.resolve(player, "in_village"));

        positions.put(player, new PlayerPositionTracker.Position(player, WORLD, 5, 64, 5));
        assertEquals("New Town", placeholders.resolve(player, "village"));
        assertEquals("true", placeholders.resolve(player, "IN_VILLAGE"));
        assertEquals("3", placeholders.resolve(player, "village_population"));
        assertEquals(Integer.toString(village.bounds().radius()), placeholders.resolve(player, "village_radius"));
        assertTrue(!placeholders.resolve(player, "village_culture").contains("<"));
        assertEquals("0", placeholders.resolve(player, "reputation"));
        assertEquals("T:NEUTRAL", placeholders.resolve(player, "tier"));

        village.adjustReputation(player, 300, settings.reputation(), T0);
        assertEquals("300", placeholders.resolve(player, "reputation_New Town"));
        assertEquals("300", placeholders.resolve(player, "reputation_new_town"));
        assertEquals(placeholders.resolve(player, "tier"), placeholders.resolve(player, "tier_New_Town"));
        assertEquals("", placeholders.resolve(player, "reputation_Nowhere"));

        // In another world the player is in no village.
        positions.put(player, new PlayerPositionTracker.Position(player, UUID.randomUUID(), 5, 64, 5));
        assertEquals("", placeholders.resolve(player, "village"));
        assertEquals("", placeholders.resolve(player, "tier"));
    }
}

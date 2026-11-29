package dev.ninetwofive.livetowns.culture;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.dejvokep.boostedyaml.YamlDocument;
import dev.ninetwofive.livetowns.domain.ResourceStack;
import dev.ninetwofive.livetowns.domain.culture.BlueprintBlock;
import dev.ninetwofive.livetowns.domain.culture.BuildingBlueprint;
import dev.ninetwofive.livetowns.domain.culture.BuildingCategory;
import dev.ninetwofive.livetowns.domain.culture.Culture;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import org.bukkit.Material;
import org.junit.jupiter.api.Test;

class CultureParserTest {

    private final CultureParser parser = new CultureParser(new FakeBlockDataResolver());

    private static YamlDocument bundled() throws IOException {
        try (InputStream in = CultureParserTest.class.getClassLoader().getResourceAsStream("cultures/norman.yml")) {
            assertNotNull(in);
            return YamlDocument.create(in);
        }
    }

    @Test
    void bundledNormanCultureParsesCleanly() throws Exception {
        List<String> problems = new ArrayList<>();
        Culture culture = parser.parse(bundled(), "norman", problems);
        assertTrue(problems.isEmpty(), () -> "unexpected problems: " + problems);
        assertEquals("norman", culture.id());
        assertEquals(8, culture.buildings().size());
        assertEquals(6, culture.roles().size());
        assertEquals(8, culture.trades().size());
        assertEquals(BuildingCategory.TOWN_HALL, culture.townHall().category());
        assertEquals(List.of("town_hall_2"), culture.upgradesOf("town_hall").stream().map(BuildingBlueprint::id).toList());

        BuildingBlueprint hall = culture.townHall();
        assertEquals(7, hall.sizeX());
        assertEquals(6, hall.sizeY());
        assertEquals(7, hall.sizeZ());
    }

    @Test
    void blocksAreOrderedBottomUpWithAirFirstAndAttachmentsLast() throws Exception {
        BuildingBlueprint hall = parser.parse(bundled(), "norman", new ArrayList<>()).townHall();
        int lastY = 0;
        int lastPriority = 0;
        for (BlueprintBlock block : hall.blocks()) {
            assertTrue(block.dy() >= lastY, "layers must ascend");
            if (block.dy() > lastY) {
                lastY = block.dy();
                lastPriority = 0;
            }
            int priority = block.isAir() ? 0 : block.blockData().contains("torch") || block.blockData().contains("door") ? 2 : 1;
            assertTrue(priority >= lastPriority, () -> "out of order in layer: " + block);
            lastPriority = priority;
        }
    }

    @Test
    void costIsDerivedFromBlocksUnlessExplicit() throws Exception {
        Culture culture = parser.parse(bundled(), "norman", new ArrayList<>());
        BuildingBlueprint farm = culture.building("farm").orElseThrow();
        assertEquals(List.of(new ResourceStack(Material.OAK_LOG, 12), new ResourceStack(Material.WHEAT, 16)),
                farm.cost());
        assertEquals(3, culture.settlement().startingVillagers().values().stream().mapToInt(Integer::intValue).sum());

        String yaml = """
                village-names: [Alpha]
                buildings:
                  town_hall:
                    category: TOWN_HALL
                    palette:
                      S: "minecraft:stone"
                      D: "minecraft:oak_door[half=lower]"
                      d: "minecraft:oak_door[half=upper]"
                      _: "minecraft:air"
                    layers: [["SSD_"], ["SSd_"]]
                """;
        BuildingBlueprint derived = parser.parse(document(yaml), "derived", new ArrayList<>()).townHall();
        assertEquals(List.of(new ResourceStack(Material.OAK_DOOR, 1), new ResourceStack(Material.STONE, 4)),
                derived.cost(), "air and the upper door half are free");
    }

    @Test
    void badEntriesAreSkippedAndBrokenCulturesRejected() throws Exception {
        String yaml = """
                id: test
                village-names: [Alpha]
                town-hall: hall
                buildings:
                  hall:
                    category: TOWN_HALL
                    palette: { S: "minecraft:stone" }
                    layers: [["SS", "SS"]]
                  broken:
                    palette: { S: "minecraft:not_a_block" }
                    layers: [["S"]]
                trades:
                  junk:
                    item: NOT_AN_ITEM
                    price: 1
                """;
        List<String> problems = new ArrayList<>();
        Culture culture = parser.parse(document(yaml), "test", problems);
        assertEquals(1, culture.buildings().size());
        assertEquals(2, problems.size(), problems::toString);

        String noHall = yaml.replace("town-hall: hall", "town-hall: missing");
        assertThrows(CultureParser.CultureParseException.class,
                () -> parser.parse(document(noHall), "test", new ArrayList<>()));
        assertFalse(problems.isEmpty());
    }

    private static YamlDocument document(String yaml) throws IOException {
        return YamlDocument.create(new ByteArrayInputStream(yaml.getBytes(StandardCharsets.UTF_8)));
    }
}

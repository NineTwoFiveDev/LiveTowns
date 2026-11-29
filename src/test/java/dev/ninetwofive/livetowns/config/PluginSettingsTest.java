package dev.ninetwofive.livetowns.config;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.dejvokep.boostedyaml.YamlDocument;
import org.junit.jupiter.api.Test;

class PluginSettingsTest {

    @Test
    void bundledConfigParsesWithoutWarnings() {
        TestSettings.Parsed parsed = TestSettings.parse(TestSettings.load());
        assertTrue(parsed.warnings().isEmpty(), () -> "unexpected warnings: " + parsed.warnings());
        PluginSettings.Reputation reputation = parsed.settings().reputation();
        assertEquals("HOSTILE", reputation.tiers().getFirst().id());
        assertEquals("HONORED", reputation.tiers().getLast().id());
    }

    @Test
    void tierLookupUsesThresholds() {
        PluginSettings.Reputation reputation = TestSettings.defaults().reputation();
        assertEquals("NEUTRAL", reputation.tierFor(0).id());
        assertEquals("FRIENDLY", reputation.tierFor(150).id());
        assertEquals("HOSTILE", reputation.tierFor(-5000).id());
        assertTrue(reputation.reaches(800, "honored"));
        assertFalse(reputation.reaches(799, "HONORED"));
        assertFalse(reputation.reaches(1000, "UNKNOWN"));
    }

    @Test
    void invalidValuesFallBackAndUnknownBuildTierIsRestrictive() {
        YamlDocument document = TestSettings.load();
        document.set("construction.interval-ticks", "abc");
        document.set("construction.max-blocks-per-region", 9999);
        document.set("protection.build-min-tier", "NOPE");
        document.remove("reputation.tiers.HONORED");
        TestSettings.Parsed parsed = TestSettings.parse(document);
        assertEquals(2, parsed.settings().construction().intervalTicks());
        assertEquals(parsed.settings().construction().maxBlocksPerServer(),
                parsed.settings().construction().maxBlocksPerRegion());
        // HONORED was removed and NOPE is unknown: fall back to the highest remaining tier.
        assertEquals("TRUSTED", parsed.settings().protection().buildMinTier());
        assertFalse(parsed.warnings().isEmpty());
    }
}

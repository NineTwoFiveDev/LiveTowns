package dev.ninetwofive.livetowns.command;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import org.junit.jupiter.api.Test;

class CommandHelpersTest {

    @Test
    void villageNamesWithSpacesAreQuoted() {
        assertEquals("Testburg", LiveTownsCommands.quoteIfNeeded("Testburg"));
        assertEquals("\"New Town\"", LiveTownsCommands.quoteIfNeeded("New Town"));
        assertEquals("\"Say \\\"hi\\\"\"", LiveTownsCommands.quoteIfNeeded("Say \"hi\""));
        assertEquals("\"Bayeux-Sur-Mer's\"", LiveTownsCommands.quoteIfNeeded("Bayeux-Sur-Mer's"));
    }

    @Test
    void suggestionsMatchWhatWasTypedIgnoringCase() {
        List<String> names = List.of("Bayeux", "bastide", "Caen", "\"New Town\"");
        assertEquals(List.of("Bayeux", "bastide"), LiveTownsCommands.filter(names, "BA"));
        assertEquals(List.of("\"New Town\""), LiveTownsCommands.filter(names, "\"new"));
        assertEquals(names, LiveTownsCommands.filter(names, ""));
    }

    @Test
    void namesMustBeOneToThirtyTwoCharacters() {
        assertTrue(CommandService.validName("A"));
        assertTrue(CommandService.validName("  Padded  "));
        assertTrue(CommandService.validName("x".repeat(32)));
        assertFalse(CommandService.validName("x".repeat(33)));
        assertFalse(CommandService.validName("   "));
    }
}

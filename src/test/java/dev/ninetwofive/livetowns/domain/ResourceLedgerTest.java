package dev.ninetwofive.livetowns.domain;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import org.bukkit.Material;
import org.junit.jupiter.api.Test;

class ResourceLedgerTest {

    @Test
    void addIsCappedAndRemoveAllIsAtomic() {
        ResourceLedger ledger = new ResourceLedger(100);
        assertEquals(100, ledger.add(Material.OAK_LOG, 150));
        assertEquals(0, ledger.add(Material.OAK_LOG, 1));
        ledger.add(Material.COBBLESTONE, 10);

        List<ResourceStack> tooMuch = List.of(new ResourceStack(Material.OAK_LOG, 50),
                new ResourceStack(Material.COBBLESTONE, 11));
        assertFalse(ledger.removeAll(tooMuch));
        assertEquals(100, ledger.get(Material.OAK_LOG));

        List<ResourceStack> duplicates = List.of(new ResourceStack(Material.COBBLESTONE, 6),
                new ResourceStack(Material.COBBLESTONE, 5));
        assertFalse(ledger.hasAll(duplicates), "duplicate stacks must be summed");

        assertTrue(ledger.removeAll(List.of(new ResourceStack(Material.OAK_LOG, 40),
                new ResourceStack(Material.COBBLESTONE, 10))));
        assertEquals(60, ledger.get(Material.OAK_LOG));
        assertFalse(ledger.snapshot().containsKey(Material.COBBLESTONE));

        ledger.setCapacityPerResource(20);
        assertEquals(20, ledger.get(Material.OAK_LOG));
    }
}

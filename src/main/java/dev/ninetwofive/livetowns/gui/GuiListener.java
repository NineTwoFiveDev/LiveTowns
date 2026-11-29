package dev.ninetwofive.livetowns.gui;

import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryCloseEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.inventory.InventoryHolder;

/**
 * Keeps menus read-only and forwards icon clicks.
 *
 * <p>Runs at {@link EventPriority#LOWEST} so the cancellation is in place before any other plugin
 * looks at the click. Clicks in the player's own inventory are cancelled too while a menu is open,
 * because shift-clicks and double-clicks there would move items into the menu.</p>
 */
public final class GuiListener implements Listener {

    @EventHandler(priority = EventPriority.LOWEST)
    void onClick(InventoryClickEvent event) {
        InventoryHolder holder = event.getView().getTopInventory().getHolder(false);
        if (!(holder instanceof Gui gui)) {
            return;
        }
        event.setCancelled(true);
        int raw = event.getRawSlot();
        if (raw >= 0 && raw < event.getView().getTopInventory().getSize()) {
            gui.handleClick(raw, event.getClick());
        }
    }

    @EventHandler(priority = EventPriority.LOWEST)
    void onDrag(InventoryDragEvent event) {
        if (event.getView().getTopInventory().getHolder(false) instanceof Gui) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.MONITOR)
    void onClose(InventoryCloseEvent event) {
        if (event.getView().getTopInventory().getHolder(false) instanceof Gui gui) {
            gui.onClose();
        }
    }
}

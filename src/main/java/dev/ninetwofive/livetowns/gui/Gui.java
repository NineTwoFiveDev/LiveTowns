package dev.ninetwofive.livetowns.gui;

import java.util.HashMap;
import java.util.Map;
import java.util.Objects;
import net.kyori.adventure.text.Component;
import org.bukkit.entity.Player;
import org.bukkit.event.inventory.ClickType;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemStack;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

/**
 * A read-only chest menu with clickable icons.
 *
 * <p>The menu is its own {@link InventoryHolder}, which is how {@link GuiListener} recognises it:
 * every click and drag into it is cancelled, so items can never be taken out or put in, and clicks
 * on icons are passed to their handlers. A menu belongs to one player and is only touched on that
 * player's thread: the listener's events already run there, and {@link GuiService} opens menus
 * there.</p>
 */
public abstract class Gui implements InventoryHolder {

    /** Ignore clicks closer together than this, so a double click is not two trades. */
    private static final long CLICK_COOLDOWN_MILLIS = 150L;

    /** Reacts to a click on an icon. */
    @FunctionalInterface
    public interface ClickHandler {
        /**
         * @param click how the icon was clicked
         */
        void click(@NotNull ClickType click);
    }

    private final Player viewer;
    private final int rows;
    private final Component title;
    private @Nullable Inventory inventory;
    private final Map<Integer, ClickHandler> handlers = new HashMap<>();
    private long lastClick;

    /**
     * @param viewer the player who will see the menu
     * @param rows   rows of 9 slots, 1 to 6
     * @param title  window title
     */
    protected Gui(@NotNull Player viewer, int rows, @NotNull Component title) {
        if (rows < 1 || rows > 6) {
            throw new IllegalArgumentException("rows must be 1-6: " + rows);
        }
        this.viewer = Objects.requireNonNull(viewer, "viewer");
        this.rows = rows;
        this.title = Objects.requireNonNull(title, "title");
    }

    /** Fills the menu; called on open and on every {@link #refresh()}. */
    protected abstract void render();

    /** @return the player viewing this menu */
    public final @NotNull Player viewer() {
        return viewer;
    }

    @Override
    public final @NotNull Inventory getInventory() {
        // Created on first use rather than in the constructor, so no half-built menu escapes.
        if (inventory == null) {
            inventory = viewer.getServer().createInventory(this, rows * 9, title);
        }
        return inventory;
    }

    /**
     * Renders and shows the menu. Call on the viewer's thread.
     */
    public final void open() {
        refresh();
        viewer.openInventory(getInventory());
    }

    /**
     * Redraws every icon in place, without reopening the window.
     */
    public final void refresh() {
        getInventory().clear();
        handlers.clear();
        render();
    }

    /**
     * Places an icon.
     *
     * @param slot    slot index
     * @param icon    the item to show
     * @param handler what a click does, or {@code null} for a decoration
     */
    protected final void set(int slot, @NotNull ItemStack icon, @Nullable ClickHandler handler) {
        getInventory().setItem(slot, icon);
        if (handler == null) {
            handlers.remove(slot);
        } else {
            handlers.put(slot, handler);
        }
    }

    /** @return number of slots */
    protected final int size() {
        return rows * 9;
    }

    /**
     * Called by the listener for clicks inside the menu.
     *
     * @param slot  the slot
     * @param click how it was clicked
     */
    final void handleClick(int slot, @NotNull ClickType click) {
        ClickHandler handler = handlers.get(slot);
        if (handler == null) {
            return;
        }
        long now = System.currentTimeMillis();
        if (now - lastClick < CLICK_COOLDOWN_MILLIS) {
            return;
        }
        lastClick = now;
        handler.click(click);
    }

    /** Called when the window closes. */
    protected void onClose() {
    }
}

package dev.ninetwofive.livetowns.trade;

import java.util.HashMap;
import java.util.Map;
import org.bukkit.Material;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.PlayerInventory;
import org.jetbrains.annotations.NotNull;

/**
 * Inventory arithmetic for trades. Only "plain" stacks (no custom meta) of a material count as that
 * material, so trades never consume a renamed sword or an enchanted book.
 */
final class Inventories {

    private Inventories() {
    }

    /**
     * @param inventory a player inventory
     * @param item      a plain item
     * @return how many of {@code item} fit into the storage slots
     */
    static int room(@NotNull PlayerInventory inventory, @NotNull ItemStack item) {
        int max = item.getMaxStackSize();
        int room = 0;
        for (ItemStack slot : inventory.getStorageContents()) {
            if (slot == null || slot.getType().isAir()) {
                room += max;
            } else if (slot.isSimilar(item)) {
                room += Math.max(0, max - slot.getAmount());
            }
        }
        return room;
    }

    /**
     * @param inventory a player inventory
     * @param material  a material
     * @return how many plain items of that material the storage slots hold
     */
    static int count(@NotNull PlayerInventory inventory, @NotNull Material material) {
        ItemStack plain = new ItemStack(material);
        int count = 0;
        for (ItemStack slot : inventory.getStorageContents()) {
            if (slot != null && slot.isSimilar(plain)) {
                count += slot.getAmount();
            }
        }
        return count;
    }

    /**
     * Removes plain items. Call only after checking {@link #count}.
     *
     * @param inventory a player inventory
     * @param material  a material
     * @param amount    how many
     * @return what could not be removed (empty on success)
     */
    static @NotNull Map<Integer, ItemStack> remove(@NotNull PlayerInventory inventory, @NotNull Material material,
                                                   int amount) {
        ItemStack plain = new ItemStack(material);
        ItemStack[] contents = inventory.getStorageContents();
        int remaining = amount;
        for (int i = 0; i < contents.length && remaining > 0; i++) {
            ItemStack slot = contents[i];
            if (slot == null || !slot.isSimilar(plain)) {
                continue;
            }
            int taken = Math.min(remaining, slot.getAmount());
            remaining -= taken;
            if (taken == slot.getAmount()) {
                contents[i] = null;
            } else {
                slot.setAmount(slot.getAmount() - taken);
            }
        }
        inventory.setStorageContents(contents);
        Map<Integer, ItemStack> missing = new HashMap<>();
        if (remaining > 0) {
            missing.put(0, new ItemStack(material, remaining));
        }
        return missing;
    }
}

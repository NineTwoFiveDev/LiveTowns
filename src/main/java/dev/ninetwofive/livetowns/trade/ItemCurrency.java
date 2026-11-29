package dev.ninetwofive.livetowns.trade;

import java.util.Map;
import java.util.Objects;
import net.kyori.adventure.text.Component;
import org.bukkit.Material;
import org.bukkit.entity.Item;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.PlayerInventory;
import org.jetbrains.annotations.NotNull;

/**
 * Pays in a plain item, such as emeralds. Only items without custom names, lore or enchantments
 * count, so a renamed or enchanted item is never taken by accident.
 */
public final class ItemCurrency implements Currency {

    private final Material material;

    /**
     * @param material the currency item
     */
    public ItemCurrency(@NotNull Material material) {
        this.material = Objects.requireNonNull(material, "material");
    }

    /** @return the currency item */
    public @NotNull Material material() {
        return material;
    }

    @Override
    public double settle(double price, boolean playerPays) {
        return playerPays ? Math.max(1, Math.ceil(price - 1e-9)) : Math.max(1, Math.floor(price + 1e-9));
    }

    @Override
    public boolean has(@NotNull Player player, double amount) {
        return Inventories.count(player.getInventory(), material) >= units(amount);
    }

    @Override
    public boolean canReceive(@NotNull Player player, double amount) {
        return Inventories.room(player.getInventory(), new ItemStack(material)) >= units(amount);
    }

    @Override
    public boolean withdraw(@NotNull Player player, double amount) {
        if (!has(player, amount)) {
            return false;
        }
        Map<Integer, ItemStack> missing = Inventories.remove(player.getInventory(), material, units(amount));
        return missing.isEmpty();
    }

    @Override
    public boolean deposit(@NotNull Player player, double amount) {
        give(player, new ItemStack(material), units(amount));
        return true;
    }

    @Override
    public @NotNull Component format(double amount) {
        return Component.text(units(amount) + " ").append(Component.translatable(material));
    }

    /**
     * Adds items to a player's inventory, dropping anything that does not fit at their feet.
     *
     * @param player the player
     * @param item   the item type
     * @param amount how many
     */
    static void give(Player player, ItemStack item, int amount) {
        PlayerInventory inventory = player.getInventory();
        int remaining = amount;
        int max = item.getMaxStackSize();
        while (remaining > 0) {
            ItemStack stack = item.clone();
            stack.setAmount(Math.min(max, remaining));
            remaining -= stack.getAmount();
            for (ItemStack leftover : inventory.addItem(stack).values()) {
                Item dropped = player.getWorld().dropItem(player.getLocation(), leftover);
                dropped.setOwner(player.getUniqueId());
            }
        }
    }

    private static int units(double amount) {
        return (int) Math.round(amount);
    }
}

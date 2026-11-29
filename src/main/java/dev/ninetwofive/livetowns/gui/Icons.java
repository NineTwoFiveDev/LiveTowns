package dev.ninetwofive.livetowns.gui;

import java.util.ArrayList;
import java.util.List;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.Material;
import org.bukkit.inventory.ItemFlag;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.jetbrains.annotations.NotNull;

/**
 * Builds menu icons. Names and lore are shown upright (Minecraft italicises custom names by
 * default) and vanilla tooltips such as attack damage are hidden.
 */
public final class Icons {

    private Icons() {
    }

    /**
     * @param material icon item
     * @param name     display name
     * @param lore     lore lines
     * @return the icon
     */
    public static @NotNull ItemStack icon(@NotNull Material material, @NotNull Component name,
                                          @NotNull List<Component> lore) {
        return icon(material, 1, name, lore);
    }

    /**
     * @param material icon item
     * @param amount   stack size shown, clamped to the item's maximum
     * @param name     display name
     * @param lore     lore lines
     * @return the icon
     */
    public static @NotNull ItemStack icon(@NotNull Material material, int amount, @NotNull Component name,
                                          @NotNull List<Component> lore) {
        ItemStack item = new ItemStack(material.isItem() && !material.isAir() ? material : Material.PAPER);
        item.setAmount(Math.max(1, Math.min(item.getMaxStackSize(), amount)));
        ItemMeta meta = item.getItemMeta();
        if (meta != null) {
            meta.displayName(upright(name));
            List<Component> lines = new ArrayList<>(lore.size());
            for (Component line : lore) {
                lines.add(upright(line));
            }
            meta.lore(lines);
            meta.addItemFlags(ItemFlag.HIDE_ATTRIBUTES, ItemFlag.HIDE_ENCHANTS, ItemFlag.HIDE_UNBREAKABLE);
            item.setItemMeta(meta);
        }
        return item;
    }

    /**
     * @return a nameless glass pane for empty decoration slots
     */
    public static @NotNull ItemStack filler() {
        return icon(Material.GRAY_STAINED_GLASS_PANE, Component.text(" "), List.of());
    }

    private static Component upright(Component component) {
        return component.decorationIfAbsent(TextDecoration.ITALIC, TextDecoration.State.FALSE);
    }
}

package dev.ninetwofive.livetowns.trade;

import net.kyori.adventure.text.Component;
import org.bukkit.entity.Player;
import org.jetbrains.annotations.NotNull;

/**
 * What villages trade in: a Vault economy balance or a physical item.
 *
 * <p>Methods that touch a player's inventory must run on that player's thread
 * ({@link dev.ninetwofive.livetowns.scheduler.TaskScheduler#runAtEntity}); GUI click handlers
 * already do.</p>
 */
public interface Currency {

    /**
     * Rounds a computed price to what this currency can actually pay: whole items for item
     * currencies, cents for an economy.
     *
     * @param price       the computed price, {@code > 0}
     * @param playerPays  {@code true} when the player pays (round up), {@code false} when the player
     *                    is paid (round down, never below the smallest unit)
     * @return the amount that changes hands
     */
    double settle(double price, boolean playerPays);

    /**
     * @param player a player
     * @param amount a settled amount
     * @return {@code true} if the player can pay it
     */
    boolean has(@NotNull Player player, double amount);

    /**
     * @param player a player
     * @param amount a settled amount
     * @return {@code true} if the player has room to receive it
     */
    boolean canReceive(@NotNull Player player, double amount);

    /**
     * @param player a player
     * @param amount a settled amount
     * @return {@code true} if the whole amount was taken; nothing is taken otherwise
     */
    boolean withdraw(@NotNull Player player, double amount);

    /**
     * @param player a player
     * @param amount a settled amount
     * @return {@code true} if the whole amount was given
     */
    boolean deposit(@NotNull Player player, double amount);

    /**
     * @param amount a settled amount
     * @return the amount for display, e.g. "12.50 coins" or "3 Emerald"
     */
    @NotNull Component format(double amount);
}

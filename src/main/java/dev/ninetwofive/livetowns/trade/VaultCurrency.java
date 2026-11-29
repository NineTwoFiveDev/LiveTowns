package dev.ninetwofive.livetowns.trade;

import java.util.Objects;
import net.kyori.adventure.text.Component;
import net.milkbowl.vault.economy.Economy;
import net.milkbowl.vault.economy.EconomyResponse;
import org.bukkit.Server;
import org.bukkit.entity.Player;
import org.bukkit.plugin.RegisteredServiceProvider;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

/**
 * Pays through the Vault economy. Only loaded after Vault has been found on the server, so the
 * plugin runs without Vault installed.
 */
final class VaultCurrency implements Currency {

    private final Economy economy;

    private VaultCurrency(Economy economy) {
        this.economy = economy;
    }

    /**
     * @param server the server
     * @return the economy currency, or {@code null} if no economy plugin is registered with Vault
     */
    static @Nullable VaultCurrency find(@NotNull Server server) {
        RegisteredServiceProvider<Economy> provider = server.getServicesManager().getRegistration(Economy.class);
        if (provider == null || provider.getProvider() == null || !provider.getProvider().isEnabled()) {
            return null;
        }
        return new VaultCurrency(provider.getProvider());
    }

    /** @return the economy plugin's name */
    String name() {
        return economy.getName();
    }

    @Override
    public double settle(double price, boolean playerPays) {
        double cents = price * 100.0D;
        double rounded = playerPays ? Math.ceil(cents - 1e-6) : Math.floor(cents + 1e-6);
        return Math.max(1.0D, rounded) / 100.0D;
    }

    @Override
    public boolean has(@NotNull Player player, double amount) {
        return economy.has(player, amount);
    }

    @Override
    public boolean canReceive(@NotNull Player player, double amount) {
        return true;
    }

    @Override
    public boolean withdraw(@NotNull Player player, double amount) {
        if (!economy.has(player, amount)) {
            return false;
        }
        EconomyResponse response = economy.withdrawPlayer(player, amount);
        return response != null && response.transactionSuccess();
    }

    @Override
    public boolean deposit(@NotNull Player player, double amount) {
        EconomyResponse response = economy.depositPlayer(player, amount);
        return response != null && response.transactionSuccess();
    }

    @Override
    public @NotNull Component format(double amount) {
        return Component.text(Objects.requireNonNullElse(economy.format(amount), String.format("%.2f", amount)));
    }
}

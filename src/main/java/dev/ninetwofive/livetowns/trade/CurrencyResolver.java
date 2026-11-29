package dev.ninetwofive.livetowns.trade;

import dev.ninetwofive.livetowns.config.ConfigManager;
import dev.ninetwofive.livetowns.domain.culture.CurrencySpec;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;
import java.util.logging.Logger;
import org.bukkit.Material;
import org.bukkit.Server;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

/**
 * Picks the currency for a culture: the Vault economy when the culture asks for {@code ECONOMY},
 * {@code hooks.vault} is on and an economy plugin is registered, otherwise the culture's item.
 *
 * <p>The economy is looked up on first use rather than at startup, because economy plugins often
 * register with Vault after LiveTowns has enabled.</p>
 */
public final class CurrencyResolver {

    private final Server server;
    private final ConfigManager config;
    private final Logger logger;
    private final Map<Material, ItemCurrency> items = new ConcurrentHashMap<>();
    private volatile @Nullable Currency economy;
    private volatile boolean reportedFallback;

    /**
     * @param server the server
     * @param config configuration ({@code hooks.vault})
     * @param logger plugin logger
     */
    public CurrencyResolver(@NotNull Server server, @NotNull ConfigManager config, @NotNull Logger logger) {
        this.server = Objects.requireNonNull(server, "server");
        this.config = Objects.requireNonNull(config, "config");
        this.logger = Objects.requireNonNull(logger, "logger");
    }

    /**
     * @param spec a culture's currency
     * @return the currency to trade in
     */
    public @NotNull Currency resolve(@NotNull CurrencySpec spec) {
        if (spec.type() == CurrencySpec.Type.ECONOMY && config.settings().hooks().vault()) {
            Currency found = economy();
            if (found != null) {
                return found;
            }
            if (!reportedFallback) {
                reportedFallback = true;
                logger.info("No Vault economy found; villages trade in items instead.");
            }
        }
        return items.computeIfAbsent(spec.item(), ItemCurrency::new);
    }

    /**
     * Forgets the cached economy, e.g. after a reload or when an economy plugin is swapped.
     */
    public void reset() {
        economy = null;
        reportedFallback = false;
    }

    private @Nullable Currency economy() {
        Currency cached = economy;
        if (cached != null) {
            return cached;
        }
        if (server.getPluginManager().getPlugin("Vault") == null) {
            return null;
        }
        VaultCurrency found = VaultCurrency.find(server);
        if (found != null) {
            logger.info("Villages trade through the Vault economy (" + found.name() + ").");
            economy = found;
        }
        return found;
    }
}

package dev.ninetwofive.livetowns.trade;

import dev.ninetwofive.livetowns.config.ConfigManager;
import dev.ninetwofive.livetowns.config.MessageKey;
import dev.ninetwofive.livetowns.config.Messages;
import dev.ninetwofive.livetowns.config.PluginSettings;
import dev.ninetwofive.livetowns.domain.culture.Culture;
import dev.ninetwofive.livetowns.domain.culture.TradeOffer;
import dev.ninetwofive.livetowns.domain.village.ReputationStanding;
import dev.ninetwofive.livetowns.domain.village.Village;
import java.time.Clock;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

/**
 * Prices and carries out trades between players and villages.
 *
 * <h2>Rules</h2>
 * <ul>
 *   <li>An offer is shown only while the village has a villager in the offer's role (if it names
 *   one): no smith, no iron.</li>
 *   <li>A player needs the stricter of {@code trading.min-tier} and the offer's own tier.</li>
 *   <li>Stock counts trades, not items. Buying from the village uses up its stock; selling to it
 *   uses up its demand. Both refill over time (see the simulation's restock step).</li>
 *   <li>Prices follow supply and demand ({@link TradeOffer#price}), the player's tier modifier, and
 *   are then rounded to what the currency can pay: buyers round up, sellers round down.</li>
 *   <li>Goods the village buys go into its stores, where its villagers use them.</li>
 *   <li>Each completed trade adds {@code trading.reputation-per-trade}.</li>
 * </ul>
 *
 * <h2>Threading</h2>
 * <p>{@link #trade} touches the player's inventory and must run on the player's thread; GUI click
 * handlers already do. Stock is reserved atomically under the village lock first, so two players
 * on different Folia regions can never buy the same last unit; if payment or delivery then fails,
 * the reservation is handed back.</p>
 */
public final class TradeService {

    /** How a trade attempt ended. */
    public enum Outcome {
        /** The trade went through. */
        SUCCESS,
        /** Trading is switched off. */
        DISABLED,
        /** The player's reputation is too low. */
        LOCKED,
        /** The village has none left to sell. */
        OUT_OF_STOCK,
        /** The village does not want more of this. */
        NO_DEMAND,
        /** The player cannot pay. */
        INSUFFICIENT_FUNDS,
        /** The player does not have the goods to sell. */
        MISSING_ITEMS,
        /** The player has no room for what they would receive. */
        INVENTORY_FULL,
        /** The offer no longer exists or the economy refused the transaction. */
        FAILED
    }

    /**
     * What an offer costs a particular player right now.
     *
     * @param offer        the offer
     * @param stock        trades the village can still make (stock or demand)
     * @param price        settled price per trade
     * @param priceText    the price, formatted by the currency
     * @param requiredTier tier id needed for this offer
     * @param unlocked     whether the player has that tier
     */
    public record Quote(@NotNull TradeOffer offer, int stock, double price, @NotNull Component priceText,
                        @NotNull String requiredTier, boolean unlocked) {
    }

    /**
     * @param outcome how it ended
     * @param quote   the price that applied, if the offer exists
     */
    public record Result(@NotNull Outcome outcome, @Nullable Quote quote) {

        /** @return {@code true} if the trade went through */
        public boolean success() {
            return outcome == Outcome.SUCCESS;
        }
    }

    private final ConfigManager config;
    private final CurrencyResolver currencies;
    private final Clock clock;

    /**
     * @param config     configuration and messages
     * @param currencies picks each culture's currency
     * @param clock      time source for reputation changes
     */
    public TradeService(@NotNull ConfigManager config, @NotNull CurrencyResolver currencies, @NotNull Clock clock) {
        this.config = Objects.requireNonNull(config, "config");
        this.currencies = Objects.requireNonNull(currencies, "currencies");
        this.clock = Objects.requireNonNull(clock, "clock");
    }

    /**
     * @param culture a culture
     * @return the currency its villages trade in
     */
    public @NotNull Currency currency(@NotNull Culture culture) {
        return currencies.resolve(culture.currency());
    }

    /**
     * Quotes every offer the village currently makes, in the culture's order.
     *
     * @param playerId the player
     * @param village  the village
     * @param culture  its culture
     * @return one quote per available offer
     */
    public @NotNull List<Quote> quotes(@NotNull UUID playerId, @NotNull Village village, @NotNull Culture culture) {
        Currency currency = currency(culture);
        List<Quote> quotes = new ArrayList<>();
        for (TradeOffer offer : culture.trades().values()) {
            if (isOffered(village, offer)) {
                quotes.add(quote(playerId, village, offer, currency, config.settings()));
            }
        }
        return quotes;
    }

    /**
     * Carries out one trade and tells the player how it went. Must run on the player's thread.
     *
     * @param player  the player
     * @param village the village
     * @param culture its culture
     * @param offerId the offer
     * @return the outcome
     */
    public @NotNull Result trade(@NotNull Player player, @NotNull Village village, @NotNull Culture culture,
                                 @NotNull String offerId) {
        Result result = attempt(player, village, culture, offerId);
        notify(player, village, result);
        return result;
    }

    /**
     * Repeats a trade up to {@code times} times, stopping at the first failure, and sends one
     * summary for the trades that went through (plus the reason it stopped early, if any). Must
     * run on the player's thread.
     *
     * @param player  the player
     * @param village the village
     * @param culture its culture
     * @param offerId the offer
     * @param times   maximum repetitions, {@code >= 1}
     * @return how many trades went through
     */
    public int tradeRepeatedly(@NotNull Player player, @NotNull Village village, @NotNull Culture culture,
                               @NotNull String offerId, int times) {
        int done = 0;
        double total = 0.0D;
        Result last = null;
        for (int i = 0; i < Math.max(1, times); i++) {
            last = attempt(player, village, culture, offerId);
            if (!last.success()) {
                break;
            }
            done++;
            total += Objects.requireNonNull(last.quote()).price();
        }
        if (done > 0) {
            TradeOffer offer = culture.trades().get(offerId);
            Currency currency = currency(culture);
            config.messages().send(player, offer.direction() == TradeOffer.Direction.SELL
                            ? MessageKey.TRADE_PURCHASED : MessageKey.TRADE_SOLD,
                    Placeholder.unparsed("amount", Integer.toString(offer.item().amount() * done)),
                    Placeholder.component("item", Component.translatable(offer.item().material())),
                    Placeholder.component("price", currency.format(total)));
        }
        if (last != null && !last.success()) {
            notify(player, village, last);
        }
        return done;
    }

    private Result attempt(Player player, Village village, Culture culture, String offerId) {
        PluginSettings settings = config.settings();
        TradeOffer offer = culture.trades().get(offerId);
        if (offer == null || !isOffered(village, offer)) {
            return new Result(Outcome.FAILED, null);
        }
        if (!settings.trading().enabled()) {
            return new Result(Outcome.DISABLED, null);
        }
        Currency currency = currency(culture);
        UUID playerId = player.getUniqueId();
        // Price and reserve together, so the price always matches the stock that was taken.
        Quote quote = village.withLock(() -> {
            Quote current = quote(playerId, village, offer, currency, settings);
            if (current.unlocked() && current.stock() > 0) {
                village.takeStock(offer.id(), offer.baseStock(), 1);
            }
            return current;
        });
        if (!quote.unlocked()) {
            return new Result(Outcome.LOCKED, quote);
        }
        if (quote.stock() <= 0) {
            return new Result(offer.direction() == TradeOffer.Direction.SELL ? Outcome.OUT_OF_STOCK : Outcome.NO_DEMAND,
                    quote);
        }
        Outcome outcome = offer.direction() == TradeOffer.Direction.SELL
                ? sellToPlayer(player, offer, quote, currency)
                : buyFromPlayer(player, village, offer, quote, currency);
        if (outcome != Outcome.SUCCESS) {
            giveBack(village, offer);
            return new Result(outcome, quote);
        }
        int gain = settings.trading().reputationPerTrade();
        if (gain != 0) {
            ReputationStanding.Change change = village.adjustReputation(playerId, gain, settings.reputation(),
                    clock.instant());
            if (change.tierChanged()) {
                config.messages().send(player, change.improved() ? MessageKey.REPUTATION_TIER_UP
                                : MessageKey.REPUTATION_TIER_DOWN,
                        Placeholder.unparsed("village", village.name()),
                        config.messages().tierPlaceholder(change.newTierId()));
            }
        }
        return new Result(Outcome.SUCCESS, quote);
    }

    /** The village sells goods: the player pays and receives the items. */
    private static Outcome sellToPlayer(Player player, TradeOffer offer, Quote quote, Currency currency) {
        ItemStack goods = new ItemStack(offer.item().material());
        if (Inventories.room(player.getInventory(), goods) < offer.item().amount()) {
            return Outcome.INVENTORY_FULL;
        }
        if (!currency.has(player, quote.price())) {
            return Outcome.INSUFFICIENT_FUNDS;
        }
        if (!currency.withdraw(player, quote.price())) {
            return Outcome.FAILED;
        }
        ItemCurrency.give(player, goods, offer.item().amount());
        return Outcome.SUCCESS;
    }

    /** The village buys goods: the player hands them over and is paid; the goods go into storage. */
    private static Outcome buyFromPlayer(Player player, Village village, TradeOffer offer, Quote quote,
                                         Currency currency) {
        Material material = offer.item().material();
        int amount = offer.item().amount();
        if (Inventories.count(player.getInventory(), material) < amount) {
            return Outcome.MISSING_ITEMS;
        }
        if (!currency.canReceive(player, quote.price())) {
            return Outcome.INVENTORY_FULL;
        }
        if (!Inventories.remove(player.getInventory(), material, amount).isEmpty()) {
            return Outcome.MISSING_ITEMS;
        }
        if (!currency.deposit(player, quote.price())) {
            ItemCurrency.give(player, new ItemStack(material), amount);
            return Outcome.FAILED;
        }
        village.withLedger(ledger -> ledger.add(material, amount));
        return Outcome.SUCCESS;
    }

    private static void giveBack(Village village, TradeOffer offer) {
        village.runLocked(() -> village.setStock(offer.id(),
                Math.min(offer.baseStock(), village.stock(offer.id(), offer.baseStock()) + 1)));
    }

    private void notify(Player player, Village village, Result result) {
        Messages messages = config.messages();
        Quote quote = result.quote();
        switch (result.outcome()) {
            case SUCCESS -> {
                TradeOffer offer = Objects.requireNonNull(quote).offer();
                messages.send(player, offer.direction() == TradeOffer.Direction.SELL
                                ? MessageKey.TRADE_PURCHASED : MessageKey.TRADE_SOLD,
                        Placeholder.unparsed("amount", Integer.toString(offer.item().amount())),
                        Placeholder.component("item", Component.translatable(offer.item().material())),
                        Placeholder.component("price", quote.priceText()));
            }
            case DISABLED -> messages.send(player, MessageKey.TRADE_DISABLED);
            case LOCKED -> messages.send(player, MessageKey.TRADE_NOT_ENOUGH_REPUTATION,
                    Placeholder.unparsed("village", village.name()),
                    messages.tierPlaceholder(Objects.requireNonNull(quote).requiredTier()));
            case OUT_OF_STOCK -> messages.send(player, MessageKey.TRADE_OUT_OF_STOCK,
                    Placeholder.component("item", Component.translatable(Objects.requireNonNull(quote).offer().item().material())));
            case NO_DEMAND -> messages.send(player, MessageKey.TRADE_NO_DEMAND,
                    Placeholder.unparsed("village", village.name()),
                    Placeholder.component("item", Component.translatable(Objects.requireNonNull(quote).offer().item().material())));
            case INSUFFICIENT_FUNDS -> messages.send(player, MessageKey.TRADE_INSUFFICIENT_FUNDS,
                    Placeholder.component("price", Objects.requireNonNull(quote).priceText()));
            case MISSING_ITEMS -> messages.send(player, MessageKey.TRADE_MISSING_ITEMS,
                    Placeholder.unparsed("amount", Integer.toString(Objects.requireNonNull(quote).offer().item().amount())),
                    Placeholder.component("item", Component.translatable(quote.offer().item().material())));
            case INVENTORY_FULL -> messages.send(player, MessageKey.TRADE_INVENTORY_FULL);
            case FAILED -> messages.send(player, MessageKey.TRADE_FAILED);
        }
    }

    // ------------------------------------------------------------------ pricing (pure)

    /**
     * @param village a village
     * @param offer   one of its culture's offers
     * @return {@code true} if the village currently makes this offer
     */
    public static boolean isOffered(@NotNull Village village, @NotNull TradeOffer offer) {
        return offer.role() == null || village.countRole(offer.role()) > 0;
    }

    /**
     * Prices an offer for a player. Pure apart from reading the village.
     *
     * @param playerId the player
     * @param village  the village
     * @param offer    the offer
     * @param currency the currency (for rounding and formatting)
     * @param settings current settings
     * @return the quote
     */
    public static @NotNull Quote quote(@NotNull UUID playerId, @NotNull Village village, @NotNull TradeOffer offer,
                                       @NotNull Currency currency, @NotNull PluginSettings settings) {
        PluginSettings.Reputation reputation = settings.reputation();
        PluginSettings.Trading trading = settings.trading();
        int value = village.reputation(playerId, reputation);
        String tierId = reputation.tierFor(value).id();
        String required = stricter(reputation, trading.minTier(), offer.minTier());
        int threshold = reputation.tier(required).map(PluginSettings.ReputationTier::threshold).orElse(Integer.MAX_VALUE);
        int stock = village.stock(offer.id(), offer.baseStock());
        double raw = offer.price(stock, trading.priceElasticity(), trading.minPriceMultiplier(),
                trading.maxPriceMultiplier(), trading.priceModifier(tierId));
        double price = currency.settle(raw, offer.direction() == TradeOffer.Direction.SELL);
        return new Quote(offer, stock, price, currency.format(price), required, value >= threshold);
    }

    private static String stricter(PluginSettings.Reputation reputation, String a, @Nullable String b) {
        if (b == null) {
            return a;
        }
        int ta = reputation.tier(a).map(PluginSettings.ReputationTier::threshold).orElse(Integer.MIN_VALUE);
        int tb = reputation.tier(b).map(PluginSettings.ReputationTier::threshold).orElse(Integer.MAX_VALUE);
        return tb > ta ? b.toUpperCase(java.util.Locale.ROOT) : a;
    }
}

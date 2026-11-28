package dev.ninetwofive.livetowns.domain.culture;

import dev.ninetwofive.livetowns.domain.ResourceStack;
import java.util.Objects;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

/**
 * A trade a culture's villagers offer. The dynamic part (current stock) lives on the village; this
 * record holds the static definition and the pricing function.
 *
 * @param id        culture-unique id (lower-case)
 * @param direction whether the village sells to or buys from players
 * @param item      item and amount per trade
 * @param basePrice price per trade at base stock, in the culture's currency
 * @param baseStock stock the village restocks towards
 * @param minTier   reputation tier id required for this offer, or {@code null} for the global
 *                  trading minimum
 * @param role      villager role id that offers this trade, or {@code null} for the market
 */
public record TradeOffer(
        @NotNull String id,
        @NotNull Direction direction,
        @NotNull ResourceStack item,
        double basePrice,
        int baseStock,
        @Nullable String minTier,
        @Nullable String role) {

    /** Whether the village sells or buys. */
    public enum Direction {
        /** Village sells {@code item} to the player. Stock drops as players buy. */
        SELL,
        /** Village buys {@code item} from the player. Stock is the village's remaining demand. */
        BUY
    }

    /** Canonical constructor; validates arguments. */
    public TradeOffer {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(direction, "direction");
        Objects.requireNonNull(item, "item");
        if (!Double.isFinite(basePrice) || basePrice <= 0.0D) {
            throw new IllegalArgumentException("basePrice must be positive: " + basePrice);
        }
        if (baseStock < 1) {
            throw new IllegalArgumentException("baseStock must be >= 1: " + baseStock);
        }
    }

    /**
     * Supply-and-demand price for one trade.
     *
     * <p>Scarcity raises the price: with {@code e = elasticity} and
     * {@code s = (baseStock - stock) / baseStock}, the multiplier is {@code 1 + e * s * 4}, clamped
     * to {@code [minMultiplier, maxMultiplier]}. A sold-out offer is therefore at most
     * {@code 1 + 4e} times the base, and a fully stocked one costs the base price. Overstock
     * (stock above base) lowers the price symmetrically. The reputation modifier is applied after
     * clamping.</p>
     *
     * @param stock          current stock
     * @param elasticity     supply/demand sensitivity, {@code >= 0}
     * @param minMultiplier  lower bound of the supply/demand multiplier
     * @param maxMultiplier  upper bound of the supply/demand multiplier
     * @param tierModifier   reputation price modifier (applied to SELL; its inverse to BUY)
     * @return the price, rounded to two decimals, never below {@code 0.01}
     */
    public double price(int stock, double elasticity, double minMultiplier, double maxMultiplier,
                        double tierModifier) {
        double scarcity = (double) (baseStock - Math.max(0, stock)) / baseStock;
        if (direction == Direction.BUY) {
            // For purchases, "stock" is remaining demand: low demand means the village pays less.
            scarcity = -scarcity;
        }
        double multiplier = 1.0D + elasticity * scarcity * 4.0D;
        multiplier = Math.max(minMultiplier, Math.min(maxMultiplier, multiplier));
        double modifier = tierModifier > 0.0D ? tierModifier : 1.0D;
        double price = basePrice * multiplier * (direction == Direction.SELL ? modifier : 1.0D / modifier);
        return Math.max(0.01D, Math.round(price * 100.0D) / 100.0D);
    }
}

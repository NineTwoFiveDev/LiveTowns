package dev.ninetwofive.livetowns.domain.culture;

import java.util.Objects;
import org.bukkit.Material;
import org.jetbrains.annotations.NotNull;

/**
 * What a culture's prices are paid in.
 *
 * @param type how prices are paid
 * @param item item used for {@link Type#ITEM} payment, and as the fallback when {@link Type#ECONOMY}
 *             is configured but no Vault economy is available
 */
public record CurrencySpec(@NotNull Type type, @NotNull Material item) {

    /** Payment method. */
    public enum Type {
        /** Vault economy balance. */
        ECONOMY,
        /** Physical items (one item per price unit, rounded up). */
        ITEM
    }

    /** Canonical constructor; validates arguments. */
    public CurrencySpec {
        Objects.requireNonNull(type, "type");
        Objects.requireNonNull(item, "item");
    }
}

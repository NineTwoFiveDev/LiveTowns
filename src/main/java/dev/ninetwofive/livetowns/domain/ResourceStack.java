package dev.ninetwofive.livetowns.domain;

import java.util.Objects;
import org.bukkit.Material;
import org.jetbrains.annotations.NotNull;

/**
 * An amount of one resource.
 *
 * @param material the resource (always an item material)
 * @param amount   amount, at least 1
 */
public record ResourceStack(@NotNull Material material, int amount) {

    /** Canonical constructor; validates arguments. */
    public ResourceStack {
        Objects.requireNonNull(material, "material");
        if (amount < 1) {
            throw new IllegalArgumentException("amount must be >= 1: " + amount);
        }
    }

    /**
     * @param factor multiplier
     * @return a copy with {@code amount * factor}, at least 1
     */
    public @NotNull ResourceStack times(int factor) {
        return new ResourceStack(material, Math.max(1, Math.multiplyExact(amount, factor)));
    }
}

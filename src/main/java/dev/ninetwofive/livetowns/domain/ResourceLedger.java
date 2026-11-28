package dev.ninetwofive.livetowns.domain;

import java.util.Collection;
import java.util.EnumMap;
import java.util.Map;
import java.util.Objects;
import org.bukkit.Material;
import org.jetbrains.annotations.NotNull;

/**
 * A village's stored resources (the town hall ledger).
 *
 * <p>Not thread-safe on its own; {@link dev.ninetwofive.livetowns.domain.village.Village} guards
 * every access with its lock. Amounts are {@code long} so long catch-up simulations cannot
 * overflow, and are capped per resource by {@code capacityPerResource}.</p>
 */
public final class ResourceLedger {

    private final EnumMap<Material, Long> amounts = new EnumMap<>(Material.class);
    private long capacityPerResource;

    /**
     * @param capacityPerResource maximum stored amount of any single resource, at least 1
     */
    public ResourceLedger(long capacityPerResource) {
        setCapacityPerResource(capacityPerResource);
    }

    /**
     * @return maximum stored amount of any single resource
     */
    public long capacityPerResource() {
        return capacityPerResource;
    }

    /**
     * Changes the cap. Amounts above the new cap are trimmed.
     *
     * @param capacity new cap, at least 1
     */
    public void setCapacityPerResource(long capacity) {
        if (capacity < 1) {
            throw new IllegalArgumentException("capacity must be >= 1: " + capacity);
        }
        this.capacityPerResource = capacity;
        amounts.replaceAll((material, amount) -> Math.min(amount, capacity));
    }

    /**
     * @param material a resource
     * @return stored amount, {@code 0} if none
     */
    public long get(@NotNull Material material) {
        return amounts.getOrDefault(Objects.requireNonNull(material, "material"), 0L);
    }

    /**
     * Adds resources, up to the cap.
     *
     * @param material a resource
     * @param amount   amount to add, {@code >= 0}
     * @return the amount actually added (less than requested if the cap was reached)
     */
    public long add(@NotNull Material material, long amount) {
        Objects.requireNonNull(material, "material");
        if (amount < 0) {
            throw new IllegalArgumentException("amount must be >= 0: " + amount);
        }
        long current = get(material);
        long added = Math.min(amount, capacityPerResource - current);
        if (added > 0) {
            amounts.put(material, current + added);
        }
        return Math.max(0, added);
    }

    /**
     * Removes up to {@code amount}.
     *
     * @param material a resource
     * @param amount   amount to remove, {@code >= 0}
     * @return the amount actually removed
     */
    public long removeUpTo(@NotNull Material material, long amount) {
        Objects.requireNonNull(material, "material");
        if (amount < 0) {
            throw new IllegalArgumentException("amount must be >= 0: " + amount);
        }
        long current = get(material);
        long removed = Math.min(current, amount);
        if (current - removed == 0) {
            amounts.remove(material);
        } else {
            amounts.put(material, current - removed);
        }
        return removed;
    }

    /**
     * @param stacks resources to check
     * @return {@code true} if every stack is fully available (duplicates are summed)
     */
    public boolean hasAll(@NotNull Collection<ResourceStack> stacks) {
        EnumMap<Material, Long> needed = sum(stacks);
        for (Map.Entry<Material, Long> entry : needed.entrySet()) {
            if (get(entry.getKey()) < entry.getValue()) {
                return false;
            }
        }
        return true;
    }

    /**
     * Removes all stacks atomically: either everything is removed or nothing is.
     *
     * @param stacks resources to remove
     * @return {@code true} if removed, {@code false} if anything was missing
     */
    public boolean removeAll(@NotNull Collection<ResourceStack> stacks) {
        if (!hasAll(stacks)) {
            return false;
        }
        for (Map.Entry<Material, Long> entry : sum(stacks).entrySet()) {
            removeUpTo(entry.getKey(), entry.getValue());
        }
        return true;
    }

    /**
     * @return an immutable copy of all non-zero amounts
     */
    public @NotNull Map<Material, Long> snapshot() {
        return Map.copyOf(amounts);
    }

    /**
     * Replaces the contents, for loading from storage. Amounts are capped; non-positive amounts are
     * ignored.
     *
     * @param values new contents
     */
    public void replaceWith(@NotNull Map<Material, Long> values) {
        amounts.clear();
        values.forEach((material, amount) -> {
            if (material != null && amount != null && amount > 0) {
                amounts.put(material, Math.min(amount, capacityPerResource));
            }
        });
    }

    private static EnumMap<Material, Long> sum(Collection<ResourceStack> stacks) {
        EnumMap<Material, Long> result = new EnumMap<>(Material.class);
        for (ResourceStack stack : stacks) {
            result.merge(stack.material(), (long) stack.amount(), Long::sum);
        }
        return result;
    }
}

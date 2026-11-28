package dev.ninetwofive.livetowns.domain.village;

import dev.ninetwofive.livetowns.config.PluginSettings;
import java.time.Duration;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;
import org.jetbrains.annotations.NotNull;

/**
 * A player's reputation with one village.
 *
 * <p>Not thread-safe on its own; owned and guarded by its {@link Village}.</p>
 */
public final class ReputationStanding {

    private final UUID playerId;
    private int value;
    private Instant lastInteraction;
    private Instant lastDecay;

    /**
     * Result of a reputation change, for notifications.
     *
     * @param oldValue  value before
     * @param newValue  value after
     * @param oldTierId tier before
     * @param newTierId tier after
     */
    public record Change(int oldValue, int newValue, @NotNull String oldTierId, @NotNull String newTierId) {

        /** @return {@code newValue - oldValue} */
        public int delta() {
            return newValue - oldValue;
        }

        /** @return {@code true} if the tier changed */
        public boolean tierChanged() {
            return !oldTierId.equals(newTierId);
        }

        /** @return {@code true} if the value went up */
        public boolean improved() {
            return newValue > oldValue;
        }
    }

    /**
     * @param playerId        player
     * @param value           current value
     * @param lastInteraction last time the value was changed by gameplay
     * @param lastDecay       last time decay was applied
     */
    public ReputationStanding(@NotNull UUID playerId, int value, @NotNull Instant lastInteraction,
                              @NotNull Instant lastDecay) {
        this.playerId = Objects.requireNonNull(playerId, "playerId");
        this.value = value;
        this.lastInteraction = Objects.requireNonNull(lastInteraction, "lastInteraction");
        this.lastDecay = Objects.requireNonNull(lastDecay, "lastDecay");
    }

    /**
     * @param playerId a player
     * @param settings reputation settings
     * @param now      current time
     * @return a standing at the configured default value
     */
    public static @NotNull ReputationStanding initial(@NotNull UUID playerId,
                                                      @NotNull PluginSettings.Reputation settings,
                                                      @NotNull Instant now) {
        return new ReputationStanding(playerId, settings.defaultValue(), now, now);
    }

    /** @return the player */
    public @NotNull UUID playerId() {
        return playerId;
    }

    /** @return the current value */
    public int value() {
        return value;
    }

    /** @return last gameplay change */
    public @NotNull Instant lastInteraction() {
        return lastInteraction;
    }

    /** @return last decay application */
    public @NotNull Instant lastDecay() {
        return lastDecay;
    }

    /**
     * Adds {@code delta} (clamped to the configured range).
     *
     * @param delta    change, may be negative
     * @param settings reputation settings
     * @param now      current time
     * @return the change
     */
    public @NotNull Change adjust(int delta, @NotNull PluginSettings.Reputation settings, @NotNull Instant now) {
        int old = value;
        value = settings.clamp((int) Math.max(Integer.MIN_VALUE, Math.min(Integer.MAX_VALUE, (long) value + delta)));
        lastInteraction = now;
        return new Change(old, value, settings.tierFor(old).id(), settings.tierFor(value).id());
    }

    /**
     * Drifts the value towards the configured default by {@code decayPerDay} per full elapsed day
     * since the last decay. Partial days carry over.
     *
     * @param settings reputation settings
     * @param now      current time
     * @return the change ({@code delta() == 0} if nothing happened)
     */
    public @NotNull Change applyDecay(@NotNull PluginSettings.Reputation settings, @NotNull Instant now) {
        int old = value;
        long days = Duration.between(lastDecay, now).toDays();
        if (days > 0) {
            lastDecay = lastDecay.plus(Duration.ofDays(days));
            if (settings.decayPerDay() > 0) {
                long drift = Math.min(Integer.MAX_VALUE, days * settings.decayPerDay());
                int target = settings.defaultValue();
                if (value > target) {
                    value = (int) Math.max(target, value - drift);
                } else if (value < target) {
                    value = (int) Math.min(target, value + drift);
                }
            }
        } else if (now.isBefore(lastDecay)) {
            // Clock went backwards: re-anchor instead of decaying.
            lastDecay = now;
        }
        return new Change(old, value, settings.tierFor(old).id(), settings.tierFor(value).id());
    }
}

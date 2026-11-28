package dev.ninetwofive.livetowns.village;

import dev.ninetwofive.livetowns.domain.village.Village;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

/**
 * Outcome of checking whether a village may be founded at a location.
 *
 * @param result   the verdict
 * @param conflict the village that blocks founding, for {@link Result#TOO_CLOSE} and
 *                 {@link Result#OVERLAPS}; otherwise {@code null}
 */
public record FoundingCheck(@NotNull Result result, @Nullable Village conflict) {

    /** Verdicts. */
    public enum Result {
        /** Founding is allowed. */
        ALLOWED,
        /** Villages are disabled in this world. */
        WORLD_DISABLED,
        /** The world already has the configured maximum number of villages. */
        WORLD_LIMIT_REACHED,
        /** Another village centre is closer than the configured minimum distance. */
        TOO_CLOSE,
        /** The new bounds would overlap another village. */
        OVERLAPS,
        /** The requested name is already used. */
        NAME_TAKEN
    }

    /** Shared instance for {@link Result#ALLOWED}. */
    public static final FoundingCheck ALLOWED = new FoundingCheck(Result.ALLOWED, null);

    /**
     * @return {@code true} if founding is allowed
     */
    public boolean allowed() {
        return result == Result.ALLOWED;
    }
}

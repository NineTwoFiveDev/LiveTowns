package dev.ninetwofive.livetowns.domain.village;

/**
 * Lifecycle of a {@link ConstructionTask}.
 */
public enum ConstructionState {
    /** Waiting behind other projects. */
    QUEUED,
    /** Active, but waiting for resources in the ledger. */
    WAITING_FOR_RESOURCES,
    /** Blocks are being placed. */
    BUILDING,
    /** Paused by an administrator or by TPS protection. */
    PAUSED,
    /** All blocks placed. */
    COMPLETED,
    /** Abandoned; will not resume. */
    CANCELLED;

    /**
     * @return {@code true} for states the task can never leave
     */
    public boolean isTerminal() {
        return this == COMPLETED || this == CANCELLED;
    }
}

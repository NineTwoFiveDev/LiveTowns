package dev.ninetwofive.livetowns.scheduler;

/**
 * Server threading model detected at startup.
 */
public enum SchedulerPlatform {

    /**
     * Folia (or a fork): regionised multithreading. World state may only be touched from the thread
     * that owns the relevant region, entity work must run on the entity's scheduler.
     */
    FOLIA,

    /**
     * Paper and its forks (Purpur, Pufferfish, ...): a single main server thread owns all world
     * state.
     */
    PAPER;

    private static final String FOLIA_MARKER_CLASS = "io.papermc.paper.threadedregions.RegionizedServer";

    /**
     * Detects the running platform by probing for a class that only exists on Folia.
     *
     * @return the detected platform, never {@code null}
     */
    public static SchedulerPlatform detect() {
        try {
            Class.forName(FOLIA_MARKER_CLASS, false, SchedulerPlatform.class.getClassLoader());
            return FOLIA;
        } catch (ClassNotFoundException | LinkageError ignored) {
            return PAPER;
        }
    }
}

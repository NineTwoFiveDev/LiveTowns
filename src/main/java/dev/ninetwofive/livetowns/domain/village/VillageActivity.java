package dev.ninetwofive.livetowns.domain.village;

/**
 * Whether a village is currently simulated in the world or in the background.
 */
public enum VillageActivity {
    /** A player is nearby: the village ticks on its region thread, builds block-by-block and renders NPCs. */
    LIVE,
    /** Nobody is nearby: the village is advanced mathematically and asynchronously; no chunks are loaded. */
    IDLE
}

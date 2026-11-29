package dev.ninetwofive.livetowns.npc;

import org.jetbrains.annotations.NotNull;

/**
 * Tells {@link StandingSpots} what a blueprint block string is like to stand on or in. Implementations
 * must be thread-safe: layouts are computed off the main thread.
 */
public interface BlockClassifier {

    /**
     * @param blockData a blueprint block string such as {@code minecraft:oak_planks}
     * @return whether an NPC can stand on top of this block
     */
    boolean isFloor(@NotNull String blockData);

    /**
     * @param blockData a blueprint block string
     * @return whether an NPC's body can occupy this block (air, torches, crops, carpets…)
     */
    boolean isPassable(@NotNull String blockData);
}

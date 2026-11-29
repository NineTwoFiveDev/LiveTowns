package dev.ninetwofive.livetowns.npc;

import org.jetbrains.annotations.NotNull;

/**
 * Where an NPC stands: the feet position and the direction it faces when nobody is near.
 *
 * @param x   feet X
 * @param y   feet Y
 * @param z   feet Z
 * @param yaw resting body yaw in degrees, Minecraft convention (0 faces south, 90 faces west)
 */
public record NpcSpot(double x, double y, double z, float yaw) {

    /**
     * @param px a point's X
     * @param py a point's Y
     * @param pz a point's Z
     * @return squared distance from this spot's feet to the point
     */
    public double distanceSquared(double px, double py, double pz) {
        double dx = px - x;
        double dy = py - y;
        double dz = pz - z;
        return dx * dx + dy * dy + dz * dz;
    }

    /**
     * @param other another spot
     * @return whether both spots are at the same position, ignoring yaw
     */
    public boolean samePosition(@NotNull NpcSpot other) {
        return x == other.x && y == other.y && z == other.z;
    }
}

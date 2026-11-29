package dev.ninetwofive.livetowns.npc;

import org.jetbrains.annotations.NotNull;

/**
 * Sends NPC packets to one player. Implementations must be safe to call from the player's own
 * thread and must not block.
 */
public interface NpcPacketSink {

    /**
     * Spawns an NPC on the client, with its look, name and held item.
     *
     * @param npc   the NPC
     * @param spot  where it stands
     * @param yaw   body and head yaw
     * @param pitch head pitch
     */
    void spawn(@NotNull VillageNpc npc, @NotNull NpcSpot spot, float yaw, float pitch);

    /**
     * Removes NPCs from the client.
     *
     * @param entityIds the NPCs' entity ids; never empty
     */
    void destroy(int @NotNull [] entityIds);

    /**
     * Turns an NPC's body and head.
     *
     * @param entityId the NPC's entity id
     * @param yaw      new yaw
     * @param pitch    new head pitch
     */
    void rotate(int entityId, float yaw, float pitch);
}

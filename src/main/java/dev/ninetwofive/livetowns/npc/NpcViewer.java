package dev.ninetwofive.livetowns.npc;

import dev.ninetwofive.livetowns.config.PluginSettings;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

/**
 * What one player currently sees of the villages' NPCs, and the packets needed to keep that in
 * step with the layouts.
 *
 * <p>{@link #update} runs on the player's own thread only. The shown set is a concurrent map so the
 * network thread can check a click against it and shutdown can read it.
 */
public final class NpcViewer {

    /** Villager eye height above its feet. */
    static final double NPC_EYE_HEIGHT = 1.62;
    /** Smallest head turn worth a packet, in degrees. */
    static final float TURN_THRESHOLD = 2.0F;
    /** NPCs never look further up or down than this, in degrees. */
    static final float MAX_PITCH = 40.0F;

    /**
     * Where the player is.
     *
     * @param worldId the player's world
     * @param x       feet X
     * @param y       feet Y
     * @param z       feet Z
     * @param eyeY    eye Y
     * @param night   whether it is night in that world
     */
    public record Observer(@NotNull UUID worldId, double x, double y, double z, double eyeY, boolean night) {

        /** Canonical constructor; rejects a {@code null} world. */
        public Observer {
            Objects.requireNonNull(worldId, "worldId");
        }
    }

    /**
     * An NPC as the client last saw it.
     *
     * @param npc   the description it was spawned from
     * @param spot  where it stands
     * @param yaw   last yaw sent
     * @param pitch last pitch sent
     */
    public record Shown(@NotNull VillageNpc npc, @NotNull NpcSpot spot, float yaw, float pitch) {
    }

    private record Candidate(VillageNpc npc, NpcSpot spot, double distanceSquared) {
    }

    private final Map<Integer, Shown> shown = new ConcurrentHashMap<>();
    private final AtomicBoolean clientCleared = new AtomicBoolean();

    /**
     * Brings the client up to date: removes NPCs that went out of range, moved or changed, spawns
     * the closest ones in range up to the cap, and turns heads.
     *
     * @param observer   where the player is
     * @param candidates NPCs of villages near the player (any world; others are skipped)
     * @param settings   NPC settings
     * @param sink       where to send packets
     */
    public void update(@NotNull Observer observer, @NotNull Iterable<VillageNpc> candidates,
                       @NotNull PluginSettings.Npcs settings, @NotNull NpcPacketSink sink) {
        Objects.requireNonNull(observer, "observer");
        Objects.requireNonNull(candidates, "candidates");
        Objects.requireNonNull(settings, "settings");
        Objects.requireNonNull(sink, "sink");
        if (clientCleared.getAndSet(false)) {
            shown.clear();
        }

        double range = settings.renderDistance();
        double rangeSquared = range * range;
        List<Candidate> inRange = new ArrayList<>();
        for (VillageNpc npc : candidates) {
            if (!npc.worldId().equals(observer.worldId())) {
                continue;
            }
            NpcSpot spot = npc.spot(observer.night());
            double distance = spot.distanceSquared(observer.x(), observer.y(), observer.z());
            if (distance <= rangeSquared) {
                inRange.add(new Candidate(npc, spot, distance));
            }
        }
        inRange.sort(Comparator.comparingDouble(Candidate::distanceSquared)
                .thenComparingInt(candidate -> candidate.npc().entityId()));
        int limit = Math.min(inRange.size(), settings.maxVisiblePerPlayer());
        Map<Integer, Candidate> wanted = new HashMap<>(limit * 2);
        for (int i = 0; i < limit; i++) {
            Candidate candidate = inRange.get(i);
            wanted.putIfAbsent(candidate.npc().entityId(), candidate);
        }

        // Remove first, so a re-spawn of the same id is never sent before its destroy.
        List<Integer> removed = new ArrayList<>();
        for (Map.Entry<Integer, Shown> entry : shown.entrySet()) {
            Candidate candidate = wanted.get(entry.getKey());
            Shown current = entry.getValue();
            if (candidate == null || current.npc().looksDifferent(candidate.npc())
                    || !current.spot().samePosition(candidate.spot())) {
                removed.add(entry.getKey());
            }
        }
        if (!removed.isEmpty()) {
            int[] ids = new int[removed.size()];
            for (int i = 0; i < ids.length; i++) {
                ids[i] = removed.get(i);
                shown.remove(ids[i]);
            }
            sink.destroy(ids);
        }

        double lookSquared = (double) settings.lookDistance() * settings.lookDistance();
        for (Candidate candidate : wanted.values()) {
            float[] look = look(candidate.spot(), observer, settings.lookAtPlayers(), lookSquared);
            Shown current = shown.get(candidate.npc().entityId());
            if (current == null) {
                sink.spawn(candidate.npc(), candidate.spot(), look[0], look[1]);
                shown.put(candidate.npc().entityId(), new Shown(candidate.npc(), candidate.spot(), look[0], look[1]));
            } else if (Math.abs(StandingSpots.wrap(look[0] - current.yaw())) > TURN_THRESHOLD
                    || Math.abs(look[1] - current.pitch()) > TURN_THRESHOLD) {
                sink.rotate(candidate.npc().entityId(), look[0], look[1]);
                shown.put(candidate.npc().entityId(), new Shown(candidate.npc(), candidate.spot(), look[0], look[1]));
            } else if (current.npc() != candidate.npc()) {
                // Same look; keep the newest description for click checks.
                shown.put(candidate.npc().entityId(), new Shown(candidate.npc(), current.spot(), current.yaw(),
                        current.pitch()));
            }
        }
    }

    /**
     * Records that the client dropped every entity (respawn or world change), so the next update
     * spawns everything again without sending destroys for entities the client no longer has.
     * Safe to call from any thread.
     */
    public void clientCleared() {
        clientCleared.set(true);
    }

    /**
     * @param entityId an entity id
     * @return the NPC as this player sees it, or {@code null} if not shown
     */
    public @Nullable Shown shown(int entityId) {
        return shown.get(entityId);
    }

    /**
     * @return ids of every NPC currently shown
     */
    public int @NotNull [] shownIds() {
        return shown.keySet().stream().mapToInt(Integer::intValue).toArray();
    }

    /**
     * Removes every shown NPC from the client.
     *
     * @param sink where to send the destroy packet
     */
    public void hideAll(@NotNull NpcPacketSink sink) {
        int[] ids = shownIds();
        shown.clear();
        if (ids.length > 0) {
            sink.destroy(ids);
        }
    }

    private static float[] look(NpcSpot spot, Observer observer, boolean lookAtPlayers, double lookSquared) {
        if (lookAtPlayers) {
            double dx = observer.x() - spot.x();
            double dz = observer.z() - spot.z();
            double dy = observer.eyeY() - (spot.y() + NPC_EYE_HEIGHT);
            double horizontal = dx * dx + dz * dz;
            if (horizontal + dy * dy <= lookSquared && horizontal > 1.0E-4) {
                float yaw = StandingSpots.yaw(dx, dz);
                float pitch = (float) -Math.toDegrees(Math.atan2(dy, Math.sqrt(horizontal)));
                pitch = Math.max(-MAX_PITCH, Math.min(MAX_PITCH, pitch));
                return new float[] {round(yaw), round(pitch)};
            }
        }
        return new float[] {spot.yaw(), 0.0F};
    }

    /** Rounds to the 1/256-turn steps the protocol carries, so unchanged looks compare equal. */
    private static float round(float degrees) {
        return Math.round(degrees * 256.0F / 360.0F) * 360.0F / 256.0F;
    }
}

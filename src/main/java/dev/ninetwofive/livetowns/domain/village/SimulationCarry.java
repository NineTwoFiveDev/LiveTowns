package dev.ninetwofive.livetowns.domain.village;

import java.util.HashMap;
import java.util.Map;
import org.jetbrains.annotations.NotNull;

/**
 * Fractional progress the simulation carries between steps, so that simulating a village in many
 * short steps gives the same result as one long step (a 120-second work cycle still completes when
 * the village is advanced every 60 seconds).
 *
 * <p>Persisted with the village. Not thread-safe; guarded by the owning {@link Village}'s lock.</p>
 */
public final class SimulationCarry {

    private final Map<String, Long> roleMillis = new HashMap<>();
    private long constructionMillis;
    private long growthMillis;
    private long restockMillis;

    /**
     * @param roleId a role id
     * @return milliseconds of work done towards that role's next cycle
     */
    public long roleMillis(@NotNull String roleId) {
        return roleMillis.getOrDefault(roleId, 0L);
    }

    /**
     * @param roleId a role id
     * @param millis milliseconds towards the next cycle, {@code >= 0}
     */
    public void setRoleMillis(@NotNull String roleId, long millis) {
        if (millis <= 0) {
            roleMillis.remove(roleId);
        } else {
            roleMillis.put(roleId, millis);
        }
    }

    /**
     * @return all role carries, for saving
     */
    public @NotNull Map<String, Long> roleMillisSnapshot() {
        return Map.copyOf(roleMillis);
    }

    /**
     * @return milliseconds of construction labour not yet turned into a whole block
     */
    public long constructionMillis() {
        return constructionMillis;
    }

    /**
     * @param millis carried construction labour, {@code >= 0}
     */
    public void setConstructionMillis(long millis) {
        this.constructionMillis = Math.max(0, millis);
    }

    /**
     * @return milliseconds towards the next population growth check
     */
    public long growthMillis() {
        return growthMillis;
    }

    /**
     * @param millis carried growth time, {@code >= 0}
     */
    public void setGrowthMillis(long millis) {
        this.growthMillis = Math.max(0, millis);
    }

    /**
     * @return time since the market last restocked, in milliseconds
     */
    public long restockMillis() {
        return restockMillis;
    }

    /**
     * @param millis time since the market last restocked, clamped to {@code >= 0}
     */
    public void setRestockMillis(long millis) {
        this.restockMillis = Math.max(0, millis);
    }
}

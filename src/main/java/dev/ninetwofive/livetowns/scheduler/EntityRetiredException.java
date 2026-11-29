package dev.ninetwofive.livetowns.scheduler;

import java.io.Serial;
import java.util.UUID;
import org.bukkit.entity.Entity;
import org.jetbrains.annotations.NotNull;

/**
 * Signals that an entity-scoped task could not run because its entity was removed from the world
 * first (death, despawn, player quit, ...).
 */
public final class EntityRetiredException extends RuntimeException {

    @Serial
    private static final long serialVersionUID = 1L;

    private final UUID entityId;

    /**
     * @param entity the removed entity
     */
    public EntityRetiredException(@NotNull Entity entity) {
        super("Entity " + entity.getUniqueId() + " (" + entity.getType() + ") was removed before the task ran",
                null, false, false);
        this.entityId = entity.getUniqueId();
    }

    /**
     * @return the unique id of the removed entity
     */
    public @NotNull UUID entityId() {
        return entityId;
    }
}

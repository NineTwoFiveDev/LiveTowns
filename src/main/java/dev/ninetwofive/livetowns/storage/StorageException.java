package dev.ninetwofive.livetowns.storage;

import java.io.Serial;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

/**
 * A database operation failed: the connection could not be opened, the schema could not be
 * migrated, or a query failed.
 */
public final class StorageException extends RuntimeException {

    @Serial
    private static final long serialVersionUID = 1L;

    /**
     * @param message what failed
     * @param cause   underlying cause, usually an {@link java.sql.SQLException}
     */
    public StorageException(@NotNull String message, @Nullable Throwable cause) {
        super(message, cause);
    }

    /**
     * @param message what failed
     */
    public StorageException(@NotNull String message) {
        super(message);
    }
}

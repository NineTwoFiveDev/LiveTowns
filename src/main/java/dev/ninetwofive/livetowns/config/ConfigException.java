package dev.ninetwofive.livetowns.config;

import java.io.Serial;

/**
 * Thrown when a configuration file cannot be read, written or parsed. When this is thrown during a
 * reload, the previously loaded configuration stays active.
 */
public final class ConfigException extends Exception {

    @Serial
    private static final long serialVersionUID = 1L;

    /**
     * @param message description of the failure
     */
    public ConfigException(String message) {
        super(message);
    }

    /**
     * @param message description of the failure
     * @param cause   the underlying exception
     */
    public ConfigException(String message, Throwable cause) {
        super(message, cause);
    }
}

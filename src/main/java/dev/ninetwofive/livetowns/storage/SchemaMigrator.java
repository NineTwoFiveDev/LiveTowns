package dev.ninetwofive.livetowns.storage;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.function.BiFunction;
import java.util.logging.Logger;
import org.jetbrains.annotations.NotNull;

/**
 * Brings the database schema up to date.
 *
 * <p>The current version is stored in the meta table under {@value #VERSION_KEY}. Each migration
 * runs once, in order, and the version is recorded after it succeeds. Migrations must be written
 * so they can safely run again (for example {@code CREATE TABLE IF NOT EXISTS}), because MySQL
 * commits DDL immediately and a crash part-way through cannot be rolled back.</p>
 *
 * <p>A database written by a newer LiveTowns (higher version than this build knows) is refused
 * instead of being modified, so a downgrade never damages data.</p>
 */
public final class SchemaMigrator {

    /** Meta key holding the schema version. */
    public static final String VERSION_KEY = "schema_version";

    /**
     * One schema step.
     *
     * @param version     version reached after this step
     * @param description short summary for the log
     * @param statements  SQL to run, given the dialect and table names
     */
    public record Migration(int version, @NotNull String description,
                            @NotNull BiFunction<SqlDialect, Schema, List<String>> statements) {
    }

    /** Every migration, oldest first. */
    public static final List<Migration> MIGRATIONS = List.of(
            new Migration(1, "create village tables", (dialect, schema) -> {
                List<String> sql = new ArrayList<>();
                for (Schema.Table table : schema.version1Tables()) {
                    sql.addAll(dialect.createTable(table));
                }
                return sql;
            }));

    /** @return the version this build writes */
    public static int latestVersion() {
        return MIGRATIONS.getLast().version();
    }

    private final Database database;
    private final Logger logger;

    /**
     * @param database open database
     * @param logger   plugin logger
     */
    public SchemaMigrator(@NotNull Database database, @NotNull Logger logger) {
        this.database = Objects.requireNonNull(database, "database");
        this.logger = Objects.requireNonNull(logger, "logger");
    }

    /**
     * Applies all pending migrations. Blocking; call it off the main threads or during startup.
     *
     * @return the schema version before migrating ({@code 0} for a new database)
     * @throws StorageException if a migration fails or the database is newer than this build
     */
    public int migrate() {
        Schema schema = database.schema();
        try (Connection connection = database.connection()) {
            execute(connection, database.dialect().createTable(schema.metaTable()));
            int current = readVersion(connection, schema);
            int latest = latestVersion();
            if (current > latest) {
                throw new StorageException("The database uses schema version " + current
                        + ", but this LiveTowns build only knows up to " + latest
                        + ". Update LiveTowns instead of downgrading it.");
            }
            for (Migration migration : MIGRATIONS) {
                if (migration.version() <= current) {
                    continue;
                }
                logger.info("Updating the database to schema version " + migration.version() + ": "
                        + migration.description());
                execute(connection, migration.statements().apply(database.dialect(), schema));
                writeVersion(connection, schema, migration.version());
            }
            return current;
        } catch (SQLException exception) {
            throw new StorageException("Could not update the database schema: " + exception.getMessage(), exception);
        }
    }

    private static void execute(Connection connection, List<String> statements) throws SQLException {
        try (Statement statement = connection.createStatement()) {
            for (String sql : statements) {
                statement.execute(sql);
            }
        }
    }

    private static int readVersion(Connection connection, Schema schema) throws SQLException {
        try (PreparedStatement select = connection.prepareStatement(
                "SELECT meta_value FROM " + schema.meta() + " WHERE meta_key = ?")) {
            select.setString(1, VERSION_KEY);
            try (ResultSet rows = select.executeQuery()) {
                if (!rows.next()) {
                    return 0;
                }
                try {
                    return Integer.parseInt(rows.getString(1).trim());
                } catch (NumberFormatException exception) {
                    throw new StorageException("The stored schema version '" + rows.getString(1) + "' is not a number");
                }
            }
        }
    }

    private static void writeVersion(Connection connection, Schema schema, int version) throws SQLException {
        boolean autoCommit = connection.getAutoCommit();
        connection.setAutoCommit(false);
        try {
            try (PreparedStatement delete = connection.prepareStatement(
                    "DELETE FROM " + schema.meta() + " WHERE meta_key = ?")) {
                delete.setString(1, VERSION_KEY);
                delete.executeUpdate();
            }
            try (PreparedStatement insert = connection.prepareStatement(
                    "INSERT INTO " + schema.meta() + " (meta_key, meta_value) VALUES (?, ?)")) {
                insert.setString(1, VERSION_KEY);
                insert.setString(2, Integer.toString(version));
                insert.executeUpdate();
            }
            connection.commit();
        } catch (SQLException | RuntimeException exception) {
            connection.rollback();
            throw exception;
        } finally {
            connection.setAutoCommit(autoCommit);
        }
    }
}

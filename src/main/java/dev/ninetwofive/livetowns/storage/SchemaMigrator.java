package dev.ninetwofive.livetowns.storage;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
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
     * The work of one migration.
     */
    @FunctionalInterface
    public interface Step {
        /**
         * @param connection open connection
         * @param dialect    SQL dialect
         * @param schema     table names
         * @throws SQLException if a statement fails
         */
        void apply(@NotNull Connection connection, @NotNull SqlDialect dialect, @NotNull Schema schema)
                throws SQLException;
    }

    /**
     * One schema step.
     *
     * @param version     version reached after this step
     * @param description short summary for the log
     * @param step        the work; must be safe to run again
     */
    public record Migration(int version, @NotNull String description, @NotNull Step step) {
    }

    /** Every migration, oldest first. */
    public static final List<Migration> MIGRATIONS = List.of(
            new Migration(1, "create village tables", (connection, dialect, schema) -> {
                List<String> sql = new ArrayList<>();
                for (Schema.Table table : schema.version1Tables()) {
                    sql.addAll(dialect.createTable(table));
                }
                execute(connection, sql);
            }),
            new Migration(2, "add market restock progress", (connection, dialect, schema) ->
                    addColumnIfMissing(connection, schema.villages(), "carry_restock", "BIGINT NOT NULL DEFAULT 0")),
            new Migration(3, "add construction pause flag", (connection, dialect, schema) ->
                    addColumnIfMissing(connection, schema.villages(), "construction_paused", "INT NOT NULL DEFAULT 0")));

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
                migration.step().apply(connection, database.dialect(), schema);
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

    /**
     * Adds a column unless it already exists (so the step can run again after a partial failure).
     */
    static void addColumnIfMissing(Connection connection, String table, String column, String definition)
            throws SQLException {
        try (Statement statement = connection.createStatement();
             ResultSet rows = statement.executeQuery("SELECT * FROM " + table + " WHERE 1 = 0")) {
            java.sql.ResultSetMetaData meta = rows.getMetaData();
            for (int i = 1; i <= meta.getColumnCount(); i++) {
                if (meta.getColumnName(i).equalsIgnoreCase(column)) {
                    return;
                }
            }
        }
        execute(connection, List.of("ALTER TABLE " + table + " ADD COLUMN " + column + ' ' + definition));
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

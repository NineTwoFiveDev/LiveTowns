package dev.ninetwofive.livetowns.storage;

import com.zaxxer.hikari.HikariConfig;
import com.zaxxer.hikari.HikariDataSource;
import dev.ninetwofive.livetowns.config.PluginSettings;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.Objects;
import org.jetbrains.annotations.NotNull;

/**
 * The connection pool for the configured backend.
 *
 * <h2>Backends</h2>
 * <ul>
 *   <li><b>SQLite</b> uses the driver bundled with Paper. The pool holds a single connection, because
 *   SQLite allows one writer at a time and every LiveTowns write already runs one after another; WAL
 *   journaling keeps the file consistent if the server crashes mid-write.</li>
 *   <li><b>MySQL and MariaDB</b> both use the shaded MariaDB Connector/J, which speaks the MySQL
 *   protocol, so server admins do not need a separate driver.</li>
 * </ul>
 *
 * <p>Opening a database never runs on a region thread: the plugin opens it once while enabling and
 * all later queries go through {@link VillageRepository}, which runs them off the main threads.</p>
 */
public final class Database implements AutoCloseable {

    private final HikariDataSource dataSource;
    private final SqlDialect dialect;
    private final Schema schema;
    private final String description;

    private Database(HikariDataSource dataSource, SqlDialect dialect, Schema schema, String description) {
        this.dataSource = dataSource;
        this.dialect = dialect;
        this.schema = schema;
        this.description = description;
    }

    /**
     * Opens the pool and checks that a connection can be made.
     *
     * @param settings   database settings
     * @param dataFolder plugin data folder; relative SQLite paths resolve against it
     * @return the open database
     * @throws StorageException if the driver is missing, the file cannot be created or the server
     *                          cannot be reached
     */
    public static @NotNull Database open(@NotNull PluginSettings.Database settings, @NotNull Path dataFolder) {
        Objects.requireNonNull(settings, "settings");
        Objects.requireNonNull(dataFolder, "dataFolder");
        HikariConfig config = new HikariConfig();
        config.setPoolName("LiveTowns-DB");
        config.setConnectionTimeout(settings.pool().connectionTimeoutMs());
        config.setIdleTimeout(settings.pool().idleTimeoutMs());
        config.setMaxLifetime(settings.pool().maxLifetimeMs());
        // Fail fast with a clear message instead of starting with a pool that cannot connect.
        config.setInitializationFailTimeout(settings.pool().connectionTimeoutMs());

        SqlDialect dialect;
        String description;
        if (settings.type() == PluginSettings.DatabaseType.SQLITE) {
            dialect = SqlDialect.SQLITE;
            Path file = dataFolder.resolve(settings.sqliteFile()).toAbsolutePath().normalize();
            try {
                Path parent = file.getParent();
                if (parent != null) {
                    Files.createDirectories(parent);
                }
            } catch (IOException exception) {
                throw new StorageException("Cannot create the folder for the SQLite file " + file, exception);
            }
            config.setDriverClassName(requireDriver("org.sqlite.JDBC",
                    "the SQLite driver is missing; it ships with Paper, so use database.type MYSQL on other servers"));
            config.setJdbcUrl("jdbc:sqlite:" + file);
            config.setMaximumPoolSize(1);
            config.setMinimumIdle(1);
            // Read by sqlite-jdbc as pragmas on every new connection.
            config.addDataSourceProperty("journal_mode", "WAL");
            config.addDataSourceProperty("synchronous", "NORMAL");
            config.addDataSourceProperty("busy_timeout", String.valueOf(settings.pool().connectionTimeoutMs()));
            description = "SQLite (" + file + ')';
        } else {
            dialect = SqlDialect.MYSQL;
            config.setDriverClassName(requireDriver(org.mariadb.jdbc.Driver.class.getName(),
                    "the bundled MariaDB driver is missing from the plugin jar"));
            config.setJdbcUrl("jdbc:mariadb://" + settings.host() + ':' + settings.port() + '/' + settings.databaseName());
            config.setUsername(settings.username());
            config.setPassword(settings.password());
            config.setMaximumPoolSize(settings.pool().maximumPoolSize());
            config.setMinimumIdle(settings.pool().minimumIdle());
            if (settings.useSsl()) {
                // Encrypt the connection. The certificate is not checked, which matches how most
                // hosting panels issue self-signed MySQL certificates.
                config.addDataSourceProperty("sslMode", "trust");
            } else {
                config.addDataSourceProperty("sslMode", "disable");
                // MySQL 8's default caching_sha2_password needs the server's RSA key on a
                // connection without TLS.
                config.addDataSourceProperty("allowPublicKeyRetrieval", "true");
            }
            config.addDataSourceProperty("connectTimeout", String.valueOf(settings.pool().connectionTimeoutMs()));
            description = settings.type() + " (" + settings.host() + ':' + settings.port() + '/'
                    + settings.databaseName() + ')';
        }

        HikariDataSource dataSource;
        try {
            dataSource = new HikariDataSource(config);
        } catch (RuntimeException exception) {
            throw new StorageException("Cannot connect to " + description + ": " + rootMessage(exception), exception);
        }
        return new Database(dataSource, dialect, new Schema(settings.tablePrefix()), description);
    }

    /**
     * Borrows a connection from the pool. Close it to return it.
     *
     * @return a connection in auto-commit mode
     * @throws SQLException if none is available within the configured timeout
     */
    public @NotNull Connection connection() throws SQLException {
        return dataSource.getConnection();
    }

    /** @return the SQL dialect */
    public @NotNull SqlDialect dialect() {
        return dialect;
    }

    /** @return table names and layouts */
    public @NotNull Schema schema() {
        return schema;
    }

    /** @return the backend and where it lives, without credentials */
    public @NotNull String description() {
        return description;
    }

    /** @return {@code true} once {@link #close()} has run */
    public boolean isClosed() {
        return dataSource.isClosed();
    }

    /**
     * Closes every pooled connection.
     */
    @Override
    public void close() {
        dataSource.close();
    }

    private static String requireDriver(String className, String problem) {
        try {
            Class.forName(className, false, Database.class.getClassLoader());
            return className;
        } catch (ClassNotFoundException exception) {
            throw new StorageException("Cannot open the database: " + problem, exception);
        }
    }

    private static String rootMessage(Throwable throwable) {
        Throwable root = throwable;
        while (root.getCause() != null && root.getCause() != root) {
            root = root.getCause();
        }
        return root.getMessage() == null ? root.getClass().getSimpleName() : root.getMessage();
    }
}

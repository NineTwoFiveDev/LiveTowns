package dev.ninetwofive.livetowns.storage;

import dev.ninetwofive.livetowns.domain.BlockPos;
import dev.ninetwofive.livetowns.domain.BuildRotation;
import dev.ninetwofive.livetowns.domain.VillageBounds;
import dev.ninetwofive.livetowns.domain.village.ConstructionState;
import dev.ninetwofive.livetowns.domain.village.PlacedBuilding;
import dev.ninetwofive.livetowns.domain.village.Village;
import dev.ninetwofive.livetowns.domain.village.VillagerProfile;
import dev.ninetwofive.livetowns.scheduler.TaskScheduler;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Types;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.function.Predicate;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

/**
 * {@link VillageRepository} over JDBC, for SQLite and MySQL/MariaDB.
 *
 * <h2>How data is written</h2>
 * <p>Each village is written in its own transaction: its rows in every table are deleted and
 * inserted again from a fresh {@link VillageSnapshot}. That needs only portable SQL (no
 * dialect-specific upserts), never leaves half a village behind, and keeps one bad village from
 * blocking the rest. Child rows are sent as JDBC batches.</p>
 *
 * <h2>How data is read</h2>
 * <p>Loading runs one query per table for all villages together and groups the rows in memory,
 * so startup cost does not grow with the number of round trips.</p>
 *
 * <p>All work runs through a {@link SerialLane}: one operation at a time, in submission order.</p>
 */
public final class SqlVillageRepository implements VillageRepository {

    private final Database database;
    private final Schema schema;
    private final SerialLane lane;
    private final Clock clock;

    /**
     * @param database  open, migrated database; closed by {@link #shutdown(Collection)}
     * @param scheduler supplies the background threads
     * @param clock     time source for the {@code saved_at} column
     */
    public SqlVillageRepository(@NotNull Database database, @NotNull TaskScheduler scheduler, @NotNull Clock clock) {
        this(database, backgroundOf(scheduler), clock);
    }

    private static Predicate<Runnable> backgroundOf(TaskScheduler scheduler) {
        Objects.requireNonNull(scheduler, "scheduler");
        return task -> !scheduler.runAsync(task).isCancelled();
    }

    /**
     * @param database   open, migrated database
     * @param background starts a runnable on a background thread, {@code false} if rejected
     * @param clock      time source for the {@code saved_at} column
     */
    SqlVillageRepository(@NotNull Database database, @NotNull Predicate<Runnable> background, @NotNull Clock clock) {
        this.database = Objects.requireNonNull(database, "database");
        this.schema = database.schema();
        this.lane = new SerialLane(background);
        this.clock = Objects.requireNonNull(clock, "clock");
    }

    @Override
    public @NotNull CompletableFuture<LoadResult> loadAll() {
        return lane.submit(this::loadAllNow);
    }

    @Override
    public @NotNull CompletableFuture<SaveResult> saveDirty(@NotNull Collection<Village> villages) {
        List<Village> copy = List.copyOf(villages);
        return lane.submit(() -> saveNow(copy, true));
    }

    @Override
    public @NotNull CompletableFuture<SaveResult> save(@NotNull Village village) {
        List<Village> copy = List.of(Objects.requireNonNull(village, "village"));
        return lane.submit(() -> saveNow(copy, false));
    }

    @Override
    public @NotNull CompletableFuture<Boolean> delete(@NotNull UUID villageId) {
        Objects.requireNonNull(villageId, "villageId");
        return lane.submit(() -> deleteNow(villageId));
    }

    @Override
    public @NotNull SaveResult shutdown(@NotNull Collection<Village> villages) {
        List<Village> copy = List.copyOf(villages);
        lane.closeAndDrain();
        try {
            return database.isClosed() ? SaveResult.NONE : saveNow(copy, true);
        } finally {
            database.close();
        }
    }

    // ------------------------------------------------------------------ loading

    /**
     * Reads every village on the calling thread.
     *
     * @return villages and problems
     * @throws StorageException if a query fails
     */
    @NotNull LoadResult loadAllNow() {
        List<String> problems = new ArrayList<>();
        try (Connection connection = database.connection()) {
            Map<UUID, VillageRow> rows = readVillages(connection, problems);
            readResources(connection, rows);
            readBuildings(connection, rows, problems);
            readConstruction(connection, rows, problems);
            readVillagers(connection, rows);
            readStock(connection, rows);
            readReputation(connection, rows, problems);
            readRoleCarry(connection, rows);

            List<VillageSnapshot> villages = new ArrayList<>(rows.size());
            for (VillageRow row : rows.values()) {
                try {
                    villages.add(row.toSnapshot());
                } catch (RuntimeException exception) {
                    problems.add("Village " + row.id + " ('" + row.name + "') was skipped: " + exception.getMessage());
                }
            }
            return new LoadResult(villages, problems);
        } catch (SQLException exception) {
            throw new StorageException("Could not read villages: " + exception.getMessage(), exception);
        }
    }

    private Map<UUID, VillageRow> readVillages(Connection connection, List<String> problems) throws SQLException {
        Map<UUID, VillageRow> rows = new LinkedHashMap<>();
        String sql = "SELECT id, name, culture, world, center_x, center_y, center_z, radius, founded_at, "
                + "last_simulated, ledger_capacity, carry_construction, carry_growth, carry_restock, construction_paused FROM " + schema.villages()
                + " ORDER BY founded_at, id";
        try (PreparedStatement select = connection.prepareStatement(sql); ResultSet rs = select.executeQuery()) {
            while (rs.next()) {
                String rawId = rs.getString("id");
                try {
                    VillageRow row = new VillageRow();
                    row.id = UUID.fromString(rawId);
                    row.name = rs.getString("name");
                    row.cultureId = rs.getString("culture");
                    row.bounds = new VillageBounds(UUID.fromString(rs.getString("world")),
                            new BlockPos(rs.getInt("center_x"), rs.getInt("center_y"), rs.getInt("center_z")),
                            rs.getInt("radius"));
                    row.foundedAt = Instant.ofEpochMilli(rs.getLong("founded_at"));
                    row.lastSimulated = Instant.ofEpochMilli(rs.getLong("last_simulated"));
                    row.ledgerCapacity = rs.getLong("ledger_capacity");
                    row.carryConstruction = rs.getLong("carry_construction");
                    row.carryGrowth = rs.getLong("carry_growth");
                    row.carryRestock = rs.getLong("carry_restock");
                    row.constructionPaused = rs.getInt("construction_paused") != 0;
                    rows.put(row.id, row);
                } catch (RuntimeException exception) {
                    problems.add("Village row '" + rawId + "' was skipped: " + exception.getMessage());
                }
            }
        }
        return rows;
    }

    private void readResources(Connection connection, Map<UUID, VillageRow> rows) throws SQLException {
        forEachChild(connection, "SELECT village_id, material, amount FROM " + schema.resources(), rows,
                (row, rs) -> row.resources.put(rs.getString("material"), rs.getLong("amount")), null);
    }

    private void readBuildings(Connection connection, Map<UUID, VillageRow> rows, List<String> problems)
            throws SQLException {
        forEachChild(connection, "SELECT id, village_id, blueprint, x, y, z, rotation, completed_at FROM "
                        + schema.buildings() + " ORDER BY village_id, position", rows,
                (row, rs) -> row.buildings.add(new PlacedBuilding(UUID.fromString(rs.getString("id")),
                        rs.getString("blueprint"), new BlockPos(rs.getInt("x"), rs.getInt("y"), rs.getInt("z")),
                        BuildRotation.valueOf(rs.getString("rotation")),
                        Instant.ofEpochMilli(rs.getLong("completed_at")))),
                problems);
    }

    private void readConstruction(Connection connection, Map<UUID, VillageRow> rows, List<String> problems)
            throws SQLException {
        forEachChild(connection, "SELECT id, village_id, blueprint, x, y, z, rotation, total_blocks, created_at, "
                        + "replaces, state, simulated, placed, resources_paid FROM " + schema.construction()
                        + " ORDER BY village_id, position", rows,
                (row, rs) -> row.construction.add(new VillageSnapshot.TaskRow(UUID.fromString(rs.getString("id")),
                        rs.getString("blueprint"), new BlockPos(rs.getInt("x"), rs.getInt("y"), rs.getInt("z")),
                        BuildRotation.valueOf(rs.getString("rotation")), rs.getInt("total_blocks"),
                        Instant.ofEpochMilli(rs.getLong("created_at")), uuidOrNull(rs.getString("replaces")),
                        ConstructionState.valueOf(rs.getString("state")), rs.getInt("simulated"), rs.getInt("placed"),
                        rs.getInt("resources_paid") != 0)),
                problems);
    }

    private void readVillagers(Connection connection, Map<UUID, VillageRow> rows) throws SQLException {
        forEachChild(connection, "SELECT id, village_id, name, role, home, work FROM " + schema.villagers()
                        + " ORDER BY village_id, position", rows,
                (row, rs) -> row.villagers.add(new VillagerProfile(UUID.fromString(rs.getString("id")),
                        rs.getString("name"), rs.getString("role"), uuidOrNull(rs.getString("home")),
                        uuidOrNull(rs.getString("work")))),
                null);
    }

    private void readStock(Connection connection, Map<UUID, VillageRow> rows) throws SQLException {
        forEachChild(connection, "SELECT village_id, offer, stock FROM " + schema.stock(), rows,
                (row, rs) -> row.stock.put(rs.getString("offer"), rs.getInt("stock")), null);
    }

    private void readReputation(Connection connection, Map<UUID, VillageRow> rows, List<String> problems)
            throws SQLException {
        forEachChild(connection, "SELECT village_id, player, value, last_interaction, last_decay FROM "
                        + schema.reputation(), rows,
                (row, rs) -> row.reputations.add(new VillageSnapshot.ReputationRow(
                        UUID.fromString(rs.getString("player")), rs.getInt("value"),
                        Instant.ofEpochMilli(rs.getLong("last_interaction")),
                        Instant.ofEpochMilli(rs.getLong("last_decay")))),
                problems);
    }

    private void readRoleCarry(Connection connection, Map<UUID, VillageRow> rows) throws SQLException {
        forEachChild(connection, "SELECT village_id, role, millis FROM " + schema.roleCarry(), rows,
                (row, rs) -> row.roleCarry.put(rs.getString("role"), rs.getLong("millis")), null);
    }

    @FunctionalInterface
    private interface RowReader {
        void read(VillageRow row, ResultSet rs) throws SQLException;
    }

    /**
     * Runs a child-table query and hands each row to its village. Rows of unknown villages (left
     * over from a village row that failed to load) are ignored. With {@code problems}, a row that
     * fails to parse is reported and skipped; without, the failure skips the whole village.
     */
    private static void forEachChild(Connection connection, String sql, Map<UUID, VillageRow> rows, RowReader reader,
                                     @Nullable List<String> problems) throws SQLException {
        try (PreparedStatement select = connection.prepareStatement(sql); ResultSet rs = select.executeQuery()) {
            while (rs.next()) {
                VillageRow row = rows.get(uuidOrNull(rs.getString("village_id")));
                if (row == null || row.broken != null) {
                    continue;
                }
                try {
                    reader.read(row, rs);
                } catch (RuntimeException exception) {
                    if (problems != null) {
                        problems.add("Village '" + row.name + "': skipped a bad row in " + tableOf(sql) + ": "
                                + exception.getMessage());
                    } else {
                        row.broken = exception.getMessage();
                    }
                }
            }
        }
    }

    private static String tableOf(String sql) {
        int from = sql.indexOf(" FROM ") + 6;
        int end = sql.indexOf(' ', from);
        return end < 0 ? sql.substring(from) : sql.substring(from, end);
    }

    private static @Nullable UUID uuidOrNull(@Nullable String text) {
        if (text == null || text.isBlank()) {
            return null;
        }
        try {
            return UUID.fromString(text.trim());
        } catch (IllegalArgumentException exception) {
            return null;
        }
    }

    /** Mutable accumulator for one village while its rows are read. */
    private static final class VillageRow {
        UUID id;
        String name;
        String cultureId;
        VillageBounds bounds;
        Instant foundedAt;
        Instant lastSimulated;
        long ledgerCapacity;
        long carryConstruction;
        long carryGrowth;
        long carryRestock;
        boolean constructionPaused;
        final Map<String, Long> resources = new LinkedHashMap<>();
        final List<PlacedBuilding> buildings = new ArrayList<>();
        final List<VillageSnapshot.TaskRow> construction = new ArrayList<>();
        final List<VillagerProfile> villagers = new ArrayList<>();
        final Map<String, Integer> stock = new HashMap<>();
        final List<VillageSnapshot.ReputationRow> reputations = new ArrayList<>();
        final Map<String, Long> roleCarry = new HashMap<>();
        String broken;

        VillageSnapshot toSnapshot() {
            if (broken != null) {
                throw new IllegalStateException(broken);
            }
            return new VillageSnapshot(id, name, cultureId, bounds, foundedAt, lastSimulated, ledgerCapacity,
                    resources, buildings, construction, villagers, stock, reputations, roleCarry, carryConstruction,
                    carryGrowth, carryRestock, constructionPaused);
        }
    }

    // ------------------------------------------------------------------ saving

    /**
     * Saves on the calling thread.
     *
     * @param villages  villages to consider
     * @param onlyDirty skip villages without unsaved changes
     * @return what was written
     * @throws StorageException if no connection can be obtained
     */
    @NotNull SaveResult saveNow(@NotNull List<Village> villages, boolean onlyDirty) {
        long start = System.nanoTime();
        if (onlyDirty && villages.stream().noneMatch(Village::isDirty)) {
            return SaveResult.NONE;
        }
        int saved = 0;
        List<String> errors = new ArrayList<>();
        try (Connection connection = database.connection()) {
            connection.setAutoCommit(false);
            try {
                for (Village village : villages) {
                    // Clear first, then snapshot: a change made after the snapshot marks it dirty again.
                    boolean wasDirty = village.clearDirty();
                    if (onlyDirty && !wasDirty) {
                        continue;
                    }
                    try {
                        writeVillage(connection, VillageSnapshot.capture(village));
                        connection.commit();
                        saved++;
                    } catch (SQLException | RuntimeException exception) {
                        village.markDirty();
                        rollbackQuietly(connection);
                        errors.add("'" + village.name() + "': " + exception.getMessage());
                    }
                }
            } finally {
                connection.setAutoCommit(true);
            }
        } catch (SQLException exception) {
            villages.forEach(Village::markDirty);
            throw new StorageException("Could not save villages: " + exception.getMessage(), exception);
        }
        return new SaveResult(saved, errors.size(), (System.nanoTime() - start) / 1_000_000L, errors);
    }

    private void writeVillage(Connection connection, VillageSnapshot snapshot) throws SQLException {
        String id = snapshot.id().toString();
        deleteRows(connection, id);
        try (PreparedStatement insert = connection.prepareStatement("INSERT INTO " + schema.villages()
                + " (id, name, culture, world, center_x, center_y, center_z, radius, founded_at, last_simulated, "
                + "ledger_capacity, carry_construction, carry_growth, saved_at, carry_restock, construction_paused) "
                + "VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)")) {
            VillageBounds bounds = snapshot.bounds();
            insert.setString(1, id);
            insert.setString(2, snapshot.name());
            insert.setString(3, snapshot.cultureId());
            insert.setString(4, bounds.worldId().toString());
            insert.setInt(5, bounds.center().x());
            insert.setInt(6, bounds.center().y());
            insert.setInt(7, bounds.center().z());
            insert.setInt(8, bounds.radius());
            insert.setLong(9, snapshot.foundedAt().toEpochMilli());
            insert.setLong(10, snapshot.lastSimulated().toEpochMilli());
            insert.setLong(11, snapshot.ledgerCapacity());
            insert.setLong(12, snapshot.carryConstruction());
            insert.setLong(13, snapshot.carryGrowth());
            insert.setLong(14, clock.millis());
            insert.setLong(15, snapshot.carryRestock());
            insert.setInt(16, snapshot.constructionPaused() ? 1 : 0);
            insert.executeUpdate();
        }

        if (!snapshot.resources().isEmpty()) {
            try (PreparedStatement insert = connection.prepareStatement(
                    "INSERT INTO " + schema.resources() + " (village_id, material, amount) VALUES (?, ?, ?)")) {
                for (Map.Entry<String, Long> entry : snapshot.resources().entrySet()) {
                    insert.setString(1, id);
                    insert.setString(2, entry.getKey());
                    insert.setLong(3, entry.getValue());
                    insert.addBatch();
                }
                insert.executeBatch();
            }
        }

        if (!snapshot.buildings().isEmpty()) {
            try (PreparedStatement insert = connection.prepareStatement("INSERT INTO " + schema.buildings()
                    + " (id, village_id, position, blueprint, x, y, z, rotation, completed_at) "
                    + "VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)")) {
                int position = 0;
                for (PlacedBuilding building : snapshot.buildings()) {
                    insert.setString(1, building.id().toString());
                    insert.setString(2, id);
                    insert.setInt(3, position++);
                    insert.setString(4, building.blueprintId());
                    insert.setInt(5, building.origin().x());
                    insert.setInt(6, building.origin().y());
                    insert.setInt(7, building.origin().z());
                    insert.setString(8, building.rotation().name());
                    insert.setLong(9, building.completedAt().toEpochMilli());
                    insert.addBatch();
                }
                insert.executeBatch();
            }
        }

        if (!snapshot.construction().isEmpty()) {
            try (PreparedStatement insert = connection.prepareStatement("INSERT INTO " + schema.construction()
                    + " (id, village_id, position, blueprint, x, y, z, rotation, total_blocks, created_at, replaces, "
                    + "state, simulated, placed, resources_paid) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)")) {
                int position = 0;
                for (VillageSnapshot.TaskRow task : snapshot.construction()) {
                    insert.setString(1, task.id().toString());
                    insert.setString(2, id);
                    insert.setInt(3, position++);
                    insert.setString(4, task.blueprintId());
                    insert.setInt(5, task.origin().x());
                    insert.setInt(6, task.origin().y());
                    insert.setInt(7, task.origin().z());
                    insert.setString(8, task.rotation().name());
                    insert.setInt(9, task.totalBlocks());
                    insert.setLong(10, task.createdAt().toEpochMilli());
                    setUuid(insert, 11, task.replacesBuilding());
                    insert.setString(12, task.state().name());
                    insert.setInt(13, task.simulatedProgress());
                    insert.setInt(14, task.placedProgress());
                    insert.setInt(15, task.resourcesPaid() ? 1 : 0);
                    insert.addBatch();
                }
                insert.executeBatch();
            }
        }

        if (!snapshot.villagers().isEmpty()) {
            try (PreparedStatement insert = connection.prepareStatement("INSERT INTO " + schema.villagers()
                    + " (id, village_id, position, name, role, home, work) VALUES (?, ?, ?, ?, ?, ?, ?)")) {
                int position = 0;
                for (VillagerProfile villager : snapshot.villagers()) {
                    insert.setString(1, villager.id().toString());
                    insert.setString(2, id);
                    insert.setInt(3, position++);
                    insert.setString(4, villager.name());
                    insert.setString(5, villager.roleId());
                    setUuid(insert, 6, villager.homeBuilding());
                    setUuid(insert, 7, villager.workBuilding());
                    insert.addBatch();
                }
                insert.executeBatch();
            }
        }

        if (!snapshot.stock().isEmpty()) {
            try (PreparedStatement insert = connection.prepareStatement(
                    "INSERT INTO " + schema.stock() + " (village_id, offer, stock) VALUES (?, ?, ?)")) {
                for (Map.Entry<String, Integer> entry : snapshot.stock().entrySet()) {
                    insert.setString(1, id);
                    insert.setString(2, entry.getKey());
                    insert.setInt(3, entry.getValue());
                    insert.addBatch();
                }
                insert.executeBatch();
            }
        }

        if (!snapshot.reputations().isEmpty()) {
            try (PreparedStatement insert = connection.prepareStatement("INSERT INTO " + schema.reputation()
                    + " (village_id, player, value, last_interaction, last_decay) VALUES (?, ?, ?, ?, ?)")) {
                for (VillageSnapshot.ReputationRow row : snapshot.reputations()) {
                    insert.setString(1, id);
                    insert.setString(2, row.playerId().toString());
                    insert.setInt(3, row.value());
                    insert.setLong(4, row.lastInteraction().toEpochMilli());
                    insert.setLong(5, row.lastDecay().toEpochMilli());
                    insert.addBatch();
                }
                insert.executeBatch();
            }
        }

        if (!snapshot.roleCarry().isEmpty()) {
            try (PreparedStatement insert = connection.prepareStatement(
                    "INSERT INTO " + schema.roleCarry() + " (village_id, role, millis) VALUES (?, ?, ?)")) {
                for (Map.Entry<String, Long> entry : snapshot.roleCarry().entrySet()) {
                    insert.setString(1, id);
                    insert.setString(2, entry.getKey());
                    insert.setLong(3, entry.getValue());
                    insert.addBatch();
                }
                insert.executeBatch();
            }
        }
    }

    // ------------------------------------------------------------------ deleting

    /**
     * Deletes on the calling thread.
     *
     * @param villageId village
     * @return {@code true} if the village row existed
     * @throws StorageException if the delete fails
     */
    boolean deleteNow(@NotNull UUID villageId) {
        try (Connection connection = database.connection()) {
            connection.setAutoCommit(false);
            try {
                boolean existed = deleteRows(connection, villageId.toString());
                connection.commit();
                return existed;
            } catch (SQLException | RuntimeException exception) {
                rollbackQuietly(connection);
                throw exception;
            } finally {
                connection.setAutoCommit(true);
            }
        } catch (SQLException exception) {
            throw new StorageException("Could not delete village " + villageId + ": " + exception.getMessage(), exception);
        }
    }

    private boolean deleteRows(Connection connection, String villageId) throws SQLException {
        for (String table : schema.childTables()) {
            try (PreparedStatement delete = connection.prepareStatement("DELETE FROM " + table + " WHERE village_id = ?")) {
                delete.setString(1, villageId);
                delete.executeUpdate();
            }
        }
        try (PreparedStatement delete = connection.prepareStatement("DELETE FROM " + schema.villages() + " WHERE id = ?")) {
            delete.setString(1, villageId);
            return delete.executeUpdate() > 0;
        }
    }

    private static void setUuid(PreparedStatement statement, int index, @Nullable UUID value) throws SQLException {
        if (value == null) {
            statement.setNull(index, Types.CHAR);
        } else {
            statement.setString(index, value.toString());
        }
    }

    private static void rollbackQuietly(Connection connection) {
        try {
            connection.rollback();
        } catch (SQLException ignored) {
            // The connection is broken; Hikari discards it when it is returned.
        }
    }
}

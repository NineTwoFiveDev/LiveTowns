package dev.ninetwofive.livetowns.storage;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.regex.Pattern;
import org.jetbrains.annotations.NotNull;

/**
 * Table names and layouts. Every table name starts with the configured prefix so several servers
 * can share one MySQL database.
 *
 * <p>Ids are stored as 36-character UUID strings, times as epoch milliseconds and booleans as
 * {@code 0}/{@code 1}, so the data reads the same in any SQL client and moves between SQLite and
 * MySQL unchanged.</p>
 */
public final class Schema {

    private static final Pattern PREFIX = Pattern.compile("[A-Za-z0-9_]{0,32}");

    /** Column types; identical SQL on both dialects. */
    public enum ColumnType {
        /** A UUID string. */
        UUID("CHAR(36)"),
        /** An identifier such as a material, blueprint, role or state name. */
        KEY("VARCHAR(64)"),
        /** Player-visible text such as a village or villager name. */
        NAME("VARCHAR(64)"),
        /** 32-bit integer. */
        INT("INT"),
        /** 64-bit integer, used for amounts and epoch milliseconds. */
        BIGINT("BIGINT"),
        /** Boolean as {@code 0}/{@code 1}. */
        BOOL("SMALLINT");

        private final String sql;

        ColumnType(String sql) {
            this.sql = sql;
        }

        /** @return the column type in SQL */
        public @NotNull String sql() {
            return sql;
        }
    }

    /**
     * @param name     column name
     * @param type     column type
     * @param nullable whether {@code NULL} is allowed
     */
    public record Column(@NotNull String name, @NotNull ColumnType type, boolean nullable) {
    }

    /**
     * @param name       full table name, prefix included
     * @param columns    columns in order
     * @param primaryKey primary key columns
     * @param indexes    secondary indexes by short name
     */
    public record Table(@NotNull String name, @NotNull List<Column> columns, @NotNull List<String> primaryKey,
                        @NotNull Map<String, List<String>> indexes) {
    }

    private final String prefix;

    /**
     * @param prefix table name prefix: letters, digits and {@code _} only, at most 32 characters
     * @throws IllegalArgumentException if the prefix is not safe to put into SQL
     */
    public Schema(@NotNull String prefix) {
        Objects.requireNonNull(prefix, "prefix");
        if (!PREFIX.matcher(prefix).matches()) {
            throw new IllegalArgumentException("Unsafe table prefix: '" + prefix + "'");
        }
        this.prefix = prefix;
    }

    /** @return key/value table holding the schema version */
    public @NotNull String meta() {
        return prefix + "meta";
    }

    /** @return one row per village */
    public @NotNull String villages() {
        return prefix + "villages";
    }

    /** @return stored resources per village */
    public @NotNull String resources() {
        return prefix + "village_resources";
    }

    /** @return completed buildings */
    public @NotNull String buildings() {
        return prefix + "village_buildings";
    }

    /** @return construction queue */
    public @NotNull String construction() {
        return prefix + "village_construction";
    }

    /** @return villagers */
    public @NotNull String villagers() {
        return prefix + "village_villagers";
    }

    /** @return market stock per trade offer */
    public @NotNull String stock() {
        return prefix + "village_stock";
    }

    /** @return player reputation per village */
    public @NotNull String reputation() {
        return prefix + "village_reputation";
    }

    /** @return partial work-cycle progress per role */
    public @NotNull String roleCarry() {
        return prefix + "village_role_carry";
    }

    /**
     * @return every table holding per-village child rows (all have a {@code village_id} column)
     */
    public @NotNull List<String> childTables() {
        return List.of(resources(), buildings(), construction(), villagers(), stock(), reputation(), roleCarry());
    }

    /** @return the meta table layout */
    public @NotNull Table metaTable() {
        return new Table(meta(), List.of(col("meta_key", ColumnType.KEY), col("meta_value", ColumnType.NAME)),
                List.of("meta_key"), Map.of());
    }

    /**
     * @return the version 1 data tables
     */
    public @NotNull List<Table> version1Tables() {
        return List.of(
                new Table(villages(), List.of(
                        col("id", ColumnType.UUID), col("name", ColumnType.NAME), col("culture", ColumnType.KEY),
                        col("world", ColumnType.UUID), col("center_x", ColumnType.INT),
                        col("center_y", ColumnType.INT), col("center_z", ColumnType.INT),
                        col("radius", ColumnType.INT), col("founded_at", ColumnType.BIGINT),
                        col("last_simulated", ColumnType.BIGINT), col("ledger_capacity", ColumnType.BIGINT),
                        col("carry_construction", ColumnType.BIGINT), col("carry_growth", ColumnType.BIGINT),
                        col("saved_at", ColumnType.BIGINT)),
                        List.of("id"), indexes("world", List.of("world"))),
                new Table(resources(), List.of(
                        col("village_id", ColumnType.UUID), col("material", ColumnType.KEY),
                        col("amount", ColumnType.BIGINT)),
                        List.of("village_id", "material"), Map.of()),
                new Table(buildings(), List.of(
                        col("id", ColumnType.UUID), col("village_id", ColumnType.UUID), col("position", ColumnType.INT),
                        col("blueprint", ColumnType.KEY), col("x", ColumnType.INT), col("y", ColumnType.INT),
                        col("z", ColumnType.INT), col("rotation", ColumnType.KEY),
                        col("completed_at", ColumnType.BIGINT)),
                        List.of("id"), indexes("village", List.of("village_id"))),
                new Table(construction(), List.of(
                        col("id", ColumnType.UUID), col("village_id", ColumnType.UUID), col("position", ColumnType.INT),
                        col("blueprint", ColumnType.KEY), col("x", ColumnType.INT), col("y", ColumnType.INT),
                        col("z", ColumnType.INT), col("rotation", ColumnType.KEY),
                        col("total_blocks", ColumnType.INT), col("created_at", ColumnType.BIGINT),
                        new Column("replaces", ColumnType.UUID, true), col("state", ColumnType.KEY),
                        col("simulated", ColumnType.INT), col("placed", ColumnType.INT),
                        col("resources_paid", ColumnType.BOOL)),
                        List.of("id"), indexes("village", List.of("village_id"))),
                new Table(villagers(), List.of(
                        col("id", ColumnType.UUID), col("village_id", ColumnType.UUID), col("position", ColumnType.INT),
                        col("name", ColumnType.NAME), col("role", ColumnType.KEY),
                        new Column("home", ColumnType.UUID, true), new Column("work", ColumnType.UUID, true)),
                        List.of("id"), indexes("village", List.of("village_id"))),
                new Table(stock(), List.of(
                        col("village_id", ColumnType.UUID), col("offer", ColumnType.KEY), col("stock", ColumnType.INT)),
                        List.of("village_id", "offer"), Map.of()),
                new Table(reputation(), List.of(
                        col("village_id", ColumnType.UUID), col("player", ColumnType.UUID),
                        col("value", ColumnType.INT), col("last_interaction", ColumnType.BIGINT),
                        col("last_decay", ColumnType.BIGINT)),
                        List.of("village_id", "player"), indexes("player", List.of("player"))),
                new Table(roleCarry(), List.of(
                        col("village_id", ColumnType.UUID), col("role", ColumnType.KEY),
                        col("millis", ColumnType.BIGINT)),
                        List.of("village_id", "role"), Map.of()));
    }

    private static Column col(String name, ColumnType type) {
        return new Column(name, type, false);
    }

    private static Map<String, List<String>> indexes(String name, List<String> columns) {
        Map<String, List<String>> result = new LinkedHashMap<>();
        result.put(name, columns);
        return result;
    }
}

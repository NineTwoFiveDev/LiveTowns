package dev.ninetwofive.livetowns.storage;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.jetbrains.annotations.NotNull;

/**
 * The SQL differences between the supported backends. The plugin writes portable SQL everywhere
 * else (plain {@code INSERT}, {@code DELETE} and {@code SELECT}); only table creation differs.
 */
public enum SqlDialect {

    /** SQLite 3: indexes are separate statements, no table options. */
    SQLITE(false, ""),

    /**
     * MySQL 8+ and MariaDB 10.5+: InnoDB tables, {@code utf8mb4} with a binary collation so names keep
     * every character and ids compare exactly, indexes declared inside the table.
     */
    MYSQL(true, " ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_bin");

    private final boolean inlineIndexes;
    private final String tableOptions;

    SqlDialect(boolean inlineIndexes, String tableOptions) {
        this.inlineIndexes = inlineIndexes;
        this.tableOptions = tableOptions;
    }

    /**
     * Renders {@code CREATE TABLE IF NOT EXISTS} (plus, on SQLite, {@code CREATE INDEX IF NOT EXISTS})
     * for a table. Every statement is idempotent, so a half-applied migration can simply be re-run;
     * this matters on MySQL, where DDL commits implicitly and cannot be rolled back.
     *
     * @param table the table
     * @return statements to execute in order
     */
    public @NotNull List<String> createTable(@NotNull Schema.Table table) {
        StringBuilder sql = new StringBuilder("CREATE TABLE IF NOT EXISTS ").append(table.name()).append(" (");
        boolean first = true;
        for (Schema.Column column : table.columns()) {
            if (!first) {
                sql.append(", ");
            }
            first = false;
            sql.append(column.name()).append(' ').append(column.type().sql())
                    .append(column.nullable() ? " NULL" : " NOT NULL");
        }
        sql.append(", PRIMARY KEY (").append(String.join(", ", table.primaryKey())).append(')');
        if (inlineIndexes) {
            for (Map.Entry<String, List<String>> index : table.indexes().entrySet()) {
                sql.append(", KEY ").append(table.name()).append('_').append(index.getKey())
                        .append(" (").append(String.join(", ", index.getValue())).append(')');
            }
        }
        sql.append(')').append(tableOptions);

        List<String> statements = new ArrayList<>();
        statements.add(sql.toString());
        if (!inlineIndexes) {
            for (Map.Entry<String, List<String>> index : table.indexes().entrySet()) {
                statements.add("CREATE INDEX IF NOT EXISTS " + table.name() + '_' + index.getKey() + " ON "
                        + table.name() + " (" + String.join(", ", index.getValue()) + ')');
            }
        }
        return statements;
    }
}

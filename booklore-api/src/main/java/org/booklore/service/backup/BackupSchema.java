package org.booklore.service.backup;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/** Reads the structure of the connected database, so a backup follows whatever tables the running version has. */
final class BackupSchema {

    private BackupSchema() {
    }

    record Column(String name, String dataType, boolean generated) {
    }

    record ForeignKey(String table, String name, List<String> columns, String parentTable, List<String> parentColumns) {
    }

    private static final Set<String> TEXT_TYPES = Set.of(
            "varchar", "char", "text", "tinytext", "mediumtext", "longtext", "enum", "set", "json");

    private static final Set<String> CONVERTED_TYPES = Set.of(
            "tinyint", "smallint", "mediumint", "int", "integer", "bigint", "decimal", "numeric",
            "float", "double", "real", "bool", "boolean", "date", "datetime", "timestamp", "time", "year");

    static String quote(String identifier) {
        return '`' + identifier.replace("`", "``") + '`';
    }

    /** Text columns are read as they are; every other type is turned into text by the database itself. */
    static boolean isText(String dataType) {
        return TEXT_TYPES.contains(dataType.toLowerCase(Locale.ROOT));
    }

    static boolean isSupported(String dataType) {
        String type = dataType.toLowerCase(Locale.ROOT);
        return TEXT_TYPES.contains(type) || CONVERTED_TYPES.contains(type);
    }

    static List<String> tables(Connection conn) throws SQLException {
        List<String> tables = new ArrayList<>();
        String sql = "SELECT table_name FROM information_schema.tables "
                + "WHERE table_schema = DATABASE() AND table_type = 'BASE TABLE' ORDER BY table_name";
        try (Statement st = conn.createStatement(); ResultSet rs = st.executeQuery(sql)) {
            while (rs.next()) {
                tables.add(rs.getString(1));
            }
        }
        return tables;
    }

    static List<Column> columns(Connection conn, String table) throws SQLException {
        List<Column> columns = new ArrayList<>();
        String sql = "SELECT column_name, data_type, extra FROM information_schema.columns "
                + "WHERE table_schema = DATABASE() AND table_name = ? ORDER BY ordinal_position";
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setString(1, table);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    String extra = rs.getString(3) == null ? "" : rs.getString(3).toUpperCase(Locale.ROOT);
                    boolean generated = extra.contains("GENERATED") || extra.contains("VIRTUAL") || extra.contains("PERSISTENT");
                    columns.add(new Column(rs.getString(1), rs.getString(2), generated));
                }
            }
        }
        return columns;
    }

    static List<ForeignKey> foreignKeys(Connection conn) throws SQLException {
        Map<String, ForeignKeyBuilder> byKey = new LinkedHashMap<>();
        String sql = "SELECT table_name, constraint_name, column_name, referenced_table_name, referenced_column_name "
                + "FROM information_schema.key_column_usage "
                + "WHERE table_schema = DATABASE() AND referenced_table_name IS NOT NULL "
                + "ORDER BY table_name, constraint_name, ordinal_position";
        try (Statement st = conn.createStatement(); ResultSet rs = st.executeQuery(sql)) {
            while (rs.next()) {
                String table = rs.getString(1);
                String name = rs.getString(2);
                String key = table + "." + name;
                ForeignKeyBuilder fk = byKey.get(key);
                if (fk == null) {
                    fk = new ForeignKeyBuilder(table, name, rs.getString(4));
                    byKey.put(key, fk);
                }
                fk.columns.add(rs.getString(3));
                fk.parentColumns.add(rs.getString(5));
            }
        }
        List<ForeignKey> keys = new ArrayList<>();
        for (ForeignKeyBuilder fk : byKey.values()) {
            keys.add(new ForeignKey(fk.table, fk.name, fk.columns, fk.parentTable, fk.parentColumns));
        }
        return keys;
    }

    private static final class ForeignKeyBuilder {
        final String table;
        final String name;
        final String parentTable;
        final List<String> columns = new ArrayList<>();
        final List<String> parentColumns = new ArrayList<>();

        ForeignKeyBuilder(String table, String name, String parentTable) {
            this.table = table;
            this.name = name;
            this.parentTable = parentTable;
        }
    }

    /** The newest successfully applied database migration, or null when it cannot be read. */
    static String schemaVersion(Connection conn) {
        String sql = "SELECT version FROM flyway_schema_history WHERE success = 1 AND version IS NOT NULL "
                + "ORDER BY installed_rank DESC LIMIT 1";
        try (Statement st = conn.createStatement(); ResultSet rs = st.executeQuery(sql)) {
            return rs.next() ? rs.getString(1) : null;
        } catch (SQLException e) {
            return null;
        }
    }
}

package org.booklore.service.backup;

import javax.sql.DataSource;
import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.sql.Types;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/**
 * Loads the tables of a backup into an empty instance, all or nothing.
 * <p>
 * Everything happens in one transaction. Nothing is committed until every table has loaded, every row count
 * matches the manifest, and no row points at a row that does not exist. Any problem undoes the lot.
 * Only tables the manifest lists are loaded, and only into columns that exist in this database, so a
 * backup file can never write anywhere unexpected.
 */
final class DatabaseBackupImporter {

    private static final int BATCH_SIZE = 500;

    private final DataSource dataSource;

    DatabaseBackupImporter(DataSource dataSource) {
        this.dataSource = dataSource;
    }

    record Result(int tables, long rows, List<String> warnings) {
    }

    Result restore(ZipFile zip, BackupManifest manifest) throws SQLException, IOException {
        try (Connection conn = dataSource.getConnection(); BackupSession ignored = new BackupSession(conn, true)) {
            try {
                Result result = load(conn, zip, manifest);
                conn.commit();
                return result;
            } catch (Throwable failure) {
                try {
                    conn.rollback();
                } catch (SQLException ignoredToo) {
                    // the original failure is the one worth reporting
                }
                throw failure;
            }
        }
    }

    private Result load(Connection conn, ZipFile zip, BackupManifest manifest) throws SQLException, IOException {
        List<String> warnings = new ArrayList<>();
        Set<String> liveTables = new LinkedHashSet<>(BackupSchema.tables(conn));

        requireEmpty(conn, liveTables);
        Set<String> excluded = BackupTables.excluded(liveTables, BackupSchema.foreignKeys(conn));

        // Which tables of the backup can be loaded here
        Map<String, Long> expectedRows = manifest.rowCounts();
        List<String> toRestore = new ArrayList<>();
        for (String table : expectedRows.keySet()) {
            if (excluded.contains(table)) {
                warnings.add("Ignored " + table + " in the backup: it is never restored.");
            } else if (!liveTables.contains(table)) {
                warnings.add("Skipped " + table + ": this version no longer has that table.");
            } else if (zip.getEntry(DatabaseBackupExporter.entryName(table)) == null) {
                throw new BackupException(BackupException.Kind.INVALID,
                        "The backup is incomplete: the data for " + table + " is missing.");
            } else {
                toRestore.add(table);
            }
        }

        // Empty everything the backup replaces, and the temporary tables so no old session survives
        Set<String> touched = new TreeSet<>(toRestore);
        touched.addAll(BackupTables.emptiedOnRestore(excluded));
        try (Statement st = conn.createStatement()) {
            for (String table : touched) {
                st.executeUpdate("DELETE FROM " + BackupSchema.quote(table));
            }
        }

        long totalRows = 0;
        for (String table : toRestore) {
            long rows = loadTable(conn, zip, table, warnings);
            long expected = expectedRows.get(table);
            if (rows != expected) {
                throw new BackupException(BackupException.Kind.INVALID, "The backup is damaged: " + table + " has "
                        + rows + " rows but should have " + expected + ".");
            }
            totalRows += rows;
        }

        verifyReferences(conn, touched);
        return new Result(toRestore.size(), totalRows, warnings);
    }

    private void requireEmpty(Connection conn, Set<String> liveTables) throws SQLException {
        for (String table : BackupTables.MUST_BE_EMPTY) {
            if (!liveTables.contains(table)) {
                continue;
            }
            try (Statement st = conn.createStatement();
                 ResultSet rs = st.executeQuery("SELECT COUNT(*) FROM " + BackupSchema.quote(table))) {
                if (rs.next() && rs.getLong(1) > 0) {
                    throw new BackupException(BackupException.Kind.CONFLICT,
                            "This Booklore instance is not empty: it already has libraries or books. "
                                    + "A backup can only be restored into a fresh, empty instance.");
                }
            }
        }
    }

    private long loadTable(Connection conn, ZipFile zip, String table, List<String> warnings) throws SQLException, IOException {
        Set<String> liveColumns = new LinkedHashSet<>();
        for (BackupSchema.Column column : BackupSchema.columns(conn, table)) {
            if (!column.generated()) {
                liveColumns.add(column.name());
            }
        }

        ZipEntry entry = zip.getEntry(DatabaseBackupExporter.entryName(table));
        long rows = 0;
        PreparedStatement insert = null;
        List<String> columns = null;
        int pending = 0;
        try (InputStream in = zip.getInputStream(entry);
             BufferedReader reader = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8))) {
            String line;
            long lineNumber = 0;
            while ((line = reader.readLine()) != null) {
                lineNumber++;
                if (line.isEmpty()) {
                    continue;
                }
                Map<String, String> row;
                try {
                    row = FlatJson.read(line);
                } catch (IllegalArgumentException e) {
                    throw new BackupException(BackupException.Kind.INVALID,
                            "The backup is damaged: " + table + ", line " + lineNumber + ": " + e.getMessage());
                }
                if (columns == null) {
                    columns = new ArrayList<>();
                    List<String> unknown = new ArrayList<>();
                    for (String name : row.keySet()) {
                        (liveColumns.contains(name) ? columns : unknown).add(name);
                    }
                    if (!unknown.isEmpty()) {
                        warnings.add("Dropped columns of " + table + " that this version no longer has: " + String.join(", ", unknown));
                    }
                    if (columns.isEmpty()) {
                        throw new BackupException(BackupException.Kind.INVALID,
                                "The backup is damaged: no column of " + table + " matches this database.");
                    }
                    insert = conn.prepareStatement(insertSql(table, columns));
                }
                for (int i = 0; i < columns.size(); i++) {
                    String column = columns.get(i);
                    if (!row.containsKey(column)) {
                        throw new BackupException(BackupException.Kind.INVALID,
                                "The backup is damaged: " + table + ", line " + lineNumber + " has no value for " + column + ".");
                    }
                    String value = row.get(column);
                    if (value == null) {
                        insert.setNull(i + 1, Types.VARCHAR);
                    } else {
                        insert.setString(i + 1, value);
                    }
                }
                insert.addBatch();
                rows++;
                if (++pending >= BATCH_SIZE) {
                    insert.executeBatch();
                    pending = 0;
                }
            }
            if (insert != null && pending > 0) {
                insert.executeBatch();
            }
        } finally {
            if (insert != null) {
                insert.close();
            }
        }
        return rows;
    }

    private String insertSql(String table, List<String> columns) {
        StringBuilder names = new StringBuilder();
        StringBuilder marks = new StringBuilder();
        for (int i = 0; i < columns.size(); i++) {
            names.append(i > 0 ? ", " : "").append(BackupSchema.quote(columns.get(i)));
            marks.append(i > 0 ? ", ?" : "?");
        }
        return "INSERT INTO " + BackupSchema.quote(table) + " (" + names + ") VALUES (" + marks + ")";
    }

    /** With foreign key checks off, make sure afterwards that no row points at one that is not there. */
    private void verifyReferences(Connection conn, Set<String> touched) throws SQLException {
        for (BackupSchema.ForeignKey fk : BackupSchema.foreignKeys(conn)) {
            if (!touched.contains(fk.table()) && !touched.contains(fk.parentTable())) {
                continue;
            }
            StringBuilder sql = new StringBuilder("SELECT COUNT(*) FROM ")
                    .append(BackupSchema.quote(fk.table())).append(" c LEFT JOIN ")
                    .append(BackupSchema.quote(fk.parentTable())).append(" p ON ");
            for (int i = 0; i < fk.columns().size(); i++) {
                sql.append(i > 0 ? " AND " : "")
                        .append("c.").append(BackupSchema.quote(fk.columns().get(i)))
                        .append(" = p.").append(BackupSchema.quote(fk.parentColumns().get(i)));
            }
            sql.append(" WHERE p.").append(BackupSchema.quote(fk.parentColumns().get(0))).append(" IS NULL");
            for (String column : fk.columns()) {
                sql.append(" AND c.").append(BackupSchema.quote(column)).append(" IS NOT NULL");
            }
            try (Statement st = conn.createStatement(); ResultSet rs = st.executeQuery(sql.toString())) {
                if (rs.next() && rs.getLong(1) > 0) {
                    throw new BackupException(BackupException.Kind.INVALID, "The backup is inconsistent: "
                            + rs.getLong(1) + " row(s) in " + fk.table() + " point to missing rows in " + fk.parentTable() + ".");
                }
            }
        }
    }
}

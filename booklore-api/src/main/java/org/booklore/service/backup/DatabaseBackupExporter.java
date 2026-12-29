package org.booklore.service.backup;

import javax.sql.DataSource;
import java.io.BufferedWriter;
import java.io.IOException;
import java.io.OutputStreamWriter;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

/**
 * Writes every exported table into the backup as database/&lt;table&gt;.ndjson, one row per line.
 * <p>
 * All tables are read inside one consistent snapshot, so the backup is a single moment in time even while
 * people keep using the app. Each value is turned into text by the database itself.
 */
final class DatabaseBackupExporter {

    static final String ENTRY_PREFIX = "database/";
    static final String ENTRY_SUFFIX = ".ndjson";

    /** Rows fetched from the database at a time. Must be positive: MariaDB Connector/J 3 rejects a negative size. */
    private static final int FETCH_SIZE = 1000;

    private final DataSource dataSource;

    DatabaseBackupExporter(DataSource dataSource) {
        this.dataSource = dataSource;
    }

    static String entryName(String table) {
        return ENTRY_PREFIX + table + ENTRY_SUFFIX;
    }

    record Result(Map<String, Long> rowCounts, String schemaVersion) {
    }

    Result export(ZipOutputStream zip) throws SQLException, IOException {
        try (Connection conn = dataSource.getConnection(); BackupSession ignored = new BackupSession(conn, false)) {
            conn.setTransactionIsolation(Connection.TRANSACTION_REPEATABLE_READ);
            try (Statement st = conn.createStatement()) {
                st.execute("START TRANSACTION WITH CONSISTENT SNAPSHOT");
            }

            String schemaVersion = BackupSchema.schemaVersion(conn);
            Map<String, Long> counts = new LinkedHashMap<>();
            List<String> tables = BackupSchema.tables(conn);
            Set<String> excluded = BackupTables.excluded(tables, BackupSchema.foreignKeys(conn));
            for (String table : tables) {
                if (excluded.contains(table)) {
                    continue;
                }
                List<BackupSchema.Column> columns = exportableColumns(conn, table);
                if (columns.isEmpty()) {
                    continue;
                }
                counts.put(table, writeTable(conn, zip, table, columns));
            }
            return new Result(counts, schemaVersion);
        }
    }

    private List<BackupSchema.Column> exportableColumns(Connection conn, String table) throws SQLException {
        List<BackupSchema.Column> columns = new ArrayList<>();
        for (BackupSchema.Column column : BackupSchema.columns(conn, table)) {
            if (column.generated()) {
                continue;   // the database calculates these itself and refuses to accept a value
            }
            if (!BackupSchema.isSupported(column.dataType())) {
                throw new BackupException(BackupException.Kind.FAILED, "Column " + table + "." + column.name()
                        + " has the type " + column.dataType() + ", which a backup cannot store safely.");
            }
            columns.add(column);
        }
        return columns;
    }

    private long writeTable(Connection conn, ZipOutputStream zip, String table, List<BackupSchema.Column> columns)
            throws SQLException, IOException {
        StringBuilder select = new StringBuilder("SELECT ");
        for (int i = 0; i < columns.size(); i++) {
            BackupSchema.Column column = columns.get(i);
            String quoted = BackupSchema.quote(column.name());
            select.append(i > 0 ? ", " : "")
                    .append(BackupSchema.isText(column.dataType()) ? quoted : "CAST(" + quoted + " AS CHAR)");
        }
        select.append(" FROM ").append(BackupSchema.quote(table));

        zip.putNextEntry(new ZipEntry(entryName(table)));
        Writer writer = new BufferedWriter(new OutputStreamWriter(zip, StandardCharsets.UTF_8));   // the zip stays open
        long rows = 0;
        try (Statement st = conn.createStatement(ResultSet.TYPE_FORWARD_ONLY, ResultSet.CONCUR_READ_ONLY)) {
            st.setFetchSize(FETCH_SIZE);   // stream the rows in batches instead of loading the whole table
            try (ResultSet rs = st.executeQuery(select.toString())) {
                while (rs.next()) {
                    Map<String, String> row = new LinkedHashMap<>();
                    for (int i = 0; i < columns.size(); i++) {
                        row.put(columns.get(i).name(), rs.getString(i + 1));
                    }
                    writer.write(FlatJson.write(row));
                    writer.write('\n');
                    rows++;
                }
            }
        }
        writer.flush();
        zip.closeEntry();
        return rows;
    }
}

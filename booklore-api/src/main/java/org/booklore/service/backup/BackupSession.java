package org.booklore.service.backup;

import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.regex.Pattern;

/**
 * Prepares a pooled connection for a backup or restore and puts every setting back afterwards, because the
 * same connection is handed to the next request.
 * <p>
 * The time zone is pinned to UTC so TIMESTAMP columns read and write the same text on any server.
 */
final class BackupSession implements AutoCloseable {

    private static final Pattern SAFE_TIME_ZONE = Pattern.compile("[A-Za-z0-9_/+:\\-]+");

    private final Connection conn;
    private final boolean oldAutoCommit;
    private final int oldIsolation;
    private final String oldTimeZone;
    private final int oldForeignKeyChecks;

    BackupSession(Connection conn, boolean disableForeignKeyChecks) throws SQLException {
        this.conn = conn;
        this.oldAutoCommit = conn.getAutoCommit();
        this.oldIsolation = conn.getTransactionIsolation();
        this.oldTimeZone = queryString("SELECT @@session.time_zone");
        this.oldForeignKeyChecks = Integer.parseInt(queryString("SELECT @@session.foreign_key_checks"));
        try {
            execute("SET SESSION time_zone = '+00:00'");
            if (disableForeignKeyChecks) {
                execute("SET SESSION foreign_key_checks = 0");
            }
            conn.setAutoCommit(false);
        } catch (SQLException | RuntimeException e) {
            close();
            throw e;
        }
    }

    @Override
    public void close() {
        try {
            if (!conn.getAutoCommit()) {
                conn.rollback();
            }
        } catch (SQLException ignored) {
            // nothing left to undo on a closed connection
        }
        try {
            execute("SET SESSION foreign_key_checks = " + oldForeignKeyChecks);
            if (oldTimeZone != null && SAFE_TIME_ZONE.matcher(oldTimeZone).matches()) {
                execute("SET SESSION time_zone = '" + oldTimeZone + "'");
            }
            conn.setTransactionIsolation(oldIsolation);
            conn.setAutoCommit(oldAutoCommit);
        } catch (SQLException ignored) {
            // the pool discards connections that turn out to be broken
        }
    }

    private void execute(String sql) throws SQLException {
        try (Statement st = conn.createStatement()) {
            st.execute(sql);
        }
    }

    private String queryString(String sql) throws SQLException {
        try (Statement st = conn.createStatement(); ResultSet rs = st.executeQuery(sql)) {
            return rs.next() ? rs.getString(1) : null;
        }
    }
}

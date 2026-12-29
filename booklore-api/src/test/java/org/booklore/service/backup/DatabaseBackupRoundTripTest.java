package org.booklore.service.backup;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;

import javax.sql.DataSource;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.PrintWriter;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Proxy;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;
import java.util.logging.Logger;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;
import java.util.zip.ZipInputStream;
import java.util.zip.ZipOutputStream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Runs the real export and restore against two MariaDB databases that both have the full Booklore schema.
 * The source must be filled with data and the target must have the schema only.
 * <p>
 * Skipped unless these environment variables are set:
 * BOOKLORE_TEST_JDBC_SOURCE, BOOKLORE_TEST_JDBC_TARGET (JDBC URLs on the same server),
 * BOOKLORE_TEST_JDBC_USER and BOOKLORE_TEST_JDBC_PASSWORD.
 * The test empties every table of the target database, so never point it at real data.
 */
@EnabledIfEnvironmentVariable(named = "BOOKLORE_TEST_JDBC_SOURCE", matches = ".+")
class DatabaseBackupRoundTripTest {

    private static final String SOURCE_URL = System.getenv("BOOKLORE_TEST_JDBC_SOURCE");
    private static final String TARGET_URL = System.getenv("BOOKLORE_TEST_JDBC_TARGET");
    private static final String USER = System.getenv("BOOKLORE_TEST_JDBC_USER");
    private static final String PASSWORD = System.getenv("BOOKLORE_TEST_JDBC_PASSWORD");

    // The two sides deliberately use different session time zones
    private final DataSource source = new TestDataSource(SOURCE_URL, "SET time_zone = '+05:30'");
    private final DataSource target = new TestDataSource(TARGET_URL, "SET time_zone = '-08:00'");

    @BeforeEach
    void emptyTheTarget() throws Exception {
        try (Connection conn = target.getConnection(); Statement st = conn.createStatement()) {
            st.execute("SET FOREIGN_KEY_CHECKS = 0");
            for (String table : BackupSchema.tables(conn)) {
                if (!table.equals("flyway_schema_history")) {
                    st.execute("DELETE FROM " + BackupSchema.quote(table));
                }
            }
            st.execute("SET FOREIGN_KEY_CHECKS = 1");
        }
    }

    @AfterEach
    void closeZips() throws IOException {
        for (ZipFile zip : openZips) {
            zip.close();
        }
        openZips.clear();
    }

    // ---------------------------------------------------------------- what is in the backup

    @Test
    void theBackupHoldsTheRightTablesAndNothingGenerated() throws Exception {
        Map<String, byte[]> entries = unzip(export());
        assertTrue(entries.containsKey("manifest.json"));
        Set<String> excluded = excludedTables(source);
        assertTrue(excluded.contains("kobo_removed_books_tracking"), "tables that point at excluded tables are excluded too");
        for (String table : tables(source)) {
            assertEquals(!excluded.contains(table), entries.containsKey("database/" + table + ".ndjson"), table);
        }
        String bookFiles = new String(entries.get("database/book_file.ndjson"), StandardCharsets.UTF_8);
        assertFalse(bookFiles.contains("alt_format_current_hash"), "generated columns must not be exported");
        assertFalse(entries.containsKey("database/jwt_secret.ndjson"));
        assertFalse(entries.containsKey("database/refresh_token.ndjson"));
    }

    // ---------------------------------------------------------------- a faithful copy

    @Test
    void restoreReproducesEveryTableExactly() throws Exception {
        assertNotEquals(scalar(source, "SELECT @@session.time_zone"), scalar(target, "SELECT @@session.time_zone"));

        DatabaseBackupImporter.Result result = restore(export(), target);

        assertTrue(result.rows() > 200, "rows restored: " + result.rows());
        assertTrue(result.warnings().isEmpty(), result.warnings().toString());
        int compared = 0;
        Set<String> excluded = excludedTables(source);
        Set<String> emptied = BackupTables.emptiedOnRestore(excluded);
        for (String table : tables(source)) {
            if (!excluded.contains(table)) {
                assertEquals(count(source, table), count(target, table), "row count of " + table);
                assertEquals(checksum(source, table), checksum(target, table), "contents of " + table);
                compared++;
            } else if (emptied.contains(table)) {
                assertEquals(0, count(target, table), table + " must start empty");
            }
        }
        assertTrue(compared > 55, "tables compared: " + compared);
    }

    @Test
    void restoreLeavesTheConnectionAsItFoundIt() throws Exception {
        try (Connection real = DriverManager.getConnection(TARGET_URL, USER, PASSWORD)) {
            try (Statement st = real.createStatement()) {
                st.execute("SET time_zone = '-08:00'");
            }
            int isolation = real.getTransactionIsolation();
            DataSource pooled = new SingleConnectionDataSource(real);

            byte[] backup = export();
            new DatabaseBackupImporter(pooled).restore(zipOf(backup), manifestOf(backup));

            assertTrue(real.getAutoCommit());
            assertEquals(isolation, real.getTransactionIsolation());
            assertEquals("1", scalar(real, "SELECT @@session.foreign_key_checks"));
            assertEquals("-08:00", scalar(real, "SELECT @@session.time_zone"));
        }
    }

    @Test
    void exportLeavesTheConnectionAsItFoundIt() throws Exception {
        try (Connection real = DriverManager.getConnection(SOURCE_URL, USER, PASSWORD)) {
            try (Statement st = real.createStatement()) {
                st.execute("SET time_zone = '+05:30'");
            }
            int isolation = real.getTransactionIsolation();
            try (ZipOutputStream zip = new ZipOutputStream(new ByteArrayOutputStream())) {
                new DatabaseBackupExporter(new SingleConnectionDataSource(real)).export(zip);
            }
            assertTrue(real.getAutoCommit());
            assertEquals(isolation, real.getTransactionIsolation());
            assertEquals("+05:30", scalar(real, "SELECT @@session.time_zone"));
        }
    }

    // ---------------------------------------------------------------- refusing

    @Test
    void refusesAnInstanceThatAlreadyHasALibrary() throws Exception {
        copyRows("library", 1);
        Map<String, Long> before = allCounts(target);

        BackupException e = assertThrows(BackupException.class, () -> restore(export(), target));

        assertEquals(BackupException.Kind.CONFLICT, e.getKind());
        assertTrue(e.getMessage().contains("not empty"));
        assertEquals(before, allCounts(target));
    }

    @Test
    void neverRestoresTheLoginKeyOrSessionsAndClearsOldSessions() throws Exception {
        copyRows("jwt_secret", 1);
        copyRows("refresh_token", 2);
        Map<String, byte[]> entries = unzip(export());
        entries.put("database/jwt_secret.ndjson", "{\"id\":\"1\",\"secret\":\"evil\"}\n".getBytes(StandardCharsets.UTF_8));
        entries.put("database/refresh_token.ndjson", "{\"id\":\"1\"}\n".getBytes(StandardCharsets.UTF_8));
        editManifest(entries, m -> {
            m.put("rows.jwt_secret", "1");
            m.put("rows.refresh_token", "1");
        });
        long secretsBefore = checksum(target, "jwt_secret");

        DatabaseBackupImporter.Result result = restore(zip(entries), target);

        assertEquals(1, count(target, "jwt_secret"));
        assertEquals(secretsBefore, checksum(target, "jwt_secret"), "the login key must survive untouched");
        assertEquals(0, count(target, "refresh_token"), "old sessions must be gone");
        assertEquals(2, result.warnings().stream().filter(w -> w.contains("never restored")).count());
    }

    // ---------------------------------------------------------------- all or nothing

    @Test
    void aDamagedRowUndoesEverything() throws Exception {
        assertRollsBack(entries -> {
            String text = new String(entries.get("database/book_metadata.ndjson"), StandardCharsets.UTF_8);
            entries.put("database/book_metadata.ndjson", text.substring(0, text.length() - 12).getBytes(StandardCharsets.UTF_8));
        }, "damaged");
    }

    @Test
    void aMissingRowUndoesEverything() throws Exception {
        assertRollsBack(entries -> {
            String text = new String(entries.get("database/book.ndjson"), StandardCharsets.UTF_8);
            entries.put("database/book.ndjson", text.substring(0, text.trim().lastIndexOf('\n') + 1).getBytes(StandardCharsets.UTF_8));
        }, "should have");
    }

    @Test
    void aRowPointingAtNothingUndoesEverything() throws Exception {
        assertRollsBack(entries -> {
            entries.put("database/library.ndjson", new byte[0]);
            editManifest(entries, m -> m.put("rows.library", "0"));
        }, "point to missing rows");
    }

    @Test
    void aBackupMissingATableDataFileUndoesEverything() throws Exception {
        assertRollsBack(entries -> entries.remove("database/shelf.ndjson"), "incomplete");
    }

    private void assertRollsBack(Consumer<Map<String, byte[]>> tamper, String expectedMessagePart) throws Exception {
        copyRows("app_settings", 2);
        copyRows("jwt_secret", 1);
        Map<String, Long> before = allCounts(target);
        long settingsBefore = checksum(target, "app_settings");
        Map<String, byte[]> entries = unzip(export());
        tamper.accept(entries);

        BackupException e = assertThrows(BackupException.class, () -> restore(zip(entries), target));

        assertEquals(BackupException.Kind.INVALID, e.getKind());
        assertTrue(e.getMessage().contains(expectedMessagePart), e.getMessage());
        assertEquals(before, allCounts(target), "a failed restore must change nothing");
        assertEquals(settingsBefore, checksum(target, "app_settings"));
    }

    // ---------------------------------------------------------------- other versions

    @Test
    void ignoresTablesAndColumnsThisVersionDoesNotHaveAndSaysSo() throws Exception {
        Map<String, byte[]> entries = unzip(export());
        entries.put("database/ghost_table.ndjson", "{\"id\":\"1\"}\n".getBytes(StandardCharsets.UTF_8));
        String shelves = new String(entries.get("database/shelf.ndjson"), StandardCharsets.UTF_8);
        entries.put("database/shelf.ndjson", shelves.replace("{\"", "{\"zz_unknown\":\"x\",\"").getBytes(StandardCharsets.UTF_8));
        editManifest(entries, m -> m.put("rows.ghost_table", "1"));

        DatabaseBackupImporter.Result result = restore(zip(entries), target);

        assertTrue(result.warnings().stream().anyMatch(w -> w.contains("ghost_table")), result.warnings().toString());
        assertTrue(result.warnings().stream().anyMatch(w -> w.contains("zz_unknown")), result.warnings().toString());
        assertEquals(checksum(source, "shelf"), checksum(target, "shelf"));
    }

    @Test
    void anOlderBackupWithoutALaterColumnStillLoadsWithTheDefault() throws Exception {
        Map<String, byte[]> entries = unzip(export());
        String notes = new String(entries.get("database/book_notes.ndjson"), StandardCharsets.UTF_8);
        String without = notes.replaceAll(",\"migrated_to_file\":(null|\"[^\"]*\")", "");
        assertNotEquals(notes, without, "the test data must contain the column");
        entries.put("database/book_notes.ndjson", without.getBytes(StandardCharsets.UTF_8));

        restore(zip(entries), target);

        assertEquals(count(source, "book_notes"), count(target, "book_notes"));
        assertEquals(count(target, "book_notes"), Long.parseLong(
                scalar(target, "SELECT COUNT(*) FROM book_notes WHERE migrated_to_file = 0")));
    }

    // ---------------------------------------------------------------- helpers

    private byte[] export() throws Exception {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (ZipOutputStream zip = new ZipOutputStream(bytes)) {
            DatabaseBackupExporter.Result result = new DatabaseBackupExporter(source).export(zip);
            BackupManifest.create("test", result.schemaVersion(), result.rowCounts(), 0).writeTo(zip);
        }
        return bytes.toByteArray();
    }

    private DatabaseBackupImporter.Result restore(byte[] zipBytes, DataSource into) throws Exception {
        return new DatabaseBackupImporter(into).restore(zipOf(zipBytes), manifestOf(zipBytes));
    }

    private final List<Path> tempFiles = new ArrayList<>();
    private final List<ZipFile> openZips = new ArrayList<>();

    private ZipFile zipOf(byte[] bytes) throws IOException {
        Path file = Files.createTempFile("booklore-test-", ".zip");
        Files.write(file, bytes);
        file.toFile().deleteOnExit();
        ZipFile zip = new ZipFile(file.toFile());
        openZips.add(zip);
        return zip;
    }

    private BackupManifest manifestOf(byte[] bytes) throws IOException {
        return BackupManifest.readFrom(zipOf(bytes));
    }

    private static Map<String, byte[]> unzip(byte[] bytes) throws IOException {
        Map<String, byte[]> entries = new LinkedHashMap<>();
        try (ZipInputStream in = new ZipInputStream(new ByteArrayInputStream(bytes))) {
            ZipEntry entry;
            while ((entry = in.getNextEntry()) != null) {
                entries.put(entry.getName(), in.readAllBytes());
            }
        }
        return entries;
    }

    private static byte[] zip(Map<String, byte[]> entries) throws IOException {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (ZipOutputStream zip = new ZipOutputStream(bytes)) {
            for (Map.Entry<String, byte[]> entry : entries.entrySet()) {
                zip.putNextEntry(new ZipEntry(entry.getKey()));
                zip.write(entry.getValue());
                zip.closeEntry();
            }
        }
        return bytes.toByteArray();
    }

    private static void editManifest(Map<String, byte[]> entries, Consumer<Map<String, String>> change) {
        Map<String, String> manifest = FlatJson.read(new String(entries.get("manifest.json"), StandardCharsets.UTF_8));
        change.accept(manifest);
        entries.put("manifest.json", FlatJson.write(manifest).getBytes(StandardCharsets.UTF_8));
    }

    /** Puts rows into the target that the source also has, to prove they survive or vanish as expected. */
    private void copyRows(String table, int limit) throws Exception {
        String sourceDb = scalar(source, "SELECT DATABASE()");
        String targetDb = scalar(target, "SELECT DATABASE()");
        try (Connection conn = target.getConnection(); Statement st = conn.createStatement()) {
            st.execute("SET FOREIGN_KEY_CHECKS = 0");
            st.executeUpdate("INSERT INTO " + targetDb + "." + table + " SELECT * FROM " + sourceDb + "." + table + " LIMIT " + limit);
            st.execute("SET FOREIGN_KEY_CHECKS = 1");
        }
    }

    private Set<String> excludedTables(DataSource ds) throws SQLException {
        try (Connection conn = ds.getConnection()) {
            return BackupTables.excluded(BackupSchema.tables(conn), BackupSchema.foreignKeys(conn));
        }
    }

    private List<String> tables(DataSource ds) throws SQLException {
        try (Connection conn = ds.getConnection()) {
            return BackupSchema.tables(conn);
        }
    }

    private Map<String, Long> allCounts(DataSource ds) throws SQLException {
        Map<String, Long> counts = new LinkedHashMap<>();
        for (String table : tables(ds)) {
            counts.put(table, count(ds, table));
        }
        return counts;
    }

    private long count(DataSource ds, String table) throws SQLException {
        return Long.parseLong(scalar(ds, "SELECT COUNT(*) FROM " + BackupSchema.quote(table)));
    }

    private long checksum(DataSource ds, String table) throws SQLException {
        try (Connection conn = ds.getConnection(); Statement st = conn.createStatement();
             ResultSet rs = st.executeQuery("CHECKSUM TABLE " + BackupSchema.quote(table))) {
            return rs.next() ? rs.getLong(2) : 0;
        }
    }

    private String scalar(DataSource ds, String sql) throws SQLException {
        try (Connection conn = ds.getConnection()) {
            return scalar(conn, sql);
        }
    }

    private String scalar(Connection conn, String sql) throws SQLException {
        try (Statement st = conn.createStatement(); ResultSet rs = st.executeQuery(sql)) {
            return rs.next() ? rs.getString(1) : null;
        }
    }

    /** Opens a new connection on every call, like a pool would, and applies a start-up statement. */
    private static final class TestDataSource implements DataSource {
        private final String url;
        private final String startup;

        TestDataSource(String url, String startup) {
            this.url = url;
            this.startup = startup;
        }

        @Override
        public Connection getConnection() throws SQLException {
            Connection conn = DriverManager.getConnection(url, USER, PASSWORD);
            try (Statement st = conn.createStatement()) {
                st.execute(startup);
            }
            return conn;
        }

        @Override
        public Connection getConnection(String username, String password) throws SQLException {
            return getConnection();
        }

        @Override
        public PrintWriter getLogWriter() {
            return null;
        }

        @Override
        public void setLogWriter(PrintWriter out) {
        }

        @Override
        public void setLoginTimeout(int seconds) {
        }

        @Override
        public int getLoginTimeout() {
            return 0;
        }

        @Override
        public Logger getParentLogger() {
            return Logger.getGlobal();
        }

        @Override
        public <T> T unwrap(Class<T> iface) throws SQLException {
            throw new SQLException("not a wrapper");
        }

        @Override
        public boolean isWrapperFor(Class<?> iface) {
            return false;
        }
    }

    /** Hands out the same connection every time and ignores close(), like a pool that reuses connections. */
    private static final class SingleConnectionDataSource implements DataSource {
        private final Connection proxy;

        SingleConnectionDataSource(Connection real) {
            this.proxy = (Connection) Proxy.newProxyInstance(Connection.class.getClassLoader(), new Class<?>[]{Connection.class},
                    (p, method, args) -> {
                        if (method.getName().equals("close")) {
                            return null;
                        }
                        try {
                            return method.invoke(real, args);
                        } catch (InvocationTargetException e) {
                            throw e.getCause();
                        }
                    });
        }

        @Override
        public Connection getConnection() {
            return proxy;
        }

        @Override
        public Connection getConnection(String username, String password) {
            return proxy;
        }

        @Override
        public PrintWriter getLogWriter() {
            return null;
        }

        @Override
        public void setLogWriter(PrintWriter out) {
        }

        @Override
        public void setLoginTimeout(int seconds) {
        }

        @Override
        public int getLoginTimeout() {
            return 0;
        }

        @Override
        public Logger getParentLogger() {
            return Logger.getGlobal();
        }

        @Override
        public <T> T unwrap(Class<T> iface) throws SQLException {
            throw new SQLException("not a wrapper");
        }

        @Override
        public boolean isWrapperFor(Class<?> iface) {
            return false;
        }
    }
}

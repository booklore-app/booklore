package org.booklore.service.backup;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;
import java.util.zip.ZipOutputStream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class BackupManifestTest {

    @TempDir
    Path temp;

    @Test
    void survivesBeingWrittenAndRead() throws IOException {
        Map<String, Long> rows = new LinkedHashMap<>();
        rows.put("book", 120L);
        rows.put("shelf", 0L);
        Path file = temp.resolve("m.zip");
        try (ZipOutputStream zip = new ZipOutputStream(Files.newOutputStream(file))) {
            BackupManifest.create("2.3.1", "134", rows, 55).writeTo(zip);
        }
        try (ZipFile zip = new ZipFile(file.toFile())) {
            BackupManifest manifest = BackupManifest.readFrom(zip);
            assertEquals("booklore", manifest.app());
            assertEquals("1", manifest.format());
            assertEquals("2.3.1", manifest.appVersion());
            assertEquals("134", manifest.schemaVersion());
            assertEquals("55", manifest.get("fileCount"));
            assertEquals(Map.of("book", 120L, "shelf", 0L), manifest.rowCounts());
            assertTrue(manifest.createdAt().startsWith("20"));
        }
    }

    @Test
    void aBackupWithoutAManifestIsRejectedAsIncomplete() throws IOException {
        Path file = temp.resolve("m.zip");
        try (ZipOutputStream zip = new ZipOutputStream(Files.newOutputStream(file))) {
            zip.putNextEntry(new ZipEntry("database/book.ndjson"));
            zip.closeEntry();
        }
        try (ZipFile zip = new ZipFile(file.toFile())) {
            BackupException e = assertThrows(BackupException.class, () -> BackupManifest.readFrom(zip));
            assertEquals(BackupException.Kind.INVALID, e.getKind());
            assertTrue(e.getMessage().contains("manifest.json"));
        }
    }

    @Test
    void aGarbledManifestIsRejected() throws IOException {
        Path file = temp.resolve("m.zip");
        try (ZipOutputStream zip = new ZipOutputStream(Files.newOutputStream(file))) {
            zip.putNextEntry(new ZipEntry("manifest.json"));
            zip.write("not json".getBytes(StandardCharsets.UTF_8));
            zip.closeEntry();
        }
        try (ZipFile zip = new ZipFile(file.toFile())) {
            assertEquals(BackupException.Kind.INVALID,
                    assertThrows(BackupException.class, () -> BackupManifest.readFrom(zip)).getKind());
        }
    }

    @Test
    void aBadRowCountIsRejected() throws IOException {
        Path file = temp.resolve("m.zip");
        try (ZipOutputStream zip = new ZipOutputStream(Files.newOutputStream(file))) {
            zip.putNextEntry(new ZipEntry("manifest.json"));
            zip.write("{\"format\":\"1\",\"app\":\"booklore\",\"rows.book\":\"many\"}".getBytes(StandardCharsets.UTF_8));
            zip.closeEntry();
        }
        try (ZipFile zip = new ZipFile(file.toFile())) {
            BackupManifest manifest = BackupManifest.readFrom(zip);
            assertThrows(BackupException.class, manifest::rowCounts);
        }
    }

    private static BackupSchema.ForeignKey fk(String table, String parent) {
        return new BackupSchema.ForeignKey(table, table + "_fk", List.of("x"), parent, List.of("id"));
    }

    @Test
    void leavesOutTheFixedTablesAndKeepsTheRest() {
        List<String> tables = List.of("book", "users", "shelf", "app_settings", "audit_log",
                "jwt_secret", "flyway_schema_history", "refresh_token", "oidc_session", "bookdrop_file", "tasks");
        assertEquals(
                java.util.Set.of("jwt_secret", "flyway_schema_history", "refresh_token", "oidc_session", "bookdrop_file", "tasks"),
                BackupTables.excluded(tables, List.of(fk("book", "users"), fk("refresh_token", "users"))));
    }

    @Test
    void alsoLeavesOutATableThatPointsAtAnExcludedOne() {
        List<String> tables = List.of("kobo_library_snapshot", "kobo_removed_books_tracking", "book");
        java.util.Set<String> excluded = BackupTables.excluded(tables, List.of(fk("kobo_removed_books_tracking", "kobo_library_snapshot")));
        assertEquals(java.util.Set.of("kobo_library_snapshot", "kobo_removed_books_tracking"), excluded);
    }

    @Test
    void followsAChainOfPointersAllTheWayUp() {
        List<String> tables = List.of("tasks", "a", "b", "c", "book");
        java.util.Set<String> excluded = BackupTables.excluded(tables,
                List.of(fk("c", "b"), fk("b", "a"), fk("a", "tasks"), fk("book", "book")));
        assertEquals(java.util.Set.of("tasks", "a", "b", "c"), excluded);
    }

    @Test
    void ignoresPointersFromTablesThatDoNotExist() {
        List<String> tables = List.of("tasks", "book");
        assertEquals(java.util.Set.of("tasks"), BackupTables.excluded(tables, List.of(fk("ghost", "tasks"))));
    }

    @Test
    void neverEmptiesTheMigrationHistoryOrTheLoginKeyOnRestore() {
        java.util.Set<String> excluded = java.util.Set.of("jwt_secret", "flyway_schema_history", "refresh_token", "tasks");
        assertEquals(java.util.Set.of("refresh_token", "tasks"), BackupTables.emptiedOnRestore(excluded));
    }
}

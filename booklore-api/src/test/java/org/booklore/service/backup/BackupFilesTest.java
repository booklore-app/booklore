package org.booklore.service.backup;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;
import java.util.zip.ZipOutputStream;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class BackupFilesTest {

    @TempDir
    Path temp;

    private static void write(Path file, byte[] content) throws IOException {
        Files.createDirectories(file.getParent());
        Files.write(file, content);
    }

    private static Path zipOf(Path where, String... namesAndContents) throws IOException {
        Path zip = where.resolve("test.zip");
        try (ZipOutputStream out = new ZipOutputStream(Files.newOutputStream(zip))) {
            for (int i = 0; i < namesAndContents.length; i += 2) {
                out.putNextEntry(new ZipEntry(namesAndContents[i]));
                out.write(namesAndContents[i + 1].getBytes(StandardCharsets.UTF_8));
                out.closeEntry();
            }
        }
        return zip;
    }

    @Test
    void acceptsPlainPathsInsideTheBackedUpFolders() {
        Path data = temp.resolve("data");
        for (String folder : BackupTables.FILE_FOLDERS) {
            Path resolved = BackupFiles.resolveSafely(data, folder + "/12/cover.jpg");
            assertNotNull(resolved, folder);
            assertEquals(data.toAbsolutePath().normalize().resolve(folder).resolve("12").resolve("cover.jpg"), resolved);
        }
    }

    @Test
    void rejectsEveryPathThatCouldEscapeOrIsNotAFile() {
        Path data = temp.resolve("data");
        List<String> bad = List.of(
                "", "images", "images/", "../evil", "images/../../evil", "images/..", "images/a/../../b",
                "/etc/passwd", "images\\evil", "images//a", "images/./a", "unknown/file.txt", "pdf_cache/a.bin",
                "tools/kepubify", "images/a\0b"
        );
        for (String path : bad) {
            assertNull(BackupFiles.resolveSafely(data, path), "should reject: " + path.replace("\0", "\\0"));
        }
    }

    @Test
    void exportsOnlyTheBackedUpFoldersAndRestoresThemUnchanged() throws IOException {
        Path source = temp.resolve("source");
        byte[] cover = {1, 2, 3, (byte) 0xff, 0, 42};
        write(source.resolve("images/7/cover.jpg"), cover);
        write(source.resolve("images/7/thumbnail.jpg"), new byte[]{9});
        write(source.resolve("author-images/12/photo.jpg"), new byte[]{5, 6});
        write(source.resolve("custom-fonts/My Font.woff2"), new byte[]{7});
        write(source.resolve("pdf_cache/skip.bin"), new byte[]{1});
        write(source.resolve("tools/ffprobe"), new byte[]{1});
        write(source.resolve("bookdrop_temp/skip.jpg"), new byte[]{1});

        Path zipFile = temp.resolve("out.zip");
        long exported;
        try (ZipOutputStream zip = new ZipOutputStream(Files.newOutputStream(zipFile))) {
            exported = BackupFiles.export(source, zip);
        }
        assertEquals(4, exported);

        Path target = temp.resolve("target");
        try (ZipFile zip = new ZipFile(zipFile.toFile())) {
            BackupFiles.Result result = BackupFiles.restore(zip, target);
            assertEquals(4, result.files());
            assertTrue(result.warnings().isEmpty());
        }
        assertArrayEquals(cover, Files.readAllBytes(target.resolve("images/7/cover.jpg")));
        assertArrayEquals(new byte[]{5, 6}, Files.readAllBytes(target.resolve("author-images/12/photo.jpg")));
        assertTrue(Files.exists(target.resolve("custom-fonts/My Font.woff2")));
        assertFalse(Files.exists(target.resolve("pdf_cache")));
        assertFalse(Files.exists(target.resolve("tools")));
        assertFalse(Files.exists(target.resolve("bookdrop_temp")));
    }

    @Test
    void exportOfAMissingDataFolderIsEmpty() throws IOException {
        Path zipFile = temp.resolve("out.zip");
        try (ZipOutputStream zip = new ZipOutputStream(Files.newOutputStream(zipFile))) {
            assertEquals(0, BackupFiles.export(temp.resolve("does-not-exist"), zip));
            zip.putNextEntry(new ZipEntry("x"));
            zip.closeEntry();
        }
    }

    @Test
    void restoreSkipsUnsafeEntriesAndSaysSo() throws IOException {
        Path data = temp.resolve("data");
        Path zipFile = zipOf(temp,
                "files/images/1/ok.txt", "fine",
                "files/../evil.txt", "bad",
                "files/images/../../evil2.txt", "bad",
                "files//etc/passwd", "bad",
                "files/other/thing.txt", "bad",
                "manifest.json", "{}");
        try (ZipFile zip = new ZipFile(zipFile.toFile())) {
            BackupFiles.Result result = BackupFiles.restore(zip, data);
            assertEquals(1, result.files());
            assertEquals(4, result.warnings().size());
        }
        assertTrue(Files.exists(data.resolve("images/1/ok.txt")));
        assertFalse(Files.exists(temp.resolve("evil.txt")));
        assertFalse(Files.exists(temp.resolve("evil2.txt")));
        assertFalse(Files.exists(data.resolve("other")));
    }

    @Test
    void restoreOverwritesAnExistingFile() throws IOException {
        Path data = temp.resolve("data");
        write(data.resolve("images/1/cover.jpg"), new byte[]{1});
        Path zipFile = zipOf(temp, "files/images/1/cover.jpg", "new");
        try (ZipFile zip = new ZipFile(zipFile.toFile())) {
            BackupFiles.restore(zip, data);
        }
        assertEquals("new", Files.readString(data.resolve("images/1/cover.jpg")));
    }
}

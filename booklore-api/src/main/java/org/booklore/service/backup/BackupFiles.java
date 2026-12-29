package org.booklore.service.backup;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Enumeration;
import java.util.List;
import java.util.stream.Stream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;
import java.util.zip.ZipOutputStream;

/**
 * Covers, author photos, backgrounds, icons, custom fonts and metadata backups: the files in the data folder
 * that the database refers to. Caches and downloaded tools are left out.
 */
final class BackupFiles {

    static final String ENTRY_PREFIX = "files/";

    private BackupFiles() {
    }

    record Result(long files, List<String> warnings) {
    }

    /** Adds every file of the backed-up folders to the zip as files/&lt;folder&gt;/&lt;path&gt;. Returns how many. */
    static long export(Path dataDir, ZipOutputStream zip) throws IOException {
        long count = 0;
        for (String folder : BackupTables.FILE_FOLDERS) {
            Path root = dataDir.resolve(folder);
            if (!Files.isDirectory(root, LinkOption.NOFOLLOW_LINKS)) {
                continue;
            }
            List<Path> files;
            try (Stream<Path> walk = Files.walk(root)) {
                files = walk.filter(p -> Files.isRegularFile(p, LinkOption.NOFOLLOW_LINKS)).sorted().toList();
            }
            for (Path file : files) {
                String name = ENTRY_PREFIX + folder + "/" + root.relativize(file).toString().replace(File.separatorChar, '/');
                zip.putNextEntry(new ZipEntry(name));
                try {
                    Files.copy(file, zip);
                } catch (NoSuchFileException vanished) {
                    // deleted while the backup ran; the entry stays empty
                }
                zip.closeEntry();
                count++;
            }
        }
        return count;
    }

    /** Copies the files of a backup into the data folder. Entries that would land anywhere else are skipped. */
    static Result restore(ZipFile zip, Path dataDir) {
        long restored = 0;
        List<String> warnings = new ArrayList<>();
        Enumeration<? extends ZipEntry> entries = zip.entries();
        while (entries.hasMoreElements()) {
            ZipEntry entry = entries.nextElement();
            String name = entry.getName();
            if (entry.isDirectory() || !name.startsWith(ENTRY_PREFIX)) {
                continue;
            }
            Path target = resolveSafely(dataDir, name.substring(ENTRY_PREFIX.length()));
            if (target == null) {
                warnings.add("Skipped a file with an unsafe path: " + name);
                continue;
            }
            try (InputStream in = zip.getInputStream(entry)) {
                Files.createDirectories(target.getParent());
                Files.copy(in, target, StandardCopyOption.REPLACE_EXISTING);
                restored++;
            } catch (IOException e) {
                warnings.add("Could not restore " + name + ": " + e.getMessage());
            }
        }
        return new Result(restored, warnings);
    }

    /**
     * Turns the path inside the zip into a path in the data folder, or null if it is not a plain file path
     * inside one of the backed-up folders. This is what stops a crafted zip from writing elsewhere.
     */
    static Path resolveSafely(Path dataDir, String relative) {
        if (relative.isEmpty() || relative.startsWith("/") || relative.contains("\\") || relative.indexOf('\0') >= 0) {
            return null;
        }
        String[] segments = relative.split("/", -1);
        if (segments.length < 2 || !BackupTables.FILE_FOLDERS.contains(segments[0])) {
            return null;
        }
        for (String segment : segments) {
            if (segment.isEmpty() || segment.equals(".") || segment.equals("..")) {
                return null;
            }
        }
        Path base = dataDir.toAbsolutePath().normalize();
        Path target = base.resolve(relative).normalize();
        return target.startsWith(base.resolve(segments[0])) ? target : null;
    }
}

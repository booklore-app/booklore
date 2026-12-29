package org.booklore.service.backup;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.TreeMap;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;
import java.util.zip.ZipOutputStream;

/** The description stored in a backup: where it came from, which database version, and how many rows each table has. */
final class BackupManifest {

    static final String ENTRY_NAME = "manifest.json";
    static final String FORMAT = "1";
    static final String APP = "booklore";

    private static final String ROWS_PREFIX = "rows.";

    private final Map<String, String> values;

    private BackupManifest(Map<String, String> values) {
        this.values = values;
    }

    static BackupManifest create(String appVersion, String schemaVersion, Map<String, Long> rowCounts, long fileCount) {
        Map<String, String> values = new LinkedHashMap<>();
        values.put("format", FORMAT);
        values.put("app", APP);
        values.put("appVersion", appVersion == null ? "unknown" : appVersion);
        values.put("schemaVersion", schemaVersion == null ? "unknown" : schemaVersion);
        values.put("createdAt", Instant.now().toString());
        values.put("fileCount", String.valueOf(fileCount));
        new TreeMap<>(rowCounts).forEach((table, count) -> values.put(ROWS_PREFIX + table, String.valueOf(count)));
        return new BackupManifest(values);
    }

    void writeTo(ZipOutputStream zip) throws IOException {
        zip.putNextEntry(new ZipEntry(ENTRY_NAME));
        zip.write(FlatJson.write(values).getBytes(StandardCharsets.UTF_8));
        zip.closeEntry();
    }

    static BackupManifest readFrom(ZipFile zip) throws IOException {
        ZipEntry entry = zip.getEntry(ENTRY_NAME);
        if (entry == null) {
            throw new BackupException(BackupException.Kind.INVALID,
                    "This is not a complete Booklore backup (manifest.json is missing). The file may be damaged or cut short.");
        }
        try (InputStream in = zip.getInputStream(entry)) {
            String json = new String(in.readAllBytes(), StandardCharsets.UTF_8);
            return new BackupManifest(FlatJson.read(json));
        } catch (IllegalArgumentException e) {
            throw new BackupException(BackupException.Kind.INVALID, "The backup manifest is unreadable: " + e.getMessage());
        }
    }

    String get(String key) {
        return values.get(key);
    }

    String format() {
        return values.get("format");
    }

    String app() {
        return values.get("app");
    }

    String appVersion() {
        return values.get("appVersion");
    }

    String schemaVersion() {
        return values.get("schemaVersion");
    }

    String createdAt() {
        return values.get("createdAt");
    }

    Map<String, Long> rowCounts() {
        Map<String, Long> counts = new TreeMap<>();
        values.forEach((key, value) -> {
            if (key.startsWith(ROWS_PREFIX)) {
                try {
                    counts.put(key.substring(ROWS_PREFIX.length()), Long.parseLong(value));
                } catch (NumberFormatException e) {
                    throw new BackupException(BackupException.Kind.INVALID, "The backup manifest has a bad row count for " + key);
                }
            }
        });
        return counts;
    }
}

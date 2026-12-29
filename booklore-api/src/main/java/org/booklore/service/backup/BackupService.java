package org.booklore.service.backup;

import org.booklore.config.AppProperties;
import org.booklore.exception.ApiError;
import org.booklore.model.enums.AuditAction;
import org.booklore.service.audit.AuditService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;

import javax.sql.DataSource;
import java.io.BufferedOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.locks.ReentrantLock;
import java.util.zip.Deflater;
import java.util.zip.ZipFile;
import java.util.zip.ZipOutputStream;

/**
 * Exports the whole database and the files it refers to as one zip, and restores such a zip into a fresh,
 * empty instance. Book files themselves are not part of a backup.
 */
@Service
public class BackupService {

    private static final Logger log = LoggerFactory.getLogger(BackupService.class);

    public record ImportResult(
            int tables,
            long rows,
            long files,
            String backupAppVersion,
            String backupCreatedAt,
            List<String> warnings
    ) {
    }

    private final DataSource dataSource;
    private final AppProperties appProperties;
    private final AuditService auditService;
    private final ReentrantLock importLock = new ReentrantLock();

    public BackupService(DataSource dataSource, AppProperties appProperties, AuditService auditService) {
        this.dataSource = dataSource;
        this.appProperties = appProperties;
        this.auditService = auditService;
    }

    /** Streams a complete backup to the given stream. The backup has a manifest only when it finished. */
    public void writeBackup(OutputStream out) throws IOException {
        Path dataDir = Paths.get(appProperties.getPathConfig());
        try (ZipOutputStream zip = new ZipOutputStream(new BufferedOutputStream(out))) {
            DatabaseBackupExporter.Result database = new DatabaseBackupExporter(dataSource).export(zip);
            zip.setLevel(Deflater.BEST_SPEED);   // images are already compressed
            long files = BackupFiles.export(dataDir, zip);
            BackupManifest.create(appProperties.getVersion(), database.schemaVersion(), database.rowCounts(), files).writeTo(zip);
            log.info("Backup written: {} tables, {} files", database.rowCounts().size(), files);
        } catch (SQLException e) {
            log.error("Backup failed while reading the database", e);
            throw new IOException("Backup failed while reading the database: " + e.getMessage(), e);
        } catch (BackupException e) {
            log.error("Backup failed: {}", e.getMessage());
            throw new IOException(e.getMessage(), e);
        }
    }

    /** Restores an uploaded backup into this instance, which must be empty. All or nothing for the database. */
    public ImportResult importBackup(MultipartFile upload) {
        if (!importLock.tryLock()) {
            throw ApiError.CONFLICT.createException("A restore is already running");
        }
        Path temp = null;
        try {
            temp = Files.createTempFile("booklore-restore-", ".zip");
            upload.transferTo(temp);
            try (ZipFile zip = new ZipFile(temp.toFile())) {
                BackupManifest manifest = BackupManifest.readFrom(zip);
                requireBooklorePackage(manifest);

                List<String> warnings = new ArrayList<>();
                checkSchemaVersion(manifest, currentSchemaVersion(), warnings);

                DatabaseBackupImporter.Result database = new DatabaseBackupImporter(dataSource).restore(zip, manifest);
                warnings.addAll(database.warnings());

                // The database is restored and committed; a problem with a single image must not undo it
                BackupFiles.Result files = BackupFiles.restore(zip, Paths.get(appProperties.getPathConfig()));
                warnings.addAll(files.warnings());

                log.info("Backup restored: {} tables, {} rows, {} files", database.tables(), database.rows(), files.files());
                auditService.log(AuditAction.BACKUP_IMPORTED, "Restored a backup made on " + manifest.createdAt());
                return new ImportResult(database.tables(), database.rows(), files.files(),
                        manifest.appVersion(), manifest.createdAt(), warnings);
            }
        } catch (BackupException e) {
            log.warn("Restore refused or failed: {}", e.getMessage());
            throw toApiException(e);
        } catch (java.util.zip.ZipException e) {
            throw ApiError.INVALID_INPUT.createException("The file is not a valid backup zip: " + e.getMessage());
        } catch (IOException | SQLException e) {
            log.error("Restore failed", e);
            throw ApiError.INTERNAL_SERVER_ERROR.createException("The restore failed and nothing was changed: " + e.getMessage());
        } finally {
            if (temp != null) {
                try {
                    Files.deleteIfExists(temp);
                } catch (IOException ignored) {
                    // the operating system clears the temp folder eventually
                }
            }
            importLock.unlock();
        }
    }

    private String currentSchemaVersion() throws SQLException {
        try (Connection conn = dataSource.getConnection()) {
            return BackupSchema.schemaVersion(conn);
        }
    }

    private static void requireBooklorePackage(BackupManifest manifest) {
        if (!BackupManifest.APP.equals(manifest.app()) || !BackupManifest.FORMAT.equals(manifest.format())) {
            throw new BackupException(BackupException.Kind.INVALID,
                    "This is not a Booklore backup, or it was made in a backup format this version does not understand.");
        }
    }

    /** A backup can be restored into the same or a newer database version, never into an older one. */
    static void checkSchemaVersion(BackupManifest manifest, String current, List<String> warnings) {
        String backup = manifest.schemaVersion();
        if (backup == null || backup.equals("unknown") || current == null) {
            throw new BackupException(BackupException.Kind.INVALID,
                    "The database version of this backup or of this instance cannot be determined, so it cannot be restored safely.");
        }
        int comparison;
        try {
            comparison = Integer.compare(Integer.parseInt(backup), Integer.parseInt(current));
        } catch (NumberFormatException e) {
            comparison = backup.equals(current) ? 0 : 1;
        }
        if (comparison > 0) {
            throw new BackupException(BackupException.Kind.INVALID, "This backup comes from a newer Booklore (database version "
                    + backup + "; this instance has " + current + "). Update this instance to the same version first.");
        }
        if (comparison < 0) {
            warnings.add("This backup was made by an older Booklore (database version " + backup + "; this instance has "
                    + current + "). Settings added since then start with their default values.");
        }
    }

    private static RuntimeException toApiException(BackupException e) {
        return switch (e.getKind()) {
            case INVALID -> ApiError.INVALID_INPUT.createException(e.getMessage());
            case CONFLICT -> ApiError.CONFLICT.createException(e.getMessage());
            case FAILED -> ApiError.INTERNAL_SERVER_ERROR.createException(e.getMessage());
        };
    }
}

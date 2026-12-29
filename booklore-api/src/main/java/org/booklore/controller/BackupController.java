package org.booklore.controller;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.booklore.exception.ApiError;
import org.booklore.model.enums.AuditAction;
import org.booklore.service.audit.AuditService;
import org.booklore.service.backup.BackupService;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.servlet.mvc.method.annotation.StreamingResponseBody;

import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;

@Tag(name = "Backup", description = "Export the database and its files, and restore them into a fresh instance")
@RestController
@RequestMapping("/api/v1/backup")
@PreAuthorize("@securityUtil.isAdmin()")
public class BackupController {

    private static final DateTimeFormatter FILE_NAME_TIME = DateTimeFormatter.ofPattern("yyyy-MM-dd-HHmm");

    private final BackupService backupService;
    private final AuditService auditService;

    public BackupController(BackupService backupService, AuditService auditService) {
        this.backupService = backupService;
        this.auditService = auditService;
    }

    @Operation(summary = "Export a backup",
            description = "Download one zip with the whole database and the images and other data files. Book files are not included. "
                    + "The zip holds password hashes and tokens, so keep it private.")
    @GetMapping("/export")
    public ResponseEntity<StreamingResponseBody> export() {
        auditService.log(AuditAction.BACKUP_EXPORTED, "Downloaded a backup of the database");
        String fileName = "booklore-backup-" + LocalDateTime.now().format(FILE_NAME_TIME) + ".zip";
        ContentDisposition disposition = ContentDisposition.attachment().filename(fileName, StandardCharsets.UTF_8).build();
        return ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_DISPOSITION, disposition.toString())
                .contentType(MediaType.parseMediaType("application/zip"))
                .body(backupService::writeBackup);
    }

    @Operation(summary = "Restore a backup",
            description = "Replaces everything in this instance with the contents of a backup. Only works on a fresh, empty instance.")
    @PostMapping(value = "/import", consumes = "multipart/form-data")
    public BackupService.ImportResult importBackup(
            @Parameter(description = "The backup zip") @RequestParam("file") MultipartFile file,
            @Parameter(description = "Must be true: confirms that the current accounts and settings are replaced") @RequestParam("confirm") boolean confirm) {
        if (!confirm) {
            throw ApiError.INVALID_INPUT.createException("Confirm that restoring replaces everything on this instance");
        }
        if (file.isEmpty()) {
            throw ApiError.INVALID_INPUT.createException("No backup file was uploaded");
        }
        return backupService.importBackup(file);
    }
}

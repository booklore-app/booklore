package org.booklore.service.backup;

/**
 * A backup could not be created or restored. The kind says who is to blame, so the API can answer
 * with the right status: a bad file, an instance that cannot take the backup, or a failure on our side.
 */
public class BackupException extends RuntimeException {

    public enum Kind {INVALID, CONFLICT, FAILED}

    private final Kind kind;

    public BackupException(Kind kind, String message) {
        super(message);
        this.kind = kind;
    }

    public BackupException(Kind kind, String message, Throwable cause) {
        super(message, cause);
        this.kind = kind;
    }

    public Kind getKind() {
        return kind;
    }
}

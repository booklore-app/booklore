package org.booklore.service.backup;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class BackupServiceVersionTest {

    private static BackupManifest manifestWith(String schemaVersion) {
        return BackupManifest.create("2.3.1", schemaVersion, Map.of(), 0);
    }

    @Test
    void sameVersionIsAcceptedQuietly() {
        List<String> warnings = new ArrayList<>();
        BackupService.checkSchemaVersion(manifestWith("134"), "134", warnings);
        assertTrue(warnings.isEmpty());
    }

    @Test
    void anOlderBackupIsAcceptedWithAWarning() {
        List<String> warnings = new ArrayList<>();
        BackupService.checkSchemaVersion(manifestWith("120"), "134", warnings);
        assertEquals(1, warnings.size());
        assertTrue(warnings.get(0).contains("120") && warnings.get(0).contains("134"));
    }

    @Test
    void aNewerBackupIsRefused() {
        BackupException e = assertThrows(BackupException.class,
                () -> BackupService.checkSchemaVersion(manifestWith("135"), "134", new ArrayList<>()));
        assertEquals(BackupException.Kind.INVALID, e.getKind());
        assertTrue(e.getMessage().contains("newer"));
    }

    @Test
    void numbersAreComparedAsNumbersNotText() {
        // as text "99" would sort after "134"
        BackupException e = assertThrows(BackupException.class,
                () -> BackupService.checkSchemaVersion(manifestWith("134"), "99", new ArrayList<>()));
        assertTrue(e.getMessage().contains("newer"));
        List<String> warnings = new ArrayList<>();
        BackupService.checkSchemaVersion(manifestWith("99"), "134", warnings);
        assertEquals(1, warnings.size());
    }

    @Test
    void anUnknownVersionOnEitherSideIsRefused() {
        assertThrows(BackupException.class,
                () -> BackupService.checkSchemaVersion(manifestWith("unknown"), "134", new ArrayList<>()));
        assertThrows(BackupException.class,
                () -> BackupService.checkSchemaVersion(manifestWith("134"), null, new ArrayList<>()));
    }

    @Test
    void versionsThatAreNotNumbersMustMatchExactly() {
        BackupService.checkSchemaVersion(manifestWith("1.2"), "1.2", new ArrayList<>());
        assertThrows(BackupException.class,
                () -> BackupService.checkSchemaVersion(manifestWith("1.2"), "1.3", new ArrayList<>()));
    }
}

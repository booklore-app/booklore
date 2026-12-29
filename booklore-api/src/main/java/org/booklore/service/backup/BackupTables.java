package org.booklore.service.backup;

import java.util.Collection;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;

/** Decides what goes into a backup. */
final class BackupTables {

    private BackupTables() {
    }

    /** Never exported and never touched on restore: the migration history, and the key that signs login tokens. */
    static final Set<String> NEVER_TOUCHED = Set.of("flyway_schema_history", "jwt_secret");

    /**
     * Temporary or rebuildable data. Not exported, and emptied on restore, so no old login session,
     * sync snapshot or half-finished job survives next to the restored accounts.
     */
    static final Set<String> RUNTIME_TABLES = Set.of(
            "refresh_token",
            "oidc_session",
            "bookdrop_file",
            "metadata_fetch_jobs",
            "metadata_fetch_proposals",
            "kobo_library_snapshot",
            "kobo_library_snapshot_book",
            "tasks"
    );

    /** A backup can only be restored while these tables are empty. */
    static final List<String> MUST_BE_EMPTY = List.of("book", "library");

    /** Folders of the data directory that belong in a backup. Caches and downloaded tools do not. */
    static final List<String> FILE_FOLDERS = List.of(
            "images", "author-images", "backgrounds", "icons", "custom-fonts", "metadata_backup"
    );

    /**
     * Every table that stays out of the backup: the two fixed lists above, plus any table that points at one
     * of them (and so on, until nothing more is found). Keeping such a table would leave rows pointing at
     * data that is no longer there. Worked out from the foreign keys of the running database, so it also
     * holds for tables added by later versions.
     */
    static Set<String> excluded(Collection<String> tables, List<BackupSchema.ForeignKey> foreignKeys) {
        Set<String> excluded = new TreeSet<>();
        for (String table : tables) {
            if (NEVER_TOUCHED.contains(table) || RUNTIME_TABLES.contains(table)) {
                excluded.add(table);
            }
        }
        boolean changed = true;
        while (changed) {
            changed = false;
            for (BackupSchema.ForeignKey fk : foreignKeys) {
                if (excluded.contains(fk.parentTable()) && tables.contains(fk.table()) && excluded.add(fk.table())) {
                    changed = true;
                }
            }
        }
        return excluded;
    }

    /** The excluded tables that a restore empties. The ones that are never touched are left exactly as they are. */
    static Set<String> emptiedOnRestore(Set<String> excluded) {
        Set<String> emptied = new TreeSet<>(excluded);
        emptied.removeAll(NEVER_TOUCHED);
        return emptied;
    }
}

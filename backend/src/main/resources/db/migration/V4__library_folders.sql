-- =============================================================================
-- V4: Multi-folder support per library & last_scanned_at tracking
-- =============================================================================

CREATE TABLE library_folders (
    id          INTEGER PRIMARY KEY AUTOINCREMENT,
    library_id  INTEGER NOT NULL REFERENCES libraries(id) ON DELETE CASCADE,
    path        TEXT NOT NULL,
    created_at  TEXT NOT NULL DEFAULT (strftime('%Y-%m-%dT%H:%M:%fZ', 'now')),
    UNIQUE (library_id, path)
);

CREATE INDEX idx_library_folders_library ON library_folders(library_id);

INSERT OR IGNORE INTO library_folders (library_id, path)
SELECT id, TRIM(watch_path)
FROM libraries
WHERE watch_path IS NOT NULL AND TRIM(watch_path) != '';

ALTER TABLE libraries ADD COLUMN last_scanned_at TEXT;

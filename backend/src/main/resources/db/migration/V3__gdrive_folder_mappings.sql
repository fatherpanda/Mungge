-- V3: Google Drive encrypted folder hierarchy cache and cleanup of accumulated SKIPPED_DUPLICATE jobs

CREATE TABLE IF NOT EXISTS gdrive_folders (
    id INTEGER PRIMARY KEY AUTOINCREMENT,
    root_folder_id TEXT NOT NULL,
    library_id INTEGER NOT NULL REFERENCES libraries(id) ON DELETE CASCADE,
    relative_dir_path TEXT NOT NULL,
    encrypted_folder_name TEXT NOT NULL,
    gdrive_folder_id TEXT NOT NULL,
    created_at TEXT NOT NULL DEFAULT (strftime('%Y-%m-%dT%H:%M:%fZ', 'now')),
    UNIQUE (root_folder_id, library_id, relative_dir_path)
);

DELETE FROM ingest_jobs WHERE status = 'SKIPPED_DUPLICATE';

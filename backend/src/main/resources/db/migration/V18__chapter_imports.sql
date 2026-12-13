ALTER TABLE chapters ADD COLUMN content_version INTEGER NOT NULL DEFAULT 1;
ALTER TABLE chapters ADD COLUMN manually_placed INTEGER NOT NULL DEFAULT 0;

CREATE TABLE chapter_imports (
    id TEXT PRIMARY KEY,
    series_id INTEGER NOT NULL REFERENCES series(id) ON DELETE CASCADE,
    user_id INTEGER NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    original_filename TEXT NOT NULL,
    action TEXT NOT NULL CHECK (action IN ('ADD','RELINK','REPLACE')),
    target_chapter_id INTEGER,
    target_version INTEGER,
    status TEXT NOT NULL CHECK (status IN ('STAGED','READY','DONE','FAILED')),
    checksum TEXT,
    new_pages INTEGER,
    old_pages INTEGER,
    page_layout TEXT,
    suggested_volume REAL,
    suggested_chapter REAL,
    result_chapter_id INTEGER,
    error TEXT,
    updated_at INTEGER NOT NULL
);
CREATE INDEX idx_chapter_imports_expiry ON chapter_imports(status, updated_at);

ALTER TABLE chapter_imports ADD COLUMN previous_local_path TEXT;
ALTER TABLE chapter_imports ADD COLUMN previous_drive_file_id TEXT;
ALTER TABLE chapter_imports ADD COLUMN previous_encrypted_name TEXT;
ALTER TABLE chapter_imports ADD COLUMN previous_key_id TEXT;

CREATE TABLE chapter_import_cleanup (
    id TEXT PRIMARY KEY,
    storage_type TEXT NOT NULL,
    local_path TEXT,
    drive_file_id TEXT,
    encrypted_name TEXT,
    key_id TEXT,
    due_at INTEGER NOT NULL
);

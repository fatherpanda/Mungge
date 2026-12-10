ALTER TABLE chapter_pages ADD COLUMN thumbnail_generated INTEGER NOT NULL DEFAULT 0
    CHECK (thumbnail_generated IN (0, 1));

CREATE TABLE chapter_thumbnail_bundles (
    chapter_id INTEGER PRIMARY KEY REFERENCES chapters(id) ON DELETE CASCADE,
    gdrive_file_id TEXT NOT NULL,
    encrypted_name TEXT NOT NULL,
    key_id TEXT NOT NULL
);

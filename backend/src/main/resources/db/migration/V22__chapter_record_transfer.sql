CREATE TABLE import_page_matches (
    import_id TEXT NOT NULL REFERENCES chapter_imports(id) ON DELETE CASCADE,
    old_page INTEGER NOT NULL,
    new_page INTEGER NOT NULL,
    PRIMARY KEY (import_id, old_page),
    UNIQUE (import_id, new_page)
);

CREATE TABLE archived_reading_records (
    id INTEGER PRIMARY KEY,
    chapter_id INTEGER NOT NULL REFERENCES chapters(id) ON DELETE CASCADE,
    user_id INTEGER NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    content_version INTEGER NOT NULL,
    kind TEXT NOT NULL CHECK (kind IN ('POSITION', 'BOOKMARK')),
    page_number INTEGER NOT NULL,
    label TEXT,
    recorded_at TEXT NOT NULL,
    archived_at TEXT NOT NULL DEFAULT (strftime('%Y-%m-%dT%H:%M:%fZ', 'now'))
);
CREATE INDEX idx_archived_reader ON archived_reading_records(chapter_id, user_id, content_version);

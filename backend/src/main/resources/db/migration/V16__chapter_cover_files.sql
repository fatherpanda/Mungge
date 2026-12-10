CREATE TABLE chapter_cover_files (
    chapter_id      INTEGER PRIMARY KEY REFERENCES chapters(id) ON DELETE CASCADE,
    suffix          TEXT NOT NULL CHECK (suffix IN ('.cover.jpg', '.cover.jpeg', '.cover.png')),
    checksum        TEXT NOT NULL,
    local_path      TEXT NOT NULL,
    thumbnail_path  TEXT NOT NULL,
    gdrive_file_id  TEXT,
    encrypted_name  TEXT,
    key_id          TEXT,
    remote_checksum TEXT
);

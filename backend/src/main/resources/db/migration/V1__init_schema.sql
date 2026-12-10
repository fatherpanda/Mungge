-- =============================================================================
-- manhwa-cloud V1 Initial Schema (SQLite WAL)
-- =============================================================================

-- 1. Libraries
CREATE TABLE libraries (
    id                          INTEGER PRIMARY KEY AUTOINCREMENT,
    name                        TEXT NOT NULL UNIQUE,
    type                        TEXT NOT NULL DEFAULT 'MANGA'
                                CHECK (type IN ('MANGA', 'COMIC', 'WEBTOON')),
    grouping_mode               TEXT NOT NULL DEFAULT 'AUTO_SERIES'
                                CHECK (grouping_mode IN ('AUTO_SERIES', 'MANUAL_FLAT')),
    default_storage_type        TEXT NOT NULL DEFAULT 'LOCAL'
                                CHECK (default_storage_type IN ('LOCAL', 'GDRIVE_ENC')),
    watch_path                  TEXT,
    delete_source_after_ingest  INTEGER NOT NULL DEFAULT 0 CHECK (delete_source_after_ingest IN (0, 1)),
    created_at                  TEXT NOT NULL DEFAULT (strftime('%Y-%m-%dT%H:%M:%fZ', 'now')),
    updated_at                  TEXT NOT NULL DEFAULT (strftime('%Y-%m-%dT%H:%M:%fZ', 'now'))
);

-- 2. Series
CREATE TABLE series (
    id                  INTEGER PRIMARY KEY AUTOINCREMENT,
    library_id          INTEGER NOT NULL REFERENCES libraries(id) ON DELETE CASCADE,
    title               TEXT NOT NULL,
    sort_title          TEXT NOT NULL,
    localized_title     TEXT,
    summary             TEXT,
    author              TEXT,
    artist              TEXT,
    publisher           TEXT,
    publication_status  TEXT NOT NULL DEFAULT 'ONGOING'
                        CHECK (publication_status IN ('ONGOING', 'COMPLETED', 'HIATUS')),
    age_rating          TEXT NOT NULL DEFAULT 'EVERYONE'
                        CHECK (age_rating IN ('EVERYONE', 'TEEN', 'MATURE', 'ADULT')),
    cover_path          TEXT,
    total_pages         INTEGER NOT NULL DEFAULT 0,
    created_at          TEXT NOT NULL DEFAULT (strftime('%Y-%m-%dT%H:%M:%fZ', 'now')),
    updated_at          TEXT NOT NULL DEFAULT (strftime('%Y-%m-%dT%H:%M:%fZ', 'now'))
);

-- 3. Volumes
CREATE TABLE volumes (
    id              INTEGER PRIMARY KEY AUTOINCREMENT,
    series_id       INTEGER NOT NULL REFERENCES series(id) ON DELETE CASCADE,
    volume_number   REAL NOT NULL DEFAULT 0,
    name            TEXT NOT NULL,
    cover_path      TEXT,
    created_at      TEXT NOT NULL DEFAULT (strftime('%Y-%m-%dT%H:%M:%fZ', 'now')),
    updated_at      TEXT NOT NULL DEFAULT (strftime('%Y-%m-%dT%H:%M:%fZ', 'now'))
);

-- 4. Chapters (Storage Abstraction Core)
CREATE TABLE chapters (
    id                  INTEGER PRIMARY KEY AUTOINCREMENT,
    library_id          INTEGER NOT NULL REFERENCES libraries(id) ON DELETE CASCADE,
    volume_id           INTEGER NOT NULL REFERENCES volumes(id) ON DELETE CASCADE,
    series_id           INTEGER NOT NULL REFERENCES series(id) ON DELETE CASCADE,
    chapter_number      REAL NOT NULL DEFAULT 0,
    title               TEXT NOT NULL,
    total_pages         INTEGER NOT NULL DEFAULT 0,
    file_size           INTEGER NOT NULL DEFAULT 0,
    file_format         TEXT NOT NULL CHECK (file_format IN ('CBZ', 'CBR', 'CB7')),
    storage_type        TEXT NOT NULL DEFAULT 'LOCAL'
                        CHECK (storage_type IN ('LOCAL', 'GDRIVE_ENC')),
    local_path          TEXT,
    gdrive_file_id      TEXT,
    encrypted_name      TEXT,
    key_id              TEXT,
    original_filename   TEXT NOT NULL,
    original_checksum   TEXT NOT NULL,
    is_cached           INTEGER NOT NULL DEFAULT 0 CHECK (is_cached IN (0, 1)),
    cached_at           TEXT,
    last_accessed_at    TEXT,
    cover_path          TEXT,
    created_at          TEXT NOT NULL DEFAULT (strftime('%Y-%m-%dT%H:%M:%fZ', 'now')),
    updated_at          TEXT NOT NULL DEFAULT (strftime('%Y-%m-%dT%H:%M:%fZ', 'now')),
    UNIQUE (library_id, original_checksum)
);

-- 5. Chapter Pages
CREATE TABLE chapter_pages (
    id                  INTEGER PRIMARY KEY AUTOINCREMENT,
    chapter_id          INTEGER NOT NULL REFERENCES chapters(id) ON DELETE CASCADE,
    page_number         INTEGER NOT NULL,
    entry_name          TEXT NOT NULL,
    width               INTEGER NOT NULL DEFAULT 0,
    height              INTEGER NOT NULL DEFAULT 0,
    is_double_spread    INTEGER NOT NULL DEFAULT 0 CHECK (is_double_spread IN (0, 1)),
    UNIQUE (chapter_id, page_number)
);

-- 6. Users
CREATE TABLE users (
    id              INTEGER PRIMARY KEY AUTOINCREMENT,
    username        TEXT NOT NULL UNIQUE,
    password_hash   TEXT NOT NULL,
    role            TEXT NOT NULL DEFAULT 'USER' CHECK (role IN ('ADMIN', 'USER')),
    token_version   INTEGER NOT NULL DEFAULT 0,
    api_key_hash    TEXT UNIQUE,
    max_age_rating  TEXT NOT NULL DEFAULT 'ADULT'
                    CHECK (max_age_rating IN ('EVERYONE', 'TEEN', 'MATURE', 'ADULT')),
    created_at      TEXT NOT NULL DEFAULT (strftime('%Y-%m-%dT%H:%M:%fZ', 'now')),
    updated_at      TEXT NOT NULL DEFAULT (strftime('%Y-%m-%dT%H:%M:%fZ', 'now'))
);

-- 7. User Library Access (RBAC)
CREATE TABLE user_library_access (
    user_id     INTEGER NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    library_id  INTEGER NOT NULL REFERENCES libraries(id) ON DELETE CASCADE,
    PRIMARY KEY (user_id, library_id)
);

-- 8. Reader Settings (Hierarchical Inheritance; user_id=0 sentinel for shared/admin defaults)
CREATE TABLE reader_settings (
    id                  INTEGER PRIMARY KEY AUTOINCREMENT,
    scope_type          TEXT NOT NULL CHECK (scope_type IN ('LIBRARY', 'SERIES', 'CHAPTER')),
    scope_id            INTEGER NOT NULL,
    user_id             INTEGER NOT NULL DEFAULT 0,
    device_key          TEXT NOT NULL DEFAULT 'DEFAULT',
    read_direction      TEXT CHECK (read_direction IS NULL OR read_direction IN ('RTL', 'LTR', 'TB')),
    page_size           INTEGER CHECK (page_size IS NULL OR page_size IN (1, 2)),
    first_page_single   INTEGER CHECK (first_page_single IS NULL OR first_page_single IN (0, 1)),
    page_effect         TEXT CHECK (page_effect IS NULL OR page_effect IN ('slide', 'fade', 'none')),
    webtoon_width       TEXT,
    background_theme    TEXT,
    created_at          TEXT NOT NULL DEFAULT (strftime('%Y-%m-%dT%H:%M:%fZ', 'now')),
    updated_at          TEXT NOT NULL DEFAULT (strftime('%Y-%m-%dT%H:%M:%fZ', 'now')),
    UNIQUE (scope_type, scope_id, user_id, device_key)
);

-- 9. Reading Progress (No redundant series_id; PK (user_id, chapter_id))
CREATE TABLE reading_progress (
    user_id         INTEGER NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    chapter_id      INTEGER NOT NULL REFERENCES chapters(id) ON DELETE CASCADE,
    current_page    INTEGER NOT NULL DEFAULT 0,
    total_pages     INTEGER NOT NULL DEFAULT 0,
    is_completed    INTEGER NOT NULL DEFAULT 0 CHECK (is_completed IN (0, 1)),
    completed_at    TEXT,
    last_read_at    TEXT NOT NULL DEFAULT (strftime('%Y-%m-%dT%H:%M:%fZ', 'now')),
    PRIMARY KEY (user_id, chapter_id)
);

-- 10. Tags & Series Tags
CREATE TABLE tags (
    id          INTEGER PRIMARY KEY AUTOINCREMENT,
    name        TEXT NOT NULL UNIQUE,
    created_at  TEXT NOT NULL DEFAULT (strftime('%Y-%m-%dT%H:%M:%fZ', 'now'))
);

CREATE TABLE series_tags (
    series_id   INTEGER NOT NULL REFERENCES series(id) ON DELETE CASCADE,
    tag_id      INTEGER NOT NULL REFERENCES tags(id) ON DELETE CASCADE,
    PRIMARY KEY (series_id, tag_id)
);

-- 11. Collections & Collection Series
CREATE TABLE collections (
    id          INTEGER PRIMARY KEY AUTOINCREMENT,
    user_id     INTEGER NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    name        TEXT NOT NULL,
    description TEXT,
    is_promoted INTEGER NOT NULL DEFAULT 0 CHECK (is_promoted IN (0, 1)),
    cover_path  TEXT,
    created_at  TEXT NOT NULL DEFAULT (strftime('%Y-%m-%dT%H:%M:%fZ', 'now')),
    updated_at  TEXT NOT NULL DEFAULT (strftime('%Y-%m-%dT%H:%M:%fZ', 'now')),
    UNIQUE (user_id, name)
);

CREATE TABLE collection_series (
    collection_id   INTEGER NOT NULL REFERENCES collections(id) ON DELETE CASCADE,
    series_id       INTEGER NOT NULL REFERENCES series(id) ON DELETE CASCADE,
    sort_order      INTEGER NOT NULL DEFAULT 0,
    PRIMARY KEY (collection_id, series_id)
);

-- 12. Reading Lists & Items
CREATE TABLE reading_lists (
    id          INTEGER PRIMARY KEY AUTOINCREMENT,
    user_id     INTEGER NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    name        TEXT NOT NULL,
    description TEXT,
    is_promoted INTEGER NOT NULL DEFAULT 0 CHECK (is_promoted IN (0, 1)),
    created_at  TEXT NOT NULL DEFAULT (strftime('%Y-%m-%dT%H:%M:%fZ', 'now')),
    updated_at  TEXT NOT NULL DEFAULT (strftime('%Y-%m-%dT%H:%M:%fZ', 'now')),
    UNIQUE (user_id, name)
);

CREATE TABLE reading_list_items (
    id              INTEGER PRIMARY KEY AUTOINCREMENT,
    reading_list_id INTEGER NOT NULL REFERENCES reading_lists(id) ON DELETE CASCADE,
    chapter_id      INTEGER NOT NULL REFERENCES chapters(id) ON DELETE CASCADE,
    sort_order      INTEGER NOT NULL DEFAULT 0,
    UNIQUE (reading_list_id, chapter_id)
);

-- 13. Smart Filters
CREATE TABLE smart_filters (
    id          INTEGER PRIMARY KEY AUTOINCREMENT,
    user_id     INTEGER NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    name        TEXT NOT NULL,
    filter_json TEXT NOT NULL,
    created_at  TEXT NOT NULL DEFAULT (strftime('%Y-%m-%dT%H:%M:%fZ', 'now')),
    updated_at  TEXT NOT NULL DEFAULT (strftime('%Y-%m-%dT%H:%M:%fZ', 'now')),
    UNIQUE (user_id, name)
);

-- 14. OAuth Tokens (Encrypted at rest with master key)
CREATE TABLE oauth_tokens (
    id                  INTEGER PRIMARY KEY AUTOINCREMENT,
    provider            TEXT NOT NULL UNIQUE DEFAULT 'GOOGLE_DRIVE',
    access_token_enc    TEXT NOT NULL,
    refresh_token_enc   TEXT NOT NULL,
    expires_at          TEXT,
    root_folder_id      TEXT,
    backup_folder_id    TEXT,
    updated_at          TEXT NOT NULL DEFAULT (strftime('%Y-%m-%dT%H:%M:%fZ', 'now'))
);

-- 15. Ingest Jobs (2-Phase Watch Folder State Machine)
CREATE TABLE ingest_jobs (
    id                  INTEGER PRIMARY KEY AUTOINCREMENT,
    library_id          INTEGER NOT NULL REFERENCES libraries(id) ON DELETE CASCADE,
    source_path         TEXT NOT NULL,
    original_filename   TEXT NOT NULL,
    original_checksum   TEXT,
    encrypted_name      TEXT,
    gdrive_file_id      TEXT,
    status              TEXT NOT NULL DEFAULT 'PENDING'
                        CHECK (status IN ('PENDING', 'EXTRACTING', 'UPLOADING', 'UPLOADED', 'DONE', 'SKIPPED_DUPLICATE', 'FAILED')),
    retry_count         INTEGER NOT NULL DEFAULT 0,
    error_message       TEXT,
    created_at          TEXT NOT NULL DEFAULT (strftime('%Y-%m-%dT%H:%M:%fZ', 'now')),
    updated_at          TEXT NOT NULL DEFAULT (strftime('%Y-%m-%dT%H:%M:%fZ', 'now'))
);

-- 16. Backup History (DR Encrypted DB Snapshots)
CREATE TABLE backup_history (
    id              INTEGER PRIMARY KEY AUTOINCREMENT,
    filename        TEXT NOT NULL,
    gdrive_file_id  TEXT,
    file_size       INTEGER NOT NULL DEFAULT 0,
    status          TEXT NOT NULL CHECK (status IN ('SUCCESS', 'FAILED')),
    error_message   TEXT,
    created_at      TEXT NOT NULL DEFAULT (strftime('%Y-%m-%dT%H:%M:%fZ', 'now'))
);

-- =============================================================================
-- Indexes
-- =============================================================================
CREATE INDEX idx_series_library_id ON series(library_id);
CREATE INDEX idx_series_sort_title ON series(sort_title);
CREATE INDEX idx_series_updated_at ON series(updated_at DESC);

CREATE INDEX idx_volumes_series_id ON volumes(series_id, volume_number);

CREATE INDEX idx_chapters_series_id ON chapters(series_id, chapter_number);
CREATE INDEX idx_chapters_volume_id ON chapters(volume_id, chapter_number);
CREATE INDEX idx_chapters_cache_evict ON chapters(is_cached, last_accessed_at);
CREATE INDEX idx_chapters_gdrive_file_id ON chapters(gdrive_file_id);

CREATE INDEX idx_chapter_pages_chapter_id ON chapter_pages(chapter_id, page_number);

CREATE INDEX idx_reader_settings_lookup ON reader_settings(scope_type, scope_id, user_id, device_key);

CREATE INDEX idx_reading_progress_user_last_read ON reading_progress(user_id, last_read_at DESC);
CREATE INDEX idx_reading_progress_chapter_completed ON reading_progress(chapter_id, is_completed, last_read_at);

CREATE INDEX idx_series_tags_tag_id ON series_tags(tag_id);
CREATE INDEX idx_collection_series_series_id ON collection_series(series_id);
CREATE INDEX idx_reading_list_items_list_order ON reading_list_items(reading_list_id, sort_order);

CREATE INDEX idx_ingest_jobs_status ON ingest_jobs(status, created_at);
CREATE INDEX idx_ingest_jobs_library_id ON ingest_jobs(library_id);

CREATE INDEX idx_backup_history_created_at ON backup_history(created_at DESC);

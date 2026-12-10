CREATE TABLE restored_watch_sources (
    library_id     INTEGER NOT NULL REFERENCES libraries(id) ON DELETE CASCADE,
    source_path    TEXT NOT NULL,
    chapter_id     INTEGER NOT NULL REFERENCES chapters(id) ON DELETE CASCADE,
    file_size      INTEGER NOT NULL,
    last_modified  TEXT NOT NULL,
    PRIMARY KEY (library_id, source_path)
);

CREATE INDEX idx_restored_watch_sources_chapter ON restored_watch_sources(chapter_id);

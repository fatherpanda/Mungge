CREATE TABLE reading_progress_revisions (
    user_id     INTEGER NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    chapter_id  INTEGER NOT NULL REFERENCES chapters(id) ON DELETE CASCADE,
    revision    INTEGER NOT NULL,
    PRIMARY KEY (user_id, chapter_id)
);

CREATE INDEX idx_reading_progress_revisions_chapter ON reading_progress_revisions(chapter_id);

INSERT INTO reading_progress_revisions (user_id, chapter_id, revision)
SELECT user_id, chapter_id, 1 FROM reading_progress;

CREATE TRIGGER reading_progress_revision_insert AFTER INSERT ON reading_progress
BEGIN
    INSERT INTO reading_progress_revisions (user_id, chapter_id, revision)
    VALUES (NEW.user_id, NEW.chapter_id, 1)
    ON CONFLICT (user_id, chapter_id) DO UPDATE SET revision = revision + 1;
END;

CREATE TRIGGER reading_progress_revision_update AFTER UPDATE ON reading_progress
BEGIN
    UPDATE reading_progress_revisions SET revision = revision + 1
    WHERE user_id = NEW.user_id AND chapter_id = NEW.chapter_id;
END;

-- Keep the revision after marking a chapter unread so older readers cannot resurrect the deleted progress.
CREATE TRIGGER reading_progress_revision_delete AFTER DELETE ON reading_progress
BEGIN
    UPDATE reading_progress_revisions SET revision = revision + 1
    WHERE user_id = OLD.user_id AND chapter_id = OLD.chapter_id;
END;

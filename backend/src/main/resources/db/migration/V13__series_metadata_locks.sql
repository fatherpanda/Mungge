ALTER TABLE series ADD COLUMN source_title TEXT;
ALTER TABLE series ADD COLUMN title_locked INTEGER NOT NULL DEFAULT 0 CHECK (title_locked IN (0, 1));
ALTER TABLE series ADD COLUMN cover_locked INTEGER NOT NULL DEFAULT 0 CHECK (cover_locked IN (0, 1));

UPDATE series SET source_title = title
WHERE webtoon_folder_path IS NULL
  AND library_id IN (SELECT id FROM libraries WHERE grouping_mode = 'AUTO_SERIES');

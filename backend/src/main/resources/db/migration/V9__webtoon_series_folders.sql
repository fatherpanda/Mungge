ALTER TABLE series ADD COLUMN webtoon_folder_path TEXT;

CREATE UNIQUE INDEX idx_series_webtoon_folder
    ON series(library_id, webtoon_folder_path)
    WHERE webtoon_folder_path IS NOT NULL;

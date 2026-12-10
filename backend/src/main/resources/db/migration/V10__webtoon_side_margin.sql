ALTER TABLE reader_settings ADD COLUMN webtoon_side_margin INTEGER CHECK (webtoon_side_margin BETWEEN 0 AND 40);

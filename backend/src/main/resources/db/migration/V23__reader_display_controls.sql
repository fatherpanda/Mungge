ALTER TABLE reader_settings ADD COLUMN brightness INTEGER CHECK (brightness BETWEEN 50 AND 150);
ALTER TABLE reader_settings ADD COLUMN contrast INTEGER CHECK (contrast BETWEEN 50 AND 150);
ALTER TABLE reader_settings ADD COLUMN gutter INTEGER CHECK (gutter BETWEEN 0 AND 64);
ALTER TABLE reader_settings ADD COLUMN auto_hide_ms INTEGER CHECK (auto_hide_ms BETWEEN 0 AND 30000);

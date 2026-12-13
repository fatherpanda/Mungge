ALTER TABLE reader_settings
    ADD COLUMN fit_mode TEXT CHECK (fit_mode IN ('screen', 'height', 'width'));

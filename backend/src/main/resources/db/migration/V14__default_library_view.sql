ALTER TABLE users ADD COLUMN default_library_view TEXT NOT NULL DEFAULT 'grid'
    CHECK (default_library_view IN ('grid', 'list'));

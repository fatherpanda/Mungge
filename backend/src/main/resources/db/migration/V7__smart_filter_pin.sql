ALTER TABLE smart_filters
    ADD COLUMN is_pinned INTEGER NOT NULL DEFAULT 0 CHECK (is_pinned IN (0, 1));

ALTER TABLE smart_filters
    ADD COLUMN sort_order INTEGER NOT NULL DEFAULT 0;

CREATE INDEX idx_smart_filters_user_pinned ON smart_filters(user_id, is_pinned, sort_order);

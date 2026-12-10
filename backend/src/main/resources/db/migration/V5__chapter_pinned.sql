-- =============================================================================
-- V5: Chapter pin flag (distinguish user-intended permanent local storage vs cache)
-- =============================================================================

ALTER TABLE chapters ADD COLUMN is_pinned INTEGER NOT NULL DEFAULT 0 CHECK (is_pinned IN (0, 1));

ALTER TABLE chapters ADD COLUMN cover_locked INTEGER NOT NULL DEFAULT 0 CHECK (cover_locked IN (0, 1));
ALTER TABLE chapters ADD COLUMN title_locked INTEGER NOT NULL DEFAULT 0 CHECK (title_locked IN (0, 1));
ALTER TABLE chapters ADD COLUMN sort_order_locked INTEGER NOT NULL DEFAULT 0 CHECK (sort_order_locked IN (0, 1));
ALTER TABLE volumes ADD COLUMN cover_locked INTEGER NOT NULL DEFAULT 0 CHECK (cover_locked IN (0, 1));

ALTER TABLE users ADD COLUMN library_access_mode TEXT NOT NULL DEFAULT 'SELECTED'
    CHECK (library_access_mode IN ('ALL', 'SELECTED', 'PENDING'));

-- Only pre-existing accounts with ambiguous grants keep legacy access pending review.
UPDATE users SET library_access_mode = 'PENDING'
WHERE NOT EXISTS (SELECT 1 FROM user_library_access a WHERE a.user_id = users.id);

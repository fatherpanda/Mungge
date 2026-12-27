-- api_key_hash remains the OPDS credential. Preserve existing integrations on upgrade.
ALTER TABLE users ADD COLUMN mihon_key_hash TEXT;
ALTER TABLE users ADD COLUMN koreader_key_hash TEXT;
ALTER TABLE users ADD COLUMN opds_url_last_used TEXT;
CREATE UNIQUE INDEX idx_users_mihon_key ON users(mihon_key_hash);
CREATE UNIQUE INDEX idx_users_koreader_key ON users(koreader_key_hash);

UPDATE users SET mihon_key_hash = api_key_hash, koreader_key_hash = api_key_hash
WHERE api_key_hash IS NOT NULL AND api_key_hash <> '';

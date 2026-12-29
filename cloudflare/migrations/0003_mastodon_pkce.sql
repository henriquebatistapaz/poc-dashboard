-- PKCE: code_verifier cifrado, so no servidor.
ALTER TABLE mastodon_oauth_state ADD COLUMN encrypted_code_verifier TEXT;
INSERT OR IGNORE INTO schema_migrations(version, applied_at) VALUES ('0003', datetime('now'));

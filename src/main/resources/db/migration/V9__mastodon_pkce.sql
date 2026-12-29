-- PKCE: code_verifier cifrado, so no servidor.
ALTER TABLE mastodon_oauth_state ADD COLUMN encrypted_code_verifier VARCHAR(2048);

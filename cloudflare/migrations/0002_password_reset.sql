-- poc-dashboard D1 migration 0002: primeiro acesso / redefinicao de senha
-- (equivalente a migration Flyway V8 do Java; paridade em PARIDADE.md)
ALTER TABLE user_account ADD COLUMN token_version INTEGER NOT NULL DEFAULT 0;
CREATE TABLE IF NOT EXISTS password_reset_token (
  id INTEGER PRIMARY KEY AUTOINCREMENT,
  user_id INTEGER NOT NULL REFERENCES user_account(id),
  token_hash TEXT NOT NULL UNIQUE,
  created_at TEXT NOT NULL,
  expires_at TEXT NOT NULL,
  used_at TEXT
);
CREATE INDEX IF NOT EXISTS idx_password_reset_user ON password_reset_token(user_id, used_at, expires_at);
CREATE TABLE IF NOT EXISTS password_reset_attempt (
  id INTEGER PRIMARY KEY AUTOINCREMENT,
  email TEXT NOT NULL,
  ip TEXT NOT NULL,
  created_at TEXT NOT NULL
);
CREATE INDEX IF NOT EXISTS idx_password_reset_attempt ON password_reset_attempt(email, ip, created_at);
CREATE TABLE IF NOT EXISTS auth_audit (
  id INTEGER PRIMARY KEY AUTOINCREMENT,
  event TEXT NOT NULL,
  email TEXT NOT NULL,
  created_at TEXT NOT NULL
);
CREATE INDEX IF NOT EXISTS idx_auth_audit_created ON auth_audit(created_at DESC, id DESC);
INSERT OR IGNORE INTO schema_migrations(version, applied_at) VALUES ('0002', datetime('now'));

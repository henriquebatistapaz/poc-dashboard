-- poc-dashboard D1 migration 0001 (equivalente as migrations Flyway V1-V7 do Java)
CREATE TABLE IF NOT EXISTS schema_migrations (version TEXT PRIMARY KEY, applied_at TEXT NOT NULL);
CREATE TABLE IF NOT EXISTS collected_item (
  id INTEGER PRIMARY KEY AUTOINCREMENT,
  source TEXT NOT NULL,
  external_id TEXT NOT NULL,
  title TEXT,
  link TEXT NOT NULL,
  published_at TEXT,
  collected_at TEXT NOT NULL,
  UNIQUE(source, external_id)
);
CREATE INDEX IF NOT EXISTS idx_collected_item_collected_at ON collected_item(collected_at DESC, id DESC);
CREATE INDEX IF NOT EXISTS idx_collected_item_source_collected ON collected_item(source, collected_at DESC, id DESC);
CREATE TABLE IF NOT EXISTS collection_run (
  id INTEGER PRIMARY KEY AUTOINCREMENT,
  source TEXT NOT NULL,
  status TEXT NOT NULL,
  created_at TEXT NOT NULL,
  scheduled_at TEXT,
  started_at TEXT,
  finished_at TEXT,
  fetched INTEGER,
  inserted INTEGER,
  duplicates INTEGER,
  error_message TEXT,
  encrypted_input TEXT
);
CREATE INDEX IF NOT EXISTS idx_collection_run_created ON collection_run(created_at DESC, id DESC);
CREATE INDEX IF NOT EXISTS idx_collection_run_schedule ON collection_run(status, scheduled_at);
CREATE TABLE IF NOT EXISTS item_removal (
  id INTEGER PRIMARY KEY AUTOINCREMENT,
  source TEXT NOT NULL,
  external_id TEXT NOT NULL,
  link TEXT NOT NULL,
  reason TEXT NOT NULL,
  removed_by TEXT NOT NULL,
  removed_at TEXT NOT NULL
);
CREATE INDEX IF NOT EXISTS idx_item_removal_source_external ON item_removal(source, external_id);
CREATE TABLE IF NOT EXISTS user_account (
  id INTEGER PRIMARY KEY AUTOINCREMENT,
  email TEXT NOT NULL UNIQUE COLLATE NOCASE,
  password_hash TEXT NOT NULL,
  role TEXT NOT NULL,
  enabled INTEGER NOT NULL DEFAULT 1,
  created_at TEXT NOT NULL
);
CREATE TABLE IF NOT EXISTS mastodon_app (
  instance TEXT PRIMARY KEY,
  client_id TEXT NOT NULL,
  encrypted_client_secret TEXT NOT NULL,
  created_at TEXT NOT NULL
);
CREATE TABLE IF NOT EXISTS mastodon_oauth_state (
  state TEXT PRIMARY KEY,
  user_id TEXT NOT NULL,
  instance TEXT NOT NULL,
  expires_at TEXT NOT NULL
);
CREATE INDEX IF NOT EXISTS idx_mastodon_state_expires ON mastodon_oauth_state(expires_at);
CREATE TABLE IF NOT EXISTS mastodon_connection (
  user_id TEXT PRIMARY KEY,
  instance TEXT NOT NULL,
  encrypted_access_token TEXT NOT NULL,
  created_at TEXT NOT NULL
);
CREATE TABLE IF NOT EXISTS collected_item_outbox (
  sequence INTEGER PRIMARY KEY AUTOINCREMENT,
  event_id TEXT NOT NULL UNIQUE,
  event_key TEXT NOT NULL,
  envelope TEXT NOT NULL
);
CREATE TABLE IF NOT EXISTS login_attempt (
  email TEXT NOT NULL,
  ip TEXT NOT NULL,
  failures INTEGER NOT NULL DEFAULT 0,
  locked_until TEXT,
  updated_at TEXT NOT NULL,
  PRIMARY KEY(email, ip)
);
INSERT OR IGNORE INTO schema_migrations(version, applied_at) VALUES ('0001', datetime('now'));

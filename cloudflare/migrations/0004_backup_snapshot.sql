-- Backup automatico cifrado do D1 (sem segredo no payload, AES-GCM).
CREATE TABLE IF NOT EXISTS backup_snapshot (
  id INTEGER PRIMARY KEY AUTOINCREMENT,
  created_at TEXT NOT NULL,
  payload_encrypted TEXT NOT NULL,
  counts TEXT NOT NULL
);
CREATE INDEX IF NOT EXISTS idx_backup_snapshot_created ON backup_snapshot(created_at DESC);
INSERT OR IGNORE INTO schema_migrations(version, applied_at) VALUES ('0004', datetime('now'));

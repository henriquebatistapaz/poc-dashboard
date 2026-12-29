// Restaura um backup do D1 (JSON sem segredos, de backup-d1.mjs) num banco
// SQLite temporario e confere contagens — prova de restauracao sem tocar
// producao. Uso: node scripts/restore-backup.mjs <backup.json> [saida.sqlite]
// Cópia fora da Cloudflare (pronto, esperando a chave age do Henrique):
//   age -r <chave-publica-age> -o backup.json.age backup.json
//   rclone copy backup.json.age b2:<bucket>/poc-dashboard/   (B2 imutavel/Object Lock)
//   rclone copy backup.json.age hetzner:<storage-box>/poc-dashboard/
// Nenhum dump com segredo: password_hash/token_hash/encrypted_* fora do export.
import { readFileSync } from 'node:fs';
import { DatabaseSync } from 'node:sqlite';

export function restoreToTemp(payload, path = ':memory:') {
  const text = JSON.stringify(payload);
  if (/password_hash|token_hash|encrypted_/.test(text)) throw new Error('backup contem segredo');
  const sqlite = new DatabaseSync(path);
  const counts = {};
  for (const [table, rows] of Object.entries(payload.tables || {})) {
    const cols = rows.length ? Object.keys(rows[0]) : ['id'];
    sqlite.exec(`CREATE TABLE IF NOT EXISTS "${table}" (${cols.map((c) => `"${c}"`).join(', ')})`);
    const stmt = sqlite.prepare(
      `INSERT INTO "${table}" (${cols.map((c) => `"${c}"`).join(', ')}) VALUES (${cols.map(() => '?').join(', ')})`);
    for (const row of rows) stmt.run(...cols.map((c) => row[c] ?? null));
    counts[table] = sqlite.prepare(`SELECT COUNT(*) AS n FROM "${table}"`).get().n;
    if (counts[table] !== rows.length) throw new Error(`restauracao divergiu em ${table}`);
  }
  return counts;
}

if (import.meta.url === `file://${process.argv[1]}`) {
  const payload = JSON.parse(readFileSync(process.argv[2], 'utf8'));
  const counts = restoreToTemp(payload, process.argv[3] || ':memory:');
  console.log('restauracao provada em banco temporario:', JSON.stringify(counts));
}

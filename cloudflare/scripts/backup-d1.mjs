// Backup do D1 poc-dashboard pelo caminho Free (API da Cloudflare, sem custo).
// Exporta schema (migrations versionadas no repo) + dados SEM segredo:
// fora password_hash, token_hash e qualquer coluna encrypted_*.
// Uso: CLOUDFLARE_API_TOKEN=... CLOUDFLARE_ACCOUNT_ID=... D1_DATABASE_ID=... \
//      node scripts/backup-d1.mjs [arquivo-de-saida.json]
// Frequencia real: manual, antes de cada deploy/migracao (cron do Free sem
// slot livre). Destino real: arquivo local fora do repo; copia externa
// (B2/Hetzner travados na chave age do Henrique) so com a chave dele.
import { writeFileSync } from 'node:fs';

const TABLES = {
  collected_item: '*',
  collection_run: 'id, source, status, created_at, scheduled_at, started_at, finished_at, fetched, inserted, duplicates, error_message',
  item_removal: '*',
  user_account: 'id, email, role, enabled, created_at, token_version',
  auth_audit: '*',
  schema_migrations: '*',
};
const FORBIDDEN = /password_hash|token_hash|encrypted_/;

export function assertNoSecrets(payload) {
  const text = JSON.stringify(payload);
  if (FORBIDDEN.test(text)) throw new Error('backup contem coluna de segredo: abortando');
  return payload;
}

async function query(accountId, databaseId, token, sql) {
  const res = await fetch(
    `https://api.cloudflare.com/client/v4/accounts/${accountId}/d1/database/${databaseId}/query`,
    { method: 'POST', headers: { Authorization: `Bearer ${token}`, 'Content-Type': 'application/json' },
      body: JSON.stringify({ sql }) });
  const data = await res.json();
  if (!res.ok || !data.success) throw new Error(`D1 query falhou (${res.status})`);
  return data.result?.[0]?.results ?? [];
}

if (import.meta.url === `file://${process.argv[1]}`) {
  const { CLOUDFLARE_API_TOKEN: token, CLOUDFLARE_ACCOUNT_ID: accountId, D1_DATABASE_ID: databaseId } = process.env;
  if (!token || !accountId || !databaseId) {
    console.error('Defina CLOUDFLARE_API_TOKEN, CLOUDFLARE_ACCOUNT_ID e D1_DATABASE_ID (nunca no repo).');
    process.exit(2);
  }
  const tables = {};
  for (const [table, columns] of Object.entries(TABLES)) {
    tables[table] = await query(accountId, databaseId, token, `SELECT ${columns} FROM ${table}`);
  }
  const payload = assertNoSecrets({
    backup: 'poc-dashboard-d1', version: 1, createdAt: new Date().toISOString(),
    schema: 'cloudflare/migrations/ (versionado no repo)', tables,
  });
  const out = process.argv[2] || `poc-dashboard-d1-backup-${new Date().toISOString().slice(0, 10)}.json`;
  writeFileSync(out, JSON.stringify(payload, null, 2));
  console.log(`backup sem segredos em ${out}: ` +
    Object.entries(tables).map(([t, rows]) => `${t}=${rows.length}`).join(' '));
}

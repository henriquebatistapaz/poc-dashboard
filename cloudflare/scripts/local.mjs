// Adapter D1 local sobre node:sqlite + servidor localhost p/ validar antes do deploy.
import { DatabaseSync } from 'node:sqlite';
import { readFileSync, readdirSync, existsSync } from 'node:fs';
import { createServer } from 'node:http';
import { handle, scheduled, hashPassword } from '../src/worker.mjs';

export function makeDb(path=':memory:'){
  const sqlite = new DatabaseSync(path);
  const migrationsDir = new URL('../migrations/', import.meta.url);
  for(const name of readdirSync(migrationsDir).filter(n=>n.endsWith('.sql')).sort())
    sqlite.exec(readFileSync(new URL(name, migrationsDir), 'utf8'));
  const wrap = (sql, params=[]) => ({
    bind(...p){ return wrap(sql, p); },
    async first(){ return sqlite.prepare(sql).get(...params) ?? null; },
    async all(){ return {results: sqlite.prepare(sql).all(...params)}; },
    async run(){ const r = sqlite.prepare(sql).run(...params);
      return {meta:{last_row_id:Number(r.lastInsertRowid), changes:Number(r.changes)}}; }
  });
  return { prepare: sql => wrap(sql),
    async batch(stmts){ const out=[]; for(const s of stmts) out.push(await s.run()); return out; },
    _sqlite: sqlite };
}
export async function makeEnv(overrides={}){
  return { DB: makeDb(process.env.POC_DB_PATH || ':memory:'),
    JWT_SECRET: process.env.JWT_SECRET || 'local-dev-secret-with-at-least-32-bytes!!',
    API_KEY: process.env.API_KEY || 'local-api-key',
    SCHEDULE_KEY: process.env.SCHEDULE_KEY || '00'.repeat(32),
    ADMIN_EMAIL: process.env.ADMIN_EMAIL || 'admin@localhost.test',
    ADMIN_PASSWORD_HASH: process.env.ADMIN_PASSWORD_HASH || await hashPassword(process.env.ADMIN_PASSWORD || 'local-admin-password'),
    ...overrides };
}
if(import.meta.url === `file://${process.argv[1]}`){
  const env = await makeEnv();
  // Assets do front buildado, servidos pelo mesmo caminho do Worker publicado.
  const dist = new URL('../../frontend/dist/', import.meta.url).pathname;
  const { readdirSync, statSync } = await import('node:fs');
  const assets = {};
  const walk = (dir, prefix='') => { for(const name of readdirSync(dir)){
    const full = `${dir}/${name}`;
    if(statSync(full).isDirectory()) walk(full, `${prefix}/${name}`);
    else assets[`${prefix}/${name}`] = {body: readFileSync(full).toString('base64')};
  }};
  if(existsSync(dist)) walk(dist.replace(/\/$/,''));
  globalThis.__POC_ASSETS__ = assets;
  const port = Number(process.env.PORT || 8787);
  createServer(async (req, res) => {
    const chunks=[]; for await(const c of req) chunks.push(c);
    const request = new Request(`http://127.0.0.1:${port}${req.url}`, {
      method:req.method, headers:req.headers,
      body:['GET','HEAD'].includes(req.method) ? undefined : Buffer.concat(chunks)});
    const waits=[];
    const response = await handle(request, env, {waitUntil:p=>waits.push(p)});
    res.writeHead(response.status, Object.fromEntries(response.headers));
    res.end(Buffer.from(await response.arrayBuffer()));
    await Promise.allSettled(waits);
  }).listen(port, '127.0.0.1', () => console.log(`poc-dashboard local em http://127.0.0.1:${port}/`));
  if(process.env.POC_CRON==='1') setInterval(()=>scheduled(env), 60000);
}

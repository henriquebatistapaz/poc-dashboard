// Seguranca 2026-12-29: JWT de removido/rebaixado, tetos em streaming,
// https-only, LIKE escapado, datas, senha forte, health, headers, log 500.
import { test } from 'node:test';
import assert from 'node:assert/strict';
import { handle, collect, isPublicHttpsUrl } from '../src/worker.mjs';
import { makeEnv } from '../scripts/local.mjs';

const req = (path, opts={}) => new Request(`http://local${path}`, opts);
const jsonReq = (path, body, token, method='POST') => req(path, {method,
  headers:{'Content-Type':'application/json', ...(token?{Authorization:`Bearer ${token}`}:{})},
  body: body===undefined?undefined:JSON.stringify(body)});
const authH = token => ({headers:{Authorization:`Bearer ${token}`}});
async function login(env, email='admin@localhost.test', password='local-admin-password'){
  const res = await handle(jsonReq('/v1/auth/login',{email,password}), env);
  assert.equal(res.status,200);
  return (await res.json()).accessToken;
}
const SEC = ['content-security-policy','strict-transport-security','x-content-type-options',
  'referrer-policy','x-frame-options','permissions-policy','cross-origin-opener-policy',
  'cross-origin-resource-policy','x-robots-tag'];

test('JWT: usuario removido/desativado rejeitado; scope vem do papel atual', async () => {
  const env = await makeEnv(); const admin = await login(env);
  const created = await (await handle(jsonReq('/v1/admin/users',
    {email:'op2@example.com',password:'senha-operator-1',role:'ADMIN'}, admin), env)).json();
  const opToken = await login(env,'op2@example.com','senha-operator-1');
  assert.equal((await handle(req('/v1/admin/users', authH(opToken)), env)).status,200);
  // Rebaixa no banco: token antigo (claim ADMIN) nao manda mais.
  env.DB._sqlite.prepare("UPDATE user_account SET role='OPERATOR' WHERE id=?").run(created.id);
  assert.equal((await handle(req('/v1/admin/users', authH(opToken)), env)).status,403);
  assert.equal((await handle(req('/v1/items', authH(opToken)), env)).status,200);
  // Desativa: token_version sobe e JWT morre.
  const before = env.DB._sqlite.prepare('SELECT token_version FROM user_account WHERE id=?').get(created.id).token_version;
  assert.equal((await handle(jsonReq(`/v1/admin/users/${created.id}/deactivate`,{},admin), env)).status,204);
  const after = env.DB._sqlite.prepare('SELECT token_version, enabled FROM user_account WHERE id=?').get(created.id);
  assert.equal(after.token_version, before+1); assert.equal(after.enabled,0);
  assert.equal((await handle(req('/v1/items', authH(opToken)), env)).status,401);
  // Remove a linha: JWT de inexistente tambem 401 (antes passava ate expirar).
  const created2 = await (await handle(jsonReq('/v1/admin/users',
    {email:'op3@example.com',password:'senha-operator-1',role:'OPERATOR'}, admin), env)).json();
  const t2 = await login(env,'op3@example.com','senha-operator-1');
  env.DB._sqlite.prepare('DELETE FROM user_account WHERE id=?').run(created2.id);
  assert.equal((await handle(req('/v1/items', authH(t2)), env)).status,401);
});

test('readJson: teto 16KB por Content-Length e durante a leitura (streaming)', async () => {
  const env = await makeEnv(); const admin = await login(env);
  const big = JSON.stringify({email:'a@example.com',password:'x'.repeat(20000),role:'OPERATOR'});
  assert.equal((await handle(req('/v1/admin/users',{method:'POST',
    headers:{'Content-Type':'application/json',Authorization:`Bearer ${admin}`,'Content-Length':String(big.length)},
    body:big}), env)).status,413);
  // Sem Content-Length confiavel: corta no meio do stream, sem ler tudo.
  let pulls=0;
  const stream = new ReadableStream({pull(c){ pulls++; c.enqueue(new TextEncoder().encode('x'.repeat(8192))); }});
  const res = await handle(req('/v1/admin/users',{method:'POST',
    headers:{'Content-Type':'application/json',Authorization:`Bearer ${admin}`},
    body:stream, duplex:'half'}), env);
  assert.equal(res.status,413);
  assert.ok(pulls<=4, `pulls=${pulls}`);
});

test('coleta https-only: http, porta customizada e redirect p/ http barrados', async () => {
  assert.equal(isPublicHttpsUrl('http://example.com/feed'),false);
  assert.equal(isPublicHttpsUrl('https://example.com:8443/feed'),false);
  assert.equal(isPublicHttpsUrl('https://example.com:443/feed'),true);
  let fetched=false;
  await assert.rejects(()=>collect('RSS','http://example.com/feed',
    async()=>{fetched=true;return new Response('<rss/>');}),/url-not-public/);
  assert.equal(fetched,false);
  await assert.rejects(()=>collect('RSS','https://example.com/feed',
    async()=>new Response(null,{status:302,headers:{location:'http://example.com/feed2'}})),/url-not-public/);
  // Link http dentro do feed nao entra.
  const xml='<rss><channel><item><guid>1</guid><title>A</title><link>http://example.com/a</link></item>'+
    '<item><guid>2</guid><title>B</title><link>https://example.com/b</link></item></channel></rss>';
  const items = await collect('RSS','https://example.com/feed',async()=>new Response(xml));
  assert.equal(items.length,1); assert.equal(items[0].link,'https://example.com/b');
});

test('fetchBounded corta em streaming sem ler o corpo inteiro', async () => {
  let pulls=0;
  const stream = new ReadableStream({pull(c){ pulls++; c.enqueue(new TextEncoder().encode('x'.repeat(262144))); }});
  await assert.rejects(()=>collect('RSS','https://example.com/feed',
    async()=>new Response(stream,{status:200})),/too-large/);
  assert.ok(pulls<=6, `pulls=${pulls}`); // teto 1MB / 256KB por chunk
});

test('itens: LIKE escapado (% _ \\) e from/to validados', async () => {
  const env = await makeEnv(); const admin = await login(env);
  const ins = env.DB._sqlite.prepare(
    'INSERT INTO collected_item(source,external_id,title,link,published_at,collected_at) VALUES (?,?,?,?,?,?)');
  ins.run('rss','1','100% real','https://example.com/1',null,'2026-12-29T10:00:00.000Z');
  ins.run('rss','2','1000 real','https://example.com/2',null,'2026-12-29T11:00:00.000Z');
  ins.run('rss','3','a_b','https://example.com/3',null,'2026-12-29T12:00:00.000Z');
  ins.run('rss','4','acb','https://example.com/4',null,'2026-12-29T13:00:00.000Z');
  const q = async s => (await (await handle(req(`/v1/items?q=${encodeURIComponent(s)}`,authH(admin)),env)).json()).total;
  assert.equal(await q('100%'),1);
  assert.equal(await q('a_b'),1);
  assert.equal((await handle(req('/v1/items?from=lixo',authH(admin)),env)).status,400);
  assert.equal((await handle(req('/v1/items?to=2026-13-99',authH(admin)),env)).status,400);
  assert.equal((await handle(req('/v1/items?from=2026-12-30&to=2026-12-29',authH(admin)),env)).status,400);
  const ranged = await (await handle(req('/v1/items?from=2026-12-29T10:30:00Z&to=2026-12-29T12:30:00Z',authH(admin)),env)).json();
  assert.equal(ranged.total,2);
});

test('criar usuario exige senha forte (mesma politica do reset)', async () => {
  const env = await makeEnv(); const admin = await login(env);
  for(const password of ['abcdefghijkl','123456789012','curta-1'])
    assert.equal((await handle(jsonReq('/v1/admin/users',
      {email:'fraco@example.com',password,role:'OPERATOR'},admin),env)).status,400,password);
  assert.equal((await handle(jsonReq('/v1/admin/users',
    {email:'forte@example.com',password:'Senha-Forte-1',role:'OPERATOR'},admin),env)).status,201);
});

test('health publico enxuto, headers completos em API/erro/assets, log 500 sem query', async () => {
  const env = await makeEnv();
  const health = await handle(req('/v1/health'), env);
  assert.equal(health.status,200);
  assert.deepEqual(await health.json(),{status:'ok'});
  for(const h of SEC) assert.ok(health.headers.get(h),h);
  const notFound = await handle(req('/v1/nao-existe'), env);
  for(const h of SEC) assert.ok(notFound.headers.get(h),h);
  // ASSETS binding: Worker invocado completa o pacote + cache.
  const withAssets = {...env, ASSETS:{fetch:async()=>new Response('x',{status:200})}};
  const asset = await handle(req('/assets/app-abc.js'), withAssets);
  for(const h of SEC) assert.ok(asset.headers.get(h),h);
  assert.match(asset.headers.get('cache-control'),/immutable/);
  const page = await handle(req('/robots.txt'), withAssets);
  for(const h of SEC) assert.ok(page.headers.get(h),h);
  // 500: log JSON estruturado, sem query string nem segredo.
  const admin = await login(env);
  const broken = {...env, DB:{prepare(){throw new Error('db down');}}};
  const logs=[]; const orig=console.error; console.error=(...a)=>logs.push(a.join(' '));
  try{
    const res = await handle(req('/v1/items?token=segredo123',authH(admin)), broken);
    assert.equal(res.status,500);
  } finally { console.error=orig; }
  assert.equal(logs.length,1);
  const parsed = JSON.parse(logs[0]);
  assert.equal(parsed.event,'internal-error'); assert.equal(parsed.path,'/v1/items');
  assert.ok(!logs[0].includes('segredo123'));
});

test('backup D1: assertNoSecrets barra hash/token/encrypted', async () => {
  const { assertNoSecrets } = await import('../scripts/backup-d1.mjs');
  assert.ok(assertNoSecrets({ tables: { collected_item: [{ id: 1 }] } }));
  for (const bad of [{ password_hash: 'x' }, { token_hash: 'x' }, { encrypted_input: 'x' }])
    assert.throws(() => assertNoSecrets(bad), /segredo/);
});

test('Mastodon PKCE S256 + escopo minimo; feed com content-type errado recusado', async () => {
  const env = await makeEnv(); const admin = await login(env);
  const fetchImpl = async (url) => String(url).endsWith('/api/v1/apps')
    ? new Response(JSON.stringify({ client_id: 'cid', client_secret: 'csecret' }), { status: 200 })
    : new Response('{}', { status: 200 });
  const res = await handle(jsonReq('/v1/integrations/mastodon/connect',
    { instance: 'https://mastodon.social' }, admin), env, { waitUntil() {} }, fetchImpl);
  assert.equal(res.status, 200);
  const { authorizationUrl } = await res.json();
  const u = new URL(authorizationUrl);
  assert.equal(u.searchParams.get('scope'), 'read:search write:statuses');
  assert.equal(u.searchParams.get('code_challenge_method'), 'S256');
  assert.ok(u.searchParams.get('code_challenge').length >= 43);
  assert.equal(u.searchParams.get('code_verifier'), null); // verifier nunca na URL
  const row = env.DB._sqlite.prepare('SELECT encrypted_code_verifier FROM mastodon_oauth_state').get();
  assert.ok(row.encrypted_code_verifier && !row.encrypted_code_verifier.includes('read:search'));
  // Content-Type de feed conferido (HTML de erro nao entra como feed).
  await assert.rejects(() => collect('RSS', 'https://example.com/feed',
    async () => new Response('<html>erro</html>', { status: 200, headers: { 'Content-Type': 'text/html' } })),
    /bad-content-type/);
  const ok = await collect('RSS', 'https://example.com/feed',
    async () => new Response('<rss><channel><item><guid>1</guid><title>A</title><link>https://example.com/a</link></item></channel></rss>',
      { status: 200, headers: { 'Content-Type': 'application/rss+xml; charset=utf-8' } }));
  assert.equal(ok.length, 1);
});

test('backup D1 automatico cifrado, sem segredo, 1x/dia, restauracao provada', async () => {
  const { runBackupIfDue, decryptText } = await import('../src/worker.mjs');
  const { restoreToTemp } = await import('../scripts/restore-backup.mjs');
  const env = await makeEnv(); await login(env);
  env.DB._sqlite.prepare(
    "INSERT INTO collected_item(source,external_id,title,link,collected_at) VALUES ('rss','b1','Backup','https://example.com/b','2026-12-29T00:00:00.000Z')").run();
  const first = await runBackupIfDue(env);
  assert.equal(first.created, true);
  assert.equal((await runBackupIfDue(env)).skipped, 'fresh'); // nao gasta cota repetindo
  const row = env.DB._sqlite.prepare('SELECT * FROM backup_snapshot').get();
  assert.ok(!row.payload_encrypted.includes('Backup')); // cifrado em repouso
  const key = await crypto.subtle.importKey('raw',
    Uint8Array.from(env.SCHEDULE_KEY.match(/../g).map((h) => parseInt(h, 16))),
    'AES-GCM', false, ['decrypt']);
  const payload = JSON.parse(await decryptText(key, row.payload_encrypted));
  assert.ok(!/password_hash|token_hash|encrypted_/.test(JSON.stringify(payload)));
  const counts = restoreToTemp(payload);
  assert.equal(counts.collected_item, 1);
  assert.ok(counts.user_account >= 1);
  assert.throws(() => restoreToTemp({ tables: { x: [{ password_hash: 'y' }] } }), /segredo/);
});

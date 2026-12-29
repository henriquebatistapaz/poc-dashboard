import { test } from 'node:test';
import assert from 'node:assert/strict';
import { handle, scheduled, collect, parseFeed, isPublicHttpUrl, hashPassword, verifyPassword } from '../src/worker.mjs';
import { makeEnv } from '../scripts/local.mjs';

const req = (path, opts={}) => new Request(`http://local${path}`, opts);
const jsonReq = (path, body, token, method='POST') => req(path, {method,
  headers:{'Content-Type':'application/json', ...(token?{Authorization:`Bearer ${token}`}:{})},
  body: body===undefined?undefined:JSON.stringify(body)});
async function login(env){
  const res = await handle(jsonReq('/v1/auth/login',{email:'admin@localhost.test',password:'local-admin-password'}), env);
  assert.equal(res.status, 200);
  return (await res.json()).accessToken;
}
const rssFetch = async () => new Response(`<?xml version="1.0"?><rss><channel>
  <item><guid>g1</guid><title>Noticia &amp; teste</title><link>https://example.com/a</link><pubDate>Mon, 29 Dec 2026 10:00:00 GMT</pubDate></item>
  <item><guid>g2</guid><title>Segunda</title><link>https://example.com/b</link></item></channel></rss>`, {status:200});

test('auth: login, senha errada, sem token, api key so leitura', async () => {
  const env = await makeEnv();
  const token = await login(env);
  assert.equal((await handle(jsonReq('/v1/auth/login',{email:'admin@localhost.test',password:'errada'}), env)).status, 401);
  assert.equal((await handle(req('/v1/items'), env)).status, 401);
  assert.equal((await handle(req('/v1/items',{headers:{'X-API-Key':'local-api-key'}}), env)).status, 200);
  assert.equal((await handle(jsonReq('/v1/collections',{source:'ALPHA',input:'{}'}), env)).status, 401);
  const withKey = req('/v1/collections',{method:'POST',headers:{'X-API-Key':'local-api-key','Content-Type':'application/json'},body:'{"source":"ALPHA","input":"{}"}'});
  assert.equal((await handle(withKey, env)).status, 403);
  assert.ok(token.split('.').length===3);
});
test('coleta RSS real (fetch mockado), dedupe, lista, detalhe, etag, delete', async () => {
  const env = await makeEnv(); const token = await login(env);
  const waits=[]; const ctx={waitUntil:p=>waits.push(p)};
  const created = await handle(jsonReq('/v1/collections',{source:'RSS',input:'https://example.com/feed.xml'},token), env, ctx, rssFetch);
  assert.equal(created.status, 202);
  const run = await created.json(); await Promise.all(waits);
  const done = await (await handle(req(`/v1/collections/${run.id}`,{headers:{Authorization:`Bearer ${token}`}}), env)).json();
  assert.equal(done.status,'SUCCEEDED'); assert.equal(done.inserted,2); assert.equal(done.input,'https://example.com/feed.xml');
  const waits2=[]; 
  await handle(jsonReq('/v1/collections',{source:'RSS',input:'https://example.com/feed.xml'},token), env, {waitUntil:p=>waits2.push(p)}, rssFetch);
  await Promise.all(waits2);
  const listRes = await handle(req('/v1/items?source=rss&q=noticia',{headers:{Authorization:`Bearer ${token}`}}), env);
  const list = await listRes.json();
  assert.equal(list.total,1); assert.equal(list.items[0].title,'Noticia & teste');
  const etag = listRes.headers.get('ETag');
  assert.equal((await handle(req('/v1/items?source=rss&q=noticia',{headers:{Authorization:`Bearer ${token}`,'If-None-Match':etag}}), env)).status, 304);
  const detail = await (await handle(req(`/v1/items/${list.items[0].id}`,{headers:{Authorization:`Bearer ${token}`}}), env)).json();
  assert.equal(detail.link,'https://example.com/a');
  const del = await handle(jsonReq(`/v1/items/${detail.id}`,{reason:'teste'},token,'DELETE'), env);
  assert.equal(del.status,204);
  assert.equal((await handle(req(`/v1/items/${detail.id}`,{headers:{Authorization:`Bearer ${token}`}}), env)).status,404);
});
test('fontes ALPHA/BETA e REST, ISSUU desabilitada, SSRF guard', async () => {
  const alpha = await collect('ALPHA', JSON.stringify({posts:[{id:'1',text:'oi',url:'https://example.com/x',created_at:'2026-12-29T00:00:00Z'}]}));
  assert.equal(alpha[0].title,'oi');
  const beta = await collect('BETA', JSON.stringify({items:[{postId:'2',body:'ola',link:'https://example.com/y',publishedAt:null}]}));
  assert.equal(beta[0].externalId,'2');
  await assert.rejects(()=>collect('ISSUU','x'));
  assert.equal(isPublicHttpUrl('http://127.0.0.1/admin'), false);
  assert.equal(isPublicHttpUrl('http://169.254.169.254/latest'), false);
  assert.equal(isPublicHttpUrl('https://user:pass@example.com/'), false);
  assert.equal(isPublicHttpUrl('https://example.com/feed'), true);
  const hn = await collect('HACKER_NEWS','cloudflare', async()=>new Response(JSON.stringify({hits:[{objectID:'9',title:'HN',url:'https://example.com/hn',created_at:'2026-12-29T00:00:00Z'}]})));
  assert.equal(hn[0].source,'hacker-news');
  assert.equal(parseFeed('<feed><entry><id>e1</id><title>T</title><link href="https://example.com/e"/></entry></feed>')[0].link,'https://example.com/e');
});
test('agendamento + dispatcher, admin users, openapi, historico', async () => {
  const env = await makeEnv(); const token = await login(env);
  const when = new Date(Date.now()+60000).toISOString();
  const sched = await handle(jsonReq('/v1/collections/schedules',
    {source:'ALPHA',input:JSON.stringify({posts:[{id:'s1',text:'agendado',url:'https://example.com/s'}]}),scheduledAt:when},token), env);
  assert.equal(sched.status,202);
  env.DB._sqlite.prepare("UPDATE collection_run SET scheduled_at=datetime('now','-1 minute')").run();
  await scheduled(env);
  const hist = await (await handle(req('/v1/collections?page=0&size=10',{headers:{Authorization:`Bearer ${token}`}}), env)).json();
  assert.equal(hist[0].status,'SUCCEEDED');
  const created = await handle(jsonReq('/v1/admin/users',{email:'op@example.com',password:'senha-operator-1',role:'OPERATOR'},token), env);
  assert.equal(created.status,201);
  assert.equal((await handle(jsonReq('/v1/admin/users',{email:'op@example.com',password:'senha-operator-1',role:'OPERATOR'},token), env)).status,409);
  const users = await (await handle(req('/v1/admin/users',{headers:{Authorization:`Bearer ${token}`}}), env)).json();
  assert.equal(users.length,2);
  const op = users.find(u=>u.email==='op@example.com');
  assert.equal((await handle(jsonReq(`/v1/admin/users/${op.id}/deactivate`,{},token), env)).status,204);
  assert.equal((await handle(req('/v3/api-docs'), env)).status,401); // swagger protegido
  assert.equal((await handle(req('/swagger-ui.html'), env)).status,401);
  assert.equal((await handle(req('/v3/api-docs',{headers:{Authorization:`Bearer ${token}`}}), env)).status,200);
  assert.equal((await handle(req('/swagger-ui.html',{headers:{Authorization:`Bearer ${token}`}}), env)).status,200);
  assert.equal((await handle(req('/v1/nao-existe',{headers:{Authorization:`Bearer ${token}`}}), env)).status,404);
});
test('mastodon: status, connect allowlist, nao conectado 409', async () => {
  const env = await makeEnv(); const token = await login(env);
  const status = await (await handle(req('/v1/integrations/mastodon/connection',{headers:{Authorization:`Bearer ${token}`}}), env)).json();
  assert.deepEqual(status,{connected:false,instance:null});
  assert.equal((await handle(jsonReq('/v1/integrations/mastodon/connect',{instance:'https://evil.example'},token), env)).status,400);
  assert.equal((await handle(jsonReq('/v1/integrations/mastodon/search',{query:'x'},token), env)).status,409);
  const fake = async (url) => String(url).includes('/api/v1/apps')
    ? new Response(JSON.stringify({client_id:'cid',client_secret:'csecret'}),{status:200})
    : new Response('{}',{status:404});
  const connect = await handle(jsonReq('/v1/integrations/mastodon/connect',{instance:'https://mastodon.social'},token), env, {waitUntil(){}}, fake);
  assert.equal(connect.status,200);
  assert.match((await connect.json()).authorizationUrl, /mastodon\.social\/oauth\/authorize/);
});
test('senha pbkdf2 roundtrip', async () => {
  const h = await hashPassword('segredo-teste-123', 1000);
  assert.equal(await verifyPassword('segredo-teste-123', h), true);
  assert.equal(await verifyPassword('outra', h), false);
});

test('redefinicao de senha: generico, uso unico, expira, invalida JWT antigo', async () => {
  const env = await makeEnv(); const oldToken = await login(env);
  const generic = async email => {
    const res = await handle(jsonReq('/v1/auth/password-reset/request',{email}), env);
    assert.equal(res.status, 202); return res.json();
  };
  const known = await generic('admin@localhost.test');
  const unknown = await generic('ninguem@example.com');
  const invalid = await generic('sem-arroba');
  assert.deepEqual(known, unknown); assert.deepEqual(known, invalid);
  // Pedido publico nunca devolve token; link so pelo endpoint admin autenticado.
  assert.equal((await handle(jsonReq('/v1/admin/password-reset-link',{email:'admin@localhost.test'}), env)).status, 401);
  const linkRes = await handle(jsonReq('/v1/admin/password-reset-link',{email:'admin@localhost.test'}, oldToken), env);
  assert.equal(linkRes.status, 201);
  const {resetUrl, expiresAt} = await linkRes.json();
  assert.match(resetUrl, /\/definir-senha#token=/);
  assert.ok(new Date(expiresAt) - Date.now() <= 30*60*1000);
  const token = resetUrl.split('#token=')[1];
  const stored = env.DB._sqlite.prepare('SELECT token_hash FROM password_reset_token WHERE used_at IS NULL').get();
  assert.notEqual(stored.token_hash, token); assert.equal(stored.token_hash.length, 64);
  // Senha fraca nao consome o token; token errado falha generico.
  assert.equal((await handle(jsonReq('/v1/auth/password-reset/confirm',{token,newPassword:'curta'}), env)).status, 400);
  assert.equal((await handle(jsonReq('/v1/auth/password-reset/confirm',{token:'errado',newPassword:'Nova-Senha-Forte-1'}), env)).status, 400);
  const confirm = await handle(jsonReq('/v1/auth/password-reset/confirm',{token,newPassword:'Nova-Senha-Forte-1'}), env);
  assert.equal(confirm.status, 200);
  // Uso unico + JWT antigo invalidado + senha antiga nao entra, nova entra.
  assert.equal((await handle(jsonReq('/v1/auth/password-reset/confirm',{token,newPassword:'Outra-Senha-Forte-2'}), env)).status, 400);
  assert.equal((await handle(req('/v1/items',{headers:{Authorization:`Bearer ${oldToken}`}}), env)).status, 401);
  assert.equal((await handle(jsonReq('/v1/auth/login',{email:'admin@localhost.test',password:'local-admin-password'}), env)).status, 401);
  const relogin = await handle(jsonReq('/v1/auth/login',{email:'admin@localhost.test',password:'Nova-Senha-Forte-1'}), env);
  assert.equal(relogin.status, 200);
  const audit = env.DB._sqlite.prepare("SELECT event FROM auth_audit ORDER BY id").all().map(r=>r.event);
  assert.ok(audit.includes('password-reset.requested') && audit.includes('password-reset.confirmed'));
});
test('redefinicao: novo pedido invalida anterior, expirado falha, rate limit silencioso', async () => {
  const env = await makeEnv(); const admin = await login(env);
  const link = async () => (await (await handle(jsonReq('/v1/admin/password-reset-link',{email:'admin@localhost.test'}, admin), env)).json()).resetUrl.split('#token=')[1];
  const first = await link(); const second = await link();
  assert.equal((await handle(jsonReq('/v1/auth/password-reset/confirm',{token:first,newPassword:'Nova-Senha-Forte-1'}), env)).status, 400);
  env.DB._sqlite.prepare("UPDATE password_reset_token SET expires_at=datetime('now','-1 minute') WHERE used_at IS NULL").run();
  assert.equal((await handle(jsonReq('/v1/auth/password-reset/confirm',{token:second,newPassword:'Nova-Senha-Forte-1'}), env)).status, 400);
  for(let i=0;i<5;i++){
    const res = await handle(jsonReq('/v1/auth/password-reset/request',{email:'admin@localhost.test'}), env);
    assert.equal(res.status, 202);
  }
  const active = env.DB._sqlite.prepare('SELECT COUNT(*) AS n FROM password_reset_token WHERE used_at IS NULL').get().n;
  assert.ok(active <= 3, `rate limit: ${active} tokens ativos`);
  assert.equal((await handle(jsonReq('/v1/admin/password-reset-link',{email:'ninguem@example.com'}, admin), env)).status, 404);
});
test('redefinicao: metodo errado cai em 404', async () => {
  const env = await makeEnv();
  assert.equal((await handle(req('/v1/auth/password-reset/request'), env)).status, 404);
});

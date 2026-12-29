// Testes complementares: fontes REST, Mastodon completo, lockout, escopos,
// ranges, falhas de coleta, assets, scheduled e caminhos de erro.
import { test } from 'node:test';
import assert from 'node:assert/strict';
import worker, {
  handle, scheduled, collect, parseFeed, isPublicHttpUrl, hashPassword,
  verifyPassword, signJwt, verifyJwt, encryptText, decryptText,
  timingSafeEqual, slug, stripHtml, sha256Hex, nowIso,
  _executeRun, _storeItems,
} from '../src/worker.mjs';
import { makeDb } from '../scripts/local.mjs';

// Hash com poucas iteracoes: verifyPassword usa o iter gravado, login fica rapido.
const ADMIN_HASH = await hashPassword('local-admin-password', 1000);
const myEnv = (overrides = {}) => ({
  DB: makeDb(),
  JWT_SECRET: 'test-secret-with-at-least-32-bytes-long!!',
  API_KEY: 'local-api-key',
  SCHEDULE_KEY: '00'.repeat(32),
  ADMIN_EMAIL: 'admin@localhost.test',
  ADMIN_PASSWORD_HASH: ADMIN_HASH,
  ...overrides,
});
const req = (path, opts = {}) => new Request(`http://local${path}`, opts);
const jsonReq = (path, body, token, method = 'POST') => req(path, {
  method,
  headers: { 'Content-Type': 'application/json', ...(token ? { Authorization: `Bearer ${token}` } : {}) },
  body: body === undefined ? undefined : JSON.stringify(body),
});
const authH = token => ({ headers: { Authorization: `Bearer ${token}` } });
async function login(env, email = 'admin@localhost.test', password = 'local-admin-password') {
  const res = await handle(jsonReq('/v1/auth/login', { email, password }), env);
  assert.equal(res.status, 200, `login ${email}`);
  return (await res.json()).accessToken;
}
const jsonFetch = (data, status = 200, capture) => async (url, opts) => {
  if (capture) capture.push({ url: String(url), opts });
  return new Response(typeof data === 'string' ? data : JSON.stringify(data), { status });
};
const feedXml = items => `<?xml version="1.0"?><rss><channel>${items.map(i =>
  `<item><guid>${i.id}</guid>${i.title ? `<title>${i.title}</title>` : ''}<link>${i.link}</link></item>`).join('')}</channel></rss>`;

// ---------- Fontes REST (fetch mockado, URL + mapeamento) ----------
test('REST: MASTODON, LEMMY, DEV_TO tag/@user', async () => {
  const cap = [];
  const masto = await collect('MASTODON', '#cloudflare', jsonFetch([
    { id: 'm1', content: '<p>Ola &amp; tchau</p>', url: 'https://mastodon.social/@a/1', created_at: '2026-12-29T00:00:00Z' },
    { id: 'm2', content: '', spoiler_text: 'aviso', uri: 'https://mastodon.social/@b/2', created_at: null },
  ], 200, cap));
  assert.match(cap[0].url, /mastodon\.social\/api\/v1\/timelines\/tag\/cloudflare\?limit=40/);
  assert.equal(masto[0].source, 'mastodon');
  assert.equal(masto[0].title, 'Ola & tchau');
  assert.equal(masto[1].title, 'aviso'); // fallback spoiler_text
  assert.equal(masto[1].link, 'https://mastodon.social/@b/2'); // fallback uri
  await assert.rejects(() => collect('MASTODON', 'tag invalida!', jsonFetch([])), /input/);

  const lemmy = await collect('LEMMY', 'rust', jsonFetch({ posts: [
    { post: { id: 7, name: 'Post Lemmy', url: 'https://example.com/l', published: '2026-12-29T00:00:00Z' } },
    { post: { id: 8, name: 'Sem url', ap_id: 'https://lemmy.world/post/8', published: null } },
  ] }, 200, cap));
  assert.match(cap[1].url, /lemmy\.world\/api\/v3\/search\?q=rust&type_=Posts/);
  assert.equal(lemmy[0].externalId, '7');
  assert.equal(lemmy[1].link, 'https://lemmy.world/post/8'); // fallback ap_id
  assert.deepEqual(await collect('LEMMY', 'nada', jsonFetch({})), []);

  const devTag = await collect('DEV_TO', 'javascript', jsonFetch([
    { id: 11, title: 'Artigo', url: 'https://dev.to/a/artigo', published_at: '2026-12-29T00:00:00Z' },
  ], 200, cap));
  assert.match(cap[2].url, /dev\.to\/api\/articles\?tag=javascript&per_page=30/);
  assert.equal(devTag[0].source, 'dev-to');
  const devUser = await collect('DEV_TO', '@fulano', jsonFetch([
    { id: 12, title: 'Do fulano', canonical_url: 'https://dev.to/fulano/x', published_at: null },
  ], 200, cap));
  assert.match(cap[3].url, /username=fulano/);
  assert.equal(devUser[0].link, 'https://dev.to/fulano/x'); // fallback canonical_url
  await assert.rejects(() => collect('DEV_TO', 'user name!', jsonFetch([])), /input/);
});

test('REST: STACK_EXCHANGE, GITHUB, WIKIPEDIA, GITLAB', async () => {
  const cap = [];
  const se = await collect('STACK_EXCHANGE', 'cloudflare workers', jsonFetch({ items: [
    { question_id: 42, title: 'Como?', link: 'https://stackoverflow.com/q/42', creation_date: 1798761600 },
    { question_id: 43, title: 'Sem data', link: 'https://stackoverflow.com/q/43' },
  ] }, 200, cap));
  assert.match(cap[0].url, /api\.stackexchange\.com\/2\.3\/search\?.*intitle=cloudflare%20workers/);
  assert.equal(se[0].publishedAt, new Date(1798761600 * 1000).toISOString());
  assert.equal(se[1].publishedAt, null);
  assert.deepEqual(await collect('STACK_EXCHANGE', 'x', jsonFetch({})), []);

  const gh = await collect('GITHUB', 'poc dashboard', jsonFetch({ items: [
    { id: 1, full_name: 'a/repo', description: 'legal', html_url: 'https://github.com/a/repo', updated_at: '2026-12-29T00:00:00Z' },
    { id: 2, full_name: 'b/sem-desc', description: null, html_url: 'https://github.com/b/sem-desc', updated_at: null },
  ] }, 200, cap));
  assert.match(cap[1].url, /api\.github\.com\/search\/repositories\?q=poc%20dashboard/);
  assert.equal(cap[1].opts.headers.Accept, 'application/vnd.github+json');
  assert.equal(gh[0].title, 'a/repo — legal');
  assert.equal(gh[1].title, 'b/sem-desc');
  assert.deepEqual(await collect('GITHUB', 'x', jsonFetch({})), []);

  const wiki = await collect('WIKIPEDIA', 'samambaia', jsonFetch({ query: { search: [
    { pageid: 99, title: 'Samambaia', timestamp: '2026-12-29T00:00:00Z' },
  ] } }, 200, cap));
  assert.match(cap[2].url, /en\.wikipedia\.org\/w\/api\.php\?.*srsearch=samambaia/);
  assert.equal(wiki[0].link, 'https://en.wikipedia.org/?curid=99');
  assert.deepEqual(await collect('WIKIPEDIA', 'x', jsonFetch({})), []);

  const gl = await collect('GITLAB', 'runner', jsonFetch([
    { id: 5, name_with_namespace: 'Grupo / Projeto', name: 'Projeto', web_url: 'https://gitlab.com/g/p', last_activity_at: '2026-12-29T00:00:00Z' },
    { id: 6, name: 'So nome', web_url: 'https://gitlab.com/g/q', last_activity_at: null },
  ], 200, cap));
  assert.match(cap[3].url, /gitlab\.com\/api\/v4\/projects\?search=runner/);
  assert.equal(gl[0].title, 'Grupo / Projeto');
  assert.equal(gl[1].title, 'So nome'); // fallback name
});

test('REST: TABNEWS @/strategy/busca e LOBSTERS hottest/tag', async () => {
  const cap = [];
  const tnItem = (id, title) => ({ id, title, owner_username: 'autor', slug: `post-${id}`, published_at: '2026-12-29T00:00:00Z' });
  const byUser = await collect('TABNEWS', '@autor', jsonFetch([tnItem('t1', 'Do autor')], 200, cap));
  assert.match(cap[0].url, /tabnews\.com\.br\/api\/v1\/contents\/autor\?per_page=30/);
  assert.equal(byUser[0].link, 'https://www.tabnews.com.br/autor/post-t1');
  for (const strategy of ['relevant', 'new', 'old']) {
    const out = await collect('TABNEWS', strategy, jsonFetch([tnItem('t2', 'Estrategia')], 200, cap));
    assert.equal(out.length, 1);
    assert.match(cap.at(-1).url, new RegExp(`strategy=${strategy}&per_page=30`));
  }
  // Busca livre: strategy=relevant per_page=100 + filtro local por titulo.
  const search = await collect('TABNEWS', 'Cloudflare', jsonFetch([
    tnItem('t3', 'Usando cloudflare workers'), tnItem('t4', 'Outro assunto'), tnItem('t5', null),
  ], 200, cap));
  assert.match(cap.at(-1).url, /strategy=relevant&per_page=100/);
  assert.deepEqual(search.map(i => i.externalId), ['t3']);
  // Resposta em envelope {items:[...]} tambem e aceita.
  const enveloped = await collect('TABNEWS', 'new', jsonFetch({ items: [tnItem('t6', 'Envelope')] }));
  assert.equal(enveloped[0].externalId, 't6');

  const hot = await collect('LOBSTERS', 'hottest', jsonFetch([
    { short_id: 'abc', title: 'Quente', url: 'https://example.com/hot', created_at: '2026-12-29T00:00:00Z' },
    { short_id: 'def', title: 'Sem url', comments_url: 'https://lobste.rs/s/def', created_at: null },
  ], 200, cap));
  assert.match(cap.at(-1).url, /lobste\.rs\/hottest\.json/);
  assert.equal(hot[1].link, 'https://lobste.rs/s/def'); // fallback comments_url
  const byTag = await collect('LOBSTERS', 'rust', jsonFetch([
    { short_id: 'ghi', title: 'Rust', url: 'https://example.com/rust', created_at: null },
  ], 200, cap));
  assert.match(cap.at(-1).url, /lobste\.rs\/t\/rust\.json/);
  assert.equal(byTag[0].source, 'lobsters');
  await assert.rejects(() => collect('LOBSTERS', 'tag-com-hifen', jsonFetch([])), /input/);
});

test('REST/feed: GOOGLE_NEWS, WORDPRESS, HN sem url, fonte desconhecida', async () => {
  const cap = [];
  const xml = feedXml([
    { id: 'n1', title: 'Manchete', link: 'https://example.com/n1' },
    { id: 'n2', title: null, link: 'https://example.com/n2' }, // sem titulo: filtrado fora do RSS
  ]);
  const gn = await collect('GOOGLE_NEWS', 'brasilia df', jsonFetch(xml, 200, cap));
  assert.match(cap[0].url, /news\.google\.com\/rss\/search\?q=brasilia%20df/);
  assert.deepEqual(gn.map(i => i.externalId), ['n1']);
  assert.equal(gn[0].source, 'google-news');

  const wp = await collect('WORDPRESS', 'Ação Social!', jsonFetch(xml, 200, cap));
  assert.equal(cap[1].url, 'https://wordpress.com/tag/acao-social/feed/');
  assert.equal(wp[0].source, 'wordpress');

  const hn = await collect('HACKER_NEWS', 'show hn', jsonFetch({ hits: [
    { objectID: '123', title: 'Ask HN', created_at: '2026-12-29T00:00:00Z' },
  ] }));
  assert.equal(hn[0].link, 'https://news.ycombinator.com/item?id=123'); // fallback
  assert.deepEqual(await collect('HACKER_NEWS', 'x', jsonFetch({})), []);
  await assert.rejects(() => collect('FONTE_QUE_NAO_EXISTE', 'x', jsonFetch({})), /^Error: source$/);
});

test('collect ALPHA/BETA: vazios, filtro de normalize, JSON invalido', async () => {
  assert.deepEqual(await collect('ALPHA', '{}'), []);
  assert.deepEqual(await collect('BETA', '{}'), []);
  const alpha = await collect('ALPHA', JSON.stringify({ posts: [
    { id: 'ok', text: null, url: 'https://example.com/ok' },
    { id: '', text: 'sem id', url: 'https://example.com/a' },
    { id: 'sem-link', text: 'x' },
    { id: 'privado', text: 'x', url: 'http://127.0.0.1/admin' },
  ] }));
  assert.deepEqual(alpha.map(i => i.externalId), ['ok']);
  assert.equal(alpha[0].title, null);
  await assert.rejects(() => collect('ALPHA', '{nao-json'));
});

test('fetchBounded via RSS: redirect ok/sem location/loop/privado, upstream, tamanho', async () => {
  const xml = feedXml([{ id: 'r1', title: 'Redir', link: 'https://example.com/r1' }]);
  let calls = 0;
  const redirected = await collect('RSS', 'https://example.com/feed', async () => {
    calls++;
    return calls === 1
      ? new Response(null, { status: 302, headers: { location: 'https://example.com/feed2.xml' } })
      : new Response(xml, { status: 200 });
  });
  assert.equal(redirected.length, 1);
  assert.match(redirected[0].externalId, /:r1$/); // namespace sha256 do input
  await assert.rejects(
    () => collect('RSS', 'https://example.com/feed', async () => new Response(null, { status: 302 })),
    /redirect/);
  await assert.rejects(
    () => collect('RSS', 'https://example.com/feed', async () =>
      new Response(null, { status: 301, headers: { location: 'http://127.0.0.1/admin' } })),
    /url-not-public/);
  await assert.rejects(
    () => collect('RSS', 'https://example.com/feed', async () =>
      new Response(null, { status: 308, headers: { location: 'https://example.com/outro' } })),
    /redirect/); // excede 3 hops
  await assert.rejects(
    () => collect('RSS', 'https://example.com/feed', async () => new Response('erro', { status: 503 })),
    /upstream-503/);
  await assert.rejects(
    () => collect('RSS', 'https://example.com/feed', async () => new Response('x'.repeat(1048577), { status: 200 })),
    /too-large/);
  let fetched = false;
  await assert.rejects(
    () => collect('RSS', 'http://10.0.0.5/feed', async () => { fetched = true; return new Response(xml); }),
    /url-not-public/);
  assert.equal(fetched, false); // SSRF barra antes do fetch
  // REST nao segue redirect (redirects:0)
  await assert.rejects(
    () => collect('GITHUB', 'x', async () => new Response(null, { status: 302, headers: { location: 'https://example.com' } })),
    /redirect/);
  await assert.rejects(() => collect('GITHUB', 'x', jsonFetch('{quebrado')), SyntaxError);
});

test('helpers: isPublicHttpUrl, parseFeed, stripHtml, slug, cripto, jwt', async () => {
  for (const bad of ['ftp://example.com', 'http://localhost/x', 'http://foo.local/x',
    'http://foo.internal/x', 'http://metadata.google.internal/', 'http://10.1.2.3/',
    'http://172.16.0.1/', 'http://172.31.255.255/', 'http://192.168.1.1/', 'http://0.0.0.0/',
    'http://224.0.0.1/', 'http://[::1]/', 'nao-e-url', 'https://user@example.com/']) {
    assert.equal(isPublicHttpUrl(bad), false, bad);
  }
  for (const good of ['https://example.com/feed', 'https://172.32.0.1/', 'https://8.8.8.8/x']) {
    assert.equal(isPublicHttpUrl(good), true, good);
  }
  assert.deepEqual(parseFeed('<rss><channel></channel></rss>'), []);
  const parsed = parseFeed(`<feed>
    <entry><title>Sem id</title><link href="https://example.com/sem-id"/><updated>data-invalida</updated></entry>
    <entry><id>e2</id><title><![CDATA[Titulo &amp; CDATA]]></title><link>https://example.com/e2</link><published>2026-12-29T10:00:00Z</published></entry>
  </feed>`);
  assert.equal(parsed[0].id, 'https://example.com/sem-id'); // id cai pro link
  assert.equal(parsed[0].publishedAt, null); // data invalida
    // (worker.mjs:159) e o stripHtml apaga o bloco <![CDATA[...]]> inteiro
  // como se fosse uma tag, antes do cdata() poder desembrulhar.
  assert.equal(parsed[1].title, 'Titulo & CDATA');
  assert.equal(parsed[1].publishedAt, '2026-12-29T10:00:00.000Z');
  assert.equal(stripHtml('<p>a &lt;b&gt; &quot;c&quot; &#39;d&#39;&nbsp;e</p>'), `a <b> "c" 'd' e`);
  assert.equal(stripHtml(null), '');
  assert.equal(slug('STACK_EXCHANGE'), 'stack-exchange');
  assert.equal(timingSafeEqual('abc', 'abc'), true);
  assert.equal(timingSafeEqual('abc', 'abd'), false);
  assert.equal(timingSafeEqual('abc', 'abcd'), false);
  assert.match(await sha256Hex('x'), /^[0-9a-f]{64}$/);
  assert.ok(!Number.isNaN(Date.parse(nowIso())));

  const key = await crypto.subtle.importKey('raw', new Uint8Array(32), 'AES-GCM', false, ['encrypt', 'decrypt']);
  const sealed = await encryptText(key, 'segredo');
  assert.equal(await decryptText(key, sealed), 'segredo');
  assert.equal(await decryptText(key, 'lixo-sem-formato'), null);
  assert.equal(await decryptText(key, 'zz:yy'), null);
  assert.equal(await verifyPassword('x', 'bcrypt$10$abc'), false);
  assert.equal(await verifyPassword('x', 'pbkdf2$abc$zz$yy'), false);
  assert.equal(await verifyPassword('x', null), false);

  const secret = 'jwt-secret-com-mais-de-32-bytes-aqui!!';
  const token = await signJwt(secret, 'a@example.com', 'OPERATOR');
  const payload = await verifyJwt(secret, token);
  assert.equal(payload.sub, 'a@example.com');
  assert.match(payload.scope, /collections:write/);
  assert.equal(await verifyJwt('outro-secret-com-mais-de-32-bytes!!', token), null);
  assert.equal(await verifyJwt(secret, 'so.duas'), null);
  assert.equal(await verifyJwt(secret, 'lixo'), null);
  assert.equal(await verifyJwt(secret, `${token.slice(0, -2)}xx`), null);
  // Tokens forjados com o secret certo mas exp/iss errados.
  const craft = async body => {
    const b64 = s => Buffer.from(s).toString('base64url');
    const head = b64(JSON.stringify({ alg: 'HS256', typ: 'JWT' }));
    const data = `${head}.${b64(JSON.stringify(body))}`;
    const k = await crypto.subtle.importKey('raw', new TextEncoder().encode(secret),
      { name: 'HMAC', hash: 'SHA-256' }, false, ['sign']);
    const sig = await crypto.subtle.sign('HMAC', k, new TextEncoder().encode(data));
    return `${data}.${Buffer.from(sig).toString('base64url')}`;
  };
  const now = Math.floor(Date.now() / 1000);
  assert.equal(await verifyJwt(secret, await craft({ iss: 'poc-dashboard', sub: 'a@b.c', exp: now - 10 })), null);
  assert.equal(await verifyJwt(secret, await craft({ iss: 'outro', sub: 'a@b.c', exp: now + 600 })), null);
});

// ---------- Auth / login / lockout / escopos ----------
test('login: erros 400/413/503, usuario sem @, senha longa, bearer invalido', async () => {
  const env = myEnv();
  assert.equal((await handle(jsonReq('/v1/auth/login', {}), env)).status, 400);
  assert.equal((await handle(jsonReq('/v1/auth/login', { email: 'admin@localhost.test' }), env)).status, 400);
  assert.equal((await handle(req('/v1/auth/login', { method: 'POST', body: '{quebrado' }), env)).status, 400);
  assert.equal((await handle(req('/v1/auth/login', { method: 'POST', body: '' }), env)).status, 400);
  assert.equal((await handle(req('/v1/auth/login', { method: 'POST', body: 'x'.repeat(16385) }), env)).status, 413);
  assert.equal((await handle(req('/v1/auth/login'), env)).status, 404); // GET nao e rota
    assert.equal((await handle(req('/v1/auth/login', { method: 'POST', body: 'null' }), env)).status, 400);
  const token = await login(env, 'admin'); // sem @ completa @localhost.test
  assert.ok(token);
  assert.equal((await handle(jsonReq('/v1/auth/login',
    { email: 'admin@localhost.test', password: 'x'.repeat(73) }), env)).status, 401);
  assert.equal((await handle(jsonReq('/v1/auth/login',
    { email: `${'a'.repeat(250)}@example.com`, password: 'qualquer-senha' }), env)).status, 401);
  assert.equal((await handle(req('/v1/items', { headers: { Authorization: 'Bearer lixo.lixo.lixo' } }), env)).status, 401);
  // Bearer invalido nao cai pra API key valida.
  assert.equal((await handle(req('/v1/items', {
    headers: { Authorization: 'Bearer lixo', 'X-API-Key': 'local-api-key' },
  }), env)).status, 401);
  assert.equal((await handle(req('/v1/items', { headers: { 'X-API-Key': 'errada' } }), env)).status, 401);

  const semSecret = myEnv({ JWT_SECRET: 'curto' });
  assert.equal((await handle(jsonReq('/v1/auth/login',
    { email: 'admin@localhost.test', password: 'local-admin-password' }), semSecret)).status, 503);
  const semAdmin = myEnv({ ADMIN_EMAIL: undefined, ADMIN_PASSWORD_HASH: undefined });
  assert.equal((await handle(jsonReq('/v1/auth/login',
    { email: 'ninguem@example.com', password: 'qualquer-senha' }), semAdmin)).status, 503);
});

test('login lockout: 5 falhas travam (429), expira e sucesso reseta', async () => {
  const env = myEnv();
  await login(env); // bootstrap do admin
  const wrong = () => handle(jsonReq('/v1/auth/login',
    { email: 'admin@localhost.test', password: 'errada' }), env);
  for (let i = 0; i < 5; i++) assert.equal((await wrong()).status, 401, `falha ${i + 1}`);
  const row = env.DB._sqlite.prepare('SELECT * FROM login_attempt').get();
  assert.equal(row.failures, 5);
  assert.ok(row.locked_until > nowIso());
  // Nem a senha certa entra durante o lockout.
  assert.equal((await handle(jsonReq('/v1/auth/login',
    { email: 'admin@localhost.test', password: 'local-admin-password' }), env)).status, 429);
  // Lock expirado: senha certa entra e apaga o attempt.
  env.DB._sqlite.prepare("UPDATE login_attempt SET locked_until='2020-01-01T00:00:00.000Z'").run();
  await login(env);
  assert.equal(env.DB._sqlite.prepare('SELECT COUNT(*) AS n FROM login_attempt').get().n, 0);
  // 4 falhas + sucesso nao trava; contador recomeca do zero.
  for (let i = 0; i < 4; i++) assert.equal((await wrong()).status, 401);
  await login(env);
  for (let i = 0; i < 4; i++) assert.equal((await wrong()).status, 401);
  await login(env);
  // IP diferente tem contador proprio.
  const otherIp = req('/v1/auth/login', {
    method: 'POST', headers: { 'CF-Connecting-IP': '203.0.113.9', 'Content-Type': 'application/json' },
    body: JSON.stringify({ email: 'admin@localhost.test', password: 'local-admin-password' }),
  });
  assert.equal((await handle(otherIp, env)).status, 200);
});

test('operator sem scope admin/delete (403), admin users erros e deactivate', async () => {
  const env = myEnv();
  const admin = await login(env);
  // Validacoes de criacao: 400
  for (const body of [
    { email: 'sem-arroba', password: 'senha-operator-1', role: 'OPERATOR' },
    { email: 'a@example.com', password: 'curta', role: 'OPERATOR' },
    { email: 'a@example.com', password: 'x'.repeat(73), role: 'OPERATOR' },
    { email: 'a@example.com', password: 'senha-operator-1', role: 'SUPERUSER' },
    { email: `${'a'.repeat(250)}@example.com`, password: 'senha-operator-1', role: 'OPERATOR' },
  ]) assert.equal((await handle(jsonReq('/v1/admin/users', body, admin), env)).status, 400, JSON.stringify(body));
  assert.equal((await handle(req('/v1/admin/users', { method: 'POST', body: '{x' }), env)).status, 401); // sem auth antes do parse
  const created = await handle(jsonReq('/v1/admin/users',
    { email: 'op@example.com', password: 'senha-operator-1', role: 'OPERATOR' }, admin), env);
  assert.equal(created.status, 201);
  const opUser = await created.json();
  assert.equal(opUser.enabled, true);

  const op = await login(env, 'op@example.com', 'senha-operator-1');
  assert.equal((await handle(req('/v1/admin/users', authH(op)), env)).status, 403);
  assert.equal((await handle(jsonReq('/v1/admin/users',
    { email: 'b@example.com', password: 'senha-operator-1', role: 'OPERATOR' }, op), env)).status, 403);
  assert.equal((await handle(jsonReq(`/v1/admin/users/${opUser.id}/deactivate`, {}, op), env)).status, 403);
  assert.equal((await handle(jsonReq('/v1/items/1', { reason: 'x' }, op, 'DELETE'), env)).status, 403);
  // Operator le itens, coleta e ve historico.
  assert.equal((await handle(req('/v1/items', authH(op)), env)).status, 200);
  assert.equal((await handle(req('/v1/collections', authH(op)), env)).status, 200);
  const waits = [];
  const run = await handle(jsonReq('/v1/collections',
    { source: 'ALPHA', input: JSON.stringify({ posts: [{ id: 'op1', text: 'do operator', url: 'https://example.com/op' }] }) }, op),
    env, { waitUntil: p => waits.push(p) });
  assert.equal(run.status, 202);
  await Promise.all(waits);

  // Deactivate: inexistente 404, a si mesmo 409, operator 204 e login passa a falhar.
  assert.equal((await handle(jsonReq('/v1/admin/users/9999/deactivate', {}, admin), env)).status, 404);
  const users = await (await handle(req('/v1/admin/users', authH(admin)), env)).json();
  const self = users.find(u => u.email === 'admin@localhost.test');
  assert.equal((await handle(jsonReq(`/v1/admin/users/${self.id}/deactivate`, {}, admin), env)).status, 409);
  assert.equal((await handle(jsonReq(`/v1/admin/users/${opUser.id}/deactivate`, {}, admin), env)).status, 204);
  assert.equal((await handle(jsonReq('/v1/auth/login',
    { email: 'op@example.com', password: 'senha-operator-1' }), env)).status, 401);
});

// ---------- Itens: ranges/filtros/delete ----------
function seedItems(env) {
  const insert = env.DB._sqlite.prepare(
    'INSERT INTO collected_item(source,external_id,title,link,published_at,collected_at) VALUES (?,?,?,?,?,?)');
  insert.run('rss', 'a', 'Alpha noticia', 'https://example.com/a', null, '2026-01-01T10:00:00.000Z');
  insert.run('rss', 'b', 'Beta noticia', 'https://example.com/b', null, '2026-01-02T10:00:00.000Z');
  insert.run('github', 'c', 'Alpha repo', 'https://example.com/c', null, '2026-01-03T10:00:00.000Z');
}
test('itens: ranges from/to, filtros, paginacao clamp, detalhe 404', async () => {
  const env = myEnv();
  const token = await login(env);
  seedItems(env);
  const get = async path => {
    const res = await handle(req(path, authH(token)), env);
    return { status: res.status, body: res.status === 200 ? await res.json() : null };
  };
  assert.equal((await get('/v1/items')).body.total, 3);
  assert.equal((await get('/v1/items?from=2026-01-02T00:00:00.000Z')).body.total, 2);
  assert.equal((await get('/v1/items?to=2026-01-02T23:59:59.000Z')).body.total, 2);
  const ranged = await get('/v1/items?from=2026-01-02T00:00:00.000Z&to=2026-01-02T23:59:59.000Z');
  assert.deepEqual(ranged.body.items.map(i => i.externalId), ['b']);
  assert.equal((await get('/v1/items?from=2026-01-03&to=2026-01-01')).status, 400); // bad-range
  assert.equal((await get('/v1/items?source=GITHUB&q=alpha')).body.total, 1);
  assert.equal((await get('/v1/items?q=NOTICIA')).body.total, 2); // q case-insensitive
  const clamped = await get('/v1/items?page=-5&size=9999');
  assert.equal(clamped.body.page, 0);
  assert.equal(clamped.body.size, 100);
  assert.equal((await get('/v1/items?size=0')).body.size, 20); // 0 cai no default
  assert.equal((await get('/v1/items?size=abc&page=xyz')).body.size, 20);
  const page2 = await get('/v1/items?page=1&size=2');
  assert.equal(page2.body.items.length, 1);
  assert.equal(page2.body.total, 3);
  assert.equal((await get('/v1/items/9999')).status, 404);
  assert.equal((await handle(req('/v1/items/1'), env)).status, 401);
});

test('item delete: sem reason 400, reason longa 400, inexistente 404, api-key 403', async () => {
  const env = myEnv();
  const token = await login(env);
  seedItems(env);
  const del = (path, body, tok = token) => handle(jsonReq(path, body, tok, 'DELETE'), env);
  assert.equal((await del('/v1/items/1', {})).status, 400);
  assert.equal((await del('/v1/items/1', { reason: '   ' })).status, 400);
  assert.equal((await del('/v1/items/1', { reason: 'x'.repeat(501) })).status, 400);
  assert.equal((await handle(req('/v1/items/1', { method: 'DELETE', ...authH(token) }), env)).status, 400); // sem corpo
  assert.equal((await del('/v1/items/9999', { reason: 'sumiu' })).status, 404);
  const withKey = req('/v1/items/1', {
    method: 'DELETE', headers: { 'X-API-Key': 'local-api-key', 'Content-Type': 'application/json' },
    body: JSON.stringify({ reason: 'x' }),
  });
  assert.equal((await handle(withKey, env)).status, 403);
  assert.equal((await del('/v1/items/1', { reason: 'spam' })).status, 204);
  const removal = env.DB._sqlite.prepare('SELECT * FROM item_removal').get();
  assert.equal(removal.reason, 'spam');
  assert.equal(removal.removed_by, 'admin@localhost.test');
  // Recoletar o removido nao reinsere (item_removal barra no storeItems).
  const counts = await _storeItems(env, [
    { source: 'rss', externalId: 'a', title: 'Alpha noticia', link: 'https://example.com/a', publishedAt: null },
  ]);
  assert.deepEqual(counts, { fetched: 0, inserted: 0, duplicates: 0 });
});

// ---------- Colecoes: erros, FAILED, eventos, schedules ----------
test('collections POST: validacoes 400/503 e run 404', async () => {
  const env = myEnv();
  const token = await login(env);
  const post = (path, body, tok = token) => handle(jsonReq(path, body, tok), env, { waitUntil() {} });
  assert.equal((await post('/v1/collections', { source: 'NOPE', input: 'x' })).status, 400);
  assert.equal((await post('/v1/collections', { source: 'RSS', input: '   ' })).status, 400);
  assert.equal((await post('/v1/collections', { source: 'RSS', input: 'x'.repeat(4097) })).status, 400);
  assert.equal((await post('/v1/collections', { source: 'WIKIPEDIA', input: 'x'.repeat(201) })).status, 400);
  assert.equal((await post('/v1/collections', { source: 'GITLAB', input: 'x'.repeat(201) })).status, 400);
  assert.equal((await post('/v1/collections', { source: 'LOBSTERS', input: 'tag-com-hifen' })).status, 400);
  assert.equal((await post('/v1/collections', { source: 'LOBSTERS', input: 'x'.repeat(101) })).status, 400);
  assert.equal((await handle(req('/v1/collections', { method: 'POST', body: '{x', ...authH(token) }), env)).status, 400);
  assert.equal((await handle(req('/v1/collections/9999', authH(token)), env)).status, 404);
  assert.equal((await handle(req('/v1/collections'), env)).status, 401);
  const keyList = req('/v1/collections', { headers: { 'X-API-Key': 'local-api-key' } });
  assert.equal((await handle(keyList, env)).status, 403); // api key nao tem collections:write

  const future = new Date(Date.now() + 3600000).toISOString();
  const sched = (body, e = env) => handle(jsonReq('/v1/collections/schedules', body, token), e);
  assert.equal((await sched({ source: 'ALPHA', input: '{}', scheduledAt: 'ontem' })).status, 400);
  assert.equal((await sched({ source: 'ALPHA', input: '{}', scheduledAt: new Date(Date.now() - 1000).toISOString() })).status, 400);
  assert.equal((await sched({ source: 'ALPHA', input: '{}', scheduledAt: new Date(Date.now() + 366 * 86400000).toISOString() })).status, 400);
  const noKey = myEnv({ SCHEDULE_KEY: undefined });
  const noKeyToken = await login(noKey);
  assert.equal((await handle(jsonReq('/v1/collections/schedules',
    { source: 'ALPHA', input: '{}', scheduledAt: future }, noKeyToken), noKey)).status, 503);
  const ok = await sched({ source: 'ALPHA', input: '{"posts":[]}', scheduledAt: future });
  assert.equal(ok.status, 202);
  const run = await ok.json();
  assert.equal(run.status, 'PENDING');
  assert.equal(run.input, '{"posts":[]}'); // runOut descriptografa com SCHEDULE_KEY
  assert.equal(ok.headers.get('Location'), `/v1/collections/${run.id}`);
  // Sem SCHEDULE_KEY o input agendado nao abre (null), sem quebrar a listagem.
  const blind = { ...env, SCHEDULE_KEY: undefined };
  const blindRun = await (await handle(req(`/v1/collections/${run.id}`, authH(token)), blind)).json();
  assert.equal(blindRun.input, null);
});

test('coleta que falha vira run FAILED (upstream, ISSUU, input corrompido)', async () => {
  const env = myEnv();
  const token = await login(env);
  const runCollection = async (source, input, fetchImpl) => {
    const waits = [];
    const res = await handle(jsonReq('/v1/collections', { source, input }, token),
      env, { waitUntil: p => waits.push(p) }, fetchImpl);
    assert.equal(res.status, 202);
    const { id } = await res.json();
    await Promise.all(waits);
    return (await handle(req(`/v1/collections/${id}`, authH(token)), env)).json();
  };
  const failed = await runCollection('RSS', 'https://example.com/feed.xml',
    async () => new Response('boom', { status: 500 }));
  assert.equal(failed.status, 'FAILED');
  assert.match(failed.errorMessage, /Collection failed/);
  assert.ok(failed.finishedAt);
  const issuu = await runCollection('ISSUU', 'revista', async () => new Response('{}'));
  assert.equal(issuu.status, 'FAILED');
  // executeRun direto: inexistente e ja-SUCCEEDED sao no-op.
  await _executeRun(env, 9999);
  env.DB._sqlite.prepare(
    "INSERT INTO collection_run(source,status,created_at,encrypted_input) VALUES ('ALPHA','SUCCEEDED',?,'lixo')")
    .run(nowIso());
  const doneId = env.DB._sqlite.prepare('SELECT MAX(id) AS id FROM collection_run').get().id;
  await _executeRun(env, doneId);
  assert.equal(env.DB._sqlite.prepare('SELECT status FROM collection_run WHERE id=?').get(doneId).status, 'SUCCEEDED');
  // Input corrompido (nao descriptografa) -> FAILED.
  env.DB._sqlite.prepare(
    "INSERT INTO collection_run(source,status,created_at,encrypted_input) VALUES ('ALPHA','PENDING',?,'00:00')")
    .run(nowIso());
  const corruptId = env.DB._sqlite.prepare('SELECT MAX(id) AS id FROM collection_run').get().id;
  await _executeRun(env, corruptId);
  assert.equal(env.DB._sqlite.prepare('SELECT status FROM collection_run WHERE id=?').get(corruptId).status, 'FAILED');
  // Agendado sem SCHEDULE_KEY no dispatcher -> FAILED (input nao abre).
  const future = new Date(Date.now() + 3600000).toISOString();
  const schedRes = await handle(jsonReq('/v1/collections/schedules',
    { source: 'ALPHA', input: '{"posts":[]}', scheduledAt: future }, token), env);
  const schedRun = await schedRes.json();
  env.DB._sqlite.prepare("UPDATE collection_run SET scheduled_at='2020-01-01T00:00:00.000Z' WHERE id=?").run(schedRun.id);
  await scheduled({ ...env, SCHEDULE_KEY: undefined });
  assert.equal(env.DB._sqlite.prepare('SELECT status FROM collection_run WHERE id=?').get(schedRun.id).status, 'FAILED');
});

test('storeItems: outbox de eventos (rss com location, outro sem), duplicado', async () => {
  const env = myEnv({ EVENTS_ENABLED: 'true', EVENTS_RSS_LOCATION: 'Samambaia DF' });
  assert.deepEqual(await _storeItems(env, []), { fetched: 0, inserted: 0, duplicates: 0 });
  const counts = await _storeItems(env, [
    { source: 'rss', externalId: 'e1', title: 'Um', link: 'https://example.com/1', publishedAt: null },
    { source: 'github', externalId: 'e2', title: 'Dois', link: 'https://example.com/2', publishedAt: null },
  ]);
  assert.deepEqual(counts, { fetched: 2, inserted: 2, duplicates: 0 });
  const outbox = env.DB._sqlite.prepare('SELECT * FROM collected_item_outbox ORDER BY sequence').all();
  assert.equal(outbox.length, 2);
  const rssEvent = JSON.parse(outbox[0].envelope);
  assert.equal(rssEvent.eventType, 'item.collected');
  assert.equal(rssEvent.payload.location.query, 'Samambaia DF');
  assert.equal(JSON.parse(outbox[1].envelope).payload.location, undefined);
  const again = await _storeItems(env, [
    { source: 'rss', externalId: 'e1', title: 'Um', link: 'https://example.com/1', publishedAt: null },
  ]);
  assert.deepEqual(again, { fetched: 1, inserted: 0, duplicates: 1 });
  assert.equal(env.DB._sqlite.prepare('SELECT COUNT(*) AS n FROM collected_item_outbox').get().n, 2);
    // (fresh so compara com o banco, nao dentro do lote; INSERT OR IGNORE absorve).
  const dupBatch = await _storeItems(env, [
    { source: 'beta', externalId: 'd1', title: 'Dup', link: 'https://example.com/d', publishedAt: null },
    { source: 'beta', externalId: 'd1', title: 'Dup', link: 'https://example.com/d', publishedAt: null },
  ]);
  assert.equal(dupBatch.inserted, 1); assert.equal(dupBatch.duplicates, 1);
  assert.equal(env.DB._sqlite.prepare("SELECT COUNT(*) AS n FROM collected_item WHERE source='beta'").get().n, 1);
});

// ---------- Mastodon OAuth completo ----------
function mastodonMock({ tokenStatus = 200, searchStatus = 200, postStatus = 200, statuses = [] } = {}) {
  const calls = [];
  const fetchImpl = async (url, opts = {}) => {
    const u = String(url);
    calls.push({ url: u, opts });
    if (u.endsWith('/api/v1/apps')) return new Response(JSON.stringify({ client_id: 'cid', client_secret: 'csecret' }), { status: 200 });
    if (u.endsWith('/oauth/token')) return new Response(JSON.stringify({ access_token: 'tok-123' }), { status: tokenStatus });
    if (u.includes('/api/v2/search')) return new Response(JSON.stringify({ statuses }), { status: searchStatus });
    if (u.endsWith('/api/v1/statuses')) return new Response(JSON.stringify({ url: 'https://mastodon.social/@me/1' }), { status: postStatus });
    return new Response('{}', { status: 404 });
  };
  return { calls, fetchImpl };
}
async function connectMastodon(env, token, fetchImpl) {
  const res = await handle(jsonReq('/v1/integrations/mastodon/connect',
    { instance: 'https://mastodon.social/' }, token), env, { waitUntil() {} }, fetchImpl);
  assert.equal(res.status, 200);
  const { authorizationUrl } = await res.json();
  return new URL(authorizationUrl).searchParams.get('state');
}
async function callback(env, state, fetchImpl, code = 'codigo') {
  return handle(req(`/v1/integrations/mastodon/callback?code=${code}&state=${state}`),
    env, { waitUntil() {} }, fetchImpl);
}

test('mastodon: connect->callback->search/post->desconectar', async () => {
  const env = myEnv();
  const token = await login(env);
  const statuses = [
    { id: 's1', visibility: 'public', content: '<p>Resultado um</p>', url: 'https://mastodon.social/@a/s1', created_at: '2026-12-29T00:00:00Z' },
    { id: 's1', visibility: 'public', content: '<p>Duplicado</p>', url: 'https://mastodon.social/@a/s1', created_at: null },
    { id: 's2', visibility: 'private', content: '<p>Privado</p>', url: 'https://mastodon.social/@a/s2', created_at: null },
    { id: 's3', visibility: 'public', content: '<p>Resultado tres</p>', uri: 'https://mastodon.social/@a/s3', created_at: null },
  ];
  const mock = mastodonMock({ statuses });
  const state = await connectMastodon(env, token, mock.fetchImpl);
  assert.ok(state);
  // Segundo connect reusa o app gravado (sem novo POST /api/v1/apps).
  const state2 = await connectMastodon(env, token, mock.fetchImpl);
  assert.equal(mock.calls.filter(c => c.url.endsWith('/api/v1/apps')).length, 1);
  assert.notEqual(state, state2);

  const cb = await callback(env, state, mock.fetchImpl);
  assert.equal(cb.status, 302);
  assert.match(cb.headers.get('location'), /mastodon=connected/);
  const tokenCall = mock.calls.find(c => c.url.endsWith('/oauth/token'));
  assert.equal(tokenCall.opts.body.get('grant_type'), 'authorization_code');
  assert.equal(tokenCall.opts.body.get('client_secret'), 'csecret');
  // Replay do mesmo state falha.
  const replay = await callback(env, state, mock.fetchImpl);
  assert.match(replay.headers.get('location'), /mastodon=error/);

  const status = await (await handle(req('/v1/integrations/mastodon/connection', authH(token)), env)).json();
  assert.deepEqual(status, { connected: true, instance: 'https://mastodon.social' });

  const search = await handle(jsonReq('/v1/integrations/mastodon/search', { query: 'resultado', limit: 10 }, token),
    env, { waitUntil() {} }, mock.fetchImpl);
  assert.equal(search.status, 200);
  const searchCall = mock.calls.find(c => c.url.includes('/api/v2/search'));
  assert.match(searchCall.url, /type=statuses&limit=10&q=resultado/);
  assert.equal(searchCall.opts.headers.Authorization, 'Bearer tok-123');
    // (worker.mjs:376) mas normalize() le `it.id` (worker.mjs:179), entao todo
  // resultado e filtrado e os contadores voltam zerados.
  assert.deepEqual(await search.json(), { fetched: 2, inserted: 2, duplicates: 0 });
  const stored = env.DB._sqlite.prepare("SELECT COUNT(*) AS n FROM collected_item WHERE source='mastodon-oauth'").get();
  assert.equal(stored.n, 2);

  // Validacoes de search/post: 400
  for (const body of [{ query: '' }, { query: 'x'.repeat(501) }, { query: 'x', limit: 0 },
    { query: 'x', limit: 41 }, { query: 'x', limit: 1.5 }]) {
    assert.equal((await handle(jsonReq('/v1/integrations/mastodon/search', body, token),
      env, { waitUntil() {} }, mock.fetchImpl)).status, 400, JSON.stringify(body));
  }
  const post = await handle(jsonReq('/v1/integrations/mastodon/post',
    { text: 'ola mundo', visibility: 'public' }, token), env, { waitUntil() {} }, mock.fetchImpl);
  assert.equal(post.status, 200);
  assert.equal((await post.json()).url, 'https://mastodon.social/@me/1');
  const postCall = mock.calls.find(c => c.url.endsWith('/api/v1/statuses'));
  assert.equal(postCall.opts.body.get('status'), 'ola mundo');
  assert.equal(postCall.opts.body.get('visibility'), 'public');
  for (const body of [{ text: '' }, { text: 'x'.repeat(501) }, { text: 'ok', visibility: 'private' }]) {
    assert.equal((await handle(jsonReq('/v1/integrations/mastodon/post', body, token),
      env, { waitUntil() {} }, mock.fetchImpl)).status, 400, JSON.stringify(body));
  }
  // Upstream falhando: 502
  const failing = mastodonMock({ searchStatus: 500, postStatus: 422 });
  assert.equal((await handle(jsonReq('/v1/integrations/mastodon/search', { query: 'x' }, token),
    env, { waitUntil() {} }, failing.fetchImpl)).status, 502);
  assert.equal((await handle(jsonReq('/v1/integrations/mastodon/post', { text: 'x' }, token),
    env, { waitUntil() {} }, failing.fetchImpl)).status, 502);
    // tratamento e vira 500 (nao 502).
  const huge = async () => new Response('x'.repeat(2097153), { status: 200 });
  assert.equal((await handle(jsonReq('/v1/integrations/mastodon/search', { query: 'x' }, token),
    env, { waitUntil() {} }, huge)).status, 502);

  // Desconectar: 204, status volta a false, search/post voltam a 409.
  assert.equal((await handle(req('/v1/integrations/mastodon/connection',
    { method: 'DELETE', ...authH(token) }), env)).status, 204);
  const after = await (await handle(req('/v1/integrations/mastodon/connection', authH(token)), env)).json();
  assert.deepEqual(after, { connected: false, instance: null });
  assert.equal((await handle(jsonReq('/v1/integrations/mastodon/search', { query: 'x' }, token), env)).status, 409);
  assert.equal((await handle(jsonReq('/v1/integrations/mastodon/post', { text: 'x' }, token), env)).status, 409);
});

test('mastodon: erros de connect/callback, 503 sem chave, 404 subrota', async () => {
  const env = myEnv();
  const token = await login(env);
  assert.equal((await handle(req('/v1/integrations/mastodon/connection'), env)).status, 401);
  assert.equal((await handle(req('/v1/integrations/mastodon/nao-existe', authH(token)), env)).status, 404);
  assert.equal((await handle(jsonReq('/v1/integrations/mastodon/connect', {}, token), env)).status, 400);
  assert.equal((await handle(req('/v1/integrations/mastodon/connect',
    { method: 'POST', body: '{x', ...authH(token) }), env)).status, 400);
  // App nao criado no upstream: 502
  const appFail = async () => new Response('{}', { status: 500 });
  assert.equal((await handle(jsonReq('/v1/integrations/mastodon/connect',
    { instance: 'https://mastodon.social' }, token), env, { waitUntil() {} }, appFail)).status, 502);
  // Sem SCHEDULE_KEY: 503 (auth valida antes)
  const noKey = { ...env, SCHEDULE_KEY: undefined };
  assert.equal((await handle(req('/v1/integrations/mastodon/connection', authH(token)), noKey)).status, 503);
  // Callback sem code/state e com state desconhecido: redirect de erro.
  for (const path of ['/v1/integrations/mastodon/callback',
    '/v1/integrations/mastodon/callback?code=x&state=desconhecido']) {
    const res = await handle(req(path), env);
    assert.equal(res.status, 302);
    assert.match(res.headers.get('location'), /mastodon=error/);
  }
  // State expirado: erro. Token endpoint falhando: erro (e state consumido).
  const mock = mastodonMock();
  const expiredState = await connectMastodon(env, token, mock.fetchImpl);
  env.DB._sqlite.prepare("UPDATE mastodon_oauth_state SET expires_at='2020-01-01T00:00:00.000Z' WHERE state=?")
    .run(expiredState);
  assert.match((await callback(env, expiredState, mock.fetchImpl)).headers.get('location'), /mastodon=error/);
  const state = await connectMastodon(env, token, mock.fetchImpl);
  const tokenFail = mastodonMock({ tokenStatus: 400 });
  assert.match((await callback(env, state, tokenFail.fetchImpl)).headers.get('location'), /mastodon=error/);
  assert.equal(env.DB._sqlite.prepare('SELECT COUNT(*) AS n FROM mastodon_oauth_state WHERE state=?').get(state).n, 0);
  // MASTODON_RETURN_URL customizada no redirect de sucesso.
  const custom = { ...env, MASTODON_RETURN_URL: 'https://app.example.com/voltar' };
  const state3 = await connectMastodon(custom, token, mock.fetchImpl);
  const cb = await callback(custom, state3, mock.fetchImpl);
  assert.equal(cb.headers.get('location'), 'https://app.example.com/voltar?mastodon=connected');
  // Instancia fora da allowlist customizada: 400; dentro: ok.
  const restricted = { ...env, MASTODON_ALLOWED_INSTANCES: 'https://outra.social' };
  assert.equal((await handle(jsonReq('/v1/integrations/mastodon/connect',
    { instance: 'https://mastodon.social' }, token), restricted, { waitUntil() {} }, mock.fetchImpl)).status, 400);
});

// ---------- Assets / scheduled / default export / 500 ----------
test('serveAsset via __POC_ASSETS__: index, immutable, SPA fallback, 404, ASSETS', async () => {
  const env = myEnv();
  const b64 = s => Buffer.from(s).toString('base64');
  globalThis.__POC_ASSETS__ = {
    '/index.html': { body: b64('<h1>app</h1>') },
    '/assets/app-abc.js': { body: b64('console.log(1)') },
    '/favicon.ico': { body: b64('ico') },
    '/arquivo.xyz': { body: b64('bin') },
  };
  try {
    const home = await handle(req('/'), env);
    assert.equal(home.status, 200);
    assert.match(home.headers.get('Content-Type'), /text\/html/);
    assert.equal(home.headers.get('Cache-Control'), 'public, max-age=300');
    assert.equal(await home.text(), '<h1>app</h1>');
    const js = await handle(req('/assets/app-abc.js'), env);
    assert.equal(js.headers.get('Content-Type'), 'text/javascript');
    assert.match(js.headers.get('Cache-Control'), /immutable/);
    const spa = await handle(req('/rota/da/spa'), env);
    assert.equal(spa.status, 200);
    assert.equal(await spa.text(), '<h1>app</h1>');
    assert.equal((await handle(req('/nao-existe.png'), env)).status, 404);
    const unknown = await handle(req('/arquivo.xyz'), env);
    assert.equal(unknown.headers.get('Content-Type'), 'application/octet-stream');
  } finally {
    delete globalThis.__POC_ASSETS__;
  }
  // Sem assets: 404. Com env.ASSETS: delega.
  assert.equal((await handle(req('/'), env)).status, 404);
  const withAssets = { ...env, ASSETS: { fetch: async () => new Response('do-assets', { status: 200 }) } };
  assert.equal(await (await handle(req('/qualquer'), withAssets)).text(), 'do-assets');
});

test('scheduled: executa devido com fetch mockado e limpa state expirado', async () => {
  const env = myEnv();
  const token = await login(env);
  const future = new Date(Date.now() + 3600000).toISOString();
  const res = await handle(jsonReq('/v1/collections/schedules',
    { source: 'RSS', input: 'https://example.com/feed.xml', scheduledAt: future }, token), env);
  const run = await res.json();
  env.DB._sqlite.prepare("UPDATE collection_run SET scheduled_at='2020-01-01T00:00:00.000Z' WHERE id=?").run(run.id);
  const insertState = env.DB._sqlite.prepare(
    'INSERT INTO mastodon_oauth_state(state,user_id,instance,expires_at) VALUES (?,?,?,?)');
  insertState.run('expirado', 'admin@localhost.test', 'https://mastodon.social', '2020-01-01T00:00:00.000Z');
  insertState.run('valido', 'admin@localhost.test', 'https://mastodon.social', '2999-01-01T00:00:00.000Z');
  const xml = feedXml([{ id: 'sch1', title: 'Agendado', link: 'https://example.com/sch1' }]);
  await scheduled(env, async () => new Response(xml, { status: 200 }));
  const done = await (await handle(req(`/v1/collections/${run.id}`, authH(token)), env)).json();
  assert.equal(done.status, 'SUCCEEDED');
  assert.equal(done.inserted, 1);
  const states = env.DB._sqlite.prepare('SELECT state FROM mastodon_oauth_state').all();
  assert.deepEqual(states.map(s => s.state), ['valido']);
});

test('default export, openapi/swagger subrotas, erro interno 500', async () => {
  const env = myEnv();
  const token = await login(env);
  const docs = await worker.fetch(req('/v3/api-docs/extra', authH(token)), env, { waitUntil() {} });
  assert.equal(docs.status, 200);
  assert.equal((await docs.json()).openapi, '3.0.0');
  assert.ok(docs.headers.get('Content-Security-Policy'));
  const swagger = await handle(req('/swagger-ui/index.html', authH(token)), env);
  assert.equal(swagger.status, 200);
  assert.match(await swagger.text(), /poc-dashboard API/);
  const waits = [];
  worker.scheduled({}, env, { waitUntil: p => waits.push(p) });
  await Promise.all(waits);
  // DB quebrado depois da auth: catch geral vira 500.
  const broken = { ...env, DB: { prepare() { throw new Error('db down'); } } };
  const res = await handle(req('/v1/items', authH(token)), broken);
  assert.equal(res.status, 500);
  assert.equal((await res.json()).error, 'internal-error');
});

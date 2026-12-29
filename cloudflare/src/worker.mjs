// poc-dashboard — Worker (Cloudflare Free) + D1.
// Espelho do backend Java/Spring (src/main/java + libs/): mesmo contrato /v1/*.
// Regra de paridade: mudou um lado, muda o outro na mesma entrega (ver PARIDADE.md).
const assetsMap = () => globalThis.__POC_ASSETS__ || {};
const SOURCES = ['RSS','GOOGLE_NEWS','WORDPRESS','ALPHA','BETA','MASTODON','LEMMY','DEV_TO','HACKER_NEWS','STACK_EXCHANGE','GITHUB','TABNEWS','WIKIPEDIA','GITLAB','LOBSTERS','ISSUU'];
const SCOPES = { ADMIN:'items:read items:delete collections:write admin:users', OPERATOR:'items:read collections:write' };
const SEC_HEADERS = {
  'Content-Security-Policy':"default-src 'self'; script-src 'self'; style-src 'self' 'unsafe-inline'; img-src 'self' data: blob:; font-src 'self' data:; connect-src 'self'; media-src 'self' blob:; worker-src 'self' blob:; object-src 'none'; base-uri 'self'; frame-ancestors 'none'; form-action 'self'",
  'Strict-Transport-Security':'max-age=31536000; includeSubDomains',
  'X-Content-Type-Options':'nosniff','Referrer-Policy':'no-referrer','X-Frame-Options':'DENY',
  'Permissions-Policy':'camera=(), microphone=(), geolocation=(), payment=(), usb=()',
  'Cross-Origin-Opener-Policy':'same-origin','Cross-Origin-Resource-Policy':'same-origin',
  'X-Robots-Tag':'noindex, nofollow'
};
const enc = new TextEncoder(), dec = new TextDecoder();
// Erros monitorados (Free): log JSON no Workers Logs, so evento/status/path sem
// query string, sem segredo, sem corpo. Health em /v1/health p/ checagem externa.
export function logEvent(event, status, path){
  console.error(JSON.stringify({level:'error', event, status, path:String(path||'').split('?')[0].slice(0,200), ts:nowIso()}));
}
export const nowIso = () => new Date().toISOString();
const clampPage = v => Math.max(0, parseInt(v ?? '0', 10) || 0);
const clampSize = v => Math.min(100, Math.max(1, parseInt(v ?? '20', 10) || 20));
export function slug(source){ return source.toLowerCase().replaceAll('_','-'); }
function json(data, status=200, extra={}){ return new Response(JSON.stringify(data), {status, headers:{'Content-Type':'application/json', 'Cache-Control':'no-store', ...SEC_HEADERS, ...extra}}); }
function err(status, message){ return json({error:message}, status); }
export function timingSafeEqual(a,b){ const x=enc.encode(String(a)), y=enc.encode(String(b)); let d=x.length^y.length; for(let i=0;i<Math.max(x.length,y.length);i++) d|=(x[i]||0)^(y[i]||0); return d===0; }
const b64url = buf => btoa(String.fromCharCode(...new Uint8Array(buf))).replaceAll('+','-').replaceAll('/','_').replaceAll('=','');
const b64urlText = s => b64url(enc.encode(s));
function b64urlDecode(s){ s=s.replaceAll('-','+').replaceAll('_','/'); while(s.length%4) s+='='; const bin=atob(s); return Uint8Array.from(bin, c=>c.charCodeAt(0)); }
const hex = buf => [...new Uint8Array(buf)].map(b=>b.toString(16).padStart(2,'0')).join('');
const unhex = s => Uint8Array.from(s.match(/../g).map(h=>parseInt(h,16)));
export async function sha256Hex(text){ return hex(await crypto.subtle.digest('SHA-256', enc.encode(text))); }
async function hmacKey(secret){ return crypto.subtle.importKey('raw', enc.encode(secret), {name:'HMAC', hash:'SHA-256'}, false, ['sign','verify']); }
export async function signJwt(secret, email, role, tokenVersion=0){
  const now = Math.floor(Date.now()/1000);
  const head = b64urlText(JSON.stringify({alg:'HS256',typ:'JWT'}));
  const body = b64urlText(JSON.stringify({iss:'poc-dashboard', sub:email, scope:SCOPES[role], tv:tokenVersion, iat:now, exp:now+900}));
  const sig = await crypto.subtle.sign('HMAC', await hmacKey(secret), enc.encode(`${head}.${body}`));
  return `${head}.${body}.${b64url(sig)}`;
}
export async function verifyJwt(secret, token){
  try{
    const [h,b,s] = String(token).split('.'); if(!h||!b||!s) return null;
    const ok = await crypto.subtle.verify('HMAC', await hmacKey(secret), b64urlDecode(s), enc.encode(`${h}.${b}`));
    if(!ok) return null;
    const payload = JSON.parse(dec.decode(b64urlDecode(b)));
    if(payload.iss!=='poc-dashboard' || payload.exp <= Math.floor(Date.now()/1000)) return null;
    return payload;
  }catch{ return null; }
}
// PBKDF2-SHA256 via WebCrypto. Iteracoes limitadas pelo CPU do Free (10ms):
// divergencia declarada vs BCrypt do Java (ver PARIDADE.md).
export const PBKDF2_ITER = 100000;
export async function hashPassword(password, iter=PBKDF2_ITER){
  const salt = crypto.getRandomValues(new Uint8Array(16));
  const key = await crypto.subtle.importKey('raw', enc.encode(password), 'PBKDF2', false, ['deriveBits']);
  const bits = await crypto.subtle.deriveBits({name:'PBKDF2', salt, iterations:iter, hash:'SHA-256'}, key, 256);
  return `pbkdf2$${iter}$${hex(salt)}$${hex(bits)}`;
}
export async function verifyPassword(password, stored){
  try{
    const [kind, iter, saltHex, hashHex] = String(stored).split('$');
    if(kind!=='pbkdf2') return false;
    const key = await crypto.subtle.importKey('raw', enc.encode(password), 'PBKDF2', false, ['deriveBits']);
    const bits = await crypto.subtle.deriveBits({name:'PBKDF2', salt:unhex(saltHex), iterations:parseInt(iter,10), hash:'SHA-256'}, key, 256);
    return timingSafeEqual(hex(bits), hashHex);
  }catch{ return false; }
}
async function aesKeyFromHex(hexKey){ return crypto.subtle.importKey('raw', unhex(hexKey), 'AES-GCM', false, ['encrypt','decrypt']); }
async function aesKeyDerived(secret){ const d = await crypto.subtle.digest('SHA-256', enc.encode(secret)); return crypto.subtle.importKey('raw', d, 'AES-GCM', false, ['encrypt','decrypt']); }
export async function encryptText(key, text){
  const iv = crypto.getRandomValues(new Uint8Array(12));
  const ct = await crypto.subtle.encrypt({name:'AES-GCM', iv}, key, enc.encode(text));
  return `${hex(iv)}:${hex(ct)}`;
}
export async function decryptText(key, stored){
  try{ const [iv, ct] = String(stored).split(':'); return dec.decode(await crypto.subtle.decrypt({name:'AES-GCM', iv:unhex(iv)}, key, unhex(ct))); }
  catch{ return null; }
}
async function inputKey(env, scheduled){
  if(scheduled) return env.SCHEDULE_KEY ? aesKeyFromHex(env.SCHEDULE_KEY) : null;
  return aesKeyDerived(env.JWT_SECRET || 'poc-dashboard-dev');
}
const db = env => env.DB;
async function bootstrapAdmin(env){
  if(!env.ADMIN_EMAIL || !env.ADMIN_PASSWORD_HASH) return;
  const row = await db(env).prepare('SELECT id FROM user_account WHERE email=?').bind(env.ADMIN_EMAIL).first();
  if(!row) await db(env).prepare('INSERT INTO user_account(email,password_hash,role,enabled,created_at) VALUES (?,?,?,?,?)')
    .bind(env.ADMIN_EMAIL, env.ADMIN_PASSWORD_HASH, 'ADMIN', 1, nowIso()).run();
}
async function auth(request, env, scope){
  const header = request.headers.get('Authorization') || '';
  if(header.startsWith('Bearer ') && env.JWT_SECRET){
    const payload = await verifyJwt(env.JWT_SECRET, header.slice(7));
    if(payload){
      // Redefinir a senha incrementa token_version e invalida JWTs antigos.
      // Usuario removido/desativado nao vale ate expirar; scope vem do papel
      // ATUAL no banco, nunca do claim (rebaixar papel vale na hora).
      const user = await db(env).prepare('SELECT email, role, enabled, token_version FROM user_account WHERE email=? COLLATE NOCASE').bind(payload.sub).first();
      if(!user || !user.enabled || (user.token_version||0)!==(payload.tv||0)) return {error:401};
      const scopes = (SCOPES[user.role]||'').split(' ').filter(Boolean);
      if(scope && !scopes.includes(scope)) return {error:403};
      return {email:user.email, scopes};
    }
    return {error:401};
  }
  const apiKey = request.headers.get('X-API-Key');
  if(apiKey && env.API_KEY && timingSafeEqual(apiKey, env.API_KEY)){
    if(scope==='items:read') return {email:'api-key', scopes:['items:read']};
    return {error:403};
  }
  return {error:401};
}
export const MAX_BODY_BYTES = 16384;
async function readBoundedBody(request, maxBytes){
  const declared = Number(request.headers.get('content-length'));
  if(Number.isFinite(declared) && declared > maxBytes) return null;
  if(!request.body) return new Uint8Array();
  const reader = request.body.getReader(), chunks=[]; let total=0;
  for(;;){ const {done, value} = await reader.read(); if(done) break;
    total += value.byteLength;
    if(total > maxBytes){ await reader.cancel().catch(()=>{}); return null; }
    chunks.push(value); }
  const out = new Uint8Array(total); let off=0;
  for(const c of chunks){ out.set(c, off); off+=c.byteLength; }
  return out;
}
async function readJson(request){
  const bytes = await readBoundedBody(request, MAX_BODY_BYTES);
  if(bytes===null) return {error:413};
  const text = dec.decode(bytes);
  if(!text) return {body:{}};
  try{ const body=JSON.parse(text); return {body:(body&&typeof body==='object')?body:{}}; }catch{ return {error:400}; }
}
const itemOut = r => ({id:r.id, source:r.source, externalId:r.external_id, title:r.title, link:r.link, publishedAt:r.published_at, collectedAt:r.collected_at});
async function runOut(env, r){
  let input = null;
  if(r.encrypted_input){
    const key = await inputKey(env, !!r.scheduled_at);
    if(key) input = await decryptText(key, r.encrypted_input);
  }
  return {id:r.id, source:r.source, status:r.status, createdAt:r.created_at, scheduledAt:r.scheduled_at, startedAt:r.started_at, finishedAt:r.finished_at, input, fetched:r.fetched, inserted:r.inserted, duplicates:r.duplicates, errorMessage:r.error_message};
}

// ---- Coleta: guardas SSRF + fontes (espelho de libs/poc-collector*) ----
// Divergencia declarada: Worker nao resolve DNS p/ checar IP privado como o Java;
// bloqueamos literal privado/loopback/metadata, credenciais e redirects revalidados.
// Coleta so HTTPS publico (paridade: PublicHttpsFeedUrlPolicy e
// RssFeedLinkValidator no Java). http:, credencial e porta customizada fora.
export function isPublicHttpsUrl(raw){
  let u; try{ u = new URL(raw); }catch{ return false; }
  if(u.protocol!=='https:' || u.username || u.password || (u.port && u.port!=='443')) return false;
  const h = u.hostname.toLowerCase();
  if(h==='localhost' || h.endsWith('.local') || h.endsWith('.internal') || h==='metadata.google.internal') return false;
  if(/^\d+\.\d+\.\d+\.\d+$/.test(h)){
    const [a,b] = h.split('.').map(Number);
    if(a===10||a===127||a===0||(a===172&&b>=16&&b<=31)||(a===192&&b===168)||(a===169&&b===254)||a>=224) return false;
  }
  if(h.includes(':')) return false; // literal IPv6: recusado (Java aceita publico; declarado)
  return true;
}
async function fetchBounded(url, {maxBytes=1048576, timeoutMs=10000, headers={}, redirects=3, fetchImpl=fetch, feedContentType=false}={}){
  let current = url;
  for(let hop=0; hop<=redirects; hop++){
    if(!isPublicHttpsUrl(current)) throw new Error('url-not-public');
    const res = await fetchImpl(current, {redirect:'manual', signal:AbortSignal.timeout(timeoutMs),
      headers:{'User-Agent':'poc-dashboard-collector/1.0', ...headers}});
    if([301,302,303,307,308].includes(res.status)){
      const loc = res.headers.get('location'); if(!loc || hop===redirects) throw new Error('redirect');
      current = new URL(loc, current).toString(); continue;
    }
    if(!res.ok) throw new Error(`upstream-${res.status}`);
    if(feedContentType){
      const ct = (res.headers.get('content-type')||'').split(';')[0].trim().toLowerCase();
      const okTypes = ['application/rss+xml','application/atom+xml','application/xml','text/xml',
        'application/xhtml+xml','text/plain','application/octet-stream',''];
      if(!okTypes.includes(ct)) throw new Error('bad-content-type');
    }
    const declared = Number(res.headers.get('content-length'));
    if(Number.isFinite(declared) && declared > maxBytes) throw new Error('too-large');
    if(!res.body) return '';
    const reader = res.body.getReader(), chunks=[]; let total=0;
    for(;;){ const {done, value} = await reader.read(); if(done) break;
      total += value.byteLength;
      if(total > maxBytes){ await reader.cancel().catch(()=>{}); throw new Error('too-large'); }
      chunks.push(value); }
    const buf = new Uint8Array(total); let off=0;
    for(const c of chunks){ buf.set(c, off); off+=c.byteLength; }
    return dec.decode(buf);
  }
}
export const isPublicHttpUrl = isPublicHttpsUrl; // alias legado, mesma regra https-only
export const stripHtml = s => String(s ?? '').replace(/<[^>]*>/g,' ')
  .replaceAll('&amp;','&').replaceAll('&lt;','<').replaceAll('&gt;','>').replaceAll('&quot;','"').replaceAll('&#39;',"'").replaceAll('&nbsp;',' ')
  .replace(/\s+/g,' ').trim();
const cdata = s => String(s ?? '').replace(/<!\[CDATA\[([\s\S]*?)\]\]>/g,'$1').trim();
function tag(block, names){
  for(const n of names){
    const m = block.match(new RegExp(`<${n}(?:\\s[^>]*)?>([\\s\\S]*?)</${n}>`,'i'));
    if(m) return stripHtml(cdata(m[1]));
  }
  return null;
}
export function parseFeed(xml, limit=1000){
  const items = [];
  const blocks = xml.match(/<item[\s>][\s\S]*?<\/item>|<entry[\s>][\s\S]*?<\/entry>/gi) || [];
  for(const block of blocks.slice(0, limit)){
    let link = tag(block, ['link']);
    if(!link){ const m = block.match(/<link[^>]*href="([^"]+)"/i); link = m ? m[1] : null; }
    const id = tag(block, ['guid','id']) || link;
    const title = tag(block, ['title']);
    const dateRaw = tag(block, ['pubDate','published','updated','dc:date']);
    const d = dateRaw ? new Date(dateRaw) : null;
    items.push({id, title, link, publishedAt: d && !isNaN(d) ? d.toISOString() : null});
  }
  return items;
}
function normalize(rawItems, sourceSlug){
  const out = [];
  for(const it of rawItems.slice(0,1000)){
    const externalId = String(it.id ?? '').slice(0,2000);
    const link = String(it.link ?? '').slice(0,2000);
    const title = it.title ? stripHtml(it.title).slice(0,1000) : null;
    if(!externalId || !link || !isPublicHttpsUrl(link)) continue;
    out.push({source:sourceSlug, externalId, title, link, publishedAt:it.publishedAt || null});
  }
  return out;
}
const REST = {
  MASTODON: i => { const t=i.replace(/^#/,''); if(!/^[A-Za-z0-9_]{1,100}$/.test(t)) throw new Error('input');
    return [`https://mastodon.social/api/v1/timelines/tag/${t}?limit=40`, d=>d.map(p=>({id:p.id,title:stripHtml(p.content||p.spoiler_text),link:p.url||p.uri,publishedAt:p.created_at}))]; },
  LEMMY: i => [`https://lemmy.world/api/v3/search?q=${encodeURIComponent(i)}&type_=Posts&limit=40`,
    d=>(d.posts||[]).map(x=>({id:x.post.id,title:x.post.name,link:x.post.url||x.post.ap_id,publishedAt:x.post.published}))],
  DEV_TO: i => { if(!/^@?[A-Za-z0-9_-]{1,100}$/.test(i)) throw new Error('input');
    const q = i.startsWith('@') ? `username=${i.slice(1)}` : `tag=${i}`;
    return [`https://dev.to/api/articles?${q}&per_page=30`, d=>d.map(a=>({id:a.id,title:a.title,link:a.url||a.canonical_url,publishedAt:a.published_at}))]; },
  HACKER_NEWS: i => [`https://hn.algolia.com/api/v1/search?query=${encodeURIComponent(i)}&tags=story&hitsPerPage=30`,
    d=>(d.hits||[]).map(h=>({id:h.objectID,title:h.title,link:h.url||`https://news.ycombinator.com/item?id=${h.objectID}`,publishedAt:h.created_at}))],
  STACK_EXCHANGE: i => [`https://api.stackexchange.com/2.3/search?order=desc&sort=activity&intitle=${encodeURIComponent(i)}&site=stackoverflow&pagesize=30`,
    d=>(d.items||[]).map(q=>({id:q.question_id,title:q.title,link:q.link,publishedAt:q.creation_date?new Date(q.creation_date*1000).toISOString():null}))],
  GITHUB: i => [`https://api.github.com/search/repositories?q=${encodeURIComponent(i)}&sort=updated&per_page=30`,
    d=>(d.items||[]).map(r=>({id:r.id,title:r.full_name+(r.description?` — ${r.description}`:''),link:r.html_url,publishedAt:r.updated_at}))],
  TABNEWS: i => { const base='https://www.tabnews.com.br/api/v1/contents';
    const url = i.startsWith('@') ? `${base}/${encodeURIComponent(i.slice(1))}?per_page=30`
      : ['relevant','new','old'].includes(i) ? `${base}?strategy=${i}&per_page=30` : `${base}?strategy=relevant&per_page=100`;
    return [url, d=>{ let arr=Array.isArray(d)?d:(d.items||[]);
      if(!i.startsWith('@') && !['relevant','new','old'].includes(i)) arr=arr.filter(x=>(x.title||'').toLowerCase().includes(i.toLowerCase()));
      return arr.map(x=>({id:x.id,title:x.title,link:`https://www.tabnews.com.br/${x.owner_username}/${x.slug}`,publishedAt:x.published_at})); }]; },
  WIKIPEDIA: i => [`https://en.wikipedia.org/w/api.php?action=query&list=search&srsearch=${encodeURIComponent(i)}&format=json`,
    d=>((d.query||{}).search||[]).map(p=>({id:p.pageid,title:p.title,link:`https://en.wikipedia.org/?curid=${p.pageid}`,publishedAt:p.timestamp}))],
  GITLAB: i => [`https://gitlab.com/api/v4/projects?search=${encodeURIComponent(i)}&per_page=30`,
    d=>d.map(p=>({id:p.id,title:p.name_with_namespace||p.name,link:p.web_url,publishedAt:p.last_activity_at}))],
  LOBSTERS: i => { if(i!=='hottest' && !/^[A-Za-z0-9]{1,100}$/.test(i)) throw new Error('input');
    return [i==='hottest'?'https://lobste.rs/hottest.json':`https://lobste.rs/t/${i}.json`,
      d=>d.map(p=>({id:p.short_id,title:p.title,link:p.url||p.comments_url,publishedAt:p.created_at}))]; },
};
export async function collect(source, input, fetchImpl=fetch){
  const s = slug(source);
  if(source==='ISSUU') throw new Error('source-unavailable');
  if(source==='ALPHA' || source==='BETA'){
    const parsed = JSON.parse(input);
    const arr = source==='ALPHA' ? (parsed.posts||[]).map(p=>({id:p.id,title:p.text,link:p.url,publishedAt:p.created_at}))
      : (parsed.items||[]).map(p=>({id:p.postId,title:p.body,link:p.link,publishedAt:p.publishedAt}));
    return normalize(arr, s);
  }
  if(source==='RSS' || source==='GOOGLE_NEWS' || source==='WORDPRESS'){
    let url = input.trim();
    if(source==='GOOGLE_NEWS') url = `https://news.google.com/rss/search?q=${encodeURIComponent(input)}&hl=en-US&gl=US&ceid=US:en`;
    if(source==='WORDPRESS'){
      const tagSlug = input.normalize('NFD').replace(/[\u0300-\u036f]/g,'').toLowerCase().replace(/[^a-z0-9]+/g,'-').replace(/^-|-$/g,'');
      url = `https://wordpress.com/tag/${tagSlug}/feed/`;
    }
    const xml = await fetchBounded(url, {fetchImpl, feedContentType:true});
    let items = parseFeed(xml, source==='RSS'?1000:100);
    if(source==='RSS'){
      const ns = await sha256Hex(input.trim());
      items = items.map(it=>({...it, id:`${ns}:${it.id}`}));
    }
    return normalize(items.filter(it=>it.title || source==='RSS'), s);
  }
  const spec = REST[source]; if(!spec) throw new Error('source');
  const [url, map] = spec(input.trim());
  const text = await fetchBounded(url, {maxBytes:2097152, redirects:0, fetchImpl,
    headers: source==='GITHUB' ? {Accept:'application/vnd.github+json'} : {}});
  return normalize(map(JSON.parse(text)), s);
}
async function storeItems(env, items){
  if(!items.length) return {fetched:0, inserted:0, duplicates:0};
  const source = items[0].source;
  const removals = await db(env).prepare('SELECT external_id FROM item_removal WHERE source=?').bind(source).all();
  const removed = new Set((removals.results||[]).map(r=>r.external_id));
  const kept = items.filter(it=>!removed.has(it.externalId));
  const existing = await db(env).prepare('SELECT external_id FROM collected_item WHERE source=?').bind(source).all();
  const have = new Set((existing.results||[]).map(r=>r.external_id));
  const seenBatch=new Set(); const fresh = kept.filter(it=>{ if(have.has(it.externalId)||seenBatch.has(it.externalId)) return false; seenBatch.add(it.externalId); return true; });
  const collectedAt = nowIso();
  const stmts = fresh.map(it=>db(env).prepare(
    'INSERT OR IGNORE INTO collected_item(source,external_id,title,link,published_at,collected_at) VALUES (?,?,?,?,?,?)')
    .bind(it.source, it.externalId, it.title, it.link, it.publishedAt, collectedAt));
  if(env.EVENTS_ENABLED==='true'){
    for(const it of fresh){
      const envelope = {eventId:crypto.randomUUID(), eventType:'item.collected', schemaVersion:'1', source:'poc-dashboard',
        correlationId:`${it.source}:${it.externalId}`, occurredAt:collectedAt,
        payload:{source:it.source, externalId:it.externalId, title:it.title, url:it.link, collectedAt,
          ...(it.source==='rss' && env.EVENTS_RSS_LOCATION ? {location:{query:String(env.EVENTS_RSS_LOCATION).slice(0,256)}} : {})}};
      stmts.push(db(env).prepare('INSERT OR IGNORE INTO collected_item_outbox(event_id,event_key,envelope) VALUES (?,?,?)')
        .bind(envelope.eventId, `${it.source}:${it.externalId}`, JSON.stringify(envelope)));
    }
  }
  if(stmts.length) await db(env).batch(stmts);
  return {fetched:kept.length, inserted:fresh.length, duplicates:kept.length-fresh.length};
}
async function executeRun(env, runId, fetchImpl=fetch){
  const run = await db(env).prepare('SELECT * FROM collection_run WHERE id=?').bind(runId).first();
  if(!run || run.status==='SUCCEEDED') return;
  await db(env).prepare("UPDATE collection_run SET status='RUNNING', started_at=? WHERE id=?").bind(nowIso(), runId).run();
  try{
    const key = await inputKey(env, !!run.scheduled_at);
    const input = key ? await decryptText(key, run.encrypted_input) : null;
    if(input===null) throw new Error('input');
    const items = await collect(run.source, input, fetchImpl);
    const counts = await storeItems(env, items);
    await db(env).prepare("UPDATE collection_run SET status='SUCCEEDED', finished_at=?, fetched=?, inserted=?, duplicates=?, error_message=NULL WHERE id=?")
      .bind(nowIso(), counts.fetched, counts.inserted, counts.duplicates, runId).run();
  }catch{
    await db(env).prepare("UPDATE collection_run SET status='FAILED', finished_at=?, error_message=? WHERE id=?")
      .bind(nowIso(), 'Collection failed for this source. Check the input and try again.', runId).run();
  }
}


// ---- Primeiro acesso / redefinicao de senha (espelho de PasswordResetService) ----
// Token aleatorio forte, so o hash SHA-256 gravado, 30 min, uso unico; pedir um
// novo invalida os anteriores. Resposta do pedido publico e sempre generica.
// O link vai no fragmento (#token=) p/ nunca chegar ao servidor/log/referrer.
export const RESET_TTL_MS = 30*60*1000;
export function isStrongPassword(password){
  const bytes = enc.encode(String(password ?? '')).length;
  if(bytes < 12 || bytes > 72) return false;
  const classes = [/[a-z]/, /[A-Z]/, /\d/, /[^A-Za-z0-9]/].filter(r=>r.test(password)).length;
  return classes >= 2;
}
async function audit(env, event, email){
  await db(env).prepare('INSERT INTO auth_audit(event,email,created_at) VALUES (?,?,?)').bind(event, email, nowIso()).run();
}
async function createResetToken(env, user){
  const token = b64url(crypto.getRandomValues(new Uint8Array(32)));
  const expiresAt = new Date(Date.now()+RESET_TTL_MS).toISOString();
  await db(env).batch([
    db(env).prepare('UPDATE password_reset_token SET used_at=? WHERE user_id=? AND used_at IS NULL').bind(nowIso(), user.id),
    db(env).prepare('INSERT INTO password_reset_token(user_id,token_hash,created_at,expires_at) VALUES (?,?,?,?)')
      .bind(user.id, await sha256Hex(token), nowIso(), expiresAt)]);
  await audit(env, 'password-reset.requested', user.email);
  return {token, expiresAt};
}
const resetGeneric = () => json({status:'accepted',
  message:'If an account exists for this email, a password reset link will be sent.'}, 202);
async function handlePasswordReset(request, env, url){
  const path = url.pathname;
  if(path==='/v1/auth/password-reset/request' && request.method==='POST'){
    const {body} = await readJson(request);
    const email = String(body?.email||'').trim().toLowerCase().slice(0,254);
    const ip = request.headers.get('CF-Connecting-IP') || 'local';
    if(!email.includes('@')) return resetGeneric();
    const since = new Date(Date.now()-3600000).toISOString();
    const attempts = await db(env).prepare(
      'SELECT SUM(CASE WHEN email=? THEN 1 ELSE 0 END) AS by_email, SUM(CASE WHEN ip=? THEN 1 ELSE 0 END) AS by_ip FROM password_reset_attempt WHERE created_at>=? AND (email=? OR ip=?)')
      .bind(email, ip, since, email, ip).first();
    await db(env).prepare('INSERT INTO password_reset_attempt(email,ip,created_at) VALUES (?,?,?)').bind(email, ip, nowIso()).run();
    // Rate limit silencioso: resposta identica, so nao gera token novo.
    if((attempts?.by_email||0) >= 3 || (attempts?.by_ip||0) >= 10) return resetGeneric();
    const user = await db(env).prepare('SELECT id,email FROM user_account WHERE email=? COLLATE NOCASE AND enabled=1').bind(email).first();
    if(user) await createResetToken(env, user);
    return resetGeneric();
  }
  if(path==='/v1/auth/password-reset/confirm' && request.method==='POST'){
    const {body, error} = await readJson(request); if(error) return err(error,'bad-request');
    const token = String(body.token||''), newPassword = String(body.newPassword||'');
    if(!isStrongPassword(newPassword)) return err(400,'weak-password');
    if(!token || token.length>200) return err(400,'invalid-or-expired-token');
    const row = await db(env).prepare(
      `SELECT t.id AS token_id, t.expires_at, t.used_at, u.id AS user_id, u.email, u.enabled
       FROM password_reset_token t JOIN user_account u ON u.id=t.user_id WHERE t.token_hash=?`)
      .bind(await sha256Hex(token)).first();
    if(!row || row.used_at || row.expires_at<=nowIso() || !row.enabled) return err(400,'invalid-or-expired-token');
    await db(env).batch([
      db(env).prepare('UPDATE user_account SET password_hash=?, token_version=token_version+1 WHERE id=?')
        .bind(await hashPassword(newPassword), row.user_id),
      db(env).prepare('UPDATE password_reset_token SET used_at=? WHERE user_id=? AND used_at IS NULL').bind(nowIso(), row.user_id),
      db(env).prepare('DELETE FROM login_attempt WHERE email=?').bind(row.email)]);
    await audit(env, 'password-reset.confirmed', row.email);
    return json({status:'password-updated'});
  }
  if(path==='/v1/admin/password-reset-link' && request.method==='POST'){
    // Interno/autenticado: quem entrega o link e o canal do admin (e-mail),
    // nunca a resposta do pedido publico.
    const a = await auth(request, env, 'admin:users'); if(a.error) return err(a.error,'unauthorized');
    const {body, error} = await readJson(request); if(error) return err(error,'bad-request');
    const email = String(body.email||'').trim();
    const user = email && await db(env).prepare('SELECT id,email FROM user_account WHERE email=? COLLATE NOCASE AND enabled=1').bind(email).first();
    if(!user) return err(404,'not-found');
    const {token, expiresAt} = await createResetToken(env, user);
    return json({resetUrl:`${url.origin}/definir-senha#token=${token}`, expiresAt}, 201);
  }
  return null;
}

// ---- Mastodon OAuth (espelho de MastodonIntegrationService) ----
// Escopo minimo do front: busca (read:search) + postar (write:statuses).
// Sem favourite no painel, sem write:favourites (a lib Java inclui porque
// ela expoe favourite/delete; divergencia declarada em PARIDADE.md).
const MASTODON_SCOPE = 'read:search write:statuses';
function mastodonAllowed(env, instance){
  const allowed = (env.MASTODON_ALLOWED_INSTANCES || 'https://mastodon.social').split(',').map(s=>s.trim());
  return allowed.includes(instance) && isPublicHttpsUrl(instance);
}
async function mastodonFetch(url, opts={}, fetchImpl=fetch){
  const res = await fetchImpl(url, {...opts, redirect:'manual', signal:AbortSignal.timeout(10000),
    headers:{'User-Agent':'poc-dashboard-collector/1.0', ...(opts.headers||{})}});
  const bytes = await readBoundedBody(res, 2097152);
  if(bytes===null) return {status:502, body:null};
  const text = dec.decode(bytes);
  let body=null; try{ body=JSON.parse(text); }catch{}
  return {status:res.status, body};
}
async function mastodonConnection(env, email){
  return db(env).prepare('SELECT * FROM mastodon_connection WHERE user_id=?').bind(email).first();
}
async function handleMastodon(request, env, url, fetchImpl){
  const path = url.pathname;
  if(path.endsWith('/callback') && request.method==='GET'){
    const ret = env.MASTODON_RETURN_URL || `${url.origin}/`;
    try{
      const code = url.searchParams.get('code'), state = url.searchParams.get('state');
      const row = state && await db(env).prepare('SELECT * FROM mastodon_oauth_state WHERE state=?').bind(state).first();
      if(!code || !row || row.expires_at < nowIso()) throw new Error('state');
      await db(env).prepare('DELETE FROM mastodon_oauth_state WHERE state=?').bind(state).run();
      const app = await db(env).prepare('SELECT * FROM mastodon_app WHERE instance=?').bind(row.instance).first();
      const key = await aesKeyFromHex(env.SCHEDULE_KEY);
      const secret = await decryptText(key, app.encrypted_client_secret);
      const codeVerifier = row.encrypted_code_verifier
        ? await decryptText(key, row.encrypted_code_verifier) : null;
      const form = new URLSearchParams({grant_type:'authorization_code', code, client_id:app.client_id, client_secret:secret,
        redirect_uri:`${url.origin}/v1/integrations/mastodon/callback`, scope:MASTODON_SCOPE,
        ...(codeVerifier ? {code_verifier:codeVerifier} : {})});
      const tok = await mastodonFetch(`${row.instance}/oauth/token`, {method:'POST', body:form,
        headers:{'Content-Type':'application/x-www-form-urlencoded'}}, fetchImpl);
      if(tok.status!==200 || !tok.body?.access_token) throw new Error('token');
      await db(env).prepare('INSERT INTO mastodon_connection(user_id,instance,encrypted_access_token,created_at) VALUES (?,?,?,?) ON CONFLICT(user_id) DO UPDATE SET instance=excluded.instance, encrypted_access_token=excluded.encrypted_access_token')
        .bind(row.user_id, row.instance, await encryptText(key, tok.body.access_token), nowIso()).run();
      return Response.redirect(`${ret}?mastodon=connected`, 302);
    }catch{ return Response.redirect(`${ret}?mastodon=error`, 302); }
  }
  const a = await auth(request, env, 'collections:write');
  if(a.error) return err(a.error, 'unauthorized');
  if(!env.SCHEDULE_KEY) return err(503, 'mastodon-not-configured');
  const key = await aesKeyFromHex(env.SCHEDULE_KEY);
  if(path.endsWith('/connect') && request.method==='POST'){
    const {body, error} = await readJson(request); if(error) return err(error,'bad-request');
    const instance = String(body.instance||'').trim().replace(/\/$/,'');
    if(!instance || !mastodonAllowed(env, instance)) return err(400,'instance-not-allowed');
    let app = await db(env).prepare('SELECT * FROM mastodon_app WHERE instance=?').bind(instance).first();
    if(!app){
      const form = new URLSearchParams({client_name:'poc-dashboard', redirect_uris:`${url.origin}/v1/integrations/mastodon/callback`,
        scopes:MASTODON_SCOPE, website:url.origin});
      const created = await mastodonFetch(`${instance}/api/v1/apps`, {method:'POST', body:form,
        headers:{'Content-Type':'application/x-www-form-urlencoded'}}, fetchImpl);
      if(created.status!==200 || !created.body?.client_id) return err(502,'mastodon-app-failed');
      await db(env).prepare('INSERT OR IGNORE INTO mastodon_app(instance,client_id,encrypted_client_secret,created_at) VALUES (?,?,?,?)')
        .bind(instance, created.body.client_id, await encryptText(key, created.body.client_secret), nowIso()).run();
      app = await db(env).prepare('SELECT * FROM mastodon_app WHERE instance=?').bind(instance).first();
    }
    const state = hex(crypto.getRandomValues(new Uint8Array(24)));
    // PKCE S256: verifier so no servidor (cifrado no D1), challenge na URL.
    const codeVerifier = b64url(crypto.getRandomValues(new Uint8Array(32)));
    const challenge = b64url(await crypto.subtle.digest('SHA-256', enc.encode(codeVerifier)));
    await db(env).prepare('INSERT INTO mastodon_oauth_state(state,user_id,instance,expires_at,encrypted_code_verifier) VALUES (?,?,?,?,?)')
      .bind(state, a.email, instance, new Date(Date.now()+600000).toISOString(),
        await encryptText(key, codeVerifier)).run();
    const q = new URLSearchParams({response_type:'code', client_id:app.client_id,
      redirect_uri:`${url.origin}/v1/integrations/mastodon/callback`, scope:MASTODON_SCOPE, state,
      code_challenge:challenge, code_challenge_method:'S256'});
    return json({authorizationUrl:`${instance}/oauth/authorize?${q}`});
  }
  if(path.endsWith('/connection') && request.method==='GET'){
    const conn = await mastodonConnection(env, a.email);
    return json({connected:!!conn, instance:conn?conn.instance:null});
  }
  if(path.endsWith('/connection') && request.method==='DELETE'){
    await db(env).prepare('DELETE FROM mastodon_connection WHERE user_id=?').bind(a.email).run();
    return new Response(null,{status:204,headers:SEC_HEADERS});
  }
  if((path.endsWith('/search') || path.endsWith('/post')) && request.method==='POST'){
    const conn = await mastodonConnection(env, a.email);
    if(!conn) return err(409,'not-connected');
    const token = await decryptText(key, conn.encrypted_access_token);
    const {body, error} = await readJson(request); if(error) return err(error,'bad-request');
    if(path.endsWith('/search')){
      const query = String(body.query||'').trim(), limit = body.limit ?? 20;
      if(!query || query.length>500 || !Number.isInteger(limit) || limit<1 || limit>40) return err(400,'bad-request');
      const res = await mastodonFetch(`${conn.instance}/api/v2/search?type=statuses&limit=${limit}&q=${encodeURIComponent(query)}`,
        {headers:{Authorization:`Bearer ${token}`}}, fetchImpl);
      if(res.status!==200) return err(502,'mastodon-search-failed');
      const seen = new Set(), items=[];
      for(const st of (res.body.statuses||[])){
        if(st.visibility!=='public' || seen.has(st.id)) continue; seen.add(st.id);
        items.push({source:'mastodon-oauth', id:String(st.id), title:stripHtml(st.content).slice(0,1000),
          link:st.url||st.uri, publishedAt:st.created_at});
      }
      return json(await storeItems(env, normalize(items,'mastodon-oauth')));
    }
    const text = String(body.text||'').trim(), visibility = body.visibility || 'unlisted';
    if(!text || text.length>500 || !['public','unlisted'].includes(visibility)) return err(400,'bad-request');
    const form = new URLSearchParams({status:text, visibility});
    const res = await mastodonFetch(`${conn.instance}/api/v1/statuses`, {method:'POST', body:form,
      headers:{Authorization:`Bearer ${token}`,'Content-Type':'application/x-www-form-urlencoded'}}, fetchImpl);
    if(res.status!==200) return err(502,'mastodon-post-failed');
    return json({url:res.body.url || res.body.uri});
  }
  return err(404,'not-found');
}
// ---- OpenAPI / Swagger (publico, como no Java) ----
const OPENAPI = {openapi:'3.0.0', info:{title:'poc-dashboard', version:'0.1.0'},
  paths:{'/v1/auth/login':{post:{summary:'Login'}},'/v1/auth/password-reset/request':{post:{summary:'Pedir redefinicao de senha (resposta generica)'}},'/v1/auth/password-reset/confirm':{post:{summary:'Definir nova senha com token'}},'/v1/admin/password-reset-link':{post:{summary:'Gerar link de primeiro acesso (admin)'}},'/v1/collections':{post:{summary:'Coletar'},get:{summary:'Historico'}},
  '/v1/collections/schedules':{post:{summary:'Agendar coleta'}},'/v1/collections/{id}':{get:{summary:'Run'}},
  '/v1/items':{get:{summary:'Itens'}},'/v1/items/{id}':{get:{summary:'Item'},delete:{summary:'Remover item'}},
  '/v1/admin/users':{get:{summary:'Usuarios'},post:{summary:'Criar usuario'}},
  '/v1/integrations/mastodon/connect':{post:{summary:'Conectar Mastodon'}},
  '/v1/integrations/mastodon/connection':{get:{summary:'Status Mastodon'},delete:{summary:'Desconectar'}},
  '/v1/integrations/mastodon/search':{post:{summary:'Buscar Mastodon'}},
  '/v1/integrations/mastodon/post':{post:{summary:'Postar Mastodon'}}},
  components:{securitySchemes:{apiKey:{type:'apiKey',in:'header',name:'X-API-Key'},bearerAuth:{type:'http',scheme:'bearer'}}}};
const SWAGGER_HTML = `<!doctype html><html lang="pt-BR"><head><meta charset="utf-8"><title>poc-dashboard API</title></head>
<body><h1>poc-dashboard API</h1><p>OpenAPI: <a href="/v3/api-docs">/v3/api-docs</a></p>
<ul>${Object.keys(OPENAPI.paths).map(p=>`<li><code>${p}</code></li>`).join('')}</ul></body></html>`;

// ---- Rotas ----
export async function handle(request, env, ctx={waitUntil(){}}, fetchImpl=fetch){
  const url = new URL(request.url), path = url.pathname, method = request.method;
  try{
    if(path==='/v1/health' && method==='GET'){
      try{ await db(env).prepare('SELECT 1 AS ok').first(); return json({status:'ok'}); }
      catch{ logEvent('health-db-failed', 503, path); return json({status:'error'}, 503); }
    }
    // Swagger/OpenAPI protegido (POC interna): exige login/API key, zero dado
    // na spec. Front busca com o token em memoria e abre via blob.
    if(path==='/v3/api-docs' || path.startsWith('/v3/api-docs/') || path==='/swagger-ui.html' || path.startsWith('/swagger-ui/')){
      const a = await auth(request, env, 'items:read'); if(a.error) return err(a.error,'unauthorized');
      if(path.startsWith('/v3/')) return json(OPENAPI);
      return new Response(SWAGGER_HTML,{headers:{'Content-Type':'text/html; charset=utf-8','Cache-Control':'no-store',...SEC_HEADERS}});
    }
    if(path.startsWith('/v1/auth/password-reset/') || path==='/v1/admin/password-reset-link'){
      const reset = await handlePasswordReset(request, env, url);
      if(reset) return reset;
    }
    if(path.startsWith('/v1/integrations/mastodon/')) return await handleMastodon(request, env, url, fetchImpl);
    if(path==='/v1/auth/login' && method==='POST'){
      const {body, error} = await readJson(request); if(error) return err(error,'bad-request');
      let email = String(body.email||'').trim(), password = String(body.password||'');
      if(!email || !password) return err(400,'bad-request');
      if(!email.includes('@')) email += '@localhost.test';
      if(!env.JWT_SECRET || env.JWT_SECRET.length<32) return err(503,'login-not-configured');
      await bootstrapAdmin(env);
      const ip = request.headers.get('CF-Connecting-IP') || 'local';
      const attempt = await db(env).prepare('SELECT * FROM login_attempt WHERE email=? AND ip=?').bind(email,ip).first();
      if(attempt?.locked_until && attempt.locked_until > nowIso()) return err(429,'locked');
      const user = email.length<=254 && enc.encode(password).length<=72
        ? await db(env).prepare('SELECT * FROM user_account WHERE email=?').bind(email).first() : null;
      const ok = user && user.enabled && await verifyPassword(password, user.password_hash);
      if(!ok){
        const failures = (attempt?.failures||0)+1;
        const locked = failures>=5 ? new Date(Date.now()+900000).toISOString() : null;
        await db(env).prepare('INSERT INTO login_attempt(email,ip,failures,locked_until,updated_at) VALUES (?,?,?,?,?) ON CONFLICT(email,ip) DO UPDATE SET failures=excluded.failures, locked_until=excluded.locked_until, updated_at=excluded.updated_at')
          .bind(email,ip,failures,locked,nowIso()).run();
        const anyUser = await db(env).prepare('SELECT id FROM user_account WHERE enabled=1 LIMIT 1').first();
        return anyUser ? err(401,'invalid-credentials') : err(503,'login-not-configured');
      }
      await db(env).prepare('DELETE FROM login_attempt WHERE email=? AND ip=?').bind(email,ip).run();
      return json({accessToken:await signJwt(env.JWT_SECRET, user.email, user.role, user.token_version||0), tokenType:'Bearer', expiresIn:900});
    }
    if(path==='/v1/items' && method==='GET'){
      const a = await auth(request, env, 'items:read'); if(a.error) return err(a.error,'unauthorized');
      const page = clampPage(url.searchParams.get('page')), size = clampSize(url.searchParams.get('size'));
      const where=[], params=[];
      const source = url.searchParams.get('source');
      if(source){ where.push('source=?'); params.push(source.toLowerCase().replaceAll('_','-')); }
      const q = url.searchParams.get('q');
      if(q){ where.push("LOWER(title) LIKE ? ESCAPE '\\'");
        params.push(`%${q.toLowerCase().replaceAll('\\','\\\\').replaceAll('%','\\%').replaceAll('_','\\_')}%`); }
      const fromRaw = url.searchParams.get('from'), toRaw = url.searchParams.get('to');
      const parseDate = v => { if(!v) return null;
        if(!/^\d{4}-\d{2}-\d{2}([T ]\d{2}:\d{2}(:\d{2}(\.\d+)?)?(Z|[+-]\d{2}:?\d{2})?)?$/.test(v)) return undefined;
        const d = new Date(v); return isNaN(d) ? undefined : d.toISOString(); };
      const from = parseDate(fromRaw), to = parseDate(toRaw);
      if(from===undefined || to===undefined) return err(400,'bad-date');
      if(from && to && from>to) return err(400,'bad-range');
      if(from){ where.push('collected_at>=?'); params.push(from); }
      if(to){ where.push('collected_at<=?'); params.push(to); }
      const cond = where.length ? `WHERE ${where.join(' AND ')}` : '';
      const totalRow = await db(env).prepare(`SELECT COUNT(*) AS n FROM collected_item ${cond}`).bind(...params).first();
      const rows = await db(env).prepare(`SELECT id,source,external_id,title,link,published_at,collected_at FROM collected_item ${cond} ORDER BY collected_at DESC, id DESC LIMIT ? OFFSET ?`)
        .bind(...params, size, page*size).all();
      const payload = {items:(rows.results||[]).map(itemOut), total:totalRow.n, page, size};
      const etag = `"${(await sha256Hex(JSON.stringify(payload))).slice(0,32)}"`;
      if(request.headers.get('If-None-Match')===etag)
        return new Response(null,{status:304,headers:{ETag:etag,'Cache-Control':'private, no-cache',...SEC_HEADERS}});
      return json(payload,200,{ETag:etag,'Cache-Control':'private, no-cache'});
    }
    const itemMatch = path.match(/^\/v1\/items\/(\d+)$/);
    if(itemMatch && method==='GET'){
      const a = await auth(request, env, 'items:read'); if(a.error) return err(a.error,'unauthorized');
      const row = await db(env).prepare('SELECT id,source,external_id,title,link,published_at,collected_at FROM collected_item WHERE id=?').bind(+itemMatch[1]).first();
      return row ? json(itemOut(row)) : err(404,'not-found');
    }
    if(itemMatch && method==='DELETE'){
      const a = await auth(request, env, 'items:delete'); if(a.error) return err(a.error,'unauthorized');
      const {body, error} = await readJson(request); if(error) return err(error,'bad-request');
      const reason = String(body.reason||'').trim();
      if(!reason || reason.length>500) return err(400,'reason-required');
      const row = await db(env).prepare('SELECT * FROM collected_item WHERE id=?').bind(+itemMatch[1]).first();
      if(!row) return err(404,'not-found');
      await db(env).batch([
        db(env).prepare('INSERT INTO item_removal(source,external_id,link,reason,removed_by,removed_at) VALUES (?,?,?,?,?,?)')
          .bind(row.source,row.external_id,row.link,reason,a.email,nowIso()),
        db(env).prepare('DELETE FROM collected_item WHERE id=?').bind(row.id)]);
      return new Response(null,{status:204,headers:SEC_HEADERS});
    }
    if((path==='/v1/collections' || path==='/v1/collections/schedules') && method==='POST'){
      const a = await auth(request, env, 'collections:write'); if(a.error) return err(a.error,'unauthorized');
      const {body, error} = await readJson(request); if(error) return err(error,'bad-request');
      const source = String(body.source||''), input = String(body.input||'');
      if(!SOURCES.includes(source) || !input.trim() || input.length>4096) return err(400,'bad-request');
      if(['WIKIPEDIA','GITLAB'].includes(source) && input.length>200) return err(400,'bad-request');
      if(source==='LOBSTERS' && (input.length>100 || !/^(hottest|[A-Za-z0-9]{1,100})$/.test(input.trim()))) return err(400,'bad-request');
      const scheduled = path.endsWith('/schedules');
      let scheduledAt = null;
      if(scheduled){
        if(!env.SCHEDULE_KEY) return err(503,'schedule-not-configured');
        const when = new Date(body.scheduledAt);
        if(isNaN(when) || when<=new Date() || when>new Date(Date.now()+365*86400000)) return err(400,'bad-schedule');
        scheduledAt = when.toISOString();
      }
      const key = await inputKey(env, scheduled);
      const encrypted = await encryptText(key, input);
      const inserted = await db(env).prepare('INSERT INTO collection_run(source,status,created_at,scheduled_at,encrypted_input) VALUES (?,?,?,?,?)')
        .bind(source,'PENDING',nowIso(),scheduledAt,encrypted).run();
      const id = inserted.meta.last_row_id;
      if(!scheduled) ctx.waitUntil(executeRun(env, id, fetchImpl));
      const run = await db(env).prepare('SELECT * FROM collection_run WHERE id=?').bind(id).first();
      return json(await runOut(env, run), 202, {Location:`/v1/collections/${id}`});
    }
    if(path==='/v1/collections' && method==='GET'){
      const a = await auth(request, env, 'collections:write'); if(a.error) return err(a.error,'unauthorized');
      // Dispatcher oportunista: conta Free ja usa os 5 cron triggers; agendados
      // vencidos rodam quando o painel consulta o historico (declarado em PARIDADE.md).
      ctx.waitUntil(scheduled(env, fetchImpl));
      ctx.waitUntil(runBackupIfDue(env));
      const page=clampPage(url.searchParams.get('page')), size=clampSize(url.searchParams.get('size'));
      const rows = await db(env).prepare('SELECT * FROM collection_run ORDER BY created_at DESC, id DESC LIMIT ? OFFSET ?').bind(size,page*size).all();
      return json(await Promise.all((rows.results||[]).map(r=>runOut(env,r))));
    }
    const runMatch = path.match(/^\/v1\/collections\/(\d+)$/);
    if(runMatch && method==='GET'){
      const a = await auth(request, env, 'collections:write'); if(a.error) return err(a.error,'unauthorized');
      const run = await db(env).prepare('SELECT * FROM collection_run WHERE id=?').bind(+runMatch[1]).first();
      return run ? json(await runOut(env,run)) : err(404,'not-found');
    }
    if(path==='/v1/admin/users' && method==='GET'){
      const a = await auth(request, env, 'admin:users'); if(a.error) return err(a.error,'unauthorized');
      const rows = await db(env).prepare('SELECT id,email,role,enabled,created_at FROM user_account ORDER BY email ASC').all();
      return json((rows.results||[]).map(r=>({id:r.id,email:r.email,role:r.role,enabled:!!r.enabled,createdAt:r.created_at})));
    }
    if(path==='/v1/admin/users' && method==='POST'){
      const a = await auth(request, env, 'admin:users'); if(a.error) return err(a.error,'unauthorized');
      const {body, error} = await readJson(request); if(error) return err(error,'bad-request');
      const email=String(body.email||'').trim(), password=String(body.password||''), role=String(body.role||'');
      if(!email.includes('@') || email.length>254 || !isStrongPassword(password) || !SCOPES[role])
        return err(400,'bad-request');
      const exists = await db(env).prepare('SELECT id FROM user_account WHERE email=?').bind(email).first();
      if(exists) return err(409,'email-exists');
      const inserted = await db(env).prepare('INSERT INTO user_account(email,password_hash,role,enabled,created_at) VALUES (?,?,?,?,?)')
        .bind(email, await hashPassword(password), role, 1, nowIso()).run();
      const row = await db(env).prepare('SELECT id,email,role,enabled,created_at FROM user_account WHERE id=?').bind(inserted.meta.last_row_id).first();
      return json({id:row.id,email:row.email,role:row.role,enabled:!!row.enabled,createdAt:row.created_at},201);
    }
    const deactivate = path.match(/^\/v1\/admin\/users\/(\d+)\/deactivate$/);
    if(deactivate && method==='POST'){
      const a = await auth(request, env, 'admin:users'); if(a.error) return err(a.error,'unauthorized');
      const row = await db(env).prepare('SELECT * FROM user_account WHERE id=?').bind(+deactivate[1]).first();
      if(!row) return err(404,'not-found');
      if(row.email===a.email) return err(409,'cannot-deactivate-self');
      await db(env).prepare('UPDATE user_account SET enabled=0, token_version=token_version+1 WHERE id=?').bind(row.id).run();
      return new Response(null,{status:204,headers:SEC_HEADERS});
    }
    if(path.startsWith('/v1/')) return err(404,'not-found');
    return serveAsset(request, env, url);
  }catch{
    logEvent('internal-error', 500, path);
    return err(500,'internal-error');
  }
}
const MIME = {html:'text/html; charset=utf-8',js:'text/javascript',css:'text/css',svg:'image/svg+xml',png:'image/png',ico:'image/x-icon',json:'application/json',webmanifest:'application/manifest+json',txt:'text/plain',xml:'application/xml'};
async function serveAsset(request, env, url){
  if(env.ASSETS){
    // Static assets de verdade nao invocam o Worker (run_worker_first so API)
    // e recebem os headers do _headers; quando o Worker e invocado p/ um
    // asset (fallback/SPA), o pacote completo vai daqui tambem.
    const res = await env.ASSETS.fetch(request);
    const headers = new Headers(res.headers);
    for(const [k,v] of Object.entries(SEC_HEADERS)) headers.set(k,v);
    if(url.pathname.startsWith('/assets/')) headers.set('Cache-Control','public, max-age=31536000, immutable');
    else if(!headers.get('Cache-Control')) headers.set('Cache-Control','public, max-age=300');
    return new Response(res.body, {status:res.status, headers});
  }
  let pathname = url.pathname==='/' ? '/index.html' : url.pathname;
  let asset = assetsMap()[pathname];
  if(!asset && !pathname.includes('.')){ pathname='/index.html'; asset=assetsMap()[pathname]; }
  if(!asset) return err(404,'not-found');
  const bytes = Uint8Array.from(atob(asset.body), c=>c.charCodeAt(0));
  const ext = pathname.split('.').pop();
  const immutable = pathname.startsWith('/assets/');
  return new Response(bytes,{headers:{'Content-Type':MIME[ext]||'application/octet-stream',
    'Cache-Control':immutable?'public, max-age=31536000, immutable':'public, max-age=300', ...SEC_HEADERS}});
}
// ---- Backup automatico do D1 (Free, oportunista) ----
// Sem slot de cron no Free: roda no dispatcher oportunista (GET historico /
// scheduled) no maximo 1x/dia. Payload SEM segredo (fora password_hash,
// token_hash, encrypted_*) e cifrado com AES-GCM (SCHEDULE_KEY) na tabela
// backup_snapshot do proprio D1: protege contra erro humano/migracao, nao
// contra perda do banco — copia fora da Cloudflare e o script
// cloudflare/scripts/backup-d1.mjs + age/B2/Hetzner (ver DEPLOY.md).
// Retencao em camadas: diarios 7, semanais 4, mensais 6 (poda no ato).
// Falha: log estruturado 1x por tentativa diaria (sem spam).
export const BACKUP_TABLES = {
  collected_item:'*',
  collection_run:'id,source,status,created_at,scheduled_at,started_at,finished_at,fetched,inserted,duplicates,error_message',
  item_removal:'*', user_account:'id,email,role,enabled,created_at,token_version',
  auth_audit:'*', schema_migrations:'*'
};
export async function runBackupIfDue(env){
  if(!env.SCHEDULE_KEY) return {skipped:'no-key'};
  const last = await db(env).prepare('SELECT created_at FROM backup_snapshot ORDER BY created_at DESC LIMIT 1').first();
  if(last && Date.now() - Date.parse(last.created_at) < 86400000) return {skipped:'fresh'};
  try{
    const tables = {};
    for(const [table, cols] of Object.entries(BACKUP_TABLES)){
      const rows = await db(env).prepare(`SELECT ${cols} FROM ${table}`).all();
      tables[table] = rows.results || [];
    }
    const payload = JSON.stringify({backup:'poc-dashboard-d1', version:1, createdAt:nowIso(), tables});
    if(/password_hash|token_hash|encrypted_/.test(payload)) throw new Error('secret-in-backup');
    const key = await aesKeyFromHex(env.SCHEDULE_KEY);
    const sealed = await encryptText(key, payload);
    await db(env).prepare('INSERT INTO backup_snapshot(created_at, payload_encrypted, counts) VALUES (?,?,?)')
      .bind(nowIso(), sealed, JSON.stringify(Object.fromEntries(
        Object.entries(tables).map(([t,r])=>[t,r.length])))).run();
    // Poda em camadas: mantem o mais novo de cada dia (7d), semana (28d), mes (180d).
    const all = await db(env).prepare('SELECT id, created_at FROM backup_snapshot ORDER BY created_at DESC').all();
    const keep = new Set(), seenDay=new Set(), seenWeek=new Set(), seenMonth=new Set();
    for(const row of (all.results||[])){
      const d = new Date(row.created_at), ageDays = (Date.now()-d)/86400000;
      const day=d.toISOString().slice(0,10), month=day.slice(0,7);
      const week=`${d.getUTCFullYear()}-W${Math.ceil(((d-Date.UTC(d.getUTCFullYear(),0,1))/86400000+1)/7)}`;
      if(ageDays<=7 && !seenDay.has(day)){ keep.add(row.id); seenDay.add(day); }
      else if(ageDays<=28 && !seenWeek.has(week)){ keep.add(row.id); seenWeek.add(week); }
      else if(ageDays<=180 && !seenMonth.has(month)){ keep.add(row.id); seenMonth.add(month); }
    }
    for(const row of (all.results||[]))
      if(!keep.has(row.id)) await db(env).prepare('DELETE FROM backup_snapshot WHERE id=?').bind(row.id).run();
    return {created:true, kept:keep.size};
  }catch{
    logEvent('backup-failed', 500, '/backup');
    return {error:true};
  }
}
export async function scheduled(env, fetchImpl=fetch){
  const due = await db(env).prepare("SELECT id FROM collection_run WHERE status='PENDING' AND scheduled_at IS NOT NULL AND scheduled_at<=? ORDER BY scheduled_at ASC LIMIT 20")
    .bind(nowIso()).all();
  for(const row of (due.results||[])) await executeRun(env, row.id, fetchImpl);
  await db(env).prepare('DELETE FROM mastodon_oauth_state WHERE expires_at<?').bind(nowIso()).run();
  await db(env).prepare('DELETE FROM password_reset_token WHERE expires_at<?').bind(nowIso()).run();
  await runBackupIfDue(env);
  await db(env).prepare('DELETE FROM password_reset_attempt WHERE created_at<?')
    .bind(new Date(Date.now()-86400000).toISOString()).run();
}
export default {
  fetch(request, env, ctx){ return handle(request, env, ctx); },
  scheduled(controller, env, ctx){ ctx.waitUntil(scheduled(env)); }
};
export { collect as _collect, executeRun as _executeRun, storeItems as _storeItems };

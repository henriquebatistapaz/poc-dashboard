// Service worker do POC Dashboard: SOMENTE estatico.
// NUNCA cacheia /v1, /v3, /swagger-ui nem qualquer dado autenticado:
// essas rotas vao sempre para a rede, sem passar pelo cache.
const CACHE = 'poc-dashboard-static-v1'
const PRECACHE = ['/', '/site.webmanifest', '/icon.svg', '/icon-192.png', '/icon-512.png', '/privacidade.html']

self.addEventListener('install', (event) => {
  event.waitUntil(caches.open(CACHE).then((cache) => cache.addAll(PRECACHE)).then(() => self.skipWaiting()))
})

self.addEventListener('activate', (event) => {
  event.waitUntil(
    caches.keys()
      .then((keys) => Promise.all(keys.filter((k) => k !== CACHE).map((k) => caches.delete(k))))
      .then(() => self.clients.claim()),
  )
})

self.addEventListener('fetch', (event) => {
  const url = new URL(event.request.url)
  if (event.request.method !== 'GET' || url.origin !== self.location.origin) return
  if (url.pathname.startsWith('/v1/') || url.pathname.startsWith('/v3/') ||
      url.pathname.startsWith('/swagger-ui')) return // rede, sem cache
  if (url.pathname.startsWith('/assets/')) {
    // Arquivo com hash: cache-first (imutavel).
    event.respondWith(caches.match(event.request).then((hit) => hit || fetch(event.request).then((res) => {
      const copy = res.clone()
      caches.open(CACHE).then((cache) => cache.put(event.request, copy))
      return res
    })))
    return
  }
  if (event.request.mode === 'navigate') {
    // Navegacao: rede primeiro, cache so como fallback offline.
    event.respondWith(fetch(event.request).catch(() => caches.match('/')))
  }
})

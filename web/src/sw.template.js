// OpenPitchAI service worker: precaches the app so it opens offline. Never touches sync traffic.
const VERSION = '__VERSION__';
const PRECACHE = __PRECACHE__;
const CACHE = 'openpitchai-' + VERSION;

self.addEventListener('install', (e) => {
  e.waitUntil(caches.open(CACHE).then((c) => c.addAll(PRECACHE)).then(() => self.skipWaiting()));
});

self.addEventListener('activate', (e) => {
  e.waitUntil(
    caches.keys().then((keys) => Promise.all(keys.filter((k) => k.startsWith('openpitchai-') && k !== CACHE).map((k) => caches.delete(k))))
      .then(() => self.clients.claim()),
  );
});

self.addEventListener('fetch', (e) => {
  const req = e.request;
  if (req.method !== 'GET') return;
  const url = new URL(req.url);
  if (url.origin !== self.location.origin) return; // the sync relay and anything else: straight to the network
  if (url.pathname === '/config.js') {
    // Deploy-time settings: fresh when online, cached copy offline.
    e.respondWith(fetch(req).then((r) => { const copy = r.clone(); caches.open(CACHE).then((c) => c.put(req, copy)); return r; }).catch(() => caches.match(req, { ignoreVary: true })));
    return;
  }
  if (req.mode === 'navigate') {
    // Every page (/, /join, deep links) is the same single-page app.
    e.respondWith(fetch(req).catch(() => caches.match('/', { ignoreVary: true })));
    return;
  }
  e.respondWith(caches.match(req, { ignoreVary: true }).then((hit) => hit || fetch(req)));
});

const CACHE_NAME = 'caspior-v123';
const ASSETS = ['/', '/index.html', '/smart-agent.js', '/native-agent-bridge.js', '/backend/caspior-core.js', '/manifest.json', '/icon-192.png', '/icon-512.png', '/bg-lyra.jpg', '/bg-caspior.jpg', '/bg-agent.jpg'];

self.addEventListener('install', e => {
  e.waitUntil(caches.open(CACHE_NAME).then(c => c.addAll(ASSETS)).catch(() => {}));
  self.skipWaiting();
});

self.addEventListener('activate', e => {
  e.waitUntil(
    caches.keys().then(keys => Promise.all(keys.filter(k => k !== CACHE_NAME).map(k => caches.delete(k))))
  );
  self.clients.claim();
});

self.addEventListener('fetch', e => {
  if (e.request.method !== 'GET') return;
  e.respondWith(
    fetch(e.request).catch(() => caches.match(e.request))
  );
});

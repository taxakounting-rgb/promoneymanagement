// ProMoney service worker: makes the app installable and shows an offline page.
// Financial data is NEVER cached here — pages always come fresh from the network.
const OFFLINE = '/offline.html';
const CACHE = 'promoney-shell-v1';

self.addEventListener('install', (event) => {
  event.waitUntil(caches.open(CACHE).then((c) => c.addAll([OFFLINE, '/icons/icon-192.png'])));
  self.skipWaiting();
});

self.addEventListener('activate', (event) => {
  event.waitUntil(
    caches.keys().then((keys) => Promise.all(keys.filter((k) => k !== CACHE).map((k) => caches.delete(k)))),
  );
  self.clients.claim();
});

self.addEventListener('fetch', (event) => {
  if (event.request.mode !== 'navigate') return;   // let the browser handle everything else
  event.respondWith(fetch(event.request).catch(() => caches.match(OFFLINE)));
});

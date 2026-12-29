/**
 * Service worker of the field page only (scope /field): it keeps the page itself, its scripts and styles on the
 * device, so an inspection can be recorded without a connection. Answers of the API, account data and map
 * pictures are never stored here; the browser always asks the server first.
 */
const CACHE = 'kml-field-1';

self.addEventListener('install', () => self.skipWaiting());
self.addEventListener('activate', (event) => event.waitUntil(
    caches.keys().then((names) => Promise.all(names.filter((n) => n.startsWith('kml-field-') && n !== CACHE).map((n) => caches.delete(n))))
        .then(() => self.clients.claim())));

const isAsset = (url) => url.origin === self.location.origin && /^\/(js|css|vendor|images)\//.test(url.pathname);
const isPage = (url) => url.origin === self.location.origin && url.pathname === '/field.html';

/** Only complete answers of this very address: never the sign-in page the server may redirect to. */
async function keep(address, response) {
    if (response.ok && !response.redirected && response.type === 'basic') {
        await (await caches.open(CACHE)).put(address, response.clone());
    }
    return response;
}

self.addEventListener('message', (event) => {
    if (event.data?.type !== 'keep' || !Array.isArray(event.data.urls)) {
        return;
    }
    event.waitUntil(Promise.all(event.data.urls.map((u) => new URL(u, self.location.origin)).filter((u) => isAsset(u) || isPage(u))
        .map((u) => fetch(u.pathname, { credentials: 'same-origin' }).then((r) => keep(u.pathname, r)).then((r) => r.ok && !r.redirected, () => false)))
        .then((done) => event.source?.postMessage({ type: 'kept', complete: done.length > 0 && done.every(Boolean) })));
});

self.addEventListener('fetch', (event) => {
    const url = new URL(event.request.url);
    if (event.request.method !== 'GET' || !(isAsset(url) || isPage(url))) {
        return;
    }
    event.respondWith(fetch(event.request).then((r) => keep(url.pathname, r)).catch(async (error) => {
        const kept = await caches.match(url.pathname);
        if (kept) {
            return kept;
        }
        throw error;
    }));
});

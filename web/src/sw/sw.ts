/* Seedy's service worker (built by vite/sw.ts into /seedy/sw.js, registered from src/offline/register.ts):
   - opens Seedy with no connection: its pages fall back to the last page shell, its files come from the app cache;
   - plays what's saved in this browser: answers /seedy/offline/… from Cache Storage, byte ranges included, and keeps
     libass (styled subtitles with animations) while a saved title has styled subtitles;
   - finishes the browser's background fetches (Chrome, Edge) and starts the next queued title;
   - runs Smart Download in the background when the browser wakes it (periodic sync, installed app);
   - shows the notifications the server pushes (Settings · Profile › Notifications in this browser) and opens Seedy
     where one leads. */

import { FULL, MEDIA_CACHE, artKey, getContext, getEntry, idb, localBase, type Entry } from '../offline/model';
import { downloadInWorker, setKeepLibass, settleBackground, smartPass } from '../offline/queue';

declare const __SEEDY_ASSETS__: string[];
declare const __SEEDY_LIBASS__: string[];
declare const __SEEDY_BUILD__: string;
declare const __SEEDY_DEV__: boolean;

/* The few worker types used here (the DOM library has no service worker globals). */
interface ExtendableEvent extends Event { waitUntil(p: Promise<unknown>): void }
interface FetchEvent extends ExtendableEvent { request: Request; respondWith(r: Response | Promise<Response>): void }
interface ExtendableMessageEvent extends ExtendableEvent { data: unknown }
interface BgFetchRegistration { id: string; failureReason?: string; matchAll(): Promise<{ request: Request; responseReady: Promise<Response> }[]> }
interface BgFetchEvent extends ExtendableEvent { registration: BgFetchRegistration; updateUI?(o: { title?: string }): Promise<void> }
interface WindowClient { url: string; focused: boolean; visibilityState: string; postMessage(m: unknown): void; focus(): Promise<unknown> }
interface WorkerScope {
  location: Location;
  registration: ServiceWorkerRegistration & { showNotification(title: string, o: NotificationOptions & Record<string, unknown>): Promise<void> };
  clients: { matchAll(o: { type: string; includeUncontrolled: boolean }): Promise<WindowClient[]>; openWindow(u: string): Promise<unknown>; claim(): Promise<void> };
  skipWaiting(): Promise<void>;
  addEventListener(type: string, fn: (e: never) => void): void;
}
const sw = self as unknown as WorkerScope;

const APP_CACHE = 'seedy-app-' + __SEEDY_BUILD__;
const SHELL_CACHE = 'seedy-shell';
/* The worker lives at {server}/seedy/sw.js: its folder holds the app's files, the server is one folder up. */
const SW_DIR = new URL('./', sw.location.href).href;
const SERVER = SW_DIR.replace(/seedy\/$/, '').replace(/\/$/, '');
const SERVER_PATH = new URL(SERVER + '/').pathname.replace(/\/$/, '');
const OFFLINE = localBase(SERVER);
const SHELL_KEY = SW_DIR + '__shell';

/* First path segments of Seedy's pages at the server address (Services/RootRedirect.cs `Pages`). */
const PAGES = new Set(['admin', 'details', 'downloads', 'favorites', 'history', 'library', 'list', 'livetv', 'play', 'read', 'request', 'requests', 'search', 'settings', 'watchlist', 'wrapped']);

sw.addEventListener('install', (event: ExtendableEvent) => {
  void sw.skipWaiting();
  event.waitUntil(Promise.allSettled([
    // The page shell, so Seedy opens offline even before its next visit.
    fetch(sw.registration.scope, { headers: { Accept: 'text/html' } }).then(async (res) => {
      if (res.ok && (res.headers.get('content-type') ?? '').includes('text/html')) await (await caches.open(SHELL_CACHE)).put(SHELL_KEY, res);
    }),
    // The app's own files. One missing file mustn't stop the rest.
    __SEEDY_DEV__ ? Promise.resolve() : caches.open(APP_CACHE).then((cache) => Promise.allSettled(__SEEDY_ASSETS__.map((a) => cache.add(SW_DIR + a))))
  ]));
});

sw.addEventListener('activate', (event: ExtendableEvent) => {
  event.waitUntil((async () => {
    for (const name of await caches.keys()) if (name.startsWith('seedy-app-') && name !== APP_CACHE) await caches.delete(name);
    await sw.clients.claim();
    // An update emptied the app cache: libass again, for the styled subtitles of what's saved.
    if (await styledSaved().catch(() => false)) await keepLibass();
  })());
});

/* ───────────── libass for saved titles ───────────── */

/* libass (JASSUB) loads when first used, like the other optional files: a saved title with styled subtitles keeps
   it, so they still animate offline. */
async function keepLibass(): Promise<void> {
  if (__SEEDY_DEV__ || !__SEEDY_LIBASS__.length) return;
  const cache = await caches.open(APP_CACHE);
  await Promise.allSettled(__SEEDY_LIBASS__.map(async (a) => {
    if (!(await cache.match(SW_DIR + a))) await cache.add(SW_DIR + a);
  }));
}
setKeepLibass(keepLibass);

const styledSaved = async () => (await idb.all<Entry>('entries')).some((e) => e.subs?.some((s) => s.format === 'ass'));

sw.addEventListener('message', (event: ExtendableMessageEvent) => {
  if ((event.data as { type?: string } | null)?.type === 'seedy:keep-libass') event.waitUntil(keepLibass());
});

/* ───────────── Fetches ───────────── */

sw.addEventListener('fetch', (event: FetchEvent) => {
  const req = event.request;
  if (req.method !== 'GET') return;
  const url = req.url;
  if (url.startsWith(OFFLINE)) {
    event.respondWith(saved(req));
    return;
  }
  if (!__SEEDY_DEV__ && url.startsWith(SW_DIR + 'assets/')) {
    event.respondWith(appFile(req));
    return;
  }
  if (req.mode === 'navigate' && isSeedyPage(new URL(url))) event.respondWith(page(req));
});

function isSeedyPage(u: URL): boolean {
  if (u.origin !== new URL(SERVER).origin) return false;
  const path = u.pathname.slice(SERVER_PATH.length) || '/';
  if (path.toLowerCase().startsWith('/seedy/')) return !/^\/seedy\/(offline|assets)\//i.test(path) && !/\.[a-z0-9]+$/i.test(path);
  if (path === '/' || path === '/seedy') return true;
  return PAGES.has(path.split('/')[1] ?? '');
}

/* A Seedy page: from the server, and kept as the shell; without the server, the last shell (the app then opens
   offline). */
async function page(req: Request): Promise<Response> {
  const cache = await caches.open(SHELL_CACHE);
  try {
    const res = await fetch(req);
    if (res.ok && (res.headers.get('content-type') ?? '').includes('text/html')) await cache.put(SHELL_KEY, res.clone());
    else if (res.status >= 500) {
      const kept = await cache.match(SHELL_KEY);
      if (kept) return kept;
    }
    return res;
  } catch (err) {
    const kept = await cache.match(SHELL_KEY);
    if (kept) return kept;
    throw err;
  }
}

/* The app's files never change under one name: from the cache, else the server (and kept). */
async function appFile(req: Request): Promise<Response> {
  const cache = await caches.open(APP_CACHE);
  const hit = await cache.match(req, { ignoreSearch: true });
  if (hit) return hit;
  const res = await fetch(req);
  if (res.ok && res.status === 200) await cache.put(req, res.clone()).catch(() => undefined);
  return res;
}

const missing = () => new Response('', { status: 404, statusText: 'Not saved' });

/* /seedy/offline/{userId}/{itemId}/(file | hls/… | subs/…) and /seedy/offline/img?u=… */
async function saved(req: Request): Promise<Response> {
  const u = new URL(req.url);
  const rest = u.href.slice(OFFLINE.length);
  const cache = await caches.open(MEDIA_CACHE);
  if (rest.startsWith('img')) {
    const orig = u.searchParams.get('u');
    return (orig && (await cache.match(artKey(orig)))) || missing();
  }
  const [userId, itemId, kind] = rest.split(/[/?]/);
  if (kind === 'file') {
    const entry = await getEntry(userId, itemId);
    if (!entry || entry.layout?.type !== 'file') return missing();
    return file(req, cache, entry);
  }
  return (await cache.match(u.origin + u.pathname)) || missing();
}

/* A saved file, in the byte ranges the video element asks for. */
async function file(req: Request, cache: Cache, entry: Entry): Promise<Response> {
  const layout = entry.layout as { type: 'file'; size: number; mime: string; chunk?: number };
  const base = OFFLINE + `${entry.userId}/${entry.itemId}/file`;
  const m = /bytes=(\d*)-(\d*)/.exec(req.headers.get('range') ?? '');
  let blob: Blob;
  let offset = 0;
  let total = layout.size;
  if (layout.chunk) {
    const start = m && m[1] ? Number(m[1]) : 0;
    offset = Math.floor(start / layout.chunk) * layout.chunk;
    const hit = await cache.match(`${base}/${offset}`);
    if (!hit) return missing();
    blob = await hit.blob();
  } else {
    const hit = await cache.match(base);
    if (!hit) return missing();
    blob = await hit.blob();
    total = total || blob.size;
  }
  const start = m && m[1] ? Number(m[1]) : m && m[2] ? Math.max(0, total - Number(m[2])) : 0;
  const askedEnd = m && m[1] && m[2] ? Number(m[2]) : total - 1;
  const end = Math.min(askedEnd, offset + blob.size - 1, total - 1);
  if (start > end || start < offset) return new Response('', { status: 416, headers: { 'Content-Range': `bytes */${total}` } });
  const body = blob.slice(start - offset, end - offset + 1, layout.mime);
  const headers = { 'Content-Type': layout.mime, 'Accept-Ranges': 'bytes', 'Content-Length': String(body.size) };
  if (!m && !layout.chunk) return new Response(body, { status: 200, headers });
  return new Response(body, { status: 206, headers: { ...headers, 'Content-Range': `bytes ${start}-${end}/${total}` } });
}

/* ───────────── Background fetch ───────────── */

const WORDS: Record<string, { saved: string; savedMany: string; failed: string; full: string }> = {
  en: { saved: 'Ready to watch offline', savedMany: '{n} titles ready to watch offline', failed: 'Download paused', full: 'Not enough room' },
  fr: { saved: 'Prêt à regarder hors connexion', savedMany: '{n} titres prêts à regarder hors connexion', failed: 'Téléchargement en pause', full: 'Pas assez de place' }
};
const words = async () => WORDS[(await getContext().catch(() => undefined))?.lang === 'fr' ? 'fr' : 'en'];

async function tell(message: Record<string, unknown>) {
  for (const c of await sw.clients.matchAll({ type: 'window', includeUncontrolled: true })) c.postMessage({ type: 'seedy:offline', ...message });
}

/* A background fetch ended: what came in is kept. Paused or removed from Seedy, held while something plays, or
   cancelled in the browser's downloads (an abort): it waits, paused unless Seedy said otherwise. An open tab then
   starts the next one (the worker isn't allowed to). */
async function settled(event: BgFetchEvent, outcome: 'success' | 'fail' | 'abort') {
  const id = event.registration.id;
  if (!id.startsWith('seedy:')) return;
  const records = await event.registration.matchAll().catch(() => []);
  const entries = await settleBackground(id, records, outcome, event.registration.failureReason === 'quota-exceeded').catch(() => []);
  const w = await words();
  if (event.updateUI && outcome !== 'abort' && entries.length) {
    const done = entries.filter((e) => e.state === 'done');
    const left = entries.find((e) => e.error === FULL) ?? entries.find((e) => e.state !== 'done');
    const title = left ? `${left.name} · ${left.error === FULL ? w.full : w.failed}`
      : done.length === 1 ? `${done[0].name} · ${w.saved}` : w.savedMany.replace('{n}', String(done.length));
    await event.updateUI({ title }).catch(() => undefined);
  }
  await tell({ kick: true });
}

sw.addEventListener('backgroundfetchsuccess', (e: BgFetchEvent) => e.waitUntil(settled(e, 'success')));
sw.addEventListener('backgroundfetchfail', (e: BgFetchEvent) => e.waitUntil(settled(e, 'fail')));
sw.addEventListener('backgroundfetchabort', (e: BgFetchEvent) => e.waitUntil(settled(e, 'abort')));
sw.addEventListener('backgroundfetchclick', (e: BgFetchEvent) => e.waitUntil(open(appUrl('/downloads'))));

/* ───────────── Smart Download in the background ───────────── */

sw.addEventListener('periodicsync', (e: ExtendableEvent & { tag: string }) => {
  if (e.tag !== 'seedy-smart') return;
  e.waitUntil((async () => {
    const ctx = await getContext().catch(() => undefined);
    if (!ctx) return;
    await smartPass(ctx, sw.registration).catch(() => 0);
    // The browser gives a wake-up a few minutes at most; what's left goes on in a tab or at the next one.
    await downloadInWorker(sw.registration, ctx, Date.now() + 3 * 60_000).catch(() => undefined);
    await tell({ kick: true });
  })());
});

/* ───────────── Notifications ───────────── */

sw.addEventListener('push', (event: ExtendableEvent & { data?: { json(): unknown } }) => {
  let m: { title?: unknown; body?: string; tag?: string; icon?: string; image?: string; lang?: string; url?: string; actions?: { title: string; url: string }[] } = {};
  try {
    m = (event.data ? event.data.json() : {}) as typeof m;
  } catch {
    m = {};
  }
  // Browsers want every push to show something.
  const title = typeof m.title === 'string' && m.title ? m.title : 'Seedy';
  const max = (self.Notification as unknown as { maxActions?: number })?.maxActions || 2;
  const actions = Array.isArray(m.actions) ? m.actions.slice(0, max) : [];
  event.waitUntil(sw.registration.showNotification(title, {
    body: m.body || '',
    tag: m.tag || undefined,
    // A request's "ready" replaces its "approved", and still alerts.
    renotify: !!m.tag,
    icon: m.icon || undefined,
    image: m.image || undefined,
    lang: m.lang || undefined,
    data: { url: m.url || '', actions: actions.map((a) => a.url) },
    actions: actions.map((a, i) => ({ action: String(i), title: a.title }))
  }));
});

sw.addEventListener('notificationclick', (event: ExtendableEvent & { notification: Notification; action?: string }) => {
  const n = event.notification;
  n.close();
  const data = (n.data || {}) as { url?: string; actions?: string[] };
  const url = (event.action && data.actions && data.actions[Number(event.action)]) || data.url;
  if (url) event.waitUntil(open(url));
});

/* A Seedy page path, where Seedy's pages live (the server address, or /seedy beside Jellyfin's app). */
function appUrl(path: string): string {
  const scope = new URL(sw.registration.scope);
  return scope.origin + scope.pathname.replace(/\/$/, '') + path;
}

/* An open Seedy tab goes there itself (the app listens for "seedy:open"), else a new one opens. Tabs of Jellyfin's
   own web app (/web/, /old/) don't count. */
async function open(url: string) {
  const target = new URL(url, sw.location.origin);
  const tabs = (await sw.clients.matchAll({ type: 'window', includeUncontrolled: true })).filter((c) => !/\/(web|old)\//.test(new URL(c.url).pathname));
  const tab = tabs.find((c) => c.focused) || tabs.find((c) => c.visibilityState === 'visible') || tabs[0];
  if (tab) {
    tab.postMessage({ type: 'seedy:open', url: target.pathname + target.search });
    return tab.focus();
  }
  return sw.clients.openWindow(target.href);
}

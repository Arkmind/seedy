import { APP_BASE, browserName } from '../api/client';
import { createStore } from '../lib/store';

/* Seedy's service worker (src/sw/sw.ts), one registration for the whole app: offline pages and saved videos,
   background downloads and push notifications. It lives at /seedy/sw.js but its scope is wherever Seedy's pages are
   (the server address, or /seedy beside Jellyfin's app): the plugin allows that with Service-Worker-Allowed. */

const scopeUrl = () => new URL(APP_BASE + '/', window.location.origin).href;

let registering: Promise<ServiceWorkerRegistration> | null = null;

/* The registration, once its worker is active (subscribing to pushes and background fetches need it). */
export function swRegistration(): Promise<ServiceWorkerRegistration> {
  if (!('serviceWorker' in navigator)) return Promise.reject(new Error('unsupported'));
  registering ??= navigator.serviceWorker.register(new URL('sw.js', document.baseURI).href, { scope: scopeUrl() }).then(async (r) => {
    void dropOtherScopes(r);
    const worker = r.installing ?? r.waiting;
    if (r.active || !worker) return r;
    return new Promise<ServiceWorkerRegistration>((resolve) => {
      worker.addEventListener('statechange', () => { if (worker.state === 'activated' || r.active) resolve(r); });
    });
  });
  registering.catch(() => { registering = null; });
  return registering;
}

/* Older builds registered the worker for /seedy/ only; one registration is enough. */
async function dropOtherScopes(keep: ServiceWorkerRegistration) {
  const all = await navigator.serviceWorker.getRegistrations().catch(() => [] as readonly ServiceWorkerRegistration[]);
  for (const r of all) {
    const script = (r.active ?? r.waiting ?? r.installing)?.scriptURL ?? '';
    if (r !== keep && r.scope !== keep.scope && /\/seedy\/sw\.js$/.test(new URL(script || 'x:', window.location.href).pathname)) await r.unregister().catch(() => false);
  }
}

/* ───────────── What this browser can do ───────────── */

/* ok; insecure (an http address); unsupported (no service worker or storage). */
export type Support = 'ok' | 'insecure' | 'unsupported';

export function downloadSupport(): Support {
  if (typeof window === 'undefined') return 'unsupported';
  if (!window.isSecureContext) return 'insecure';
  if (!('serviceWorker' in navigator) || !('caches' in window) || !('indexedDB' in window)) return 'unsupported';
  return 'ok';
}

export interface Abilities {
  /* Opened from the Dock, the taskbar or the home screen, not in a tab. */
  installed: boolean;
  browser: string;
  /* Downloads keep going with Seedy closed (Chrome and Edge's Background Fetch). */
  background: boolean;
  /* Smart Download runs with Seedy closed (periodic background sync: an installed Chrome or Edge app). */
  periodic: boolean;
  /* Safari clears a site's storage after 7 days without a visit, unless it's added to the Dock. */
  sevenDays: boolean;
}

const isSafari = () => /Safari\//.test(navigator.userAgent) && !/Chrome\/|Chromium\/|Edg\//.test(navigator.userAgent);

export function abilities(): Abilities {
  const installed = window.matchMedia?.('(display-mode: standalone)').matches || window.matchMedia?.('(display-mode: window-controls-overlay)').matches
    || (navigator as Navigator & { standalone?: boolean }).standalone === true;
  const background = 'BackgroundFetchManager' in window;
  return {
    installed: !!installed,
    browser: browserName(),
    background,
    periodic: !!installed && 'PeriodicSyncManager' in window,
    sevenDays: isSafari() && !installed
  };
}

/* ───────────── Messages from the worker ───────────── */

/* Bumped whenever the worker changed a download (a background fetch ended, Smart Download ran). */
export const workerTick = createStore(0);

let listening = false;
export function listenToWorker() {
  if (listening || !('serviceWorker' in navigator)) return;
  listening = true;
  navigator.serviceWorker.addEventListener('message', (e: MessageEvent<{ type?: string }>) => {
    if (e.data?.type === 'seedy:offline') workerTick.set(workerTick.get() + 1);
  });
}

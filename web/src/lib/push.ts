import { APP_BASE } from '../api/client';
import { pushKey, removePushSubscription, savePushSubscription } from '../api/seedy';
import { meStore } from './app-state';
import { getLang, t } from './i18n';
import { navigate } from './router';
import { createStore, safeLocal, saveLocal } from './store';
import { meduToast } from '../ui/medu-toast';
import { toast } from '../ui/overlay';

/* Settings · Profile › Notifications in this browser: "Tell me when a request is ready" as browser notifications,
   like the Android app's. The server looks at the profile's requests every 5 minutes and pushes one when a request is
   approved or ready (Services/RequestAlerts.cs); public/sw.js shows it, Seedy open or not, and a click opens Seedy
   where it leads.
   Whether this browser wants them is kept on the device: turned on or off in Settings, or undecided. Undecided, a
   browser that already allows Seedy's notifications gets them (the Android default), and one that was never asked is
   offered them once, right after a request. While on, every start re-registers the browser for whoever is signed in
   (signing a device out stops its notifications on the server). */

const CHOICE = 'seedy.device.requestAlerts';
const OFFERED = 'seedy.device.requestAlertsOffered';

/* on, off; blocked (the browser said no), insecure (an http address), unsupported. */
export type PushState = 'on' | 'off' | 'blocked' | 'insecure' | 'unsupported';

const choice = () => safeLocal<'on' | 'off' | null>(CHOICE, null);

function currentState(): PushState {
  if (typeof window === 'undefined' || !window.isSecureContext) return 'insecure';
  if (!('serviceWorker' in navigator) || !('PushManager' in window) || !('Notification' in window)) return 'unsupported';
  if (Notification.permission === 'denied') return 'blocked';
  return Notification.permission === 'granted' && choice() !== 'off' ? 'on' : 'off';
}

export const pushStore = createStore<PushState>(currentState());
const refresh = () => pushStore.set(currentState());

let registering: Promise<ServiceWorkerRegistration> | null = null;

/* The worker lives at /seedy/sw.js, so Seedy's pages at the server address are outside its scope and never get
   `navigator.serviceWorker.ready`: wait for this registration's own worker instead (subscribing needs it active). */
function registration(): Promise<ServiceWorkerRegistration> {
  registering ??= navigator.serviceWorker.register(new URL('sw.js', document.baseURI).href).then((r) => {
    const worker = r.installing ?? r.waiting;
    if (r.active || !worker) return r;
    return new Promise<ServiceWorkerRegistration>((resolve) => {
      worker.addEventListener('statechange', () => { if (worker.state === 'activated' || r.active) resolve(r); });
    });
  });
  registering.catch(() => { registering = null; });
  return registering;
}

const fromB64 = (s: string) => Uint8Array.from(atob(s.replace(/-/g, '+').replace(/_/g, '/')), (c) => c.charCodeAt(0));

function sameKey(sub: PushSubscription, key: Uint8Array): boolean {
  const had = sub.options.applicationServerKey;
  if (!had) return false;
  const a = new Uint8Array(had);
  return a.length === key.length && a.every((b, i) => b === key[i]);
}

/* One change at a time: a start-up subscribe still on its way must not land after the switch was turned off. */
let queue: Promise<unknown> = Promise.resolve();
function serial<T>(job: () => Promise<T>): Promise<T> {
  const run = queue.then(job, job);
  queue = run.catch(() => undefined);
  return run;
}

/* Subscribes this browser (or keeps its subscription) and tells the server, for the signed-in profile. */
const subscribe = () => serial(async () => {
  const r = await registration();
  const key = fromB64((await pushKey()).publicKey);
  let sub = await r.pushManager.getSubscription();
  // Made with another server's key (or an older one): it can't carry this server's messages.
  if (sub && !sameKey(sub, key)) {
    await sub.unsubscribe().catch(() => undefined);
    sub = null;
  }
  sub ??= await r.pushManager.subscribe({ userVisibleOnly: true, applicationServerKey: key });
  const keys = sub.toJSON().keys ?? {};
  await savePushSubscription({ endpoint: sub.endpoint, p256dh: keys.p256dh ?? '', auth: keys.auth ?? '', lang: getLang() });
});

/* Stops this browser's notifications, for every profile on it. */
const unsubscribe = () => serial(async () => {
  const r = await registration();
  const sub = await r.pushManager.getSubscription();
  if (!sub) return;
  await removePushSubscription(sub.endpoint).catch(() => undefined);
  await sub.unsubscribe();
});

/* The app started for a profile: keeps this browser's notifications in step. */
export function syncPush() {
  refresh();
  if (pushStore.get() !== 'on') return;
  subscribe().catch(() => undefined);
}

/* Settings switch, or the offer's button (a click: the browser may ask the person here). */
export async function turnPushOn(): Promise<PushState> {
  saveLocal(CHOICE, 'on');
  const permission = Notification.permission === 'granted' ? 'granted' : await Notification.requestPermission();
  refresh();
  if (permission !== 'granted') return pushStore.get();
  try {
    await subscribe();
  } catch (e) {
    saveLocal(CHOICE, 'off');
    refresh();
    throw e;
  }
  return pushStore.get();
}

export async function turnPushOff() {
  saveLocal(CHOICE, 'off');
  refresh();
  await unsubscribe();
}

/* Right after a request: if this browser was never asked, Medu offers the notifications once. */
export function offerPush() {
  if (currentState() !== 'off' || choice() || Notification.permission !== 'default' || safeLocal(OFFERED, false)) return;
  if (meStore.get().prefs.notifyRequests === false) return;
  saveLocal(OFFERED, true);
  window.setTimeout(() => meduToast({
    title: t('Get a notification when it’s ready?'),
    text: t('Even with Seedy closed. Your browser asks first.'),
    ms: 15000,
    actions: [{
      label: t('Turn on'),
      primary: true,
      onClick: () => void turnPushOn().then(
        (s) => { if (s === 'on') toast(t('Notifications are on in this browser')); },
        () => toast(t('Couldn’t turn on notifications'), 'error')
      )
    }]
  }), 1200);
}

/* Once per page: follows the browser's permission (changed in its site settings while Seedy is open), and a
   notification clicked while Seedy is open, which the worker hands the tab to go to. */
export function listenForPush() {
  navigator.permissions?.query({ name: 'notifications' }).then((p) => { p.onchange = refresh; }, () => undefined);
  if (!('serviceWorker' in navigator)) return;
  navigator.serviceWorker.addEventListener('message', (e: MessageEvent<{ type?: string; url?: unknown }>) => {
    if (e.data?.type !== 'seedy:open' || typeof e.data.url !== 'string') return;
    const url = e.data.url;
    if (url.startsWith(APP_BASE + '/')) navigate(url.slice(APP_BASE.length) || '/');
    else window.location.assign(url);
  });
  navigator.serviceWorker.startMessages();
}

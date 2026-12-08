import { ApiError, getSession, setOfflineHandler, type Query } from '../api/client';
import { getPublicInfo } from '../api/jellyfin';
import { setSavedArt } from '../api/images';
import type { BaseItem, MediaSegment, User } from '../api/types';
import type { Me } from '../api/seedy';
import { bootState, meStore, userStore } from '../lib/app-state';
import { t, tn } from '../lib/i18n';
import { getLocation, navigate } from '../lib/router';
import { createStore } from '../lib/store';
import { meduToast } from '../ui/medu-toast';
import {
  entryId, getEntries, getItemSnap, getMeta, idb, putItemSnap, putMeta, type Action, type Entry, type Progress, type Snapshot
} from './model';
import { downloadSupport } from './register';
import { downloadDevice, profileSettings } from './settings';

/* Offline mode (Android's, on the web): with no connection Seedy opens what's saved in this browser instead of
   "Can't reach your server". The profile comes from its last snapshot; the app's requests are answered from what's
   saved (titles, episodes, skip markers) and the player's reports become places kept here, sent back to the server
   once it answers again ("Back online, all synced"). */

export const offlineStore = createStore(false);
export const isOffline = () => offlineStore.get();

const currentPath = () => getLocation().path;

/* ───────────── The profile as it was ───────────── */

/* Called whenever the app is ready online: what offline mode starts from. */
export async function saveSnapshot(user: User, me: Me, watchlist: string[]) {
  if (downloadSupport() !== 'ok') return;
  const snap: Snapshot = { userId: user.Id, user, me, watchlist, lastSync: Date.now() };
  await putMeta(`snapshot:${user.Id}`, snap).catch(() => undefined);
}

/* Whether this browser has something to watch offline for the stored profile. */
export async function savedCount(): Promise<number> {
  const s = getSession();
  if (!s || downloadSupport() !== 'ok') return 0;
  const list = await getEntries(s.userId).catch(() => [] as Entry[]);
  return list.filter((e) => e.state === 'done').length;
}

/* At start-up the server didn't answer: offline mode when it's allowed and there's something saved. */
export async function offlineAtStart(): Promise<boolean> {
  if (!downloadDevice.get().goOfflineAuto) return false;
  if ((await savedCount()) === 0) return false;
  return enterOffline();
}

/* Opens offline mode (also "Watch your downloads" on Can't reach your server). */
export async function enterOffline(): Promise<boolean> {
  const s = getSession();
  if (!s) return false;
  const snap = await getMeta<Snapshot>(`snapshot:${s.userId}`).catch(() => undefined);
  if (snap) {
    userStore.set(snap.user as User);
    meStore.set(snap.me as Me);
  } else {
    userStore.set({ Id: s.userId, Name: s.userName } as User);
  }
  setOfflineHandler(answer);
  setSavedArt(true);
  offlineStore.set(true);
  bootState.set('offlineMode');
  const path = currentPath();
  if (!/^\/(details|downloads|settings\/downloads|play)\b/.test(path)) navigate('/', { replace: true });
  void reconnectLoop();
  return true;
}

/* ───────────── Going offline while Seedy is open ───────────── */

let watching = false;

/* The connection dropped while Seedy is open: offline mode after a few seconds, once nothing plays from the server. */
export function watchConnection() {
  if (watching) return;
  watching = true;
  let timer = 0;
  window.addEventListener('offline', () => {
    window.clearTimeout(timer);
    const check = () => {
      if (navigator.onLine || isOffline() || bootState.get() !== 'ready') return;
      // Leave what plays alone (a saved title plays on; a stream says it can't load).
      if (currentPath().startsWith('/play/')) { timer = window.setTimeout(check, 3000); return; }
      void offlineAtStart();
    };
    timer = window.setTimeout(check, 4000);
  });
  window.addEventListener('online', () => { if (isOffline()) wake?.(); });
}

/* ───────────── Coming back ───────────── */

let wake: (() => void) | null = null;
let reconnecting = false;
export const tryingStore = createStore(false);

/* Tries the server now (the offline home's Try again). */
export function tryNow() { wake?.(); }

async function reconnectLoop() {
  if (reconnecting) return;
  reconnecting = true;
  let wait = 1500;
  try {
    while (isOffline()) {
      await new Promise<void>((resolve) => {
        const timer = window.setTimeout(resolve, wait);
        wake = () => { window.clearTimeout(timer); wait = 1500; resolve(); };
      });
      wake = null;
      if (!isOffline()) break;
      // Not in the middle of something playing: it would restart.
      if (currentPath().startsWith('/play/')) { wait = 2000; continue; }
      tryingStore.set(true);
      const back = await reachable();
      tryingStore.set(false);
      if (back) {
        await leaveOffline();
        break;
      }
      wait = Math.min(30_000, wait * 2);
    }
  } finally {
    reconnecting = false;
    wake = null;
  }
}

async function reachable(): Promise<boolean> {
  setOfflineHandler(null);
  try {
    await getPublicInfo();
    return true;
  } catch {
    return false;
  } finally {
    if (isOffline()) setOfflineHandler(answer);
  }
}

/* The server answers again: what was watched offline goes back, then Seedy starts as usual. */
async function leaveOffline() {
  setOfflineHandler(null);
  setSavedArt(false);
  offlineStore.set(false);
  const summary = profileSettings(meStore.get().prefs).syncBack ? await syncBack().catch(() => null) : null;
  const { boot } = await import('../lib/app-state');
  await boot();
  if (summary && !summary.empty) {
    meduToast({ mood: 'wave', title: t('Back online, all synced'), text: backOnlineText(summary), ms: 8000 });
  }
}

export interface Summary { watched: string[]; places: string[]; favorites: number; watchlist: number; empty: boolean }

/* Sends the places and watched marks kept offline (unless the server has a newer one from somewhere else), and the
   favorites and watchlist changes made offline; then refreshes the saved titles' watched marks. */
export async function syncBack(): Promise<Summary> {
  const s = getSession();
  const out: Summary = { watched: [], places: [], favorites: 0, watchlist: 0, empty: true };
  if (!s) return out;
  const { get, post, del } = await import('../api/client');
  const progress = (await idb.byUser<Progress>('progress', s.userId).catch(() => [] as Progress[])).filter((p) => !p.synced);
  for (const p of progress) {
    try {
      const server = await get<{ LastPlayedDate?: string }>(`/UserItems/${p.itemId}/UserData`, { userId: s.userId });
      const serverAt = Date.parse(server?.LastPlayedDate ?? '') || 0;
      const name = (await getItemSnap(s.userId, p.itemId))?.Name ?? '';
      if (serverAt < p.at) {
        const at = new Date(p.at).toISOString();
        if (p.played) {
          await post(`/UserPlayedItems/${p.itemId}`, undefined, { userId: s.userId, datePlayed: at });
          if (name) out.watched.push(name);
        } else {
          await post(`/UserItems/${p.itemId}/UserData`, { PlaybackPositionTicks: p.positionTicks, Played: false, LastPlayedDate: at }, { userId: s.userId });
          if (name) out.places.push(name);
        }
      }
      await idb.del('progress', p.id);
    } catch { /* next time */ }
  }
  const actions = await idb.byUser<Action>('actions', s.userId).catch(() => [] as Action[]);
  for (const a of actions.sort((x, y) => (x.seq ?? 0) - (y.seq ?? 0))) {
    try {
      if (a.kind === 'favorite') {
        await (a.on ? post(`/UserFavoriteItems/${a.itemId}`, undefined, { userId: s.userId }) : del(`/UserFavoriteItems/${a.itemId}`, { userId: s.userId }));
        out.favorites++;
      } else if (a.kind === 'watchlist') {
        await (a.on ? post(`/Seedy/Me/Watchlist/Items/${a.itemId}`) : del(`/Seedy/Me/Watchlist/Items/${a.itemId}`));
        out.watchlist++;
      } else if (a.kind === 'played') {
        await (a.on ? post(`/UserPlayedItems/${a.itemId}`, undefined, { userId: s.userId }) : del(`/UserPlayedItems/${a.itemId}`, { userId: s.userId }));
        if (a.on && a.name) out.watched.push(a.name);
      }
      if (a.seq !== undefined) await idb.del('actions', a.seq);
    } catch { /* next time */ }
  }
  // The saved titles take the server's watched marks and places.
  const entries = await getEntries(s.userId).catch(() => [] as Entry[]);
  const ids = entries.map((e) => e.itemId);
  for (let i = 0; i < ids.length; i += 100) {
    const r = await get<{ Items?: BaseItem[] }>('/Items', { userId: s.userId, ids: ids.slice(i, i + 100).join(','), enableUserData: true }).catch(() => null);
    for (const fresh of r?.Items ?? []) {
      const snap = await getItemSnap(s.userId, fresh.Id);
      if (snap && fresh.UserData) await putItemSnap(s.userId, { ...snap, UserData: fresh.UserData });
    }
  }
  out.watched = [...new Set(out.watched)];
  out.empty = !out.watched.length && !out.places.length && !out.favorites && !out.watchlist;
  return out;
}

/* "The Pass marked watched, your place in The Quiet Engine and 1 watchlist change." */
export function backOnlineText(s: Summary): string {
  const parts: string[] = [];
  if (s.watched.length === 1) parts.push(t('{title} marked watched', { title: s.watched[0] }));
  else if (s.watched.length) parts.push(tn(s.watched.length, '{n} title marked watched', '{n} titles marked watched'));
  if (s.places.length === 1) parts.push(t('your place in {title}', { title: s.places[0] }));
  else if (s.places.length) parts.push(tn(s.places.length, 'your place in {n} title', 'your place in {n} titles'));
  if (s.watchlist) parts.push(tn(s.watchlist, '{n} watchlist change', '{n} watchlist changes'));
  if (s.favorites) parts.push(tn(s.favorites, '{n} favorite change', '{n} favorite changes'));
  if (!parts.length) return '';
  const list = parts.length === 1 ? parts[0] : parts.slice(0, -1).join(', ') + ' ' + t('and') + ' ' + parts[parts.length - 1];
  return list.charAt(0).toUpperCase() + list.slice(1) + '.';
}

/* ───────────── Answering the app offline ───────────── */

const ok = <T>(v: T) => Promise.resolve(v);
const missing = () => Promise.reject(new ApiError(404, 'Not on this device'));
const away = () => Promise.reject(new ApiError(503, 'Offline'));

/* A saved title with the places kept offline. */
export async function offlineItem(userId: string, itemId: string): Promise<BaseItem | undefined> {
  const item = await getItemSnap(userId, itemId);
  if (!item) return undefined;
  const p = await idb.get<Progress>('progress', entryId(userId, itemId)).catch(() => undefined);
  if (!p) return item;
  const runtime = item.RunTimeTicks ?? 0;
  return {
    ...item,
    UserData: {
      ...(item.UserData ?? {}),
      PlaybackPositionTicks: p.played ? 0 : p.positionTicks,
      Played: p.played || !!item.UserData?.Played,
      PlayedPercentage: runtime && !p.played ? (p.positionTicks / runtime) * 100 : undefined,
      LastPlayedDate: new Date(p.at).toISOString()
    }
  } as BaseItem;
}

/* The saved episodes of a show, in order. */
export async function savedEpisodes(userId: string, seriesId: string): Promise<BaseItem[]> {
  const entries = (await getEntries(userId)).filter((e) => e.seriesId === seriesId);
  const items = (await Promise.all(entries.map((e) => offlineItem(userId, e.itemId)))).filter((x): x is BaseItem => !!x);
  return items.sort((a, b) => (a.ParentIndexNumber ?? 0) - (b.ParentIndexNumber ?? 0) || (a.IndexNumber ?? 0) - (b.IndexNumber ?? 0));
}

/* Where the player is, kept here until the server can have it. */
async function keepPlace(body: unknown, stopped: boolean) {
  const s = getSession();
  const r = body as { ItemId?: string; PositionTicks?: number } | undefined;
  if (!s || !r?.ItemId) return;
  const item = await getItemSnap(s.userId, r.ItemId);
  const runtime = item?.RunTimeTicks ?? 0;
  const pos = r.PositionTicks ?? 0;
  // Jellyfin's own rule: past 90% is watched.
  const played = stopped && runtime > 0 && pos / runtime >= 0.9;
  const id = entryId(s.userId, r.ItemId);
  const prev = await idb.get<Progress>('progress', id).catch(() => undefined);
  const p: Progress = { id, userId: s.userId, itemId: r.ItemId, positionTicks: played ? 0 : pos, played: played || (!!prev?.played && pos === 0), at: Date.now(), synced: false };
  await idb.put('progress', p).catch(() => undefined);
}

async function queueAction(kind: Action['kind'], itemId: string, on: boolean) {
  const s = getSession();
  if (!s) return;
  const name = (await getItemSnap(s.userId, itemId))?.Name ?? '';
  await idb.put('actions', { userId: s.userId, itemId, kind, on, at: Date.now(), name } satisfies Action).catch(() => undefined);
  const item = await getItemSnap(s.userId, itemId);
  if (item && kind !== 'watchlist') {
    await putItemSnap(s.userId, { ...item, UserData: { ...(item.UserData ?? {}), ...(kind === 'favorite' ? { IsFavorite: on } : { Played: on, PlaybackPositionTicks: 0 }) } } as BaseItem);
  }
  if (kind === 'played') {
    await idb.put('progress', { id: entryId(s.userId, itemId), userId: s.userId, itemId, positionTicks: 0, played: on, at: Date.now(), synced: true } satisfies Progress).catch(() => undefined);
  }
}

/* The app's requests while offline (api/client.ts): what's saved answers; anything else is away. */
function answer(method: string, path: string, _query?: Query, body?: unknown): Promise<unknown> {
  const s = getSession();
  if (!s) return away();
  const u = s.userId;
  const p = path.replace(/\/+$/, '');
  let m: RegExpExecArray | null;
  if (method === 'GET') {
    if (p === '/Users/Me') return ok(userStore.get());
    if (p === '/Seedy/Me') return ok(meStore.get());
    if ((m = /^(?:\/Users\/[^/]+)?\/Items\/([0-9a-f-]{32,36})$/i.exec(p))) return offlineItem(u, m[1]).then((it) => it ?? missing());
    if ((m = /^\/Shows\/([^/]+)\/Episodes$/i.exec(p))) return savedEpisodes(u, m[1]).then((Items) => ({ Items, TotalRecordCount: Items.length }));
    if ((m = /^\/MediaSegments\/([^/]+)$/i.exec(p))) {
      return getMeta<MediaSegment[]>(`segments:${entryId(u, m[1])}`).then((Items) => ({ Items: Items ?? [] }), () => ({ Items: [] }));
    }
    if ((m = /^\/Shows\/([^/]+)\/Seasons$/i.exec(p))) {
      return savedEpisodes(u, m[1]).then(async (eps) => {
        const ids = [...new Set(eps.map((e) => e.SeasonId).filter((x): x is string => !!x))];
        const Items = (await Promise.all(ids.map((id) => getItemSnap(u, id)))).filter((x): x is BaseItem => !!x);
        return { Items, TotalRecordCount: Items.length };
      });
    }
    return away();
  }
  if (method === 'POST' && (p === '/Sessions/Playing' || p === '/Sessions/Playing/Progress')) return keepPlace(body, false);
  if (method === 'POST' && p === '/Sessions/Playing/Stopped') return keepPlace(body, true);
  if (p === '/Sessions/Playing/Ping' || p === '/Videos/ActiveEncodings') return ok(undefined);
  if ((m = /^\/UserFavoriteItems\/([^/]+)$/i.exec(p))) return queueAction('favorite', m[1], method === 'POST').then(() => ({ IsFavorite: method === 'POST' }));
  if ((m = /^\/UserPlayedItems\/([^/]+)$/i.exec(p))) return queueAction('played', m[1], method === 'POST').then(() => ({ Played: method === 'POST' }));
  if ((m = /^\/Seedy\/Me\/Watchlist\/Items\/([^/]+)$/i.exec(p))) return queueAction('watchlist', m[1], method === 'POST').then(() => ({ key: m![1] }));
  return away();
}

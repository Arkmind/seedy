import type { BaseItem } from '../api/types';

/* Offline downloads: what's saved in this browser, shared by the page and the service worker (src/sw/sw.ts), so
   nothing here touches the window. The videos themselves sit in Cache Storage under addresses of their own
   (see `localBase`); their bookkeeping lives in IndexedDB. One browser talks to one server (Seedy is served by it),
   so a profile's downloads are keyed by its user id. */

export type Quality = 'saver' | 'high' | 'original';
export type EntryState = 'queued' | 'downloading' | 'paused' | 'done' | 'failed';
/* Why Smart Download keeps a title (Downloads › "from your watchlist"). */
export type SmartReason = 'next' | 'new' | 'watchlist' | 'picks';

/* One file to fetch: the server's address (token included) and where it goes in Cache Storage. A static file saved
   by the page comes in byte ranges, so a download picks up where it stopped. */
export interface Part { url: string; key: string; range?: [number, number]; size?: number; done?: boolean }

/* How the service worker serves a saved video: one file (whole, or in ranges of `chunk` bytes), or a conversion
   (an HLS playlist and its segments). */
export type Layout = { type: 'file'; size: number; mime: string; chunk?: number } | { type: 'hls' };

export interface SavedSub { index: number; format: 'vtt' | 'ass'; key: string; lang?: string; title?: string; isDefault?: boolean; forced?: boolean }

export interface Entry {
  /* `${userId}:${itemId}` */
  id: string;
  userId: string;
  itemId: string;
  type: 'Movie' | 'Episode';
  seriesId?: string;
  seasonId?: string;
  name: string;
  quality: Quality;
  smart: boolean;
  reason?: SmartReason;
  state: EntryState;
  added: number;
  doneAt?: number;
  /* Bytes: expected until done, then what's on disk. */
  size: number;
  got: number;
  partsDone: number;
  partsTotal: number;
  layout?: Layout;
  subs: SavedSub[];
  /* The fonts packed in the video, saved with its styled subtitles (attachment indexes, under fonts/{index}). Unset
     for titles saved before they were kept. */
  fonts?: number[];
  /* The picture as saved ("1080p", "4K HDR") and how (Original file or the server's conversion). */
  picture?: string;
  converted?: boolean;
  /* The background fetch holding it, while the browser downloads it by itself. */
  bg?: string;
  /* The conversion the server made for it, stopped once the last segment is in. */
  playSessionId?: string;
  /* Why it failed: FULL, or the error as it came. */
  error?: string;
  /* Background fetches that ended with nothing new in a row (three: failed). */
  tries?: number;
}

/* Where the player left a title while offline, until the server has it. */
export interface Progress { id: string; userId: string; itemId: string; positionTicks: number; played: boolean; at: number; synced: boolean }

/* A favorite or watchlist change made offline. */
export interface Action { seq?: number; userId: string; itemId: string; kind: 'favorite' | 'watchlist' | 'played'; on: boolean; at: number; name: string }

/* Settings · Downloads rows tagged "This device". */
export interface DeviceSettings {
  quality: Quality;
  smart: boolean;
  smartSpaceGb: number;
  pauseWhilePlaying: boolean;
  /* Bytes a second; 0: no limit. */
  speedLimit: number;
  /* Use up to (GB); 0: no limit. */
  limitGb: number;
  keepSafe: boolean;
  goOfflineAuto: boolean;
}

export const DEVICE_DEFAULTS: DeviceSettings = {
  quality: 'high', smart: false, smartSpaceGb: 15, pauseWhilePlaying: true, speedLimit: 0, limitGb: 40, keepSafe: true, goOfflineAuto: true
};

/* Settings · Downloads rows that follow the profile (prefs.custom `offline.*`). */
export interface ProfileSettings {
  askEachTime: boolean;
  next: boolean; ahead: number;
  watchlist: boolean; watchlistCount: number;
  newEpisodes: boolean;
  picks: boolean; picksCount: number;
  /* Days after watching; -1: never. */
  removeWatchedDays: number;
  syncBack: boolean;
}

export const PROFILE_DEFAULTS: ProfileSettings = {
  askEachTime: true, next: true, ahead: 2, watchlist: true, watchlistCount: 4, newEpisodes: true, picks: false, picksCount: 2,
  removeWatchedDays: 7, syncBack: true
};

/* What the service worker needs to download by itself (Smart Download in the background): the server, the
   profile's token and this browser's identity, its device profile, and the settings. Written by the page. */
export interface Context {
  server: string;
  userId: string;
  token: string;
  deviceId: string;
  deviceName: string;
  version: string;
  lang: string;
  /* The device profile the page builds for this browser (it reads codecs the worker can't). */
  deviceProfile?: unknown;
  watchlist?: boolean;
  profile: ProfileSettings;
}

/* The profile as it was when it last saved something: Seedy opens offline from this. */
export interface Snapshot { userId: string; user: unknown; me: unknown; watchlist: string[]; lastSync: number }

export const entryId = (userId: string, itemId: string) => `${userId}:${itemId}`;
export const GB = 1_000_000_000;

/* `Entry.error` when the browser had no room left for a title: trying again by itself wouldn't help. */
export const FULL = 'full';
export const isFull = (err: unknown) => (err as Error | null)?.name === 'QuotaExceededError';

/* Cache Storage names: the saved videos (and their art), and the app itself. */
export const MEDIA_CACHE = 'seedy-offline';

/* The address saved files answer at: `${server}/seedy/offline/…`, inside the service worker's scope wherever Seedy
   lives (the server address or /seedy). */
export const localBase = (server: string) => server.replace(/\/$/, '') + '/seedy/offline/';
export const entryBase = (server: string, userId: string, itemId: string) => `${localBase(server)}${userId}/${itemId}/`;
export const playlistKey = (server: string, userId: string, itemId: string) => entryBase(server, userId, itemId) + 'hls/main.m3u8';
export const fileKey = (server: string, userId: string, itemId: string) => entryBase(server, userId, itemId) + 'file';
export const fontPartKey = (server: string, userId: string, itemId: string, index: number) => entryBase(server, userId, itemId) + 'fonts/' + index;
export const chunkKey = (server: string, userId: string, itemId: string, start: number) => `${fileKey(server, userId, itemId)}/${start}`;

/* Art is saved under its address without size or quality, so the offline pages find it whatever width they ask. */
/* A font packed in a video (MKV attachments): what styled subtitles are drawn with. */
export const isFontAttachment = (a: { MimeType?: string; FileName?: string }) =>
  /font|opentype|truetype|sfnt/i.test(a.MimeType ?? '') || /\.(ttf|otf|ttc|otc)$/i.test(a.FileName ?? '');

export function artKey(url: string): string {
  try {
    const u = new URL(url);
    const tag = u.searchParams.get('tag');
    return u.origin + u.pathname + (tag ? '?tag=' + tag : '');
  } catch {
    return url;
  }
}
export const artAddress = (server: string, url: string) => `${localBase(server)}img?u=${encodeURIComponent(url)}`;

/* ───────────── IndexedDB ───────────── */

const DB_NAME = 'seedy-offline';
const DB_VERSION = 1;
type StoreName = 'entries' | 'items' | 'parts' | 'progress' | 'actions' | 'meta';

let opening: Promise<IDBDatabase> | null = null;

export function openDb(): Promise<IDBDatabase> {
  opening ??= new Promise<IDBDatabase>((resolve, reject) => {
    const req = indexedDB.open(DB_NAME, DB_VERSION);
    req.onupgradeneeded = () => {
      const db = req.result;
      if (!db.objectStoreNames.contains('entries')) db.createObjectStore('entries', { keyPath: 'id' }).createIndex('user', 'userId');
      // Title snapshots: the saved movie or episode, and an episode's show and season, by `${userId}:${itemId}`.
      if (!db.objectStoreNames.contains('items')) db.createObjectStore('items');
      if (!db.objectStoreNames.contains('parts')) db.createObjectStore('parts');
      if (!db.objectStoreNames.contains('progress')) db.createObjectStore('progress', { keyPath: 'id' }).createIndex('user', 'userId');
      if (!db.objectStoreNames.contains('actions')) db.createObjectStore('actions', { keyPath: 'seq', autoIncrement: true }).createIndex('user', 'userId');
      if (!db.objectStoreNames.contains('meta')) db.createObjectStore('meta');
    };
    req.onsuccess = () => {
      const db = req.result;
      // Another tab upgrading: let it, and open again next time.
      db.onversionchange = () => { db.close(); opening = null; };
      resolve(db);
    };
    req.onerror = () => { opening = null; reject(req.error); };
    req.onblocked = () => { opening = null; reject(new Error('blocked')); };
  });
  return opening;
}

function done<T>(req: IDBRequest<T>): Promise<T> {
  return new Promise((resolve, reject) => {
    req.onsuccess = () => resolve(req.result);
    req.onerror = () => reject(req.error);
  });
}

async function tx<T>(store: StoreName, mode: IDBTransactionMode, run: (s: IDBObjectStore) => IDBRequest<T> | Promise<T>): Promise<T> {
  const db = await openDb();
  return new Promise<T>((resolve, reject) => {
    const t = db.transaction(store, mode);
    const s = t.objectStore(store);
    let result: T;
    Promise.resolve(run(s) as unknown).then((r) => {
      if (r instanceof IDBRequest) {
        r.onsuccess = () => { result = r.result as T; };
        r.onerror = () => reject(r.error);
      } else result = r as T;
    }, reject);
    t.oncomplete = () => resolve(result);
    t.onerror = () => reject(t.error);
    t.onabort = () => reject(t.error ?? new Error('aborted'));
  });
}

export const idb = {
  get: <T>(store: StoreName, key: IDBValidKey) => tx<T | undefined>(store, 'readonly', (s) => s.get(key) as IDBRequest<T | undefined>),
  put: (store: StoreName, value: unknown, key?: IDBValidKey) => tx(store, 'readwrite', (s) => (key === undefined ? s.put(value) : s.put(value, key))),
  del: (store: StoreName, key: IDBValidKey | IDBKeyRange) => tx(store, 'readwrite', (s) => s.delete(key)),
  all: <T>(store: StoreName) => tx<T[]>(store, 'readonly', (s) => s.getAll() as IDBRequest<T[]>),
  byUser: <T>(store: 'entries' | 'progress' | 'actions', userId: string) =>
    tx<T[]>(store, 'readonly', (s) => s.index('user').getAll(userId) as IDBRequest<T[]>),
  keysWithPrefix: async (store: StoreName, prefix: string) => {
    const db = await openDb();
    return done(db.transaction(store, 'readonly').objectStore(store).getAllKeys(IDBKeyRange.bound(prefix, prefix + '￿')));
  }
};

export const getEntries = (userId: string) => idb.byUser<Entry>('entries', userId);
export const getEntry = (userId: string, itemId: string) => idb.get<Entry>('entries', entryId(userId, itemId));
export const putEntry = (e: Entry) => idb.put('entries', e);
/* Change a saved entry in place (the page and the worker both write; the latest copy wins field by field). */
export async function editEntry(id: string, fn: (e: Entry) => Entry | null): Promise<Entry | null> {
  const db = await openDb();
  return new Promise((resolve, reject) => {
    const t = db.transaction('entries', 'readwrite');
    const s = t.objectStore('entries');
    let out: Entry | null = null;
    const r = s.get(id) as IDBRequest<Entry | undefined>;
    r.onsuccess = () => {
      if (!r.result) return;
      out = fn(r.result);
      if (out) s.put(out);
    };
    t.oncomplete = () => resolve(out);
    t.onerror = () => reject(t.error);
  });
}

export const getItemSnap = (userId: string, itemId: string) => idb.get<BaseItem>('items', entryId(userId, itemId));
export const putItemSnap = (userId: string, item: BaseItem) => idb.put('items', item, entryId(userId, item.Id));

export const getParts = (id: string) => idb.get<Part[]>('parts', id);
export const putParts = (id: string, parts: Part[]) => idb.put('parts', parts, id);

export const getMeta = <T>(key: string) => idb.get<T>('meta', key);
export const putMeta = (key: string, value: unknown) => idb.put('meta', value, key);

export const getContext = () => getMeta<Context>('context');
export const getDeviceSettings = async (): Promise<DeviceSettings> => ({ ...DEVICE_DEFAULTS, ...((await getMeta<Partial<DeviceSettings>>('device').catch(() => undefined)) ?? {}) });

/* A video as the player and Downloads read it. */
export function pictureLabel(item: BaseItem | undefined, quality: Quality, converted: boolean): string | undefined {
  const v = item?.MediaSources?.[0]?.MediaStreams?.find((s) => s.Type === 'Video');
  if (!v) return undefined;
  const w = v.Width ?? 0;
  const h = v.Height ?? 0;
  const source = w >= 3200 || h >= 1800 ? 2160 : w >= 1800 || h >= 1000 ? 1080 : w >= 1200 || h >= 700 ? 720 : h;
  if (!source) return undefined;
  const cap = !converted || quality === 'original' ? source : quality === 'saver' ? 720 : 1080;
  const res = Math.min(source, cap);
  const label = res >= 2160 ? '4K' : `${res}p`;
  const range = v.VideoRangeType ?? '';
  const hdr = converted && quality !== 'original' ? '' : range.startsWith('DOVI') ? ' Dolby Vision' : /HDR10|HLG/.test(range) ? ' HDR' : '';
  return label + hdr;
}

/* When a saved title counts as watched for Remove what I've watched: watched to the end after it was downloaded, here
   ([local]) or anywhere. A title downloaded to watch again stays until it is (so not while
   it's in progress). */
export function watchedSince(e: Entry, item: BaseItem | null | undefined, local?: { played: boolean; at: number } | null): number | null {
  const at = local?.played ? local.at : item?.UserData?.Played && !item.UserData.PlaybackPositionTicks ? Date.parse(item.UserData.LastPlayedDate ?? '') || 0 : 0;
  return at && at >= e.added ? at : null;
}

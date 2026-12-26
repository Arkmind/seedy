import type { BaseItem } from '../api/types';
import {
  DEVICE_DEFAULTS, FULL, GB, MEDIA_CACHE, editEntry, entryBase, entryId, fontPartKey, getContext, getDeviceSettings, getEntries, getEntry, getItemSnap,
  getMeta, getParts, idb, isFontAttachment, isFull, putEntry, putItemSnap, putMeta, putParts, watchedSince, type Context, type Entry, type Part, type Quality,
  type SmartReason
} from './model';
import { api, buildPlan, estimateBytes, savePlaylist, stopConversion, withKey } from './plan';
import { findCandidates, plan as smartPlan } from './smart';

/* The download queue, shared by the page and the service worker: adding and removing titles, and the browser's own
   background fetches (Chrome and Edge), which carry the whole queue so it keeps going with Seedy closed. Browsers
   without background fetch (Safari, Firefox) download from the page instead (engine.ts). */

type Registration = ServiceWorkerRegistration & {
  backgroundFetch?: {
    fetch(id: string, requests: Request[], opts: { title?: string; icons?: { src: string; sizes?: string; type?: string }[]; downloadTotal?: number }): Promise<BgFetch>;
    get(id: string): Promise<BgFetch | undefined>;
    getIds(): Promise<string[]>;
  };
};
export interface BgFetch extends EventTarget { id: string; downloaded: number; downloadTotal: number; result: '' | 'success' | 'failure'; failureReason: string; abort(): Promise<boolean> }

export const backgroundFetchSupported = (reg?: ServiceWorkerRegistration | null) => !!(reg && 'backgroundFetch' in reg);

const SNAP_FIELDS = 'Overview,Genres,People,MediaSources,MediaStreams,Chapters,ParentId,Taglines,Studios,DateCreated,ProviderIds,RemoteTrailers';

/* ───────────── Styled subtitles ───────────── */

/* libass, which draws styled subtitles with animations, loads when first used and goes with an app update: a title
   saved with styled subtitles asks the service worker to keep it (src/sw/sw.ts sets this in the worker). */
let keepLibass: () => Promise<void> | void = () => {
  (globalThis as { navigator?: { serviceWorker?: ServiceWorkerContainer } }).navigator?.serviceWorker?.controller?.postMessage({ type: 'seedy:keep-libass' });
};
export function setKeepLibass(fn: () => Promise<void>) {
  keepLibass = fn;
}

/* Titles saved before their fonts were kept get the fonts packed with their styled subtitles, and the title's own
   default subtitle (their saved copy said none). Once per title, while the server answers. */
export async function fillSaved(ctx: Context) {
  for (const e of await getEntries(ctx.userId)) {
    if (e.state !== 'done' || e.fonts) continue;
    const snap = await getItemSnap(ctx.userId, e.itemId);
    const source = snap?.MediaSources?.[0];
    if (!snap || !source) continue;
    const fresh = await api<BaseItem>(ctx, 'GET', `/Items/${e.itemId}`, { query: { userId: ctx.userId } }).catch(() => null);
    if (!fresh) return;
    const fonts: number[] = [];
    if (e.subs.some((s) => s.format === 'ass')) {
      const cache = await caches.open(MEDIA_CACHE);
      for (const a of (source.MediaAttachments ?? []).filter(isFontAttachment)) {
        const res = await fetch(withKey(ctx, `/Videos/${e.itemId}/${source.Id}/Attachments/${a.Index}`)).catch(() => null);
        if (!res?.ok) return;
        await cache.put(fontPartKey(ctx.server, ctx.userId, e.itemId, a.Index), res);
        fonts.push(a.Index);
      }
      await Promise.resolve(keepLibass()).catch(() => undefined);
    }
    const own = fresh.MediaSources?.find((s) => s.Id === source.Id);
    if (own && (own.DefaultSubtitleStreamIndex ?? -1) !== (source.DefaultSubtitleStreamIndex ?? -1)) {
      const kept = { ...source, DefaultSubtitleStreamIndex: own.DefaultSubtitleStreamIndex };
      await putItemSnap(ctx.userId, { ...snap, MediaSources: [kept, ...(snap.MediaSources ?? []).slice(1)] });
    }
    await editEntry(e.id, (x) => ({ ...x, fonts }));
  }
}

/* ───────────── Art ───────────── */

function image(server: string, id: string, type: string, tag: string | undefined, width: number, index?: number) {
  if (!tag) return null;
  return `${server}/Items/${id}/Images/${type}${index !== undefined ? '/' + index : ''}?tag=${tag}&maxWidth=${width}&quality=${type === 'Logo' ? 100 : 90}`;
}

/* Every picture the offline pages show for a title (and its show), saved with it. */
export function artUrls(server: string, item: BaseItem, series?: BaseItem | null): string[] {
  const out: (string | null)[] = [];
  const own = (it: BaseItem) => {
    out.push(image(server, it.Id, 'Primary', it.ImageTags?.Primary, 800));
    out.push(image(server, it.Id, 'Backdrop', it.BackdropImageTags?.[0], 1920, 0));
    out.push(image(server, it.Id, 'Thumb', it.ImageTags?.Thumb, 800));
    out.push(image(server, it.Id, 'Logo', it.ImageTags?.Logo, 600));
  };
  own(item);
  if (series) own(series);
  if (item.ParentBackdropItemId) out.push(image(server, item.ParentBackdropItemId, 'Backdrop', item.ParentBackdropImageTags?.[0], 1920, 0));
  if (item.ParentThumbItemId) out.push(image(server, item.ParentThumbItemId, 'Thumb', item.ParentThumbImageTag, 800));
  if (item.ParentLogoItemId) out.push(image(server, item.ParentLogoItemId, 'Logo', item.ParentLogoImageTag, 600));
  if (item.SeriesId) out.push(image(server, item.SeriesId, 'Primary', item.SeriesPrimaryImageTag, 800));
  return [...new Set(out.filter((u): u is string => !!u))];
}

/* ───────────── Adding and removing ───────────── */

/* Saves what the offline pages need about a title (and an episode's show and season), then queues it. */
export async function addTitle(ctx: Context, item: BaseItem, quality: Quality, opts: { smart?: boolean; reason?: SmartReason } = {}): Promise<Entry> {
  const have = await getEntry(ctx.userId, item.Id);
  if (have && have.state !== 'failed') return have;
  const fresh = await api<BaseItem>(ctx, 'GET', `/Items/${item.Id}`, { query: { userId: ctx.userId, fields: SNAP_FIELDS } }).catch(() => item);
  await putItemSnap(ctx.userId, fresh);
  if (fresh.Type === 'Episode') {
    for (const id of [fresh.SeriesId, fresh.SeasonId]) {
      if (!id) continue;
      const parent = await api<BaseItem>(ctx, 'GET', `/Items/${id}`, { query: { userId: ctx.userId, fields: SNAP_FIELDS } }).catch(() => null);
      if (parent) await putItemSnap(ctx.userId, parent);
    }
  }
  const entry: Entry = {
    id: entryId(ctx.userId, item.Id), userId: ctx.userId, itemId: item.Id, type: fresh.Type === 'Episode' ? 'Episode' : 'Movie',
    seriesId: fresh.SeriesId, seasonId: fresh.SeasonId, name: fresh.Name ?? '', quality, smart: !!opts.smart, reason: opts.reason,
    state: 'queued', added: Date.now(), size: estimateBytes(fresh, quality), got: 0, partsDone: 0, partsTotal: 0, subs: []
  };
  await putEntry(entry);
  return entry;
}

/* Works out what to fetch for [entry] (once) and saves the conversion's playlist. */
export async function ensurePlan(ctx: Context, entry: Entry, whole: boolean): Promise<{ entry: Entry; parts: Part[] }> {
  const parts = await getParts(entry.id);
  if (parts?.length && entry.layout) return { entry, parts };
  const item = (await getItemSnap(ctx.userId, entry.itemId)) ?? ({ Id: entry.itemId, Name: entry.name, Type: entry.type } as BaseItem);
  const series = item.SeriesId ? await getItemSnap(ctx.userId, item.SeriesId) : null;
  const p = await buildPlan(ctx, item, entry.quality, { whole, art: artUrls(ctx.server, item, series) });
  if (p.playlist) await savePlaylist(ctx, entry.itemId, p.playlist);
  await putItemSnap(ctx.userId, p.item);
  if (p.segments) await putMeta(`segments:${entry.id}`, p.segments);
  await putParts(entry.id, p.parts);
  if (p.subs.some((s) => s.format === 'ass')) await Promise.resolve(keepLibass()).catch(() => undefined);
  const next = await editEntry(entry.id, (e) => ({
    ...e, layout: p.layout, subs: p.subs, fonts: p.fonts, size: p.size || e.size, partsTotal: p.parts.length, partsDone: 0, got: 0,
    picture: p.picture, converted: p.converted, playSessionId: p.playSessionId, error: undefined
  }));
  return { entry: next ?? entry, parts: p.parts };
}

/* Takes a title off this browser: its files, its place, its snapshot (an episode's show stays while another of its
   episodes does). Art another saved title shows stays too. */
export async function removeTitle(server: string, userId: string, itemId: string, reg?: Registration | null) {
  const id = entryId(userId, itemId);
  const entry = await getEntry(userId, itemId);
  if (entry?.bg) await abortBatch(reg, entry.bg);
  const parts = (await getParts(id)) ?? [];
  await idb.del('entries', id);
  await idb.del('parts', id);
  await idb.del('progress', id).catch(() => undefined);
  await idb.del('meta', `segments:${id}`).catch(() => undefined);
  const rest = await getEntries(userId);
  const keepArt = new Set<string>();
  for (const e of rest) for (const p of (await getParts(e.id)) ?? []) if (!p.key.startsWith(entryBase(server, userId, e.itemId))) keepArt.add(p.key);
  const cache = await caches.open(MEDIA_CACHE);
  const base = entryBase(server, userId, itemId);
  for (const k of await cache.keys()) if (k.url.startsWith(base)) await cache.delete(k);
  for (const p of parts) if (!p.key.startsWith(base) && !keepArt.has(p.key)) await cache.delete(p.key);
  if (entry?.type === 'Episode') {
    if (!rest.some((e) => e.seriesId === entry.seriesId) && entry.seriesId) await idb.del('items', entryId(userId, entry.seriesId));
    if (!rest.some((e) => e.seasonId === entry.seasonId) && entry.seasonId) await idb.del('items', entryId(userId, entry.seasonId));
  }
  await idb.del('items', id);
  if (entry?.playSessionId && entry.state !== 'done') {
    const ctx = await getContext();
    if (ctx && ctx.userId === userId) void stopConversion(ctx, entry.playSessionId);
  }
}

/* ───────────── Background fetch ───────────── */

/* Waiting to download: queued, or left mid-download by a tab or worker that went away. */
const waiting = (e: Entry) => e.state === 'queued' || (e.state === 'downloading' && !e.bg);
const byAdded = (a: Entry, b: Entry) => a.added - b.added;

/* The download the browser runs by itself right now, if one of Seedy's is running. */
export async function activeBackground(reg: Registration): Promise<string | null> {
  const ids = (await reg.backgroundFetch?.getIds().catch(() => [] as string[])) ?? [];
  return ids.find((i) => i.startsWith('seedy:')) ?? null;
}

/* The titles a background fetch carries, in the order it downloads them. */
export async function batchEntries(bgId: string): Promise<Entry[]> {
  const all = await idb.all<Entry>('entries').catch(() => [] as Entry[]);
  return all.filter((e) => e.bg === bgId).sort(byAdded);
}

export type PumpResult = 'started' | 'busy' | 'idle' | 'unavailable';

/* Hands every queued title to the browser as one background fetch, so they all download with Seedy closed. Its files
   come one at a time, in queue order, so the server converts one title at a time too. Only a page can start one
   (browsers refuse it in the worker); when it ends, the worker tells open pages to start the next.
   'unavailable': this browser (or a speed limit) needs the page's own downloads instead. */
export async function pump(reg: Registration, ctx: Context, opts: { holdWhile?: () => boolean } = {}): Promise<PumpResult> {
  if (!reg.backgroundFetch) return 'unavailable';
  const device = await getDeviceSettings();
  if (device.speedLimit > 0) return 'unavailable';
  if (await activeBackground(reg)) return 'busy';
  if (opts.holdWhile?.()) return 'idle';
  const batch: { entry: Entry; left: Part[] }[] = [];
  for (const e of (await getEntries(ctx.userId)).filter(waiting).sort(byAdded)) {
    try {
      const { entry, parts } = await ensurePlan(ctx, e, true);
      const left = parts.filter((p) => !p.done);
      if (!left.length) await finishEntry(ctx, entry.id);
      else batch.push({ entry, left });
    } catch (err) {
      await editEntry(e.id, (x) => ({ ...x, state: 'failed', bg: undefined, error: String((err as Error)?.message ?? err) }));
    }
  }
  if (!batch.length) return 'idle';
  const bgId = `seedy:${Date.now().toString(36)}`;
  for (const b of batch) await editEntry(b.entry.id, (x) => ({ ...x, state: 'downloading', bg: bgId, error: undefined }));
  // Episodes of one show share its art: ask for each file once.
  const urls = [...new Set(batch.flatMap((b) => b.left.map((p) => new Request(p.url).url)))];
  const first = batch[0].entry;
  const poster = artUrls(ctx.server, (await getItemSnap(ctx.userId, first.itemId)) ?? ({ Id: first.itemId } as BaseItem))[0];
  try {
    await reg.backgroundFetch.fetch(bgId, urls.map((u) => new Request(u)), {
      title: batch.length === 1 ? first.name : `${first.name} +${batch.length - 1}`,
      icons: poster ? [{ src: poster, sizes: '400x600', type: 'image/jpeg' }] : [],
      downloadTotal: 0
    });
    return 'started';
  } catch {
    for (const b of batch) await editEntry(b.entry.id, (x) => (x.bg === bgId ? { ...x, state: 'queued', bg: undefined } : x));
    return 'unavailable';
  }
}

/* Stops a background fetch from Seedy (a pause, a removal, playback holding downloads): the titles it carried go back
   in the queue, unless they were just paused. A cancel from the browser's own downloads pauses them instead. */
export async function abortBatch(reg: Registration | null | undefined, bgId: string) {
  for (const e of await batchEntries(bgId)) if (e.state === 'downloading') await editEntry(e.id, (x) => ({ ...x, state: 'queued' }));
  const f = await reg?.backgroundFetch?.get(bgId).catch(() => undefined);
  await f?.abort().catch(() => false);
}

/* A background fetch ended (in the worker): keeps every file that came in, marks each title it finished saved, and
   puts the rest back in the queue (or paused). [full]: the browser stopped it for lack of room. Keeping a file copies
   it, so the room can also run out here, after a fetch that went well. Returns the titles it carried. */
export async function settleBackground(
  bgId: string, records: { request: Request; responseReady: Promise<Response> }[], outcome: 'success' | 'fail' | 'abort', full = false
): Promise<Entry[]> {
  const mine = await batchEntries(bgId);
  // Removed meanwhile: nothing to keep.
  if (!mine.length) return [];
  const partsOf = new Map<string, Part[]>();
  const byUrl = new Map<string, Part[]>();
  for (const e of mine) {
    const parts = (await getParts(e.id)) ?? [];
    partsOf.set(e.id, parts);
    for (const p of parts) {
      if (p.done) continue;
      const url = new Request(p.url).url;
      byUrl.set(url, [...(byUrl.get(url) ?? []), p]);
    }
  }
  const cache = await caches.open(MEDIA_CACHE);
  const fresh = new Set<Part>();
  for (const r of records) {
    const parts = byUrl.get(r.request.url);
    if (!parts?.length) continue;
    const res = await r.responseReady.catch(() => null);
    if (!res || !res.ok) continue;
    const blob = await res.blob().catch(() => null);
    if (!blob) continue;
    try {
      await cache.put(parts[0].key, new Response(blob, { headers: { 'Content-Type': res.headers.get('content-type') ?? 'application/octet-stream', 'Content-Length': String(blob.size) } }));
    } catch (err) {
      full ||= isFull(err);
      continue;
    }
    for (const p of parts) { p.done = true; p.size = blob.size; fresh.add(p); }
  }
  const ctx = await getContext();
  const out: Entry[] = [];
  // A failure counts against the title that was downloading, not the ones after it that never started.
  let blamed = false;
  for (const e of mine) {
    const parts = partsOf.get(e.id) ?? [];
    await putParts(e.id, parts);
    const all = parts.every((p) => p.done);
    const moved = parts.some((p) => fresh.has(p));
    const blame = !all && outcome !== 'abort' && !blamed;
    if (blame) blamed = true;
    const entry = await editEntry(e.id, (x) => {
      if (x.bg !== bgId) return x;
      const tries = moved ? 0 : blame ? (x.tries ?? 0) + 1 : x.tries ?? 0;
      const state = all ? x.state : x.state === 'paused' ? 'paused' : tries >= 3 || (blame && full) ? 'failed' : outcome === 'abort' && x.state === 'downloading' ? 'paused' : 'queued';
      return {
        ...x, bg: undefined, tries, state, error: all || !blame ? undefined : full ? FULL : 'interrupted',
        got: parts.reduce((n, p) => n + (p.done ? p.size ?? 0 : 0), 0), partsDone: parts.filter((p) => p.done).length
      };
    });
    if (all && entry && ctx) await finishEntry(ctx, e.id);
    const now = await getEntry(e.userId, e.itemId);
    if (now) out.push(now);
  }
  return out;
}

/* ───────────── Downloading in the worker ───────────── */

/* Downloads queued titles from the worker itself, 32 MB at a time, until [until]: Smart Download in the installed
   app, where the browser wakes Seedy up but won't let the worker start a background fetch. What came in stays; the
   rest goes on in a tab or at the next wake-up. */
export async function downloadInWorker(reg: Registration, ctx: Context, until: number): Promise<void> {
  if (await activeBackground(reg)) return;
  if (Date.now() < ((await getMeta<number>('holdUntil').catch(() => 0)) ?? 0)) return;
  const cache = await caches.open(MEDIA_CACHE);
  for (const e of (await getEntries(ctx.userId)).filter(waiting).sort(byAdded)) {
    if (Date.now() >= until) return;
    let parts: Part[];
    try {
      parts = (await ensurePlan(ctx, e, false)).parts;
    } catch (err) {
      await editEntry(e.id, (x) => ({ ...x, tries: (x.tries ?? 0) + 1, state: (x.tries ?? 0) + 1 >= 3 ? 'failed' : 'queued', error: String((err as Error)?.message ?? err) }));
      continue;
    }
    await editEntry(e.id, (x) => ({ ...x, state: 'downloading', error: undefined }));
    for (const p of parts) {
      if (p.done) continue;
      if (Date.now() >= until) break;
      const size = await savePart(p, cache, until).catch(() => -1);
      if (size < 0) break;
      p.done = true;
      p.size = size;
      await putParts(e.id, parts);
      await editEntry(e.id, (x) => ({ ...x, got: parts.reduce((n, q) => n + (q.done ? q.size ?? 0 : 0), 0), partsDone: parts.filter((q) => q.done).length }));
    }
    if (parts.every((p) => p.done)) {
      await finishEntry(ctx, e.id);
      continue;
    }
    await editEntry(e.id, (x) => (x.state === 'downloading' && !x.bg ? { ...x, state: 'queued' } : x));
    return;
  }
}

/* One file into Cache Storage, streamed. Returns its size. */
async function savePart(part: Part, cache: Cache, until: number): Promise<number> {
  const headers: Record<string, string> = {};
  if (part.range) headers.Range = `bytes=${part.range[0]}-${part.range[1]}`;
  const res = await fetch(part.url, { headers, signal: AbortSignal.timeout(Math.max(10_000, until - Date.now() + 30_000)) });
  if (!res.ok || !res.body) throw new Error(`${res.status}`);
  let bytes = 0;
  const count = new TransformStream<Uint8Array, Uint8Array>({ transform(chunk, out) { bytes += chunk.byteLength; out.enqueue(chunk); } });
  await cache.put(part.key, new Response(res.body.pipeThrough(count), { headers: { 'Content-Type': res.headers.get('content-type') ?? 'application/octet-stream' } }));
  if (part.range && bytes !== part.range[1] - part.range[0] + 1) {
    await cache.delete(part.key);
    throw new Error('short');
  }
  return bytes;
}

/* Every file is in: the title is saved. */
export async function finishEntry(ctx: Context, id: string) {
  const parts = (await getParts(id)) ?? [];
  const size = parts.reduce((n, p) => n + (p.size ?? 0), 0);
  const entry = await editEntry(id, (e) => ({ ...e, state: 'done', bg: undefined, doneAt: Date.now(), got: size || e.got, size: size || e.size, partsDone: parts.length, error: undefined }));
  if (entry?.playSessionId) void stopConversion(ctx, entry.playSessionId);
}

/* ───────────── Smart Download and tidying ───────────── */

/* When a saved title was watched to the end since it was downloaded (here or on the server), or null. */
export async function watchedAt(e: Entry): Promise<number | null> {
  const local = await idb.get<{ played: boolean; at: number }>('progress', e.id).catch(() => undefined);
  return watchedSince(e, await getItemSnap(e.userId, e.itemId), local);
}

/* Settings · Downloads › Remove what I've watched (favorites stay) and Use up to (the oldest watched go first). */
export async function tidy(ctx: Context, reg?: Registration | null): Promise<number> {
  const device = await getDeviceSettings();
  const entries = (await getEntries(ctx.userId)).filter((e) => e.state === 'done');
  const now = Date.now();
  const watched: { e: Entry; at: number }[] = [];
  for (const e of entries) {
    const at = await watchedAt(e);
    const item = await getItemSnap(ctx.userId, e.itemId);
    if (at !== null && !item?.UserData?.IsFavorite) watched.push({ e, at });
  }
  const gone = new Set<string>();
  const days = ctx.profile.removeWatchedDays;
  if (days >= 0) watched.filter((w) => now - w.at >= days * 24 * 3600_000).forEach((w) => gone.add(w.e.itemId));
  if (device.limitGb > 0) {
    let used = (await getEntries(ctx.userId)).filter((e) => !gone.has(e.itemId)).reduce((n, e) => n + (e.state === 'done' ? e.size : e.got), 0);
    for (const w of watched.filter((x) => !gone.has(x.e.itemId)).sort((a, b) => a.at - b.at)) {
      if (used <= device.limitGb * GB) break;
      gone.add(w.e.itemId);
      used -= w.e.size;
    }
  }
  for (const id of gone) await removeTitle(ctx.server, ctx.userId, id, reg);
  return gone.size;
}

/* One Smart Download pass: tidy, then fill Smart Download's space. Returns how many titles it added. */
export async function smartPass(ctx: Context, reg?: Registration | null): Promise<number> {
  await tidy(ctx, reg).catch(() => 0);
  const device = { ...DEVICE_DEFAULTS, ...(await getDeviceSettings()) };
  if (!device.smart) return 0;
  const list = await findCandidates(ctx, ctx.profile);
  const entries = await getEntries(ctx.userId);
  const p = smartPlan(list, entries, device.smartSpaceGb * GB, (it) => estimateBytes(it, device.quality));
  for (const id of p.remove) await removeTitle(ctx.server, ctx.userId, id, reg);
  for (const c of p.add) await addTitle(ctx, c.item, device.quality, { smart: true, reason: c.reason }).catch(() => undefined);
  await putMeta('smartRan', Date.now());
  return p.add.length;
}

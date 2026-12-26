import type { BaseItem } from '../api/types';
import { getSession } from '../api/client';
import { audioStore } from '../audio/engine';
import { meStore } from '../lib/app-state';
import { formatNumber, t } from '../lib/i18n';
import { createStore, useStore } from '../lib/store';
import {
  FULL, GB, MEDIA_CACHE, editEntry, getEntries, getMeta, idb, isFull, putMeta, putParts, type Entry, type Part, type Quality
} from './model';
import { abilities, downloadSupport, listenToWorker, swRegistration, workerTick } from './register';
import {
  abortBatch, activeBackground, addTitle, backgroundFetchSupported, batchEntries, ensurePlan, fillSaved, finishEntry, pump, removeTitle, smartPass, tidy,
  type BgFetch
} from './queue';
import { clearContext, currentContext, downloadDevice, writeContext } from './settings';
import { isOffline } from './mode';

/* Downloads as the page runs them. Chrome and Edge download in the background (queue.ts `pump`, one title at a time,
   going on with Seedy closed); other browsers, or with a speed limit, download from this tab, one file after another,
   straight into Cache Storage. Either way the page shows the progress, pauses while something plays, and runs Smart
   Download while Seedy is open. */

type Reg = Parameters<typeof pump>[0];

/* The signed-in profile's downloads, as saved. */
export const entriesStore = createStore<Entry[]>([]);
/* Bytes in and speed of what's downloading right now (bytes a second). */
export const liveStore = createStore<Record<string, { got: number; rate: number; waiting?: boolean }>>({});

let userId = '';
let started = false;
const unsubs: (() => void)[] = [];

export async function refreshEntries() {
  if (!userId) { entriesStore.set([]); return; }
  const list = await getEntries(userId).catch(() => [] as Entry[]);
  entriesStore.set(list.sort((a, b) => a.added - b.added));
  void watchBackground();
}

export function useDownloads() {
  return { entries: useStore(entriesStore), live: useStore(liveStore) };
}

export const entryOf = (entries: Entry[], itemId: string) => entries.find((e) => e.itemId === itemId);

async function registration(): Promise<Reg | null> {
  return (await swRegistration().catch(() => null)) as Reg | null;
}

/* ───────────── Starting and stopping ───────────── */

/* The app is ready for a profile. */
export function startEngine() {
  if (downloadSupport() !== 'ok') return;
  const s = getSession();
  if (!s) return;
  if (started && userId === s.userId) {
    // Back from offline mode: pick up where it stopped.
    void writeContext().then(() => { kick(); scheduleSmart(); });
    return;
  }
  stopEngine();
  started = true;
  userId = s.userId;
  listenToWorker();
  // A background download ended or Smart Download ran in the worker: start what's next (only a page can).
  unsubs.push(workerTick.subscribe(() => void refreshEntries().then(() => kick())));
  unsubs.push(meStore.subscribe(() => void writeContext()));
  unsubs.push(downloadDevice.subscribe(() => { void writeContext().then(kick); scheduleSmart(); }));
  unsubs.push(audioStore.subscribe(() => holdCheck()));
  const media = () => holdCheck();
  for (const ev of ['play', 'playing', 'pause', 'ended', 'emptied']) document.addEventListener(ev, media, true);
  unsubs.push(() => { for (const ev of ['play', 'playing', 'pause', 'ended', 'emptied']) document.removeEventListener(ev, media, true); });
  const online = () => kick();
  window.addEventListener('online', online);
  unsubs.push(() => window.removeEventListener('online', online));
  void (async () => {
    await writeContext();
    await refreshEntries();
    const ctx = currentContext();
    if (ctx) await tidy(ctx, await registration()).catch(() => 0);
    if (ctx) void fillSaved(ctx).catch(() => undefined);
    await refreshEntries();
    kick();
    scheduleSmart();
  })();
}

/* Signed out (or another profile): downloads stop; what's saved stays for when this profile comes back. */
export function stopEngine(signedOut = false) {
  unsubs.splice(0).forEach((u) => u());
  window.clearTimeout(smartTimer);
  running?.abort.abort();
  running = null;
  started = false;
  userId = '';
  entriesStore.set([]);
  liveStore.set({});
  if (signedOut) void clearContext();
}

/* ───────────── Adding, pausing, removing ───────────── */

/* Downloads [items] (movies or episodes) in [quality]. Returns how many were added. */
export async function downloadTitles(items: BaseItem[], quality: Quality): Promise<number> {
  const ctx = currentContext();
  if (!ctx) return 0;
  await writeContext();
  let n = 0;
  for (const it of items) {
    try {
      await addTitle(ctx, it, quality);
      n++;
    } catch { /* the rest still go */ }
  }
  if (downloadDevice.get().keepSafe) void navigator.storage?.persist?.().catch(() => false);
  await refreshEntries();
  kick();
  return n;
}

export async function pauseEntry(id: string) {
  const e = await editEntry(id, (x) => (x.state === 'done' ? x : { ...x, state: 'paused' }));
  if (running?.id === id) running.abort.abort();
  // The others it carried start again in a new one.
  if (e?.bg) await abortBatch(await registration(), e.bg);
  await refreshEntries();
  kick();
}

export async function resumeEntry(id: string) {
  await editEntry(id, (x) => (x.state === 'paused' || x.state === 'failed' ? { ...x, state: 'queued', tries: 0, error: undefined } : x));
  await refreshEntries();
  kick();
}

export async function pauseAll() {
  for (const e of entriesStore.get()) if (e.state === 'queued' || e.state === 'downloading') await editEntry(e.id, (x) => ({ ...x, state: 'paused' }));
  running?.abort.abort();
  const reg = await registration();
  const bg = reg ? await activeBackground(reg) : null;
  if (bg) await abortBatch(reg, bg);
  await refreshEntries();
}

export async function resumeAll() {
  for (const e of entriesStore.get()) if (e.state === 'paused') await editEntry(e.id, (x) => ({ ...x, state: 'queued', tries: 0 }));
  await refreshEntries();
  kick();
}

export async function removeDownload(itemId: string) {
  if (!userId) return;
  if (running?.itemId === itemId) running.abort.abort();
  await removeTitle(currentContext()?.server ?? '', userId, itemId, await registration());
  await refreshEntries();
  kick();
}

/* Settings · Downloads › Delete all downloads on this computer: every profile's. */
export async function deleteAllDownloads() {
  running?.abort.abort();
  const reg = await registration();
  for (const id of (await reg?.backgroundFetch?.getIds().catch(() => [] as string[])) ?? []) {
    if (id.startsWith('seedy:')) await (await reg?.backgroundFetch?.get(id).catch(() => undefined))?.abort().catch(() => false);
  }
  for (const name of ['entries', 'items', 'parts', 'progress'] as const) {
    for (const k of await idb.keysWithPrefix(name, '').catch(() => [] as IDBValidKey[])) await idb.del(name, k).catch(() => undefined);
  }
  for (const k of await idb.keysWithPrefix('meta', 'segments:').catch(() => [] as IDBValidKey[])) await idb.del('meta', k).catch(() => undefined);
  await caches.delete(MEDIA_CACHE).catch(() => false);
  await refreshEntries();
}

/* ───────────── Running the queue ───────────── */

let running: { id: string; itemId: string; abort: AbortController } | null = null;
let looping = false;
let holding = false;

/* Something plays in Seedy (a video, music, a book): downloads wait, so it never stutters. */
function somethingPlays(): boolean {
  if (audioStore.get().playing) return true;
  return Array.from(document.querySelectorAll('video, audio')).some((m) => !(m as HTMLMediaElement).paused && !(m as HTMLMediaElement).ended);
}

let holdTimer = 0;
function holdCheck() {
  window.clearTimeout(holdTimer);
  // Media events come in bursts (a seek pauses and plays); look once they settle.
  holdTimer = window.setTimeout(() => {
    const hold = downloadDevice.get().pauseWhilePlaying && somethingPlays();
    if (hold === holding) return;
    holding = hold;
    void putMeta('holdUntil', hold ? Date.now() + 6 * 3600_000 : 0).catch(() => undefined);
    if (hold) void holdDownloads();
    else kick();
  }, 800);
}

/* Playback started: the download in progress waits (it starts again where it stopped, the file in progress over). */
async function holdDownloads() {
  running?.abort.abort();
  const reg = await registration();
  const bg = reg ? await activeBackground(reg) : null;
  if (bg) await abortBatch(reg, bg);
}

/* Starts whatever should run now: the browser's background download, else this tab's. */
export function kick() {
  if (!started || !userId || holding || isOffline()) return;
  if (typeof navigator !== 'undefined' && navigator.onLine === false) return;
  void (async () => {
    const reg = await registration();
    const ctx = currentContext();
    if (!ctx) return;
    if (reg && backgroundFetchSupported(reg) && downloadDevice.get().speedLimit === 0) {
      const result = await pump(reg, ctx, { holdWhile: () => holding }).catch(() => 'unavailable' as const);
      await refreshEntries();
      if (result !== 'unavailable') return;
    }
    void runHere();
  })();
}

/* This tab downloads the queue, one title and one file at a time. */
async function runHere() {
  if (looping) return;
  looping = true;
  try {
    for (;;) {
      if (!started || holding || navigator.onLine === false || isOffline()) break;
      const next = (await getEntries(userId)).filter((e) => e.state === 'queued' || (e.state === 'downloading' && !e.bg)).sort((a, b) => a.added - b.added)[0];
      if (!next) break;
      const ok = await runEntry(next);
      await refreshEntries();
      if (!ok) break;
    }
  } finally {
    looping = false;
  }
}

/* Downloads one title; false when the queue should stop for now (paused, offline, held). */
async function runEntry(e: Entry): Promise<boolean> {
  const ctx = currentContext();
  if (!ctx) return false;
  const abort = new AbortController();
  running = { id: e.id, itemId: e.itemId, abort };
  try {
    await editEntry(e.id, (x) => ({ ...x, state: 'downloading', error: undefined }));
    await refreshEntries();
    const planned = await ensurePlan(ctx, e, abilities().background);
    const parts: Part[] = planned.parts;
    const cache = await caches.open(MEDIA_CACHE);
    let got = parts.reduce((n, p) => n + (p.done ? p.size ?? 0 : 0), 0);
    let lastPaint = 0;
    let rateFrom = { at: Date.now(), got };
    let rate = 0;
    const paint = (now: number, live: number) => {
      if (now - lastPaint < 250) return;
      lastPaint = now;
      if (now - rateFrom.at >= 2000) {
        rate = ((live - rateFrom.got) * 1000) / (now - rateFrom.at);
        rateFrom = { at: now, got: live };
      }
      liveStore.set({ ...liveStore.get(), [e.id]: { got: live, rate } });
    };
    for (const part of parts) {
      if (part.done) continue;
      const bytes = await fetchPart(part, cache, abort.signal, (n) => paint(Date.now(), got + n));
      part.done = true;
      part.size = bytes;
      got += bytes;
      await putParts(e.id, parts);
      await editEntry(e.id, (x) => ({ ...x, got, partsDone: parts.filter((p) => p.done).length, tries: 0 }));
    }
    await finishEntry(ctx, e.id);
    return true;
  } catch (err) {
    if (abort.signal.aborted) {
      // Paused, removed or held: it already says so.
      await editEntry(e.id, (x) => (x.state === 'downloading' ? { ...x, state: 'queued' } : x));
      return false;
    }
    if (navigator.onLine === false) {
      await editEntry(e.id, (x) => ({ ...x, state: 'queued' }));
      return false;
    }
    if (isFull(err)) {
      await editEntry(e.id, (x) => ({ ...x, state: 'failed', error: FULL }));
      return true;
    }
    const status = (err as { status?: number }).status;
    const msg = String((err as Error)?.message ?? err);
    await editEntry(e.id, (x) => {
      const tries = (x.tries ?? 0) + 1;
      // A plan the server no longer answers (a conversion it ended): worked out again next time.
      return { ...x, tries, state: tries >= 3 || status === 403 ? 'failed' : 'queued', error: msg, ...(status === 404 || status === 410 ? { layout: undefined } : {}) };
    });
    if (status === 404 || status === 410) await idb.del('parts', e.id).catch(() => undefined);
    await new Promise((r) => setTimeout(r, 3000));
    return true;
  } finally {
    running = null;
    const live = { ...liveStore.get() };
    delete live[e.id];
    liveStore.set(live);
  }
}

/* One file into Cache Storage, streamed (a 32 MB range of a file, a segment of a conversion, subtitles, art), under
   the speed limit. Returns its size. */
async function fetchPart(part: Part, cache: Cache, signal: AbortSignal, progress: (bytes: number) => void): Promise<number> {
  const headers: Record<string, string> = {};
  if (part.range) headers.Range = `bytes=${part.range[0]}-${part.range[1]}`;
  const res = await fetch(part.url, { headers, signal });
  if (!res.ok) throw Object.assign(new Error(`${res.status} ${res.statusText}`), { status: res.status });
  if (!res.body) throw new Error('empty');
  let bytes = 0;
  const limit = downloadDevice.get().speedLimit;
  let windowStart = performance.now();
  let windowBytes = 0;
  const meter = new TransformStream<Uint8Array, Uint8Array>({
    async transform(chunk, out) {
      bytes += chunk.byteLength;
      progress(bytes);
      if (limit > 0) {
        windowBytes += chunk.byteLength;
        const elapsed = (performance.now() - windowStart) / 1000;
        const ahead = windowBytes / limit - elapsed;
        if (ahead > 0) await new Promise((r) => setTimeout(r, ahead * 1000));
        if (elapsed > 4) { windowStart = performance.now(); windowBytes = 0; }
      }
      out.enqueue(chunk);
    }
  });
  const type = res.headers.get('content-type') ?? 'application/octet-stream';
  await cache.put(part.key, new Response(res.body.pipeThrough(meter, { signal }), { headers: { 'Content-Type': type } }));
  if (part.range && bytes !== part.range[1] - part.range[0] + 1) {
    await cache.delete(part.key);
    throw new Error('short');
  }
  return bytes;
}

/* ───────────── The browser's background download ───────────── */

let watched: { id: string; f: BgFetch; on: () => void } | null = null;

/* Follows the background download the browser is running, for the Downloads page. Its files come in queue order, so
   the bytes so far fill each title in turn; titles it hasn't reached yet show as waiting. */
async function watchBackground() {
  const bg = entriesStore.get().find((x) => x.bg && x.state === 'downloading')?.bg;
  if (watched && watched.id === bg) return;
  if (watched) { watched.f.removeEventListener('progress', watched.on); watched = null; }
  if (!bg) return;
  const reg = await registration();
  const f = await reg?.backgroundFetch?.get(bg).catch(() => undefined);
  if (!f) return;
  const batch = await batchEntries(bg);
  let rateFrom = { at: Date.now(), got: f.downloaded };
  let rate = 0;
  const on = () => {
    const now = Date.now();
    if (now - rateFrom.at >= 2000) {
      rate = ((f.downloaded - rateFrom.got) * 1000) / (now - rateFrom.at);
      rateFrom = { at: now, got: f.downloaded };
    }
    const live = { ...liveStore.get() };
    let rest = f.downloaded;
    // Set once a title still has bytes to come: the ones after it wait.
    let reached = false;
    batch.forEach((e, i) => {
      const need = Math.max(0, e.size - e.got);
      const last = i === batch.length - 1;
      const take = last ? rest : Math.min(rest, need);
      const waiting = reached;
      const current = !waiting && (take < need || last);
      live[e.id] = { got: e.got + take, rate: current ? rate : 0, waiting };
      if (current) reached = true;
      rest -= take;
    });
    liveStore.set(live);
  };
  f.addEventListener('progress', on);
  watched = { id: bg, f, on };
  on();
}

/* ───────────── Smart Download while Seedy is open ───────────── */

const SMART_EVERY = 6 * 3600_000;
let smartTimer = 0;

function scheduleSmart() {
  window.clearTimeout(smartTimer);
  if (!started || !downloadDevice.get().smart) {
    void periodic(false);
    return;
  }
  void periodic(true);
  void (async () => {
    const ran = (await getMeta<number>('smartRan').catch(() => 0)) ?? 0;
    const wait = Math.max(5000, ran + SMART_EVERY - Date.now());
    smartTimer = window.setTimeout(() => void runSmart(), wait);
  })();
}

/* One Smart Download pass now (the switch turned on, or its time came). Returns how many titles it added. */
export async function runSmart(): Promise<number> {
  const ctx = currentContext();
  if (!ctx || !downloadDevice.get().smart || navigator.onLine === false || isOffline()) return 0;
  await writeContext();
  const reg = await registration();
  const bg = reg && backgroundFetchSupported(reg) && downloadDevice.get().speedLimit === 0;
  const n = await smartPass(ctx, bg ? reg : null).catch(() => 0);
  await refreshEntries();
  kick();
  window.clearTimeout(smartTimer);
  smartTimer = window.setTimeout(() => void runSmart(), SMART_EVERY);
  return n;
}

/* The installed app lets the browser run Smart Download with Seedy closed (periodic background sync). */
async function periodic(on: boolean) {
  const reg = (await registration()) as (Reg & { periodicSync?: { register(tag: string, o: { minInterval: number }): Promise<void>; unregister(tag: string): Promise<void> } }) | null;
  if (!reg?.periodicSync) return;
  if (on) await reg.periodicSync.register('seedy-smart', { minInterval: 12 * 3600_000 }).catch(() => undefined);
  else await reg.periodicSync.unregister('seedy-smart').catch(() => undefined);
}

/* ───────────── Sizes ───────────── */

/* What's saved for the profile, and what Smart Download picked. */
export function totals(entries: Entry[]) {
  const done = entries.filter((e) => e.state === 'done');
  const smart = done.filter((e) => e.smart);
  return {
    titles: done.length,
    bytes: done.reduce((n, e) => n + e.size, 0),
    smartTitles: smart.length,
    smartBytes: entries.filter((e) => e.smart).reduce((n, e) => n + (e.state === 'done' ? e.size : e.got), 0)
  };
}

/* "12.7 GB", "850 MB". */
export function sizeText(bytes: number): string {
  const fmt = (n: number, digits: number) => formatNumber(n, { minimumFractionDigits: digits, maximumFractionDigits: digits });
  if (bytes >= GB) return t('{n} GB', { n: fmt(bytes / GB, bytes >= 100 * GB ? 0 : 1) });
  return t('{n} MB', { n: fmt(Math.max(1, bytes / 1_000_000), 0) });
}

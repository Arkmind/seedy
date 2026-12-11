/* Fonts packed into the video file (MKV attachments) for styled ASS/SSA subtitles: fansub releases bring the fonts
   their signs, openings and endings are set in, and most viewers don't have them installed.

   A script names a font the way libass looks it up: by family, full or PostScript name, in any language the font
   lists. Each name the script uses gets its own family in the page holding every packed face that answers to it,
   so the browser picks among them by weight and style (and a file's "Arial" never replaces the app's). */

import { withApiKey } from '../api/client';
import type { BaseItem, MediaAttachment, MediaSource } from '../api/types';
import { isFontAttachment } from '../offline/model';
import { savedFontUrl } from '../offline/playback';
import type { AssTrack } from './ass';

export interface FontFile {
  /* Lower-cased family, full and PostScript names. */
  names: Set<string>;
  weight: number;
  italic: boolean;
  /* CSS font size per ASS font size: libass sizes a font by its Windows ascent + descent, not its em. */
  scale: number;
  data: ArrayBuffer;
}

/* A packed font the script asks for: its page family and size factor. */
export interface AssFont { family: string; scale: number }
export type AssFonts = Map<string, AssFont>;

/* How a script's font name is looked up ("@" asks for vertical text, which isn't drawn here). */
export const fontKey = (name: string) => name.trim().replace(/^@/, '').toLowerCase();

/* Every font name the script uses, in styles and \fn tags. */
export function trackFontNames(track: AssTrack): Set<string> {
  const names = new Set<string>();
  for (const s of track.styles.values()) names.add(fontKey(s.font));
  for (const ev of track.events) {
    for (const block of ev.text.matchAll(/\{([^}]*)\}/g)) {
      for (const m of block[1].matchAll(/\\fn([^\\]*)/g)) names.add(fontKey(m[1]));
    }
  }
  names.delete('');
  return names;
}

/* ── OpenType / TrueType files ── */

const tag = (v: DataView, o: number) => String.fromCharCode(v.getUint8(o), v.getUint8(o + 1), v.getUint8(o + 2), v.getUint8(o + 3));

function tables(v: DataView, at: number): Map<string, { offset: number; length: number }> {
  const n = v.getUint16(at + 4);
  const out = new Map<string, { offset: number; length: number }>();
  for (let i = 0; i < n; i++) {
    const r = at + 12 + i * 16;
    out.set(tag(v, r), { offset: v.getUint32(r + 8), length: v.getUint32(r + 12) });
  }
  return out;
}

const utf16 = new TextDecoder('utf-16be');
const macRoman = new TextDecoder('macintosh');

/* Family (1), full (4) and PostScript (6) names, as libass reads them. */
function names(v: DataView, t: { offset: number; length: number }): Set<string> {
  const out = new Set<string>();
  const count = v.getUint16(t.offset + 2);
  const strings = t.offset + v.getUint16(t.offset + 4);
  for (let i = 0; i < count; i++) {
    const r = t.offset + 6 + i * 12;
    const platform = v.getUint16(r);
    const encoding = v.getUint16(r + 2);
    const id = v.getUint16(r + 6);
    if (id !== 1 && id !== 4 && id !== 6) continue;
    const bytes = new Uint8Array(v.buffer, v.byteOffset + strings + v.getUint16(r + 10), v.getUint16(r + 8));
    let s: string | null = null;
    if (platform === 0 || (platform === 3 && (encoding === 0 || encoding === 1 || encoding === 10))) s = utf16.decode(bytes);
    else if (platform === 1 && encoding === 0) s = macRoman.decode(bytes);
    const key = s && fontKey(s.replace(/\0/g, ''));
    if (key) out.add(key);
  }
  return out;
}

function face(v: DataView, at: number): Omit<FontFile, 'data'> | null {
  const t = tables(v, at);
  const name = t.get('name');
  if (!name) return null;
  const found = names(v, name);
  if (!found.size) return null;
  let weight = 400;
  let italic = false;
  let scale = 1 / 1.12;
  const head = t.get('head');
  const os2 = t.get('OS/2');
  if (head) {
    const style = v.getUint16(head.offset + 44);
    if (style & 1) weight = 700;
    italic = (style & 2) !== 0;
  }
  if (os2 && os2.length >= 78) {
    const w = v.getUint16(os2.offset + 4);
    // A few old fonts give weights 1–9.
    if (w > 0) weight = Math.min(1000, w < 10 ? w * 100 : w);
    const sel = v.getUint16(os2.offset + 62);
    italic = (sel & 1) !== 0 || (sel & 0x200) !== 0;
    const em = head ? v.getUint16(head.offset + 18) : 0;
    const height = v.getUint16(os2.offset + 74) + v.getUint16(os2.offset + 76);
    if (em && height) scale = em / height;
  }
  return { names: found, weight, italic, scale };
}

/* One font of a collection as a file of its own (the page can't pick a font out of a .ttc). */
function standalone(v: DataView, at: number): ArrayBuffer {
  const n = v.getUint16(at + 4);
  const dir = 12 + n * 16;
  const list = Array.from({ length: n }, (_, i) => ({ offset: v.getUint32(at + 12 + i * 16 + 8), length: v.getUint32(at + 12 + i * 16 + 12) }));
  const out = new Uint8Array(list.reduce((s, x) => s + ((x.length + 3) & ~3), dir));
  const src = new Uint8Array(v.buffer, v.byteOffset, v.byteLength);
  const ov = new DataView(out.buffer);
  out.set(src.subarray(at, at + dir));
  let pos = dir;
  list.forEach((x, i) => {
    out.set(src.subarray(x.offset, x.offset + x.length), pos);
    ov.setUint32(12 + i * 16 + 8, pos);
    pos += (x.length + 3) & ~3;
  });
  return out.buffer;
}

/* The fonts in a .ttf, .otf or collection; nothing for anything else or a damaged file. */
export function readFonts(buf: ArrayBuffer): FontFile[] {
  try {
    const v = new DataView(buf);
    if (v.byteLength < 12) return [];
    const sig = tag(v, 0);
    if (sig === 'ttcf') {
      const out: FontFile[] = [];
      for (let i = 0, n = Math.min(v.getUint32(8), 64); i < n; i++) {
        const at = v.getUint32(12 + i * 4);
        const f = face(v, at);
        if (f) out.push({ ...f, data: standalone(v, at) });
      }
      return out;
    }
    if (sig !== '\0\x01\0\0' && sig !== 'OTTO' && sig !== 'true') return [];
    const f = face(v, 0);
    return f ? [{ ...f, data: buf }] : [];
  } catch {
    return [];
  }
}

/* ── Loading ── */

/* A saved title's fonts come from this browser (offline too). */
const attachmentUrl = (item: BaseItem, source: MediaSource, a: MediaAttachment) =>
  savedFontUrl(item.Id, a.Index) ??
  (a.DeliveryUrl && /^https?:/i.test(a.DeliveryUrl) ? a.DeliveryUrl : withApiKey(a.DeliveryUrl || `/Videos/${item.Id}/${source.Id}/Attachments/${a.Index}`));

async function download(urls: string[], signal: AbortSignal): Promise<ArrayBuffer[]> {
  const out: ArrayBuffer[] = [];
  let next = 0;
  // Two at a time and at low priority: the video comes first.
  const worker = async () => {
    while (next < urls.length && !signal.aborted) {
      const url = urls[next++];
      try {
        const res = await fetch(url, { signal, priority: 'low' } as RequestInit);
        if (res.ok) out.push(await res.arrayBuffer());
      } catch { /* a font that won't load is left out */ }
    }
  };
  await Promise.all([worker(), worker()]);
  return out;
}

/* The video file's fonts stay loaded while it plays, so switching subtitle tracks reuses them. */
interface Loaded {
  key: string;
  ctrl: AbortController;
  /* The files as downloaded (libass reads them itself). */
  raw: Promise<ArrayBuffer[]>;
  files: Promise<FontFile[]>;
  registered: Map<string, AssFont | null>;
  faces: FontFace[];
}
let current: Loaded | null = null;
let serial = 0;

/* Drops the loaded fonts (leaving the player, or another video). */
export function releaseAssFonts() {
  if (!current) return;
  current.ctrl.abort();
  for (const f of current.faces) document.fonts.delete(f);
  current = null;
}

/* This video's fonts, downloading them the first time; null when it brings none. */
function packed(item: BaseItem, source: MediaSource): Loaded | null {
  const attachments = (source.MediaAttachments ?? []).filter(isFontAttachment);
  if (!attachments.length) return null;
  const key = `${item.Id}:${source.Id}`;
  if (current?.key !== key) {
    releaseAssFonts();
    const ctrl = new AbortController();
    const raw = download(attachments.map((a) => attachmentUrl(item, source, a)), ctrl.signal);
    current = { key, ctrl, raw, files: raw.then((bufs) => bufs.flatMap(readFonts)), registered: new Map(), faces: [] };
  }
  return current;
}

/* The font files packed in the video, for libass; none when it brings none. */
export function packedFontFiles(item: BaseItem, source: MediaSource): Promise<ArrayBuffer[]> {
  return packed(item, source)?.raw ?? Promise.resolve([]);
}

/* The packed fonts the track names, ready to draw with; empty when the file brings none. */
export async function loadAssFonts(track: AssTrack, item: BaseItem, source: MediaSource): Promise<AssFonts> {
  const out: AssFonts = new Map();
  if (typeof FontFace === 'undefined') return out;
  const mine = packed(item, source);
  if (!mine) return out;
  const files = await mine.files;
  if (current !== mine) return out;
  const pending: Promise<unknown>[] = [];
  for (const name of trackFontNames(track)) {
    let font = mine.registered.get(name);
    if (font === undefined) {
      const matches = files.filter((f) => f.names.has(name));
      font = null;
      if (matches.length) {
        const family = `seedy-ass-${++serial}`;
        for (const f of matches) {
          const ff = new FontFace(family, f.data, { weight: String(f.weight), style: f.italic ? 'italic' : 'normal' });
          document.fonts.add(ff);
          mine.faces.push(ff);
          pending.push(ff.loaded.catch(() => undefined));
        }
        // Sized like the regular face, or the closest to it.
        const base = matches.reduce((a, b) => (Math.abs(b.weight - 400) + (b.italic ? 1000 : 0) < Math.abs(a.weight - 400) + (a.italic ? 1000 : 0) ? b : a));
        font = { family, scale: base.scale };
      }
      mine.registered.set(name, font);
    }
    if (font) out.set(name, font);
  }
  await Promise.all(pending);
  return out;
}

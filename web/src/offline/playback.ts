import { SERVER_URL, getSession } from '../api/client';
import type { BaseItem, MediaStream } from '../api/types';
import type { ActiveStream, StreamOptions, SubtitleFormat } from '../player/playback';
import { downloadSupport } from './register';
import { getEntry, playlistKey, entryBase, fontPartKey, type SavedSub } from './model';
import { isOffline } from './mode';

/* A saved title plays from this browser (the service worker answers its addresses), online as well: it spares the
   connection and the server. Online, when the browser can't play the saved copy, the player goes back to the server. */

const savedSubs = new Map<string, SavedSub[]>();
const savedFonts = new Map<string, number[]>();

export async function localStream(item: BaseItem, opts: StreamOptions): Promise<ActiveStream | null> {
  if (downloadSupport() !== 'ok' || item.Type === 'TvChannel' || item.MediaType === 'Audio') return null;
  const s = getSession();
  if (!s) return null;
  // Without the worker (a hard reload), the saved addresses lead nowhere.
  if (!navigator.serviceWorker?.controller && !isOffline()) return null;
  const entry = await getEntry(s.userId, item.Id).catch(() => undefined);
  if (!entry || entry.state !== 'done' || !entry.layout) return null;
  if (!isOffline() && (opts.forceTranscode || opts.convertVideo || opts.convertAudio)) return null;
  const source = item.MediaSources?.find((m) => m.Id === opts.mediaSourceId) ?? item.MediaSources?.[0];
  if (!source) return null;
  savedSubs.set(item.Id, entry.subs);
  savedFonts.set(item.Id, entry.fonts ?? []);
  const hls = entry.layout.type === 'hls';
  return {
    playSessionId: 'offline-' + Math.random().toString(36).slice(2),
    source,
    method: 'DirectPlay',
    kind: 'Downloaded',
    url: hls ? playlistKey(SERVER_URL, s.userId, item.Id) : entryBase(SERVER_URL, s.userId, item.Id) + 'file',
    isHls: hls,
    timeOffset: 0,
    audioIndex: hls ? undefined : opts.audioIndex ?? source.DefaultAudioStreamIndex,
    subtitleIndex: opts.subtitleIndex,
    burnIn: false,
    maxBitrate: opts.maxBitrate,
    engine: 'native',
    label: entry.picture
  };
}

/* The saved copy of a subtitle, when the title is saved here with it. */
export function savedSubtitleUrl(itemId: string, s: MediaStream, format: SubtitleFormat): string | null {
  const sub = savedSubs.get(itemId)?.find((x) => x.index === s.Index);
  if (!sub || (format === 'pgs') || (format === 'ass') !== (sub.format === 'ass')) return null;
  return sub.key;
}

/* The saved copy of a font packed in the video (styled subtitles), when the title is saved here with it. */
export function savedFontUrl(itemId: string, index: number): string | null {
  const s = getSession();
  if (!s || !savedFonts.get(itemId)?.includes(index)) return null;
  return fontPartKey(SERVER_URL, s.userId, itemId, index);
}

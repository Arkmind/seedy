import type { BaseItem, MediaSource } from '../api/types';
import {
  artKey, chunkKey, entryBase, fileKey, fontPartKey, isFontAttachment, pictureLabel, playlistKey, type Context, type Layout, type Part, type Quality, type SavedSub
} from './model';

/* What a download fetches, worked out with the server: the file as it is (Original that this browser plays), else
   the server's conversion as HLS, plus text subtitles and art. Runs in the page and in the service worker. */

/* ───────────── The server, without the window ───────────── */

export function authHeader(ctx: Context): string {
  return 'MediaBrowser ' + [
    `Client="Seedy"`, `Device="${encodeURIComponent(ctx.deviceName)}"`, `DeviceId="${encodeURIComponent(ctx.deviceId)}"`,
    `Version="${ctx.version}"`, `Token="${ctx.token}"`
  ].join(', ');
}

export async function api<T>(ctx: Context, method: string, path: string, opts: { query?: Record<string, string | number | boolean | undefined>; body?: unknown } = {}): Promise<T> {
  const q = new URLSearchParams();
  for (const [k, v] of Object.entries(opts.query ?? {})) if (v !== undefined && v !== '') q.set(k, String(v));
  const res = await fetch(ctx.server + path + (q.toString() ? '?' + q : ''), {
    method,
    headers: {
      Authorization: authHeader(ctx), Accept: 'application/json', 'X-Seedy-Language': ctx.lang,
      ...(opts.body !== undefined ? { 'Content-Type': 'application/json' } : {})
    },
    body: opts.body === undefined ? undefined : JSON.stringify(opts.body)
  });
  if (!res.ok) throw Object.assign(new Error(`${res.status} ${res.statusText}`), { status: res.status });
  if (res.status === 204) return undefined as T;
  const type = res.headers.get('content-type') ?? '';
  return (type.includes('json') ? await res.json() : await res.text()) as T;
}

/* Jellyfin writes conversion paths in lower case (the dev proxy minds). */
const fixPath = (p: string) => p.replace(/^\/videos\//, '/Videos/').replace(/^\/audio\//, '/Audio/');

export function withKey(ctx: Context, url: string): string {
  const abs = /^https?:/i.test(url) ? url : ctx.server + fixPath(url);
  if (/[?&](ApiKey|api_key)=/i.test(abs)) return abs;
  return abs + (abs.includes('?') ? '&' : '?') + 'ApiKey=' + encodeURIComponent(ctx.token);
}

/* ───────────── Quality ───────────── */

/* Bitrate and picture cap per quality. High is about 1.4 GB an hour. */
export const QUALITY_CAPS: Record<Quality, { bitrate: number; height?: number }> = {
  saver: { bitrate: 1_500_000, height: 720 },
  high: { bitrate: 3_200_000, height: 1080 },
  original: { bitrate: 120_000_000 }
};

/* About how many bytes a title takes in [quality] (for the dialog's sizes and Smart Download's space). */
export function estimateBytes(item: BaseItem, quality: Quality): number {
  const seconds = (item.RunTimeTicks ?? 0) / 10_000_000;
  const source = item.MediaSources?.[0];
  if (quality === 'original') return source?.Size ?? Math.round(((source?.Bitrate ?? 8_000_000) * seconds) / 8);
  const cap = QUALITY_CAPS[quality].bitrate;
  const bitrate = source?.Bitrate ? Math.min(source.Bitrate, cap) : cap;
  return Math.round((bitrate * seconds) / 8);
}

/* ───────────── The plan ───────────── */

export interface Plan {
  parts: Part[];
  layout: Layout;
  subs: SavedSub[];
  /* The packed fonts saved for styled subtitles (attachment indexes). */
  fonts: number[];
  size: number;
  /* The conversion's playlist, pointing at the saved segments (HLS only). */
  playlist?: string;
  picture?: string;
  converted: boolean;
  playSessionId?: string;
  /* The title with the media source the server answered with (streams, size). */
  item: BaseItem;
  segments?: unknown;
}

const TEXT_SUBS = /^(srt|subrip|vtt|webvtt|ass|ssa|mov_text|tx3g|text|smi|sami|ttml|microdvd|mpl2|subviewer|jacosub)$/i;
const CHUNK = 32 * 1024 * 1024;

interface PlaybackInfo { MediaSources?: MediaSource[]; PlaySessionId: string; ErrorCode?: string }

/* [whole]: one request for a file (a background fetch can't ask for ranges). [art]: image addresses to keep. */
export async function buildPlan(ctx: Context, item: BaseItem, quality: Quality, opts: { whole?: boolean; art?: string[] } = {}): Promise<Plan> {
  const cap = QUALITY_CAPS[quality];
  const msId = item.MediaSources?.[0]?.Id ?? item.Id;
  const info = await api<PlaybackInfo>(ctx, 'POST', `/Items/${item.Id}/PlaybackInfo`, {
    query: { userId: ctx.userId },
    body: {
      DeviceProfile: ctx.deviceProfile,
      MaxStreamingBitrate: cap.bitrate,
      StartTimeTicks: 0,
      MediaSourceId: msId,
      SubtitleStreamIndex: -1,
      EnableDirectPlay: quality === 'original',
      EnableDirectStream: true,
      EnableTranscoding: true,
      AllowVideoStreamCopy: true,
      AllowAudioStreamCopy: true,
      AutoOpenLiveStream: false
    }
  });
  if (info.ErrorCode) throw new Error(info.ErrorCode);
  const source = info.MediaSources?.find((s) => s.Id === msId) ?? info.MediaSources?.[0];
  if (!source) throw new Error('NoCompatibleStream');
  // Asked for without a subtitle (none drawn into a conversion), the server then says the copy has no default one: the
  // title's own default (the file's, or the profile's subtitle language) is kept for the saved copy.
  const own = item.MediaSources?.find((s) => s.Id === source.Id);
  const kept: MediaSource = own ? { ...source, DefaultSubtitleStreamIndex: own.DefaultSubtitleStreamIndex ?? source.DefaultSubtitleStreamIndex } : source;
  const full: BaseItem = { ...item, MediaSources: [kept, ...(item.MediaSources ?? []).filter((s) => s.Id !== source.Id)] };
  const base = entryBase(ctx.server, ctx.userId, item.Id);
  const seconds = (item.RunTimeTicks ?? source.RunTimeTicks ?? 0) / 10_000_000;

  let parts: Part[] = [];
  let layout: Layout;
  let playlist: string | undefined;
  let size = 0;
  const converted = !(quality === 'original' && source.SupportsDirectPlay);

  if (!converted) {
    const container = (source.Container ?? 'mp4').split(',')[0];
    const q = new URLSearchParams({ static: 'true', mediaSourceId: source.Id, deviceId: ctx.deviceId, PlaySessionId: info.PlaySessionId, ApiKey: ctx.token });
    if (source.ETag) q.set('Tag', source.ETag);
    const url = `${ctx.server}/Videos/${item.Id}/stream.${container}?${q}`;
    size = source.Size ?? 0;
    const mime = container === 'webm' ? 'video/webm' : container === 'mkv' ? 'video/x-matroska' : container === 'mov' ? 'video/quicktime' : 'video/mp4';
    if (size > CHUNK && !opts.whole) {
      for (let start = 0; start < size; start += CHUNK) {
        const end = Math.min(size, start + CHUNK) - 1;
        parts.push({ url, key: chunkKey(ctx.server, ctx.userId, item.Id, start), range: [start, end], size: end - start + 1 });
      }
      layout = { type: 'file', size, mime, chunk: CHUNK };
    } else {
      parts.push({ url, key: fileKey(ctx.server, ctx.userId, item.Id), size: size || undefined });
      layout = { type: 'file', size, mime };
    }
  } else {
    if (!source.TranscodingUrl) throw new Error('NoCompatibleStream');
    let master = withKey(ctx, source.TranscodingUrl);
    if (cap.height) master += `&MaxHeight=${cap.height}`;
    const hls = await mediaPlaylist(master);
    playlist = hls.local;
    parts = hls.segments.map((s) => ({ url: withKey(ctx, s.url), key: base + 'hls/' + s.local }));
    const params = new URL(master).searchParams;
    const bitrate = (Number(params.get('VideoBitrate')) || 0) + (Number(params.get('AudioBitrate')) || 0) || cap.bitrate;
    size = Math.round((Math.min(bitrate, cap.bitrate * 1.15) * seconds) / 8);
    layout = { type: 'hls' };
  }

  // Text subtitles, as the player reads them (ASS styled, the rest as WebVTT).
  const subs: SavedSub[] = [];
  for (const s of source.MediaStreams ?? []) {
    if (s.Type !== 'Subtitle' || !TEXT_SUBS.test(s.Codec ?? '')) continue;
    const format = /^(ass|ssa)$/i.test(s.Codec ?? '') ? 'ass' : 'vtt';
    const ext = format === 'ass' ? ((s.Codec ?? '').toLowerCase() === 'ssa' ? 'ssa' : 'ass') : 'vtt';
    const key = `${base}subs/${s.Index}.${ext}`;
    subs.push({ index: s.Index, format, key, lang: s.Language, title: s.DisplayTitle ?? s.Title, isDefault: s.IsDefault, forced: s.IsForced });
    parts.push({ url: withKey(ctx, `/Videos/${item.Id}/${source.Id}/Subtitles/${s.Index}/0/Stream.${ext}`), key });
  }
  // The fonts packed in the video, which styled subtitles are drawn with (libass and Seedy's own renderer).
  const fonts: number[] = [];
  if (subs.some((s) => s.format === 'ass')) {
    for (const a of source.MediaAttachments ?? []) {
      if (!isFontAttachment(a)) continue;
      fonts.push(a.Index);
      parts.push({ url: withKey(ctx, `/Videos/${item.Id}/${source.Id}/Attachments/${a.Index}`), key: fontPartKey(ctx.server, ctx.userId, item.Id, a.Index) });
    }
  }
  for (const url of new Set(opts.art ?? [])) parts.push({ url, key: artKey(url) });

  const segments = await api<{ Items?: unknown[] }>(ctx, 'GET', `/MediaSegments/${item.Id}`).then((r) => r?.Items, () => undefined);
  return {
    parts, layout, subs, fonts, size, playlist, converted, item: full, segments,
    picture: pictureLabel(full, quality, converted),
    playSessionId: converted ? info.PlaySessionId : undefined
  };
}

/* The conversion's media playlist, and the same playlist pointing at saved segments ("seg/0.mp4"…). */
async function mediaPlaylist(masterUrl: string): Promise<{ local: string; segments: { url: string; local: string }[] }> {
  let url = masterUrl;
  let text = await fetchText(url);
  if (!/#EXTINF/.test(text)) {
    const lines = text.split(/\r?\n/);
    const i = lines.findIndex((l) => l.startsWith('#EXT-X-STREAM-INF'));
    const variant = i >= 0 ? lines.slice(i + 1).find((l) => l.trim() && !l.startsWith('#')) : undefined;
    if (!variant) throw new Error('NoCompatibleStream');
    url = new URL(variant.trim(), url).href;
    text = await fetchText(url);
  }
  const segments: { url: string; local: string }[] = [];
  const ext = (u: string) => /\.(ts|mp4|m4s|aac|vtt)(\?|$)/i.exec(u)?.[1]?.toLowerCase() ?? 'ts';
  const out: string[] = [];
  for (const line of text.split(/\r?\n/)) {
    if (line.startsWith('#EXT-X-MAP:')) {
      const m = /URI="([^"]+)"/.exec(line);
      if (m) {
        const abs = new URL(m[1], url).href;
        const local = `seg/init.${ext(abs)}`;
        segments.push({ url: abs, local });
        out.push(line.replace(m[0], `URI="${local}"`));
        continue;
      }
    }
    if (line.trim() && !line.startsWith('#')) {
      const abs = new URL(line.trim(), url).href;
      const local = `seg/${segments.length}.${ext(abs)}`;
      segments.push({ url: abs, local });
      out.push(local);
      continue;
    }
    out.push(line);
  }
  if (!out.some((l) => l.startsWith('#EXT-X-ENDLIST'))) out.push('#EXT-X-ENDLIST');
  return { local: out.join('\n'), segments };
}

async function fetchText(url: string): Promise<string> {
  const res = await fetch(url);
  if (!res.ok) throw Object.assign(new Error(`${res.status} ${res.statusText}`), { status: res.status });
  return res.text();
}

/* Saves the conversion's playlist where the player will ask for it. */
export async function savePlaylist(ctx: Pick<Context, 'server' | 'userId'>, itemId: string, text: string) {
  const cache = await caches.open('seedy-offline');
  await cache.put(playlistKey(ctx.server, ctx.userId, itemId), new Response(text, { headers: { 'Content-Type': 'application/vnd.apple.mpegurl' } }));
}

/* Ends the server's conversion once every segment is in. */
export function stopConversion(ctx: Context, playSessionId: string) {
  return api(ctx, 'DELETE', '/Videos/ActiveEncodings', { query: { deviceId: ctx.deviceId, playSessionId } }).catch(() => undefined);
}

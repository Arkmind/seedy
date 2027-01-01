import Hls, { type ErrorData, type Fragment } from 'hls.js';
import { SERVER_URL, deviceId, serverAway, sessionToken, withApiKey } from '../api/client';
import {
  getPlaybackInfo, pingPlayback, reportPlaybackProgress, reportPlaybackStart, reportPlaybackStopped, type PlaybackInfoRequest, type PlaybackReport
} from '../api/jellyfin';
import type { BaseItem, MediaSource, MediaStream } from '../api/types';
import { secondsToTicks, ticksToSeconds } from '../lib/format';
import { t } from '../lib/i18n';
import { AutoQuality, knownCap, rememberCap, widthFor } from './auto-quality';
import { browserSupport, buildDeviceProfile, convertingProfile, mediaSourceApi, PROFILE_DEFAULTS, type ProfileOptions } from './device-profile';
import { closeLiveStream, liveDeviceProfile, stopEncoding, trackClose } from './live-profile';
import { recordDecoder } from '../api/seedy';
import { localStream, savedSubtitleUrl } from '../offline/playback';
import { MediaBridge } from './media';
import { BITRATES } from './settings';
import type { SoftMedia } from './soft-media';
import type { PreparedRemux, RemuxMedia } from './remux-media';
import { remuxAvailable, remuxDeviceProfile, remuxFits, remuxFixes } from './remux-profile';
import { softAvailable, softDecodes, softDeviceProfile, softExt, softFits, softFixes, transcodeReasons, type SoftMode } from './soft-profile';

/* PlaybackInfo → stream URL → <video>/<audio> (+ hls.js), and the Sessions/Playing reports around it. */

export type PlayMethod = 'DirectPlay' | 'DirectStream' | 'Transcode';

export const QUALITY_OPTIONS = [
  { id: 'auto', label: 'Auto', bitrate: 120_000_000 },
  { id: '4k', label: '4K · 80 Mbps', bitrate: 80_000_000 },
  { id: '1080p', label: '1080p · 20 Mbps', bitrate: 20_000_000 },
  { id: '720p', label: '720p · 8 Mbps', bitrate: 8_000_000 },
  { id: '480p', label: '480p · 3 Mbps', bitrate: 3_000_000 }
] as const;
export type QualityId = (typeof QUALITY_OPTIONS)[number]['id'];
export const qualityBitrate = (id: QualityId) => QUALITY_OPTIONS.find((q) => q.id === id)?.bitrate ?? QUALITY_OPTIONS[0].bitrate;

export const SPEEDS = [0.5, 0.75, 1, 1.25, 1.5, 1.75, 2];

export interface StreamOptions {
  mediaSourceId?: string;
  audioIndex?: number;
  /* -1 = off. */
  subtitleIndex: number;
  maxBitrate: number;
  /* "Auto": below maxBitrate, what the connection carries (auto-quality.ts). */
  auto?: boolean;
  startSeconds: number;
  forceTranscode?: boolean;
  /* The server converts the picture to H.264 instead of copying it: this browser failed to decode it. */
  convertVideo?: boolean;
  /* The server converts the sound to stereo AAC instead of copying it: this browser failed to play it. */
  convertAudio?: boolean;
  /* This device's settings that shape the device profile. */
  profile?: ProfileOptions;
  /* Have the server burn the chosen subtitle into the picture (styled subtitles under "Styled and picture"). */
  burnSubtitle?: boolean;
  /* "Always burn in while converting". */
  burnWhenConverting?: boolean;
  /* When the experimental player may decode here instead of the server converting. */
  soft?: SoftMode;
  /* Repackage here (Lumen) a file the server would only repackage or convert the sound of. */
  remux?: boolean;
}

export interface ActiveStream {
  playSessionId: string;
  source: MediaSource;
  method: PlayMethod;
  /* What the status pill says: a remux through HLS is still "Direct stream"; a title saved in this browser plays as
     "Downloaded". */
  kind: 'Direct play' | 'Direct stream' | 'Transcoding' | 'Downloaded';
  /* The saved picture ("1080p"), for a downloaded title. */
  label?: string;
  url: string;
  isHls: boolean;
  /* Progressive transcodes start their timeline at the requested position. */
  timeOffset: number;
  audioIndex?: number;
  subtitleIndex: number;
  burnIn: boolean;
  maxBitrate: number;
  /* What "Auto" came down to for this connection, when the server converts to it. */
  lowered?: number;
  /* The <video> element as it is, the experimental player (soft-media.ts), or the <video> element fed by Lumen
     (remux-media.ts). */
  engine: 'native' | 'soft' | 'remux';
  /* The container as the experimental player names it. */
  ext?: string;
  /* Lumen's opened probe, until the stream is attached. */
  remux?: PreparedRemux | null;
}

export class PlaybackError extends Error {
  constructor(public code: string, message?: string) {
    super(message ?? code);
  }
}

export function errorCopy(code: string): { title: string; text: string } {
  switch (code) {
    case 'NotAllowed':
      return { title: t('Not allowed on this profile'), text: t("Your profile isn't allowed to play this title. Ask the server's admin if that's unexpected.") };
    case 'NoCompatibleStream':
      return { title: t("Can't play this here"), text: t("This browser can't play the file and the server couldn't convert it.") };
    case 'RateLimitExceeded':
      return { title: t('Server is busy'), text: t('Too many streams are playing on this server right now. Try again in a moment.') };
    case 'network':
      return { title: t("Can't reach the server"), text: t('The stream stopped loading. Check your connection and try again.') };
    case 'media':
      return { title: t('Playback stopped'), text: t("The video couldn't be decoded in this browser.") };
    default:
      return { title: t("Couldn't start playback"), text: code };
  }
}

/* The part of a stream the browser failed on: the picture, the sound, or the file around them. */
export type FailedPart = 'video' | 'audio' | 'file';

/* The part behind an error of the <video> element playing a file as it is. */
function elementPart(e: MediaError | null): FailedPart | undefined {
  if (e?.code === MediaError.MEDIA_ERR_DECODE) return /audio/i.test(e.message) ? 'audio' : 'video';
  if (e?.code === MediaError.MEDIA_ERR_SRC_NOT_SUPPORTED) return 'file';
  return undefined;
}

/* hls.js errors no recovery fixes: the browser won't take the codec. */
const CODEC_ERRORS = new Set<string>([
  Hls.ErrorDetails.BUFFER_ADD_CODEC_ERROR, Hls.ErrorDetails.BUFFER_INCOMPATIBLE_CODECS_ERROR, Hls.ErrorDetails.MANIFEST_INCOMPATIBLE_CODECS_ERROR
]);

/* The part behind a fatal hls.js media error: the source buffer that failed, else the segments it couldn't read. */
function hlsPart(data: ErrorData): FailedPart | undefined {
  if (data.sourceBufferName === 'audio') return 'audio';
  if (data.sourceBufferName === 'audiovideo') return refusedPart(/codecs="?([^";]+)/.exec(data.mimeType ?? '')?.[1]);
  if (data.sourceBufferName) return 'video';
  // "…not supported: ["avc1.640033,ac-3"]"
  if (data.details === Hls.ErrorDetails.MANIFEST_INCOMPATIBLE_CODECS_ERROR) return refusedPart(/\["([^"]+)"/.exec(data.error?.message ?? '')?.[1]) ?? 'file';
  if (data.details === Hls.ErrorDetails.FRAG_PARSING_ERROR) return 'file';
  return data.type === Hls.ErrorTypes.MEDIA_ERROR ? 'video' : undefined;
}

const AUDIO_CODEC = /^(mp4a|ac-3|ec-3|ac-4|opus|flac|mp3|alac|dts)/i;

/* Which of [codecs] ("avc1.640033,ac-3") the browser won't take: the sound when its codec is refused (canPlayType can
   say yes to AC-3 where MediaSource says no), else the picture. */
function refusedPart(codecs?: string): FailedPart | undefined {
  if (!codecs) return undefined;
  const ms = mediaSourceApi();
  const refused = (c: string) => !!ms && !ms.isTypeSupported(`audio/mp4;codecs="${c}"`);
  return codecs.split(',').map((c) => c.trim()).some((c) => AUDIO_CODEC.test(c) && refused(c)) ? 'audio' : 'video';
}

/* What to ask the server for after the browser failed on a stream played with [opts] and [method], or null once it
   has all been tried: the server converting the part it couldn't decode (the picture to H.264, the sound to AAC),
   repackaging a file played as it is, and at last converting both. */
export function nextAttempt(opts: StreamOptions, method: PlayMethod, part?: FailedPart): Partial<StreamOptions> | null {
  if (part === 'video' && !opts.convertVideo) return { convertVideo: true };
  if (part === 'audio' && !opts.convertAudio) return { convertAudio: true };
  if (method === 'DirectPlay') return { forceTranscode: true };
  if (part && !(opts.convertVideo && opts.convertAudio)) return { convertVideo: true, convertAudio: true };
  return null;
}

export const audioStreams = (s?: MediaSource) => (s?.MediaStreams ?? []).filter((m) => m.Type === 'Audio');
export const subtitleStreams = (s?: MediaSource) => (s?.MediaStreams ?? []).filter((m) => m.Type === 'Subtitle');
export const videoStream = (s?: MediaSource) => (s?.MediaStreams ?? []).find((m) => m.Type === 'Video');

/* "4K", "1080p", "480p": a picture's size as people name it. */
export function resLabel(w?: number, h?: number): string {
  if (!w && !h) return '';
  const W = w ?? 0;
  const H = h ?? 0;
  if (W >= 3800 || H >= 2100) return '4K';
  if (W >= 2500 || H >= 1400) return '1440p';
  if (W >= 1900 || H >= 1000) return '1080p';
  if (W >= 1200 || H >= 700) return '720p';
  if (H >= 560) return '576p';
  if (H >= 460) return '480p';
  return H ? `${H}p` : '';
}

/* The audio track a stream plays: the one asked for, else the first. */
export const activeAudio = (stream: Pick<ActiveStream, 'source' | 'audioIndex'>) =>
  audioStreams(stream.source).find((a) => a.Index === stream.audioIndex) ?? audioStreams(stream.source)[0];

/* The track a browser plays from a file on its own. */
function fileDefaultAudio(s?: MediaSource): number | undefined {
  const list = audioStreams(s);
  return (list.find((a) => a.IsDefault) ?? list[0])?.Index;
}

const VIDEO_REASONS = /Video|ContainerBitrateExceedsLimit|SubtitleCodecNotSupported|RefFrames|Anamorphic|Interlaced|Unknown/;

function transcodeKind(url: string): ActiveStream['kind'] {
  const reasons = transcodeReasons(url);
  if (!reasons.length) return 'Transcoding';
  return VIDEO_REASONS.test(reasons.join(',')) ? 'Transcoding' : 'Direct stream';
}

/* What [s]'s file takes, when it's converted only for taking more than was asked for: with a higher limit it comes as it
   is, or is played as it is here. */
function fileOverLimit(s: ActiveStream, o: StreamOptions): number | undefined {
  const reasons = transcodeReasons(s.url);
  const others = reasons.filter((r) => r !== 'ContainerBitrateExceedsLimit');
  if (s.method !== 'Transcode' || others.length === reasons.length || o.convertVideo || o.forceTranscode || s.burnIn) return undefined;
  const here = (o.remux && remuxAvailable() && remuxFixes(others) && remuxFits(s.source, o.profile ?? PROFILE_DEFAULTS, o.audioIndex))
    || (o.soft && o.soft !== 'off' && softAvailable() && softFixes(others) && softDecodes(videoStream(s.source)) && softFits(videoStream(s.source), o.soft));
  return here || !VIDEO_REASONS.test(others.join(',')) ? s.source.Bitrate : undefined;
}

/* [paused]: the stream opens without playing (Lumen would otherwise start it by itself). */
async function requestStream(item: BaseItem, opts: StreamOptions, paused = false): Promise<ActiveStream> {
  /* Saved in this browser: it plays from there (offline/playback.ts). */
  const saved = await localStream(item, opts).catch(() => null);
  if (saved) return saved;
  /* A live TV channel: the server picks its source and opens the live stream; it always goes through the server. */
  const live = item.Type === 'TvChannel';
  const msId = live ? undefined : opts.mediaSourceId ?? item.MediaSources?.[0]?.Id ?? item.Id;
  const known = item.MediaSources?.find((s) => s.Id === msId);
  const secondaryAudio = opts.audioIndex !== undefined && known !== undefined && opts.audioIndex !== fileDefaultAudio(known);
  /* Burning a subtitle in means converting, so it rules out playing the file as-is. */
  const forceBurn = !!opts.burnSubtitle && opts.subtitleIndex >= 0;
  const convert = !!(opts.convertVideo || opts.convertAudio);
  const directPlay = !live && !opts.forceTranscode && !secondaryAudio && !forceBurn && !convert;
  const body: PlaybackInfoRequest & { MaxAudioChannels?: number } = {
    DeviceProfile: convertingProfile(
      live ? liveDeviceProfile(opts.maxBitrate, opts.profile) : buildDeviceProfile(opts.maxBitrate, opts.profile), opts.convertVideo, opts.convertAudio
    ),
    MaxStreamingBitrate: opts.maxBitrate,
    StartTimeTicks: secondsToTicks(opts.startSeconds),
    AudioStreamIndex: opts.audioIndex,
    SubtitleStreamIndex: opts.subtitleIndex,
    MediaSourceId: msId,
    EnableDirectPlay: directPlay,
    EnableDirectStream: !convert,
    EnableTranscoding: true,
    AllowVideoStreamCopy: !opts.convertVideo,
    AllowAudioStreamCopy: !opts.convertAudio,
    AutoOpenLiveStream: true,
    AlwaysBurnInSubtitleWhenTranscoding: forceBurn || !!opts.burnWhenConverting
  };
  if (opts.profile?.maxAudioChannels) body.MaxAudioChannels = opts.profile.maxAudioChannels;
  const res = await getPlaybackInfo(item.Id, body);
  if (res.ErrorCode) throw new PlaybackError(res.ErrorCode);
  const source = (live ? undefined : res.MediaSources?.find((s) => s.Id === msId)) ?? res.MediaSources?.[0];
  if (!source) throw new PlaybackError('NoCompatibleStream');

  const isAudio = item.MediaType === 'Audio';
  const sub = (source.MediaStreams ?? []).find((m) => m.Type === 'Subtitle' && m.Index === opts.subtitleIndex);
  const base = {
    playSessionId: res.PlaySessionId,
    source,
    audioIndex: opts.audioIndex ?? source.DefaultAudioStreamIndex,
    subtitleIndex: opts.subtitleIndex,
    maxBitrate: opts.maxBitrate,
    burnIn: false,
    engine: 'native' as const
  };

  let native: ActiveStream | null = null;
  if (source.SupportsDirectPlay && directPlay) {
    native = { ...base, method: 'DirectPlay', kind: 'Direct play', url: staticUrl(item, source, res.PlaySessionId), isHls: false, timeOffset: 0 };
  } else if (source.TranscodingUrl) {
    const url = withApiKey(source.TranscodingUrl);
    const isHls = source.TranscodingSubProtocol === 'hls' || /\.m3u8/i.test(url);
    const startTicks = Number(new URL(url).searchParams.get('StartTimeTicks') ?? 0);
    const kind = opts.convertVideo ? 'Transcoding' : transcodeKind(url);
    native = {
      ...base,
      method: kind === 'Direct stream' ? 'DirectStream' : 'Transcode',
      kind,
      url,
      isHls,
      timeOffset: isHls ? 0 : ticksToSeconds(startTicks),
      /* The server only puts the subtitle in the conversion URL when it draws it into the picture. */
      burnIn: !!sub && (sub.DeliveryMethod === 'Encode' || Number(new URL(url).searchParams.get('SubtitleStreamIndex') ?? -1) === sub.Index)
    };
  }

  /* The file as it is, repackaged here, when the server would only repackage it or convert its sound. Not when the
     experimental player plays everything (for testing it). */
  const remux = !live && !isAudio && !convert && opts.remux && opts.soft !== 'always' && remuxAvailable() && native
    && native.method !== 'DirectPlay' && !native.burnIn && remuxFixes(transcodeReasons(native.url))
    && remuxFits(source, opts.profile ?? PROFILE_DEFAULTS, opts.audioIndex);
  if (remux) {
    const r = await remuxStream(item, opts, body, source, paused).catch((e) => {
      console.warn('[seedy] lumen: no stream', e);
      return null;
    });
    if (r) return r;
  }

  const mode = !live && !isAudio && !convert && opts.soft && opts.soft !== 'off' && softAvailable() ? opts.soft : 'off';
  if (mode !== 'off') {
    const soft = await softStream(item, opts, body, source, native, mode).catch((e) => {
      console.warn('[seedy] experimental player: no stream', e);
      return null;
    });
    if (soft) return soft;
  }
  if (native) return native;
  throw new PlaybackError('NoCompatibleStream');
}

/* The file itself, as the server sends it for direct play. */
function staticUrl(item: BaseItem, source: MediaSource, playSessionId: string): string {
  const isAudio = item.MediaType === 'Audio';
  const container = (source.Container ?? (isAudio ? 'mp3' : 'mp4')).split(',')[0];
  const q = new URLSearchParams({
    static: 'true', mediaSourceId: source.Id, deviceId: deviceId(), PlaySessionId: playSessionId, ApiKey: sessionToken()
  });
  if (source.ETag) q.set('Tag', source.ETag);
  return `${SERVER_URL}/${isAudio ? 'Audio' : 'Videos'}/${item.Id}/stream.${container}?${q.toString()}`;
}

/* The experimental player's stream, when it spares the server converting the video: asked for with a profile that
   takes what libmedia decodes. The file as it is, or the server copying the video with converted audio (TrueHD). */
async function softStream(
  item: BaseItem, opts: StreamOptions, body: PlaybackInfoRequest, known: MediaSource, native: ActiveStream | null, mode: SoftMode
): Promise<ActiveStream | null> {
  const v = videoStream(known);
  if (!softDecodes(v) || !softFits(v, mode)) return null;
  if (mode !== 'always' && native && !(native.method === 'Transcode' && softFixes(transcodeReasons(native.url)))) return null;
  const forceBurn = !!opts.burnSubtitle && opts.subtitleIndex >= 0;
  const res = await getPlaybackInfo(item.Id, {
    ...body,
    DeviceProfile: softDeviceProfile(opts.maxBitrate, opts.profile ?? PROFILE_DEFAULTS),
    // Libmedia picks the audio track itself, so any track plays as it is.
    EnableDirectPlay: !opts.forceTranscode && !forceBurn
  });
  if (res.ErrorCode) return null;
  const source = res.MediaSources?.find((s) => s.Id === known.Id) ?? res.MediaSources?.[0];
  if (!source) return null;
  const audioIndex = opts.audioIndex ?? source.DefaultAudioStreamIndex;
  const base = {
    playSessionId: res.PlaySessionId, source, audioIndex, subtitleIndex: opts.subtitleIndex, maxBitrate: opts.maxBitrate, burnIn: false, engine: 'soft' as const
  };
  const audio = audioStreams(source).find((a) => a.Index === audioIndex);
  const ext = softExt(source.Container);
  if (source.SupportsDirectPlay && ext && !audio?.IsExternal) {
    return { ...base, method: 'DirectPlay', kind: 'Direct play', url: staticUrl(item, source, res.PlaySessionId), isHls: false, timeOffset: 0, ext };
  }
  if (source.TranscodingUrl) {
    const url = withApiKey(source.TranscodingUrl);
    const isHls = source.TranscodingSubProtocol === 'hls' || /\.m3u8/i.test(url);
    if (isHls && transcodeKind(url) === 'Direct stream') {
      return { ...base, method: 'DirectStream', kind: 'Direct stream', url, isHls: true, timeOffset: 0, ext: 'm3u8' };
    }
  }
  return null;
}

/* Lumen's stream: the file as it is (asked for with a profile that takes what Lumen reads), opened by Lumen before
   anything is decided, so a file it declines goes on to the other players at once. */
async function remuxStream(
  item: BaseItem, opts: StreamOptions, body: PlaybackInfoRequest, known: MediaSource, paused: boolean
): Promise<ActiveStream | null> {
  const forceBurn = !!opts.burnSubtitle && opts.subtitleIndex >= 0;
  if (opts.forceTranscode || forceBurn) return null;
  const res = await getPlaybackInfo(item.Id, {
    ...body,
    DeviceProfile: remuxDeviceProfile(opts.maxBitrate, opts.profile ?? PROFILE_DEFAULTS),
    // Lumen opens the file on any of its audio tracks.
    EnableDirectPlay: true
  });
  if (res.ErrorCode) return null;
  const source = res.MediaSources?.find((s) => s.Id === known.Id) ?? res.MediaSources?.[0];
  if (!source?.SupportsDirectPlay) return null;
  const audioIndex = opts.audioIndex ?? source.DefaultAudioStreamIndex;
  if (audioStreams(source).find((a) => a.Index === audioIndex)?.IsExternal) return null;
  const url = staticUrl(item, source, res.PlaySessionId);
  const { probeRemux } = await import('./remux-media');
  const prepared = await probeRemux({ url, source, audioIndex }, opts.startSeconds, paused);
  if (!prepared) return null;
  return {
    playSessionId: res.PlaySessionId, source, audioIndex, subtitleIndex: opts.subtitleIndex, maxBitrate: opts.maxBitrate, burnIn: false,
    engine: 'remux', method: 'DirectPlay', kind: 'Direct play', url, isHls: false, timeOffset: 0, remux: prepared
  };
}

/* How Seedy gets a subtitle it draws itself: WebVTT text, styled ASS/SSA, or PGS pictures. */
export type SubtitleFormat = 'vtt' | 'ass' | 'pgs';

export function subtitleFormat(s: MediaStream): SubtitleFormat {
  const fromUrl = /\/Stream\.([a-z0-9]+)(\?|$)/i.exec(s.DeliveryUrl ?? '')?.[1]?.toLowerCase();
  const f = fromUrl ?? (s.Codec ?? '').toLowerCase();
  if (f === 'ass' || f === 'ssa') return 'ass';
  if (f === 'pgssub' || f === 'pgs' || f === 'sup') return 'pgs';
  return 'vtt';
}

/* Address of a subtitle stream in the format the server delivers it in (WebVTT unless ASS or PGS). */
export function subtitleUrl(item: BaseItem, source: MediaSource, s: MediaStream, format: SubtitleFormat = subtitleFormat(s)): string {
  const saved = savedSubtitleUrl(item.Id, s, format);
  if (saved) return saved;
  const ext = format === 'ass' ? ((s.Codec ?? '').toLowerCase() === 'ssa' ? 'ssa' : 'ass') : format === 'pgs' ? 'pgssub' : 'vtt';
  if (s.DeliveryUrl && !/^https?:/i.test(s.DeliveryUrl)) {
    return withApiKey(s.DeliveryUrl.replace(/\/Stream\.[a-z0-9]+(\?|$)/i, `/Stream.${ext}$1`));
  }
  if (s.DeliveryUrl) return s.DeliveryUrl;
  return withApiKey(`/Videos/${item.Id}/${source.Id}/Subtitles/${s.Index}/0/Stream.${ext}`);
}

const isSafari = () => /Safari\//.test(navigator.userAgent) && !/Chrome\/|Chromium\/|Edg\//.test(navigator.userAgent);

/* Seconds a playing stream may stand still, with no more data coming in, before it is opened again where it stopped
   (what reloading the page did). Starting or seeking a conversion takes a few of them. */
const STALL_SECONDS = 20;
/* The same in a watch-together group, where everyone waits for this player meanwhile (a stream opened again still
   gets STALL_SECONDS to start playing). */
const TOGETHER_STALL_SECONDS = 10;
/* A server that stopped answering mid-stream (a restart, a dropped connection) is asked again this often, for this
   long before it's an error. Jellyfin restarts in seconds; a reboot of the machine takes minutes. */
const AWAY_LOOK_MS = 3000;
const AWAY_LIMIT_MS = 10 * 60_000;
/* A stream that lost its connection while the server still answers (or answers again already) opens again in place,
   once in this long; more often, it's an error (or the server converts it, for the experimental player). */
const REOPEN_MS = 60_000;

/* hls.js plays the server's conversions here, not the browser itself. */
const hlsJs = () => Hls.isSupported() && !(isSafari() && browserSupport().nativeHls);

function bufferedEnd(r: TimeRanges): number {
  try { return r.length ? r.end(r.length - 1) : 0; } catch { return 0; }
}

/* What a <video> loads first says little about the connection: this much of the film, or this long. */
const SETTLED_SECONDS = 5;
const SETTLED_MS = 8000;
/* The experimental player's clock this slow, with nothing left to decode, is a picture that waits for data. */
const BEHIND = 0.7;
/* What a lighter stream loads before it plays, and how long it's given. */
const CUSHION_SECONDS = 4;
const CUSHION_MS = 15_000;
/* A stream loading behind the one that plays (handOver): how far ahead it takes over at most (the server needs a few
   seconds to start converting), how much of it must be there, how much the one that plays must have left for it to be
   worth trying, and how long it's given. */
const HANDOVER_SECONDS = 8;
const HANDOVER_LATEST_SECONDS = 20;
const HANDOVER_READY_SECONDS = 3;
const HANDOVER_LEAST_SECONDS = 1;
/* A better stream that takes so long that this is all the one that plays has left isn't worth it. */
const HANDOVER_ENOUGH_SECONDS = 6;
const HANDOVER_MS = 30_000;
/* How close to its place it takes over: about a frame. */
const HANDOVER_SLACK = 0.04;

/* How far the element has loaded from where it plays, or null before it knows. */
function loadedTo(el: HTMLVideoElement): number | null {
  const r = el.buffered;
  for (let i = 0; i < r.length; i++) if (r.start(i) <= el.currentTime + 0.5 && r.end(i) >= el.currentTime) return r.end(i);
  return null;
}

/* The stream loading on the page's other <video>, to take over from the one that plays at [from] (film seconds). */
interface NextStream {
  stream: ActiveStream;
  el: HTMLVideoElement;
  hls: Hls | null;
  from: number;
  /* How far ahead of the video that was. */
  lead: number;
  timer: number;
  /* Taking over now: its element has been told to play. */
  going: boolean;
  /* Over: it plays, it takes over before it can (the one that plays ran dry), or it won't do. */
  done(how: 'plays' | 'loads' | null): void;
}

export interface SessionEvents {
  onStream(stream: ActiveStream): void;
  /* The page's other <video>, behind the one that plays, for the next stream to load on; [onFront]: it's the one that
     plays from now on. */
  back?(): HTMLVideoElement | null;
  onFront?(video: HTMLVideoElement): void;
  /* [part]: what the browser failed on, when it's about the stream itself. */
  onFatal(code: string, stream: ActiveStream, part?: FailedPart): void;
  /* Where the experimental player draws. */
  softHost?(): HTMLElement | null;
  /* The experimental player decodes on several threads only in a cross-origin isolated page: reload into one at this
     position. True when the page is reloading. */
  isolate?(seconds: number): boolean;
  /* Whether a watch-together group waits on this player. */
  together?(): boolean;
  /* The server stopped answering (true): what's loaded plays on. Not waiting any more (false), [reopened] when the
     stream has opened again where playback stood (paused if its engine had stopped). */
  onAway?(away: boolean, reopened?: boolean): void;
}

/* One playback of one item. Owns the stream on the media element (or the experimental player) and every report
   about it. */
export class PlaybackSession {
  stream: ActiveStream | null = null;
  opts: StreamOptions;
  /* The subtitle the viewer picked (text tracks are drawn by Seedy, so the stream may not know). */
  subtitleIndex = -1;
  started = false;
  stopped = false;
  /* A copy played alongside (the comparison in Player): no start, progress or stop reports. */
  silent = false;
  /* What plays: the <video> element, or the experimental player standing in for it. */
  readonly media: MediaBridge;
  private soft: SoftMedia | null = null;
  private remux: RemuxMedia | null = null;
  /* The next stream opens paused (a change made while paused). */
  private openPaused = false;
  private hls: Hls | null = null;
  /* The stream loading behind this one (handOver), or being asked for. */
  private next: NextStream | null = null;
  private asked = false;
  private seq = 0;
  private progressTimer = 0;
  private pingTimer = 0;
  private netRetries = 0;
  private mediaRecoveries = 0;
  private stallTimer = 0;
  private opening = 0;
  /* The watchdog's last look: the clock and the data coming in, seconds without either moving, seconds of steady
     playback, and the reopenings since it last played. Armed once the stream has played. */
  private stall = { armed: false, time: -1, data: '', still: 0, flowing: 0, reopens: 0 };
  /* The segment hls.js is downloading (on a slow line one can take longer than the watchdog waits). */
  private fragment: Fragment | null = null;
  /* The start-position seek waiting for the current stream's metadata. */
  private pendingSeek: (() => void) | null = null;
  private pendingAt = 0;
  /* Where the stream hls.js is loading starts: the element reads 0 until it plays. */
  private hlsStartAt = 0;
  /* Where playback stood when the session stopped: taking the stream down sends the element back to 0, and
     "Try again" starts from here. */
  private stoppedAt: number | null = null;
  /* The server stopped answering: since when, and the next look (see broke). */
  private away: { since: number; timer: number } | null = null;
  /* A broken stream waiting to hear whether the server is there. */
  private asking = false;
  /* When a stream that lost its connection last opened again in place. */
  private reopenedAt = 0;
  /* "Auto" against the connection: what comes in, and whether the picture waits for it ([dry]: it did since the last
     look). */
  private readonly auto = new AutoQuality(BITRATES);
  /* What was downloaded since AutoQuality was last told, and how long it took. */
  private came = { ms: 0, bytes: 0 };
  private waiting = true;
  private dry = false;
  /* The last look: when, the clock, how far the element had loaded, and the count of bytes of a player that keeps one. */
  private look: { at: number; time: number | null; end: number | null; bytes: number } = { at: 0, time: null, end: null, bytes: 0 };
  /* Where and when the element began loading this stretch of the film, and whether its first seconds are in. */
  private loadedFrom: { end: number; at: number; settled: boolean } | null = null;
  /* The next stream, a lighter one, starts with something loaded ahead: it stopped for want of data once already. */
  private cushion = false;
  private cushionTimer = 0;
  /* How much of hls.js's segment has been counted, and until when. */
  private counted = { at: 0, bytes: 0 };

  constructor(public item: BaseItem, media: MediaBridge | HTMLVideoElement, private events: SessionEvents, opts: StreamOptions) {
    this.media = media instanceof MediaBridge ? media : new MediaBridge(media);
    this.opts = opts;
    this.subtitleIndex = opts.subtitleIndex;
    this.onPlaying = this.onPlaying.bind(this);
    this.onMediaError = this.onMediaError.bind(this);
    this.onWaiting = this.onWaiting.bind(this);
    this.auto.start(knownCap(), performance.now());
    this.media.addEventListener('playing', this.onPlaying);
    this.media.addEventListener('waiting', this.onWaiting);
    this.el.addEventListener('error', this.onMediaError);
  }

  /* The page's <video> element. */
  private get el(): HTMLVideoElement {
    return this.media.video;
  }

  get runtime(): number {
    const t = this.stream?.source.RunTimeTicks ?? this.item.RunTimeTicks;
    if (t) return ticksToSeconds(t);
    return Number.isFinite(this.media.duration) ? this.media.duration : 0;
  }

  position(): number {
    if (this.stoppedAt !== null) return this.stoppedAt;
    // No stream yet (still opening, or the server didn't answer): where it's meant to start.
    if (!this.stream) return this.opts.startSeconds;
    // Until the start seek has happened, the element's 0 isn't where playback is.
    const t = this.pendingSeek ? this.pendingAt : this.media.currentTime || this.hlsStartAt;
    return t + this.stream.timeOffset;
  }

  async open(opts: Partial<StreamOptions> = {}): Promise<ActiveStream | null> {
    this.opening++;
    try {
      return await this.openStream(opts);
    } finally {
      this.opening--;
    }
  }

  /* The server's stream for [opts], within what "Auto" keeps to. */
  private async request(opts: StreamOptions, paused: boolean): Promise<ActiveStream> {
    const asked = this.fitted(opts);
    const stream = await requestStream(this.item, asked, paused);
    if (asked !== opts && stream.method === 'Transcode') stream.lowered = asked.maxBitrate;
    return stream;
  }

  private async openStream(opts: Partial<StreamOptions>): Promise<ActiveStream | null> {
    const my = ++this.seq;
    this.dropNext();
    const next = { ...this.opts, ...opts };
    const stream = await this.request(next, this.openPaused || !!this.events.together?.());
    const drop = () => {
      stream.remux?.probe.discard();
      if (stream.method !== 'DirectPlay') void stopEncoding(stream.playSessionId);
      if (stream.source.LiveStreamId) trackClose(closeLiveStream(stream.source.LiveStreamId));
    };
    if (my !== this.seq || this.stopped) {
      drop();
      return null;
    }
    if (stream.engine === 'soft' && !window.crossOriginIsolated && this.events.isolate?.(next.startSeconds)) {
      drop();
      return null;
    }
    const old = this.stream;
    this.opts = next;
    this.stream = stream;
    if (stream.burnIn) this.subtitleIndex = stream.subtitleIndex;
    await this.attach(stream, next.startSeconds);
    if (my !== this.seq || this.stopped) return null;
    if (old && old.method !== 'DirectPlay' && old.playSessionId !== stream.playSessionId) void stopEncoding(old.playSessionId);
    this.events.onStream(stream);
    if (!this.silent && this.item.MediaType === 'Video') recordDecoder(this.item.Id, stream.engine === 'soft').catch(() => undefined);
    this.schedule();
    return stream;
  }

  /* Restart the stream at the current position with new options (audio track, quality, burn-in). */
  async change(opts: Partial<StreamOptions>, event?: string): Promise<ActiveStream | null> {
    const wasPaused = this.media.paused;
    const startSeconds = opts.startSeconds ?? this.position();
    this.openPaused = wasPaused;
    const stream = await this.open({ ...opts, startSeconds }).finally(() => { this.openPaused = false; });
    if (!stream) return null;
    if (!wasPaused) this.play();
    if (this.started) this.report('progress', event);
    return stream;
  }

  private async attach(stream: ActiveStream, startSeconds: number) {
    this.destroyHls();
    this.clearPendingSeek();
    this.netRetries = 0;
    this.mediaRecoveries = 0;
    this.stall = { ...this.stall, armed: false, time: -1, still: 0, flowing: 0 };
    this.fragment = null;
    this.hlsStartAt = 0;
    this.movedOn();
    this.look.bytes = 0;
    this.letGo();
    const startAt = Math.max(0, startSeconds - stream.timeOffset);
    if (stream.engine === 'soft') {
      this.dropRemux();
      await this.attachSoft(stream, startAt);
      return;
    }
    this.dropSoft();
    if (stream.engine === 'remux') {
      await this.attachRemux(stream, startAt);
      return;
    }
    this.dropRemux();
    if (this.cushion) this.holdForCushion();
    const el = this.el;
    // The experimental player's copy for picture in picture would win over any src.
    if (el.srcObject) el.srcObject = null;
    if (stream.isHls && hlsJs()) {
      this.hlsStartAt = startAt;
      this.hls = this.startHls(el, stream, startAt);
      return;
    }
    el.src = stream.url;
    if (startAt > 0) {
      // Only for this stream: a switch before the metadata arrives must not seek the next one to this position.
      const seek = () => {
        const at = this.pendingAt;
        this.clearPendingSeek();
        try { el.currentTime = at; } catch { /* not seekable yet */ }
      };
      this.pendingSeek = seek;
      this.pendingAt = startAt;
      el.addEventListener('loadedmetadata', seek);
    }
    el.load();
  }

  /* hls.js playing [stream] on [el]: the page's video, or the other one behind it. */
  private startHls(el: HTMLVideoElement, stream: ActiveStream, startAt: number): Hls {
    const hls = new Hls({
      startPosition: startAt,
      manifestLoadingTimeOut: 20000,
      maxBufferLength: 30,
      maxMaxBufferLength: 90,
      backBufferLength: 60,
      enableWorker: true
    });
    hls.on(Hls.Events.ERROR, (_e, data) => {
      if (data.fatal && this.next?.hls === hls) this.next.done(null);
      if (!data.fatal || this.hls !== hls) return;
      if (data.type === Hls.ErrorTypes.NETWORK_ERROR && this.netRetries < 3) {
        this.netRetries++;
        window.setTimeout(() => this.hls === hls && hls.startLoad(), 1000 * this.netRetries);
        return;
      }
      if (data.type === Hls.ErrorTypes.MEDIA_ERROR && this.mediaRecoveries < 2 && !CODEC_ERRORS.has(data.details)) {
        this.mediaRecoveries++;
        hls.recoverMediaError();
        return;
      }
      this.broke(data.type === Hls.ErrorTypes.NETWORK_ERROR ? 'network' : 'media', stream, hlsPart(data));
    });
    hls.on(Hls.Events.FRAG_LOADING, (_e, data) => {
      if (this.hls !== hls) return;
      this.fragment = data.frag;
      this.counted = { at: 0, bytes: 0 };
    });
    hls.on(Hls.Events.FRAG_LOADED, () => { if (this.hls === hls) this.countFragment(); });
    hls.loadSource(stream.url);
    hls.attachMedia(el);
    return hls;
  }

  /* A new experimental player for this stream (a track or quality change gets a fresh one too). */
  private async attachSoft(stream: ActiveStream, startAt: number) {
    const el = this.el;
    el.pause();
    if (el.getAttribute('src')) {
      el.removeAttribute('src');
      el.load();
    }
    const host = this.events.softHost?.();
    const { SoftMedia } = await import('./soft-media');
    if (this.stopped || this.stream !== stream) return;
    if (!host) throw new PlaybackError('media');
    const keepPip = document.pictureInPictureElement === el;
    this.dropSoft();
    const soft = new SoftMedia(host);
    this.soft = soft;
    if (keepPip) soft.keepPictureInPicture(el);
    soft.addEventListener('error', () => {
      if (this.soft === soft && !this.stopped) this.broke(soft.error?.code === 'slow' ? 'soft-slow' : soft.error?.code === 'lost' ? 'soft-lost' : 'soft', stream);
    });
    this.media.use(soft);
    const v = videoStream(stream.source);
    const ownAudio = audioStreams(stream.source).filter((a) => !a.IsExternal).sort((a, b) => a.Index - b.Index);
    const track = ownAudio.findIndex((a) => a.Index === stream.audioIndex);
    void soft.open(stream.url, startAt, {
      // A direct-play file carries every track; the server's copy only the one asked for.
      audioTrack: stream.method === 'DirectPlay' && track >= 0 ? track : undefined,
      fps: v?.RealFrameRate || v?.AverageFrameRate,
      bitrate: stream.source.Bitrate,
      ext: stream.ext
    });
  }

  /* Lumen on the page's <video>, from the probe opened for this stream (a track or quality change gets a new one). */
  private async attachRemux(stream: ActiveStream, startAt: number) {
    const prepared = stream.remux;
    stream.remux = null;
    if (!prepared) throw new PlaybackError('media');
    const el = this.el;
    el.pause();
    if (el.srcObject) el.srcObject = null;
    this.dropRemux();
    const { RemuxMedia } = await import('./remux-media');
    if (this.stopped || this.stream !== stream) { prepared.probe.discard(); return; }
    const remux = new RemuxMedia(el, { url: stream.url, source: stream.source, audioIndex: stream.audioIndex }, startAt);
    this.remux = remux;
    remux.addEventListener('error', () => {
      if (this.remux === remux && !this.stopped) this.broke('remux', stream, remux.unseen ? 'video' : undefined);
    });
    this.media.use(remux);
    await remux.start(prepared, startAt);
  }

  /* How far subtitles timed on the file must wait to match the picture (Lumen's picture runs a little behind). */
  subtitleDelay(): number {
    return this.remux?.subtitleDelay ?? 0;
  }

  private dropRemux() {
    const remux = this.remux;
    if (!remux) return;
    this.remux = null;
    this.media.use(this.el);
    remux.destroy();
  }

  /* Picture in picture on the page's <video>, where the experimental player plays a copy of its canvas. */
  pictureInPicture(): Promise<unknown> {
    return this.soft ? this.soft.pictureInPicture(this.el) : this.el.requestPictureInPicture();
  }

  private dropSoft() {
    const soft = this.soft;
    if (!soft) return;
    this.soft = null;
    this.media.use(this.el);
    void soft.destroy();
  }

  private clearPendingSeek() {
    if (this.pendingSeek) this.el.removeEventListener('loadedmetadata', this.pendingSeek);
    this.pendingSeek = null;
  }

  play() {
    const p = this.media.play();
    if (p) p.catch(() => undefined);
  }

  seek(seconds: number) {
    const s = this.stream;
    const target = Math.max(0, Math.min(seconds, (this.runtime || seconds) - 0.25));
    if (s && !s.isHls && s.method !== 'DirectPlay') {
      void this.change({ startSeconds: target });
      return;
    }
    // Before the metadata is in, move where the start seek will land instead.
    if (this.pendingSeek) { this.pendingAt = Math.max(0, target - (s?.timeOffset ?? 0)); return; }
    this.movedOn();
    try { this.media.currentTime = target; } catch { /* not seekable */ }
  }

  private onWaiting() {
    this.waiting = true;
    this.dry = true;
  }

  private onPlaying() {
    this.waiting = false;
    this.stall.armed = true;
    this.hlsStartAt = 0;
    if (this.started || this.stopped || !this.stream || this.silent) return;
    this.started = true;
    reportPlaybackStart(this.body()).catch(() => undefined);
  }

  private onMediaError() {
    // Lumen recovers from the element's errors itself, and says when it can't.
    if (this.stopped || !this.stream || this.hls || this.remux) return;
    if (!this.el.getAttribute('src')) return;
    // The download broke off (a dropped connection, a restarting server): nothing about the file or this browser.
    if (this.el.error?.code === MediaError.MEDIA_ERR_NETWORK) this.broke('network', this.stream);
    else this.broke('media', this.stream, elementPart(this.el.error));
  }

  /* A stream that broke. When the server has stopped answering (restarting, the connection dropped), nothing is wrong
     with the stream or this browser: what's loaded plays on, and the stream opens again where playback stands once the
     server is back. Else the player decides (another way to play it, or the error). */
  private broke(code: string, stream: ActiveStream, part?: FailedPart) {
    if (this.stopped || this.stream !== stream || this.away || this.asking) return;
    // To the player, the experimental player losing its input is that player failing (the server converts instead).
    const fatal = code === 'soft-lost' ? 'soft' : code;
    // Decoding too slowly here says nothing about the server; a player that doesn't show the wait handles it itself.
    if (code === 'soft-slow' || !this.events.onAway) {
      this.events.onFatal(fatal, stream, part);
      return;
    }
    this.asking = true;
    void serverAway().then((away) => {
      this.asking = false;
      if (this.stopped || this.stream !== stream) return;
      if (away) this.waitForServer();
      else if ((code === 'network' || code === 'soft-lost') && Date.now() - this.reopenedAt > REOPEN_MS) {
        // The connection broke but the server answers (it may have been away only a moment, and libmedia never reads
        // again after an error): open the stream again where it stood.
        this.reopenedAt = Date.now();
        console.warn('[seedy] the stream lost its connection; opening it again at', this.position());
        this.change({}).then((ns) => { if (ns) this.events.onAway?.(false, true); }, () => this.broke('network', stream));
      } else this.events.onFatal(fatal, stream, part);
    });
  }

  private waitForServer() {
    if (this.away || this.stopped) return;
    console.warn('[seedy] the server stopped answering; waiting for it at', this.position());
    this.away = { since: Date.now(), timer: 0 };
    this.events.onAway?.(true);
    this.lookForServer();
  }

  private lookForServer() {
    const away = this.away;
    if (!away) return;
    const still = () => this.away === away && !this.stopped;
    away.timer = window.setTimeout(async () => {
      if (!still()) return;
      const gone = await serverAway();
      if (!still()) return;
      if (!gone) {
        // Back: open the stream again where playback stands (what was loaded may still be playing).
        const stream = await this.change({}).catch(() => null);
        if (!still()) return;
        if (stream) {
          this.away = null;
          this.events.onAway?.(false, true);
          return;
        }
      }
      if (Date.now() - away.since < AWAY_LIMIT_MS) {
        this.lookForServer();
        return;
      }
      this.away = null;
      this.events.onAway?.(false);
      if (this.stream) this.events.onFatal('network', this.stream);
    }, AWAY_LOOK_MS);
  }

  private body(event?: string): PlaybackReport {
    const s = this.stream!;
    const m = this.media;
    return {
      ItemId: this.item.Id,
      MediaSourceId: s.source.Id,
      PlaySessionId: s.playSessionId,
      PositionTicks: secondsToTicks(this.position()),
      IsPaused: m.paused,
      IsMuted: m.muted,
      VolumeLevel: Math.round(m.volume * 100),
      PlayMethod: s.method,
      AudioStreamIndex: s.audioIndex,
      SubtitleStreamIndex: this.subtitleIndex,
      CanSeek: true,
      PlaybackRate: m.playbackRate,
      EventName: event,
      ...(s.source.LiveStreamId ? { LiveStreamId: s.source.LiveStreamId, CanSeek: false } : {})
    };
  }

  report(kind: 'progress', event?: string) {
    if (!this.stream || this.stopped || !this.started || kind !== 'progress') return;
    reportPlaybackProgress(this.body(event)).catch(() => undefined);
  }

  private schedule() {
    window.clearInterval(this.progressTimer);
    window.clearInterval(this.pingTimer);
    window.clearInterval(this.stallTimer);
    this.progressTimer = window.setInterval(() => this.report('progress', 'timeupdate'), 10_000);
    // Live TV has its own watchdog (LivePlayer); a copy played alongside follows the main player.
    if (!this.silent && this.item.Type !== 'TvChannel') {
      this.stallTimer = window.setInterval(() => {
        this.fitConnection();
        this.checkStall();
      }, 1000);
    }
    if (this.stream && this.stream.method !== 'DirectPlay') {
      this.pingTimer = window.setInterval(() => {
        if (this.stream && !this.stopped) pingPlayback(this.stream.playSessionId).catch(() => undefined);
      }, 30_000);
    }
  }

  /* [o] within what "Auto" keeps to on this connection. */
  private fitted(o: StreamOptions): StreamOptions {
    const cap = o.auto ? this.auto.cap : null;
    if (cap === null || cap >= o.maxBitrate) return o;
    const versions = this.item.MediaSources;
    const file = (o.mediaSourceId ? versions?.find((s) => s.Id === o.mediaSourceId) : versions?.[0])?.Bitrate;
    // A file that fits as it is keeps its picture.
    const convertWidth = file && file <= cap ? null : widthFor(cap);
    return { ...o, maxBitrate: cap, profile: { ...(o.profile ?? PROFILE_DEFAULTS), convertWidth } };
  }

  /* Another stream, or another place in it. */
  private movedOn() {
    // What came in for the last one still tells about the connection, not about waiting for this one.
    this.tellAuto();
    this.auto.moved();
    this.waiting = true;
    this.dry = false;
    this.look.time = null;
    this.look.end = null;
    this.loadedFrom = null;
  }

  private tellAuto() {
    this.auto.received(performance.now(), this.came.ms, this.came.bytes);
    this.came = { ms: 0, bytes: 0 };
  }

  private add(ms: number, bytes: number) {
    this.came.ms += Math.max(0, ms);
    this.came.bytes += Math.max(0, bytes);
  }

  /* What the stream takes, in bits per second (a conversion can take more than the file: hls.js reads its real rate). */
  private rate(s: ActiveStream): number {
    const converted = s.method === 'Transcode' ? this.hls?.levels[0]?.bitrate : 0;
    return Math.min(converted || s.source.Bitrate || Infinity, s.maxBitrate);
  }

  /* What hls.js downloaded of its segment since it was last counted, from the server's answer on (before that it waits
     for the conversion). */
  private countFragment() {
    const s = this.fragment?.stats;
    if (!s?.loading.first) return;
    const to = s.loading.end || performance.now();
    this.add(to - Math.max(s.loading.first, this.counted.at), s.loaded - this.counted.bytes);
    this.counted = { at: to, bytes: s.loaded };
  }

  /* What came in since the last look, [since], for the engines that don't say when. */
  private count(s: ActiveStream, since: number, now: number) {
    const reader = this.soft ?? this.remux;
    if (this.hls) this.countFragment();
    else if (reader) {
      const bytes = reader.received;
      // From its first bytes on (the experimental player loads its decoders before that). Nothing new while it plays:
      // it has read as far ahead as it wants.
      if (this.look.bytes && (bytes > this.look.bytes || this.waiting)) this.add(now - since, bytes - this.look.bytes);
      this.look.bytes = bytes;
    } else {
      // The element only says how much of the film it has: a few seconds of it can weigh far more than the average, so
      // the first ones don't count.
      const end = loadedTo(this.el);
      if (end !== null) {
        const from = this.loadedFrom ??= { end, at: now, settled: false };
        if (from.settled && this.look.end !== null && this.el.networkState === HTMLMediaElement.NETWORK_LOADING) {
          this.add(now - since, ((end - this.look.end) * this.rate(s)) / 8);
        }
        from.settled ||= end - from.end >= SETTLED_SECONDS || now - from.at >= SETTLED_MS;
      }
      this.look.end = end;
    }
  }

  /* "Auto" once a second: how fast the stream comes in, and another quality when it should (auto-quality.ts). */
  private fitConnection() {
    const s = this.stream;
    const m = this.media;
    if (this.stopped || !s || this.opening || s.kind === 'Downloaded') return;
    const now = performance.now();
    const since = this.look.at;
    this.look.at = now;
    // (Another stream loading alongside takes its share of the connection.)
    if (this.next || this.asked) return;
    this.count(s, since, now);
    // This computer slept, or the browser held the page back: no telling when the data came in.
    if (now - since > 5000) {
      this.came = { ms: 0, bytes: 0 };
      return;
    }
    this.tellAuto();
    const time = m.currentTime;
    const moved = this.look.time === null ? 0 : time - this.look.time;
    if (this.soft?.starved && this.look.time !== null && moved < (m.playbackRate * (now - since) * BEHIND) / 1000) this.waiting = true;
    else if (moved && !this.dry) this.waiting = false;
    this.look.time = time;
    const waiting = this.waiting || this.dry;
    this.dry = false;
    const nearEnd = this.runtime > 0 && this.position() >= this.runtime - 5;
    if (!this.opts.auto || this.away || this.asking || m.paused || m.ended || nearEnd) return;
    const need = this.rate(s) * m.playbackRate;
    // Going up may break the picture off for a moment: not for a whole watch-together group.
    const canRaise = s.method === 'Transcode' && !this.events.together?.();
    const to = this.auto.next(now, { waiting, need, most: this.opts.maxBitrate, canRaise, ahead: this.left() * 1000, file: canRaise ? fileOverLimit(s, this.opts) : undefined });
    if (to !== null) void this.fitTo(to, need, waiting);
  }

  /* [dry]: the picture already waits, so there's nothing to load another stream behind. */
  private async fitTo(to: number, need: number, dry: boolean) {
    const s = this.stream;
    const was = this.auto.cap;
    const now = performance.now();
    const kbps = (n: number | null) => Math.round((n ?? 0) / 1000);
    console.info(`[seedy] auto quality: ${kbps(was ?? this.opts.maxBitrate)} → ${kbps(to)} kbps (takes ${kbps(need)}, the connection carries ${kbps(this.auto.speed(now))})`);
    this.auto.changed(to, now);
    try {
      const over = dry || !s ? null : await this.handOver(s, to > (was ?? Infinity), need);
      if (over) {
        rememberCap(this.auto.cap);
        return;
      }
      // Something else took over meanwhile (another quality or track, the end).
      if (this.stopped || this.stream !== s || this.opening) return;
      // A better stream that didn't come isn't worth breaking the picture off for.
      if (over === false && to > (was ?? Infinity)) {
        this.auto.refused(was, performance.now());
        return;
      }
      this.cushion = to < (was ?? Infinity);
      if (await this.change({}, 'QualityChange')) rememberCap(this.auto.cap);
    } catch {
      this.auto.refused(was, performance.now());
      // The new stream had already taken the old one's place.
      if (this.stream && this.stream !== s) this.broke('network', this.stream);
    } finally {
      this.cushion = false;
    }
  }

  /* Loads the stream "Auto" now asks for on the page's other <video> while [cur] plays on, and goes over to it once it's
     there: no loading in between. False when it didn't come, null when it can't be done that way; [cur] still plays.
     [better]: than [cur], which will do. */
  private async handOver(cur: ActiveStream, better: boolean, need: number): Promise<boolean | null> {
    const el = this.events.back?.();
    const video = this.el as HTMLVideoElement & { webkitDisplayingFullscreen?: boolean };
    // The browser's own picture-in-picture and full screen stay with their element.
    if (!el || document.pictureInPictureElement || video.webkitDisplayingFullscreen) return null;
    if (this.left() < HANDOVER_LEAST_SECONDS) return null;
    const my = ++this.seq;
    this.asked = true;
    let stream: ActiveStream;
    try {
      stream = await this.request({ ...this.opts, startSeconds: this.position() }, true);
    } finally {
      this.asked = false;
    }
    const fits = my === this.seq && !this.stopped && this.stream === cur && stream.engine === 'native' && !stream.timeOffset;
    if (!fits) {
      stream.remux?.probe.discard();
      if (stream.method !== 'DirectPlay') void stopEncoding(stream.playSessionId);
      return null;
    }
    // On a connection that's too slow, as late as what's loaded lasts: the most time for the next one to get ahead. (A
    // file goes on coming in meanwhile, which can't be stopped: about half of the connection is still its own.)
    const still = this.hls ? 0 : Math.min(0.5, (this.auto.speed(performance.now()) ?? 0) / need / 2);
    const lead = Math.max(0, better ? Math.min(HANDOVER_SECONDS, this.left() - 1) : Math.min(HANDOVER_LATEST_SECONDS, this.left() / (1 - still) - 1));
    const from = this.position() + lead;
    // What this one has is enough to get there: the connection is the next one's now.
    this.hls?.stopLoad();
    const ok = await new Promise<boolean>((resolve) => {
      const next: NextStream = { stream, el, hls: null, from, lead, timer: 0, going: false, done: () => undefined };
      const until = performance.now() + HANDOVER_MS;
      const failed = () => next.done(null);
      next.done = (how) => {
        window.clearInterval(next.timer);
        el.removeEventListener('error', failed);
        if (this.next !== next) return resolve(false);
        this.next = null;
        if (how) this.takeOver(next, cur, how === 'plays');
        else this.discard(next);
        resolve(!!how);
      };
      this.next = next;
      el.muted = true;
      if (stream.isHls && hlsJs()) next.hls = this.startHls(el, stream, from);
      else {
        el.addEventListener('error', failed);
        el.addEventListener('loadedmetadata', () => { if (this.next === next) el.currentTime = next.from; }, { once: true });
        el.src = stream.url;
        el.load();
      }
      next.timer = window.setInterval(() => {
        if (this.next !== next || next.going || this.media.paused) return;
        if (performance.now() > until || (better && this.left() < HANDOVER_ENOUGH_SECONDS)) next.done(null);
        // Nothing left to play meanwhile: the connection is all the next one's (a file's download can't be stopped).
        else if (this.waiting) next.done('loads');
        else this.tryNext(next);
      }, 20);
    });
    if (!ok && this.stream === cur && !this.stopped) this.hls?.startLoad();
    return ok;
  }

  /* What the stream that plays has left before it runs dry, in seconds. */
  private left(): number {
    return this.soft ? Infinity : (loadedTo(this.el) ?? 0) - this.el.currentTime;
  }

  /* Goes over to [next] once playback is where it starts and enough of it is there. */
  private tryNext(next: NextStream) {
    const { el } = next;
    const t = this.position();
    // Not there in time, or the viewer moved elsewhere: it takes over a little further on than where the video is now.
    if (t > next.from + HANDOVER_SLACK * 2 || t < next.from - next.lead - 1) {
      const loaded = loadedTo(el);
      next.from = t + Math.max(0, Math.min(loaded !== null && loaded > t + 1 ? 0.3 : 1, this.left() - 0.1));
      if (el.readyState >= HTMLMediaElement.HAVE_METADATA) el.currentTime = next.from;
      return;
    }
    if (t < next.from - HANDOVER_SLACK) return;
    const end = loadedTo(el);
    const nearEnd = this.runtime > 0 && next.from >= this.runtime - HANDOVER_READY_SECONDS * 2;
    const there = el.readyState >= HTMLMediaElement.HAVE_FUTURE_DATA && !el.seeking && Math.abs(el.currentTime - next.from) < 0.2;
    if (!there || end === null || (end - el.currentTime < HANDOVER_READY_SECONDS && !nearEnd)) return;
    next.going = true;
    el.playbackRate = this.media.playbackRate;
    // (A browser that wants a click for each video says no: the usual way then.)
    el.play().then(() => next.done('plays'), () => next.done(null));
  }

  /* [next]'s element comes to the front, [playing] or about to, and [cur] is let go. */
  private takeOver(next: NextStream, cur: ActiveStream, playing: boolean) {
    const at = this.position();
    const was = { el: this.el, hls: this.hls };
    was.el.removeEventListener('error', this.onMediaError);
    next.el.addEventListener('error', this.onMediaError);
    this.clearPendingSeek();
    this.stream = next.stream;
    this.opts = { ...this.opts, startSeconds: next.from };
    this.hls = next.hls;
    this.fragment = null;
    this.hlsStartAt = 0;
    this.netRetries = 0;
    this.mediaRecoveries = 0;
    this.media.takeOver(next.el, playing);
    this.movedOn();
    this.waiting = !playing;
    if (!playing) {
      const { el } = next;
      const seek = () => { if (this.el === el && this.stream === next.stream) el.currentTime = at; };
      if (el.readyState >= HTMLMediaElement.HAVE_METADATA) seek();
      else el.addEventListener('loadedmetadata', seek, { once: true });
      this.holdForCushion();
      this.play();
    }
    this.stall = { ...this.stall, armed: true, time: -1, still: 0, flowing: 0 };
    this.events.onFront?.(next.el);
    this.dropSoft();
    this.dropRemux();
    this.clear(was.el, was.hls);
    if (cur.method !== 'DirectPlay') void stopEncoding(cur.playSessionId);
    this.events.onStream(next.stream);
    if (cur.engine === 'soft' && !this.silent) recordDecoder(this.item.Id, false).catch(() => undefined);
    this.schedule();
    this.report('progress', 'QualityChange');
  }

  private discard(next: NextStream) {
    this.clear(next.el, next.hls);
    if (next.stream.method !== 'DirectPlay') void stopEncoding(next.stream.playSessionId);
  }

  /* The stream loading behind isn't wanted any more. */
  private dropNext() {
    this.next?.done(null);
  }

  /* Empties a <video> that plays nothing any more. */
  private clear(el: HTMLVideoElement, hls: Hls | null) {
    try { hls?.destroy(); } catch { /* already gone */ }
    el.pause();
    el.removeAttribute('src');
    el.load();
  }

  /* Holds playback back until CUSHION_SECONDS are loaded, a while at most. */
  private holdForCushion() {
    const until = performance.now() + CUSHION_MS;
    this.media.hold();
    this.cushionTimer = window.setInterval(() => {
      const end = loadedTo(this.el);
      const enough = end !== null && (end - this.el.currentTime >= CUSHION_SECONDS || this.position() >= this.runtime - CUSHION_SECONDS * 2);
      if (enough || performance.now() > until) this.letGo();
    }, 250);
  }

  private letGo() {
    window.clearInterval(this.cushionTimer);
    this.media.release();
  }

  /* A stream can stop without an error: a conversion the server dropped, a request that never answers (the
     experimental player waits on its downloads forever), a computer back from sleep. Once a second, while it should
     play: nothing moved for STALL_SECONDS → open it again where it stood; a fresh stream that doesn't play either
     (watched from its start) is an error. Steady playback refills the reopening and hls.js retry budgets. */
  private checkStall() {
    const m = this.media;
    const w = this.stall;
    const nearEnd = this.runtime > 0 && this.position() >= this.runtime - 5;
    if (this.stopped || !this.stream || this.opening || this.away || !(w.armed || w.reopens) || m.paused || m.ended || nearEnd || document.hidden) {
      w.time = -1;
      w.still = 0;
      w.flowing = 0;
      return;
    }
    const time = m.currentTime;
    const data = `${bufferedEnd(m.buffered)}:${this.fragment?.sn ?? ''}:${this.fragment?.stats.loaded ?? ''}`;
    const first = w.time < 0;
    const moved = !first && time !== w.time;
    const loading = !first && data !== w.data;
    w.time = time;
    w.data = data;
    w.flowing = moved ? w.flowing + 1 : 0;
    // Seeks and stream switches jump the clock once; only playback moves it every second.
    if (w.flowing === 10) w.reopens = 0;
    if (w.flowing === 60) {
      this.netRetries = 0;
      this.mediaRecoveries = 0;
    }
    if (first || moved || loading) {
      w.still = 0;
      return;
    }
    const limit = !w.reopens && this.events.together?.() ? TOGETHER_STALL_SECONDS : STALL_SECONDS;
    if (++w.still < limit) return;
    w.still = 0;
    const s = this.stream;
    if (w.reopens >= 1) {
      this.broke(s.engine === 'native' ? 'network' : s.engine, s);
      return;
    }
    w.reopens++;
    console.warn('[seedy] playback stalled, opening the stream again at', this.position());
    this.change({}).catch(() => this.broke('network', s));
  }

  private destroyHls() {
    if (this.hls) {
      try { this.hls.destroy(); } catch { /* already gone */ }
      this.hls = null;
    }
  }

  /* Report the stop, end any transcode and release the element. Safe to call more than once. */
  stop(opts: { ended?: boolean; failed?: boolean } = {}) {
    if (this.stopped) return;
    const s = this.stream;
    const body = s ? this.body() : null;
    this.stoppedAt = this.position();
    this.stopped = true;
    this.seq++;
    this.dropNext();
    if (this.away) {
      window.clearTimeout(this.away.timer);
      this.away = null;
      this.events.onAway?.(false);
    }
    window.clearInterval(this.progressTimer);
    window.clearInterval(this.pingTimer);
    window.clearInterval(this.stallTimer);
    this.media.removeEventListener('playing', this.onPlaying);
    this.media.removeEventListener('waiting', this.onWaiting);
    this.el.removeEventListener('error', this.onMediaError);
    this.clearPendingSeek();
    window.clearInterval(this.cushionTimer);
    if (s && body) {
      if (opts.ended && this.runtime) body.PositionTicks = secondsToTicks(this.runtime);
      if (opts.failed) body.Failed = true;
      const reported = this.started ? reportPlaybackStopped(body) : undefined;
      if (s.method !== 'DirectPlay') void stopEncoding(s.playSessionId);
      /* A live stream closes with the stop report once playback has started, else on its own. */
      if (s.source.LiveStreamId) trackClose(reported ?? closeLiveStream(s.source.LiveStreamId));
    }
    this.destroyHls();
    // The experimental player stays on its last frame (the end-of-movie tile shows it) until released.
    this.soft?.pause();
    this.remux?.pause();
  }

  /* Detach from the element once nothing else will use it. */
  release() {
    this.stop();
    this.dropSoft();
    this.dropRemux();
    try {
      this.el.pause();
      this.el.srcObject = null;
      this.el.removeAttribute('src');
      this.el.load();
    } catch { /* element already gone */ }
  }
}

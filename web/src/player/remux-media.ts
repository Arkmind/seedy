import type { MediaSource as JellyfinSource } from '../api/types';
import { MEDIA_EVENTS, type MediaLike } from './media';

declare const __LUMEN_VERSION__: string;

/* Repackaging in the browser: Lumen (https://github.com/LK59/lumen, AGPL-3.0, built by web/vite/lumen.ts) reads the
   file the server sends as it is, rewrites it for the page's own <video> through MediaSource, and converts only the
   sound this browser can't play (in a worker, then with the browser's own encoder). The picture is decoded by the
   browser, HDR included. RemuxMedia dresses one playback as a media element for the player: seeks go through Lumen, a
   lost source is reopened where it was, and when that keeps failing it stops with an error so the player can hand the
   film to the server. */

/* The part of lumen-core's API Seedy uses (its src/index.ts is the contract). */
interface LumenTrack { number: number; codecId: string; language: string | null; name: string | null; isDefault: boolean }
interface LumenPlayback {
  readonly position: number;
  /* How far the element's clock runs behind the file's (frames reordered before display): about 0.2 s on HEVC. */
  readonly presentationDelay: number;
  readonly lost: boolean;
  readonly seekPending: boolean;
  seek(seconds: number): Promise<void>;
  openingHold(): Promise<void> | null;
  nextKeyframeAfter(seconds: number): number | null;
  destroy(): void;
}
interface LumenProbe {
  readonly audioTracks: LumenTrack[];
  start(video: HTMLVideoElement): Promise<LumenPlayback>;
  discard(): void;
}
interface LumenCore {
  configureHost(host: { build?: string; rangeRefused?: ((status: number) => void) | null }): void;
  probePlaybackPath(options: {
    streamUrl: string;
    startSeconds: number;
    knownSize?: number | null;
    fileVersion?: string | null;
    videoRangeType?: string | null;
    startPaused?: boolean;
    pickAudioTrack?: (tracks: LumenTrack[]) => number | null;
    onError: (message: string, kind?: 'network' | 'playback') => void;
    onWarning?: (warning: { code: string; detail?: string }) => void;
  }): Promise<LumenProbe>;
  NetworkUnavailable: abstract new (...args: never[]) => Error;
  SessionEnded: abstract new (...args: never[]) => Error;
}

const coreUrl = () => new URL(`${import.meta.env.BASE_URL}assets/lumen-${__LUMEN_VERSION__}/lumen-core.js`, document.baseURI).href;

/* The playback the server's refusals go to (Lumen's host settings are page-wide). */
let active: RemuxMedia | null = null;

let core: Promise<LumenCore> | null = null;
function loadCore(): Promise<LumenCore> {
  core ??= import(/* @vite-ignore */ coreUrl()).then((m: LumenCore) => {
    m.configureHost({ build: __LUMEN_VERSION__, rangeRefused: (status) => active?.refused(status) });
    countReads();
    return m;
  });
  core.catch(() => { core = null; });
  return core;
}

/* Lumen says when a piece of the film is in, not how it's coming along: pieces of up to 8 MB, several at a time, take
   most of a minute on a slow line. Its requests for the film are counted on their way through. */
function countReads() {
  const plain = window.fetch.bind(window);
  window.fetch = async (input, init) => {
    const res = await plain(input, init);
    const reader = active;
    if (!reader?.reads(input) || res.status !== 206 || !res.body) return res;
    const counted = res.body.pipeThrough(new TransformStream<Uint8Array, Uint8Array>({
      transform(part, out) {
        reader.received += part.byteLength;
        out.enqueue(part);
      }
    }));
    return new Response(counted, { status: res.status, statusText: res.statusText, headers: res.headers });
  };
}

/* What Lumen opens: the server's address for the file as it is, the file as the server describes it, and the
   audio track picked there. */
export interface RemuxTarget {
  url: string;
  source: JellyfinSource;
  audioIndex?: number;
}

/* An opened probe, waiting for an element, and where its errors go once it plays. */
export interface PreparedRemux {
  probe: LumenProbe;
  hooks: { onError: (message: string, kind?: 'network' | 'playback') => void };
}

/* The file's own audio tracks in file order, against Lumen's: the nth internal audio stream is the nth audio track
   (Jellyfin numbers external files first). Null lets Lumen pick when the two lists don't line up. */
function trackFor(source: JellyfinSource, audioIndex: number | undefined, tracks: LumenTrack[]): number | null {
  const own = (source.MediaStreams ?? []).filter((m) => m.Type === 'Audio' && !m.IsExternal).sort((a, b) => a.Index - b.Index);
  const rank = own.findIndex((a) => a.Index === audioIndex);
  return rank >= 0 && own.length === tracks.length ? tracks[rank].number : null;
}

async function prepare(t: RemuxTarget, startSeconds: number, startPaused: boolean): Promise<PreparedRemux> {
  const lumen = await loadCore();
  const hooks: PreparedRemux['hooks'] = { onError: () => undefined };
  const video = (t.source.MediaStreams ?? []).find((m) => m.Type === 'Video');
  const probe = await lumen.probePlaybackPath({
    streamUrl: t.url,
    startSeconds,
    knownSize: t.source.Size ?? null,
    fileVersion: t.source.ETag ?? null,
    videoRangeType: video?.VideoRangeType ?? null,
    startPaused,
    pickAudioTrack: (tracks) => trackFor(t.source, t.audioIndex, tracks),
    onError: (message, kind) => hooks.onError(message, kind),
    onWarning: (w) => console.info('[seedy] lumen:', w.code, w.detail ?? '')
  });
  return { probe, hooks };
}

/* Files Lumen declined, by source and audio track, so the question isn't paid for again for a while. */
const declined = new Map<string, number>();
const DECLINED_MS = 10 * 60_000;

/* Opens [t] at [startSeconds] for Lumen, or null when it declines the file (it says why in the console). A network
   failure says nothing about the file and isn't remembered. [paused]: Lumen won't start it by itself. */
export async function probeRemux(t: RemuxTarget, startSeconds: number, paused: boolean): Promise<PreparedRemux | null> {
  const key = `${t.source.Id}:${t.audioIndex ?? ''}`;
  if ((declined.get(key) ?? 0) > Date.now()) return null;
  try {
    return await prepare(t, startSeconds, paused);
  } catch (e) {
    const lumen = await core?.catch(() => null);
    const aboutFile = !!lumen && !(e instanceof lumen.NetworkUnavailable || e instanceof lumen.SessionEnded);
    if (aboutFile) declined.set(key, Date.now() + DECLINED_MS);
    console.info('[seedy] lumen declined this file:', e instanceof Error ? e.message : e);
    return null;
  }
}

/* While opening or reopening, the element's events are about an empty element: kept from the player. */
const QUIET = new Set(['timeupdate', 'durationchange', 'loadedmetadata', 'play', 'pause', 'ended', 'seeking', 'seeked', 'progress', 'resize']);
/* At most this many reopenings in this window (Lumen's own Jellyfin plugin's bounds), and a loss within SAME_PLACE
   seconds of the last one reopens past the next keyframe. */
const MAX_REOPENS = 3;
const REOPEN_WINDOW_MS = 3 * 60_000;
const SAME_PLACE = 2;
/* The server refusing the file this many times this close together: hand over at once (Lumen would wait for the
   network, and the server can convert). */
const REFUSALS = 4;
const REFUSAL_WINDOW_MS = 10_000;

function bufferedAt(r: TimeRanges, t: number): boolean {
  for (let i = 0; i < r.length; i++) if (r.start(i) <= t && t < r.end(i) - 0.5) return true;
  return false;
}

export class RemuxMedia extends EventTarget implements MediaLike {
  error: { message: string } | null = null;
  /* The bytes of the file that came in so far. */
  received = 0;
  private playback: LumenPlayback | null = null;
  /* Where it is about to play from, while the element doesn't know yet (opening, reopening). */
  private landing: number | null;
  /* A seek Lumen is serving: the element only gets there once the media has arrived. */
  private seekTarget: number | null = null;
  /* The viewer wants it playing (play() waits for the first picture of an opening). */
  private wantPlay = false;
  private holding = false;
  private reopening = false;
  private reopens: { at: number; seconds: number }[] = [];
  private refusals = { count: 0, at: 0 };
  private lastTime: number;
  private lastDuration = NaN;
  private destroyed = false;
  private readonly unbind: () => void;

  constructor(private readonly video: HTMLVideoElement, private readonly target: RemuxTarget, startSeconds: number) {
    super();
    this.landing = startSeconds;
    this.lastTime = startSeconds;
    const forward = (e: Event) => {
      if (this.destroyed) return;
      if (this.landing !== null && !this.settle(e.type === 'playing')) {
        if (!QUIET.has(e.type)) this.dispatchEvent(new Event(e.type));
        return;
      }
      if (e.type === 'timeupdate' && !video.seeking) this.lastTime = video.currentTime;
      if (e.type === 'durationchange' && Number.isFinite(video.duration)) this.lastDuration = video.duration;
      this.dispatchEvent(new Event(e.type));
    };
    MEDIA_EVENTS.forEach((t) => video.addEventListener(t, forward));
    video.addEventListener('canplay', forward);
    const onVisible = () => {
      if (document.visibilityState !== 'visible') return;
      // An iPhone may close a background page's media source without an error: looked at on return, and a little
      // after (the closing sometimes follows the event).
      const look = () => { if (this.playback?.lost) this.lose('back to the foreground'); };
      look();
      window.setTimeout(look, 400);
    };
    document.addEventListener('visibilitychange', onVisible);
    this.unbind = () => {
      MEDIA_EVENTS.forEach((t) => video.removeEventListener(t, forward));
      video.removeEventListener('canplay', forward);
      document.removeEventListener('visibilitychange', onVisible);
    };
  }

  /* Landed: the element's clock is the film's again, and what the player missed meanwhile is told once. */
  private settle(playing = false): boolean {
    const at = this.landing;
    if (at === null) return true;
    if (!this.playback || this.reopening) return false;
    const there = playing || (this.video.readyState >= HTMLMediaElement.HAVE_CURRENT_DATA && Math.abs(this.video.currentTime - at) < 3);
    if (!there) return false;
    this.landing = null;
    ['loadedmetadata', 'durationchange', 'timeupdate'].forEach((t) => this.dispatchEvent(new Event(t)));
    return true;
  }

  /* Starts [prepared], opened at [at], on the element (resolves once Lumen has attached its source). */
  async start(prepared: PreparedRemux, at: number) {
    prepared.hooks.onError = (message, kind) => {
      if (!this.destroyed) this.lose(kind === 'network' ? 'network' : message);
    };
    if (this.destroyed) { prepared.probe.discard(); return; }
    active = this;
    const playback = await prepared.probe.start(this.video);
    if (this.destroyed) { playback.destroy(); return; }
    this.playback = playback;
    // A seek asked for while it was opening.
    if (this.landing !== null && Math.abs(this.landing - at) > 0.5) void playback.seek(this.landing);
    const hold = playback.openingHold();
    if (hold) {
      this.holding = true;
      void hold.finally(() => {
        this.holding = false;
        if (this.wantPlay && !this.destroyed && this.playback === playback) void this.video.play().catch(() => undefined);
      });
    } else if (this.wantPlay) {
      void this.video.play().catch(() => undefined);
    }
    this.settle();
  }

  reads(input: RequestInfo | URL): boolean { return input === this.target.url; }

  /* How far subtitles timed on the file must wait to match the picture. */
  get subtitleDelay(): number {
    return this.playback?.presentationDelay ?? 0;
  }

  /* The source died (Lumen ran out of retries, or the system closed it): reopen where the film was, a few times. */
  private lose(why: string) {
    if (this.reopening || this.destroyed) return;
    void this.reopen(why).then((ok) => {
      if (!ok) this.fail(`Lumen gave up: ${why}`);
    });
  }

  private async reopen(why: string): Promise<boolean> {
    const now = performance.now();
    this.reopens = this.reopens.filter((r) => now - r.at < REOPEN_WINDOW_MS);
    if (this.reopens.length >= MAX_REOPENS) return false;
    let seconds = this.landing ?? (this.playback && this.playback.position > 0 ? this.playback.position : this.lastTime);
    const last = this.reopens[this.reopens.length - 1];
    if (last && Math.abs(last.seconds - seconds) < SAME_PLACE) seconds = this.playback?.nextKeyframeAfter(seconds) ?? seconds;
    this.reopens.push({ at: now, seconds });
    const paused = !this.wantPlay;
    console.warn(`[seedy] lumen: reopening (${why}) at ${seconds.toFixed(1)} s`);
    this.reopening = true;
    this.landing = seconds;
    this.closePlayback();
    try {
      if (navigator.onLine === false) await new Promise((r) => window.addEventListener('online', r, { once: true }));
      if (this.destroyed) return true;
      const prepared = await prepare(this.target, seconds, paused);
      this.reopening = false;
      await this.start(prepared, seconds);
      return true;
    } catch (e) {
      console.warn('[seedy] lumen: could not reopen', e);
      return false;
    } finally {
      this.reopening = false;
    }
  }

  /* The server answered a range with something else (403, 500…). A proxy with no server behind it (502, 504) or a
     server still starting (503) refuses nothing: Lumen tries again, playing what it has meanwhile. */
  refused(status: number) {
    if (status >= 502 && status <= 504) return;
    const now = performance.now();
    this.refusals = { count: now - this.refusals.at > REFUSAL_WINDOW_MS ? 1 : this.refusals.count + 1, at: now };
    if (this.refusals.count === REFUSALS) this.fail(`the server refuses the file (${status})`);
  }

  private fail(message: string) {
    if (this.destroyed || this.error) return;
    console.warn('[seedy] lumen:', message);
    this.error = { message };
    this.dispatchEvent(new Event('error'));
  }

  private closePlayback() {
    const p = this.playback;
    this.playback = null;
    this.seekTarget = null;
    this.holding = false;
    try { p?.destroy(); } catch (e) { console.warn('[seedy] lumen: closing', e); }
  }

  destroy() {
    if (this.destroyed) return;
    this.destroyed = true;
    if (active === this) active = null;
    this.unbind();
    this.closePlayback();
  }

  get currentTime() {
    if (this.landing !== null) return this.landing;
    if (this.seekTarget !== null) {
      if (this.playback?.seekPending) return this.seekTarget;
      this.seekTarget = null;
    }
    return this.video.currentTime;
  }

  set currentTime(seconds: number) {
    const p = this.playback;
    if (this.landing !== null) {
      // Opening or reopening: it lands there instead.
      this.landing = seconds;
      if (p && !this.reopening) void p.seek(seconds);
      return;
    }
    if (!p) return;
    // Already loaded: moving the playhead is enough (Lumen serves that from its buffer); its seek() empties the
    // buffers and reads again.
    if (!p.seekPending && !this.video.seeking && bufferedAt(this.video.buffered, seconds)) {
      this.seekTarget = null;
      this.video.currentTime = seconds;
      return;
    }
    this.seekTarget = seconds;
    void p.seek(seconds);
  }

  get duration() {
    return Number.isFinite(this.video.duration) && this.landing === null ? this.video.duration : this.lastDuration;
  }

  get paused() { return this.holding || this.reopening || !this.playback ? !this.wantPlay : this.video.paused; }
  get ended() { return this.landing === null && this.video.ended; }
  get volume() { return this.video.volume; }
  set volume(v: number) { this.video.volume = v; }
  get muted() { return this.video.muted; }
  set muted(v: boolean) { this.video.muted = v; }
  get playbackRate() { return this.video.playbackRate; }
  set playbackRate(v: number) { this.video.playbackRate = v; }
  get buffered() { return this.video.buffered; }
  get videoWidth() { return this.video.videoWidth; }
  get videoHeight() { return this.video.videoHeight; }

  play(): Promise<void> {
    this.wantPlay = true;
    // An opening from the start plays with its first picture, not before (Lumen's openingHold).
    if (this.holding || this.reopening || !this.playback) return Promise.resolve();
    return this.video.play();
  }

  pause() {
    this.wantPlay = false;
    this.video.pause();
  }
}

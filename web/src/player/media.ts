/* What the player drives: the page's <video> element, or the experimental player standing in for it
   (soft-media.ts). Both answer the same HTMLMediaElement properties and events. */

export interface MediaLike extends EventTarget {
  currentTime: number;
  readonly duration: number;
  readonly paused: boolean;
  readonly ended: boolean;
  volume: number;
  muted: boolean;
  playbackRate: number;
  readonly buffered: TimeRanges;
  readonly videoWidth: number;
  readonly videoHeight: number;
  play(): Promise<void>;
  pause(): void;
}

export const MEDIA_EVENTS = [
  'timeupdate', 'progress', 'durationchange', 'loadedmetadata', 'resize', 'play', 'pause', 'playing', 'waiting',
  'seeking', 'seeked', 'canplay', 'volumechange', 'ratechange', 'ended'
] as const;

/* One target for the player's listeners while each stream picks its engine. Volume, mute and speed carry over. */
export class MediaBridge extends EventTarget implements MediaLike {
  private cur: MediaLike;
  private unbind: () => void = () => undefined;
  /* Held back until more is loaded (hold): whether it should play, meanwhile. */
  private held: { play: boolean } | null = null;

  constructor(public video: HTMLVideoElement) {
    super();
    this.cur = video;
    this.bind(video);
  }

  get current(): MediaLike { return this.cur; }

  use(next: MediaLike) {
    if (next === this.cur) return;
    const prev = this.cur;
    this.held = null;
    this.unbind();
    next.volume = prev.volume;
    next.muted = prev.muted;
    next.playbackRate = prev.playbackRate;
    this.cur = next;
    this.bind(next);
  }

  /* The page's other <video>, at the same moment of the same title, takes over from what plays: to the player it's the
     same video going on, or still loading when it isn't [playing] yet. */
  takeOver(next: HTMLVideoElement, playing: boolean) {
    this.video = next;
    this.use(next);
    ['durationchange', 'resize', 'progress', playing ? 'playing' : 'waiting'].forEach((t) => this.dispatchEvent(new Event(t)));
  }

  /* From now on play() waits for release(), which plays if it was asked for. To the player it's loading all the while. */
  hold() { this.held ??= { play: false }; }
  release() {
    const { held } = this;
    this.held = null;
    if (held?.play) void this.cur.play().catch(() => undefined);
  }

  private bind(m: MediaLike) {
    const forward = (e: Event) => {
      if (!(this.held && e.type === 'canplay')) this.dispatchEvent(new Event(e.type));
    };
    MEDIA_EVENTS.forEach((t) => m.addEventListener(t, forward));
    this.unbind = () => MEDIA_EVENTS.forEach((t) => m.removeEventListener(t, forward));
  }

  get currentTime() { return this.cur.currentTime; }
  set currentTime(v: number) { this.cur.currentTime = v; }
  get duration() { return this.cur.duration; }
  get paused() { return this.held ? !this.held.play : this.cur.paused; }
  get ended() { return this.cur.ended; }
  get volume() { return this.cur.volume; }
  set volume(v: number) { this.cur.volume = v; }
  get muted() { return this.cur.muted; }
  set muted(v: boolean) { this.cur.muted = v; }
  get playbackRate() { return this.cur.playbackRate; }
  set playbackRate(v: number) { this.cur.playbackRate = v; }
  get buffered() { return this.cur.buffered; }
  get videoWidth() { return this.cur.videoWidth; }
  get videoHeight() { return this.cur.videoHeight; }
  play() {
    if (!this.held) return this.cur.play();
    this.held.play = true;
    this.dispatchEvent(new Event('play'));
    return Promise.resolve();
  }
  pause() {
    if (this.held?.play) {
      this.held.play = false;
      this.dispatchEvent(new Event('pause'));
    }
    this.cur.pause();
  }
}

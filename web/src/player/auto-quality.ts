/* What "Auto" does about the connection: when the picture stops for want of data, it asks for a stream that fits what
   the connection carries; once the connection has been clearly better for a while, for a better one. The server can't
   switch without a break in the picture, so going down waits for a break that is there anyway, and going up is rare.
   The Android app follows the same rules (AutoQuality.kt in android/player): change both. Rates are in bits per second
   and times in milliseconds, from performance.now(). */

/* The transfer time looked at: long enough that a short dip in the Wi-Fi doesn't count for much. */
const WINDOW_MS = 30_000;
const STALE_MS = 90_000;
/* What it takes to tell how fast a connection is. */
const ENOUGH_MS = 3000;
const ENOUGH_BYTES = 4_000_000;
const SILENT_MS = 3000;

/* Below this the picture isn't worth it: it rather waits. */
const LOWEST = 1_000_000;
/* Opening or seeking, data coming in all this time without a picture yet. */
const PATIENCE_MS = 5000;
const RETRY_MS = 15_000;
/* This many times dry in this long is too often, whatever the connection seems to carry. */
const DRIES = 3;
const DRIES_MS = 180_000;
export const RAISE_AFTER_MS = 120_000;
const RAISE_FAILED_MS = 300_000;
const RAISE_AT_MOST_MS = 1_800_000;

/* How fast the stream came in lately, from the time bytes were on their way: waiting for the server to convert, or for
   the buffer to need more, says nothing about the connection. */
export class LinkSpeed {
  private samples: { at: number; ms: number; bytes: number }[] = [];
  private silentMs = 0;

  /* Nothing arrives any more on an open transfer: the connection dropped, which isn't a slow one. */
  get silent(): boolean { return this.silentMs >= SILENT_MS; }

  add(now: number, ms: number, bytes: number) {
    if (!bytes) {
      this.silentMs += ms;
      return;
    }
    // A short gap is part of how the connection does; a long one was an outage, and isn't counted.
    this.samples.push({ at: now, ms: ms + (this.silent ? 0 : this.silentMs), bytes });
    this.silentMs = 0;
    while (this.samples.length > 1 && this.total('ms') - this.samples[0].ms >= WINDOW_MS) this.samples.shift();
  }

  /* Bits per second, or null until enough came in to tell. */
  bps(now: number): number | null {
    while (this.samples.length && now - this.samples[0].at > STALE_MS) this.samples.shift();
    const ms = this.total('ms');
    const bytes = this.total('bytes');
    if (ms <= 0 || (ms < ENOUGH_MS && bytes < ENOUGH_BYTES)) return null;
    return (bytes * 8000) / ms;
  }

  private total(what: 'ms' | 'bytes'): number {
    return this.samples.reduce((n, s) => n + s[what], 0);
  }
}

/* What plays, for AutoQuality.next. */
export interface Playing {
  /* For data, while it should play. */
  waiting: boolean;
  /* What the stream takes. */
  need: number;
  /* The most the settings allow. */
  most: number;
  /* A better stream is worth asking for: not when the file already plays as it is. */
  canRaise: boolean;
}

export class AutoQuality {
  /* The most Auto asks for now; null: as good as the settings allow. */
  cap: number | null = null;

  private readonly steps: number[];
  private readonly link = new LinkSpeed();
  /* The picture was up since the stream opened or was moved: waiting again means it ran dry. */
  private up = false;
  private ranDry = false;
  /* The transfer time spent waiting for the picture. */
  private waitedMs = 0;
  private dries: number[] = [];
  private changedAt = 0;
  private triedAt = -Infinity;
  private raisedAt = -Infinity;
  private holdMs = RAISE_AFTER_MS;

  /* [rates]: the bitrates to choose from, highest first. */
  constructor(rates: number[]) {
    this.steps = rates.filter((r) => r >= LOWEST);
  }

  /* What the connection carried lately; null until there's enough to tell. */
  speed(now: number): number | null { return this.link.bps(now); }

  /* Starts with what an earlier title found out on this connection. */
  start(known: number | null, now: number) {
    this.cap = known;
    this.changedAt = now;
  }

  /* Another stream opens, or the video goes elsewhere in it: the wait that follows isn't the connection's doing. */
  moved() {
    this.up = false;
    this.ranDry = false;
    this.waitedMs = 0;
  }

  /* What came in, whatever the player is doing. */
  received(now: number, ms: number, bytes: number) {
    if (ms > 0 || bytes > 0) this.link.add(now, ms, bytes);
    if (!this.up) this.waitedMs += ms;
  }

  /* Told every second or so while the video should play. The new most to ask for, or null to stay. */
  next(now: number, p: Playing): number | null {
    if (!p.waiting) {
      this.up = true;
      this.ranDry = false;
      this.waitedMs = 0;
      return p.canRaise ? this.raise(now, p) : null;
    }
    if (this.up) {
      this.up = false;
      this.ranDry = true;
      this.waitedMs = 0;
      this.dries.push(now);
    }
    if (!this.ranDry && this.waitedMs < PATIENCE_MS) return null;
    return this.lower(now, p);
  }

  private lower(now: number, { need, most }: Playing): number | null {
    if (now - this.triedAt < RETRY_MS || this.link.silent) return null;
    const speed = this.link.bps(now);
    if (speed === null) return null;
    this.dries = this.dries.filter((at) => now - at <= DRIES_MS);
    const less = need * 0.95;
    const fits = this.steps.find((s) => s <= speed * 0.8) ?? this.steps[this.steps.length - 1];
    // It may fit and yet keep running dry (a file with heavy scenes, a connection that comes and goes).
    const to = fits < less ? fits : this.dries.length >= DRIES ? this.steps.find((s) => s < less) : undefined;
    return to !== undefined && to < Math.min(this.cap ?? Infinity, most) ? to : null;
  }

  private raise(now: number, { need, most }: Playing): number | null {
    const from = this.cap;
    if (from === null || from >= most) return null;
    if (now - Math.max(this.changedAt, this.triedAt, this.dries[this.dries.length - 1] ?? this.changedAt) < this.holdMs) return null;
    // The stream takes less than it may: it's already as good as it gets.
    if (need < from * 0.8) return null;
    const speed = this.link.bps(now);
    const fits = speed === null ? undefined : this.steps.find((s) => s <= speed * 0.65);
    if (fits === undefined) return null;
    const to = Math.min(fits, most);
    return to >= from * 1.5 || (to === most && to > from) ? to : null;
  }

  /* The stream is to play at most at [to] from now on. */
  changed(to: number, now: number) {
    if (to < (this.cap ?? Infinity)) {
      // Going up was too much: it waits longer before it tries again.
      if (now - this.raisedAt < RAISE_FAILED_MS) this.holdMs = Math.min(this.holdMs * 2, RAISE_AT_MOST_MS);
    } else {
      this.raisedAt = now;
    }
    this.cap = to < this.steps[0] ? to : null;
    this.changedAt = now;
    this.dries = [];
    this.moved();
  }

  /* The server gave no other stream: this one goes on as [was], and it's asked again a little later. */
  refused(was: number | null, now: number) {
    this.cap = was;
    this.triedAt = now;
  }
}

/* The widest picture worth converting to at [bps]: fewer, cleaner pixels rather than a blocky full picture. */
export const widthFor = (bps: number): number | null => (bps >= 5_000_000 ? null : bps >= 2_000_000 ? 1280 : 854);

/* What Auto came down to holds for the titles started within this long in this tab (a refresh included), until the
   connection drops: what comes back may be another network. */
const KNOWN_KEY = 'seedy.autoQuality';
const KNOWN_MS = 3_600_000;

export function knownCap(): number | null {
  try {
    const k = JSON.parse(sessionStorage.getItem(KNOWN_KEY) ?? 'null') as { cap: number; at: number } | null;
    return k && Date.now() - k.at < KNOWN_MS ? k.cap : null;
  } catch {
    return null;
  }
}

export function rememberCap(cap: number | null) {
  try {
    if (cap === null) sessionStorage.removeItem(KNOWN_KEY);
    else sessionStorage.setItem(KNOWN_KEY, JSON.stringify({ cap, at: Date.now() }));
  } catch { /* storage blocked: the next title finds out by itself */ }
}

globalThis.addEventListener?.('offline', () => rememberCap(null));

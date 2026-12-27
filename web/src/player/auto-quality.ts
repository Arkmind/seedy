/* What "Auto" does about the connection: when what's loaded ahead runs out, it asks for a stream that fits what the
   connection carries; once the connection has been clearly better for a while, for a better one. It settles: a better
   stream that turned out too much sends it back to the one that worked, and isn't tried again unless the connection got
   better still. The Android app follows the same rules (AutoQuality.kt in android/player): change both. Rates are in bits per second
   and times in milliseconds, from performance.now(). */

/* The transfer time looked at: long enough that a short dip in the Wi-Fi doesn't count for much. */
const WINDOW_MS = 30_000;
const LATELY_MS = 5000;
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
/* Less than this loaded ahead, and getting less for SLOW_MS: another stream while there's time. */
const LOW_MS = 15_000;
const SLOW_MS = 3000;
/* Not told anything for this long: it was paused. */
const PAUSED_MS = 5000;
/* This many times dry in this long is too often, whatever the connection seems to carry. */
const DRIES = 3;
const DRIES_MS = 180_000;
export const RAISE_AFTER_MS = 120_000;
const RAISE_FAILED_MS = 300_000;
const RAISE_AT_MOST_MS = 1_800_000;
/* What the connection must carry for a better stream, over what that one takes. */
const RAISE_MARGIN = 1.2;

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

  /* The same over the last [over] of transfer only, when that's less: a connection that just got slower. */
  atWorst(now: number, over = LATELY_MS): number | null {
    const all = this.bps(now);
    let ms = 0;
    let bytes = 0;
    for (let i = this.samples.length - 1; all !== null && i >= 0; i--) {
      ms += this.samples[i].ms;
      bytes += this.samples[i].bytes;
      if (ms >= over) return Math.min(all, (bytes * 8000) / ms);
    }
    return all;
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
  /* What the file takes, when only the limit keeps the server from sending it as it is. */
  file?: number;
  /* What's loaded past the picture, in milliseconds, when it's known. */
  ahead?: number;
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
  private triedAt = -Infinity;
  private holdMs = RAISE_AFTER_MS;
  /* How long it has played without running dry or changing; a pause starts it over (what came in before it is old). */
  private steadyMs = 0;
  private toldAt = 0;
  /* Since when little is loaded ahead and it's getting less, and how much there was. */
  private slow: { since: number; ahead: number } | null = null;
  /* The last time it went up: when, from what, and what the connection seemed to carry. */
  private raised = { at: -Infinity, from: 0, speed: 0 };
  /* What it went up to that was too much, when that showed, and what the connection had seemed to carry. */
  private tooMuch = { rate: Infinity, at: -Infinity, speed: 0 };

  /* [rates]: the bitrates to choose from, highest first. */
  constructor(rates: number[]) {
    this.steps = rates.filter((r) => r >= LOWEST);
  }

  /* What the connection carries; null until there's enough to tell. */
  speed(now: number): number | null { return this.link.atWorst(now, SLOW_MS); }

  /* Starts with what an earlier title found out on this connection. */
  start(known: number | null, now: number) {
    this.cap = known;
    this.toldAt = now;
    this.steadyMs = 0;
  }

  /* Another stream opens, or the video goes elsewhere in it: the wait that follows isn't the connection's doing. */
  moved() {
    this.up = false;
    this.ranDry = false;
    this.waitedMs = 0;
    this.slow = null;
  }

  /* What came in, whatever the player is doing. */
  received(now: number, ms: number, bytes: number) {
    if (ms > 0 || bytes > 0) this.link.add(now, ms, bytes);
    if (!this.up) this.waitedMs += ms;
  }

  /* Told every second or so while the video should play. The new most to ask for, or null to stay. */
  next(now: number, p: Playing): number | null {
    const since = now - this.toldAt;
    this.toldAt = now;
    if (!p.waiting) {
      this.up = true;
      this.ranDry = false;
      this.waitedMs = 0;
      this.steadyMs = since > PAUSED_MS ? 0 : this.steadyMs + since;
      // (What came in before it began to run out would make the connection look better than it is.)
      const down = this.runningOut(now, p) ? this.lower(now, p, SLOW_MS) : null;
      if (down !== null) return down;
      return p.canRaise ? this.raise(now, p) : null;
    }
    if (this.up) {
      this.up = false;
      this.ranDry = true;
      this.waitedMs = 0;
      this.steadyMs = 0;
      this.dries.push(now);
    }
    if (!this.ranDry && this.waitedMs < PATIENCE_MS) return null;
    return this.lower(now, p);
  }

  /* Little is loaded ahead and it's getting less, as the stream takes more than comes in: it's about to run dry. */
  private runningOut(now: number, { need, ahead = Infinity }: Playing): boolean {
    if (!this.slow || ahead >= this.slow.ahead) {
      this.slow = ahead < LOW_MS ? { since: now, ahead } : null;
      return false;
    }
    const speed = this.link.atWorst(now, SLOW_MS);
    return now - this.slow.since >= SLOW_MS && speed !== null && speed < need * 0.95;
  }

  private lower(now: number, { need, most }: Playing, over = LATELY_MS): number | null {
    if (now - this.triedAt < RETRY_MS || this.link.silent) return null;
    const speed = this.link.atWorst(now, over);
    if (speed === null) return null;
    this.dries = this.dries.filter((at) => now - at <= DRIES_MS);
    const less = need * 0.95;
    const fits = this.steps.find((s) => s <= speed * 0.8) ?? this.steps[this.steps.length - 1];
    let to: number | undefined;
    // Going up was too much: back to what worked, or lower.
    if (now - this.raised.at < RAISE_FAILED_MS && this.raised.from < less) to = Math.min(fits, this.raised.from);
    else if (fits < less) to = fits;
    // It should fit, yet keeps running dry (a file with heavy scenes, a connection that comes and goes).
    else if (this.dries.length >= DRIES) to = this.steps.find((s) => s < less);
    return to !== undefined && to < Math.min(this.cap ?? Infinity, most) ? to : null;
  }

  private raise(now: number, { need, most, file }: Playing): number | null {
    const from = this.cap;
    if (from === null || from >= most) return null;
    if (this.steadyMs < this.holdMs) return null;
    // The stream takes less than it may: it's already as good as it gets.
    if (need < from * 0.8) return null;
    const speed = this.link.atWorst(now);
    if (speed === null) return null;
    const below = now - this.tooMuch.at < RAISE_AT_MOST_MS && speed < this.tooMuch.speed * 1.5 ? this.tooMuch.rate : Infinity;
    const rates = [most, ...this.steps.filter((s) => s < most)];
    // The lowest limit that lets the file through as it is: it takes its own rate then, not all it may.
    const whole = file && file > from ? rates.filter((r) => r >= file).pop() : undefined;
    // (Played faster, everything takes more.)
    const carried = speed / RAISE_MARGIN / Math.max(1, need / from);
    return rates.find((r) => r > from && r < below && r <= (whole ?? Infinity) && (r === whole ? file! : r) <= carried) ?? null;
  }

  /* The stream is to play at most at [to] from now on. */
  changed(to: number, now: number) {
    const was = this.cap ?? Infinity;
    if (to >= was) {
      this.raised = { at: now, from: was, speed: this.link.bps(now) ?? 0 };
    } else if (now - this.raised.at < RAISE_FAILED_MS) {
      // Going up was too much: it waits longer before it tries again, and not that far.
      this.holdMs = Math.min(this.holdMs * 2, RAISE_AT_MOST_MS);
      this.tooMuch = { rate: was, at: now, speed: this.raised.speed };
      this.raised.at = -Infinity;
    } else {
      // The last time it went up did work.
      this.holdMs = RAISE_AFTER_MS;
    }
    this.cap = to < this.steps[0] ? to : null;
    this.steadyMs = 0;
    this.dries = [];
    this.moved();
  }

  /* The server gave no other stream: this one goes on as [was], and it's asked again a little later. */
  refused(was: number | null, now: number) {
    this.cap = was;
    this.triedAt = now;
    this.steadyMs = 0;
    // A better one that never came says nothing about the connection.
    this.raised.at = -Infinity;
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

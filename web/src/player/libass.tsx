import { useEffect, useRef } from 'preact/hooks';
import type JASSUB from 'jassub';
import type { ASSEvent, ASSStyle } from 'jassub/dist/worker/util';
import type { MediaLike } from './media';

declare const __JASSUB_DIR__: string;

/* libass built for WebAssembly (JASSUB) draws the styled subtitles Seedy's own renderer can't: animation, karaoke,
   clips, blur… (needsLibass in ass.ts). It's served from assets/jassub-<version>-r<n>/ (vite/jassub.ts) and loaded the first
   time such a script plays; it draws in a worker, frame by frame with the video. */

const base = () => new URL(`${import.meta.env.BASE_URL}assets/${__JASSUB_DIR__}/`, document.baseURI).href;
let lib: Promise<typeof JASSUB> | null = null;

function loadJassub(): Promise<typeof JASSUB> {
  lib ??= import(/* @vite-ignore */ base() + 'jassub.js').then((m: { default: typeof JASSUB }) => m.default);
  lib.catch(() => { lib = null; });
  return lib;
}

/* JASSUB's fallback font (Liberation Sans), handed to libass with the file's own fonts. libass falls back to it for a
   font the file doesn't pack (Jellyfin renames Arial to "Arial Unicode MS"); left to JASSUB, it's fetched only once
   libass asks, so the first frame that needs it goes without those lines (and stays so while paused). */
const FALLBACK_FAMILY = 'liberation sans';
let fallback: Promise<ArrayBuffer> | null = null;

function fallbackFont(): Promise<ArrayBuffer | null> {
  fallback ??= fetch(base() + 'default.woff2').then((res) => {
    if (!res.ok) throw new Error(`fallback font: ${res.status}`);
    return res.arrayBuffer();
  });
  fallback.catch(() => { fallback = null; });
  return fallback.catch(() => null);
}

/* What the subtitles follow: the player's media (the page's <video>, or the experimental player standing in for it),
   and the seconds to add to its clock for the script's time (where a converted stream starts, less the subtitle delay). */
export interface SubClock { media: { readonly current: MediaLike }; offset: number }

interface Rect { x: number; y: number; w: number; h: number }

type FrameCallback = (now: number, meta: { mediaTime: number }) => void;
type FrameVideo = HTMLVideoElement & { requestVideoFrameCallback(cb: FrameCallback): number; cancelVideoFrameCallback(id: number): void };
const framed = (m: MediaLike): m is FrameVideo => m instanceof HTMLVideoElement && 'requestVideoFrameCallback' in m;

/* Dialogue libass places by its margins: bottom-aligned, without \pos, \move, clips or drawings (signs). Raising its
   bottom margin lifts it over the player's controls while signs stay where they are. */
interface Liftable { event: ASSEvent; base: number }
interface Liftables { lines: Liftable[]; first: number }

/* libass keeps a line it already shows where it first put it, even when its margin changes: lifting re-adds the lines
   instead. They're moved to the end of libass's list once, so removing and re-adding them never shifts the others. */
async function liftables(r: JASSUB): Promise<Liftables> {
  const [styles, events] = (await Promise.all([r.renderer.getStyles(), r.renderer.getEvents()])) as [ASSStyle[], ASSEvent[]];
  const found: { index: number; line: Liftable }[] = [];
  events.forEach((event, index) => {
    const style = styles[event.Style];
    if (!style || /^(banner|scroll)/i.test(event.Effect ?? '')) return;
    const tags = [...(event.Text ?? '').matchAll(/\{([^}]*)\}/g)].map((m) => m[1]).join('');
    if (/\\(?:pos|move|i?clip)\s*\(|\\p[1-9]/.test(tags)) return;
    // The first alignment tag wins. Numpad (\an), the old \a and libass's own numbers all put the bottom row at 1–3.
    const tag = /\\an?(\d{1,2})(?!\d)/.exec(tags);
    const align = tag ? Number(tag[1]) : style.Alignment;
    if (align >= 1 && align <= 3) found.push({ index, line: { event, base: event.MarginV || style.MarginV } });
  });
  // Back to front, so the indices left to remove stay right. The worker runs the calls in order.
  const calls: Promise<unknown>[] = [];
  for (let i = found.length - 1; i >= 0; i--) calls.push(r.renderer.removeEvent(found[i].index));
  for (const f of found) calls.push(r.renderer.createEvent(f.line.event));
  await Promise.all(calls);
  return { lines: found.map((f) => f.line), first: events.length - found.length };
}

/* How long libass may take to start (its worker, the WebAssembly, the fonts, the script) before Seedy gives up on it. */
const START_TIMEOUT = 30_000;

/* JASSUB never answers when its worker can't start (the browser refused the script, a thread didn't load…): its worker
   failing or a long silence counts as libass failing. */
function started(r: JASSUB): Promise<void> {
  const worker = (r as unknown as { _worker?: Worker })._worker;
  let timer = 0;
  return Promise.race([
    r.ready,
    new Promise<never>((_, reject) => {
      worker?.addEventListener('error', (e) => reject(new Error(`libass worker: ${e.message || 'failed to start'}`)), { once: true });
      timer = window.setTimeout(() => reject(new Error('libass did not start')), START_TIMEOUT);
    })
  ]).finally(() => clearTimeout(timer));
}

/* The script drawn by libass over the picture (`rect`). [onReady] once it draws, [onFail] if it can't here (an old
   browser, the files didn't load): Seedy's own renderer then stays. */
export function LibassCanvas({ source, fonts, clock, rect, minMarginV, onReady, onFail }: {
  source: string;
  fonts: Promise<ArrayBuffer[]>;
  clock: SubClock;
  rect: Rect;
  /* The bottom margin (script pixels) dialogue placed by its margins gets at least: clear of the controls, on screen. */
  minMarginV: number;
  onReady: () => void;
  onFail: () => void;
}) {
  const ref = useRef<HTMLCanvasElement>(null);
  const live = useRef({ clock, minMarginV, onReady, onFail });
  live.current = { clock, minMarginV, onReady, onFail };
  const repaint = useRef<(() => void) | null>(null);
  const relift = useRef<(() => void) | null>(null);

  useEffect(() => {
    const canvas = ref.current;
    if (!canvas) return;
    let alive = true;
    let r: JASSUB | null = null;
    let raf = 0;
    let watched: FrameVideo | null = null;
    let watchId = 0;
    let last: { t: number; w: number; h: number } | null = null;

    const draw = (t: number, w: number, h: number, force = false) => {
      if (!r || !w || !h) return;
      if (!force && last && last.t === t && last.w === w && last.h === h) return;
      last = { t, w, h };
      r.manualRender({ mediaTime: t + live.current.clock.offset, width: w, height: h, expectedDisplayTime: performance.now() }, force)
        .catch(() => undefined);
    };
    repaint.current = () => { if (last) draw(last.t, last.w, last.h, true); };
    // Dialogue margins follow minMarginV: one change at a time, always to the latest value, then a repaint (paused too).
    let lifts: Promise<Liftables> | null = null;
    let lifted = 0;
    let queue = Promise.resolve();
    const margin = (l: Liftable, min: number) => (min > l.base ? min : l.event.MarginV);
    relift.current = () => {
      queue = queue.then(async () => {
        if (!r || !lifts) return;
        const { lines, first } = await lifts;
        const min = live.current.minMarginV;
        const was = lifted;
        lifted = min;
        if (!lines.some((l) => margin(l, min) !== margin(l, was))) return;
        const calls: Promise<unknown>[] = [];
        for (let i = first + lines.length - 1; i >= first; i--) calls.push(r.renderer.removeEvent(i));
        for (const l of lines) calls.push(r.renderer.createEvent({ ...l.event, MarginV: margin(l, min) }));
        await Promise.all(calls);
        if (alive) repaint.current?.();
      }).catch(() => undefined);
    };
    const unwatch = () => {
      watched?.cancelVideoFrameCallback(watchId);
      watched = null;
    };
    // A <video> says when each frame shows (and the frame a seek lands on while paused): draw exactly then.
    const onFrame = (el: FrameVideo): FrameCallback => (_, meta) => {
      if (!alive || watched !== el) return;
      draw(meta.mediaTime, el.videoWidth, el.videoHeight);
      watchId = el.requestVideoFrameCallback(onFrame(el));
    };
    // Every screen refresh: notice the player switching engines, and follow the experimental player's clock.
    const tick = () => {
      if (!alive) return;
      const m = live.current.clock.media.current;
      if (framed(m)) {
        if (watched !== m) {
          unwatch();
          watched = m;
          watchId = m.requestVideoFrameCallback(onFrame(m));
          draw(m.currentTime, m.videoWidth, m.videoHeight);
        }
      } else {
        unwatch();
        draw(m.currentTime, m.videoWidth, m.videoHeight);
      }
      raf = requestAnimationFrame(tick);
    };

    (async () => {
      const [Jassub, files, spare] = await Promise.all([loadJassub(), fonts.catch(() => [] as ArrayBuffer[]), fallbackFont()]);
      if (!alive) return;
      // Only the file's own fonts and JASSUB's default: asking for the computer's fonts would prompt the viewer. Naming
      // the default keeps JASSUB from fetching it again; without it (it didn't load), JASSUB fetches it when needed.
      r = new Jassub({
        canvas,
        subContent: source,
        fonts: (spare ? [...files, spare] : files).map((b) => new Uint8Array(b)),
        queryFonts: false,
        ...(spare ? { defaultFont: FALLBACK_FAMILY } : {})
      });
      await started(r);
      if (!alive) return;
      // Lines in their final place before the first frame (Seedy's renderer shows meanwhile).
      lifts = liftables(r);
      relift.current?.();
      await queue;
      if (!alive) return;
      tick();
      live.current.onReady();
    })().catch((e: unknown) => {
      console.warn('Styled subtitles: libass failed, drawing them without it', e);
      if (alive) live.current.onFail();
    });

    return () => {
      alive = false;
      cancelAnimationFrame(raf);
      unwatch();
      repaint.current = null;
      relift.current = null;
      void r?.destroy().catch(() => undefined);
    };
    // A new script gets a new canvas (the caller keys it): this one is handed to the worker for good.
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, []);

  // A changed subtitle delay shows at once, paused too.
  useEffect(() => { repaint.current?.(); }, [clock.offset]);
  useEffect(() => { relift.current?.(); }, [minMarginV]);

  return <canvas ref={ref} class="pl-libass" style={{ left: rect.x + 'px', top: rect.y + 'px', width: rect.w + 'px', height: rect.h + 'px' }} />;
}

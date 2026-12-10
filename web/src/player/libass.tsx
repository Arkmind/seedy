import { useEffect, useRef } from 'preact/hooks';
import type JASSUB from 'jassub';
import type { MediaLike } from './media';

declare const __JASSUB_VERSION__: string;

/* libass built for WebAssembly (JASSUB) draws the styled subtitles Seedy's own renderer can't: animation, karaoke,
   clips, blur… (needsLibass in ass.ts). It's served from assets/jassub-<version>/ (vite/jassub.ts) and loaded the first
   time such a script plays; it draws in a worker, frame by frame with the video. */

const base = () => new URL(`${import.meta.env.BASE_URL}assets/jassub-${__JASSUB_VERSION__}/`, document.baseURI).href;
let lib: Promise<typeof JASSUB> | null = null;

function loadJassub(): Promise<typeof JASSUB> {
  lib ??= import(/* @vite-ignore */ base() + 'jassub.js').then((m: { default: typeof JASSUB }) => m.default);
  lib.catch(() => { lib = null; });
  return lib;
}

/* What the subtitles follow: the player's media (the page's <video>, or the experimental player standing in for it),
   and the seconds to add to its clock for the script's time (where a converted stream starts, less the subtitle delay). */
export interface SubClock { media: { readonly current: MediaLike }; offset: number }

interface Rect { x: number; y: number; w: number; h: number }

type FrameCallback = (now: number, meta: { mediaTime: number }) => void;
type FrameVideo = HTMLVideoElement & { requestVideoFrameCallback(cb: FrameCallback): number; cancelVideoFrameCallback(id: number): void };
const framed = (m: MediaLike): m is FrameVideo => m instanceof HTMLVideoElement && 'requestVideoFrameCallback' in m;

/* The script drawn by libass over the picture (`rect`). [onReady] once it draws, [onFail] if it can't here (an old
   browser, the files didn't load): Seedy's own renderer then stays. */
export function LibassCanvas({ source, fonts, clock, rect, onReady, onFail }: {
  source: string;
  fonts: Promise<ArrayBuffer[]>;
  clock: SubClock;
  rect: Rect;
  onReady: () => void;
  onFail: () => void;
}) {
  const ref = useRef<HTMLCanvasElement>(null);
  const live = useRef({ clock, onReady, onFail });
  live.current = { clock, onReady, onFail };
  const repaint = useRef<(() => void) | null>(null);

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
      const [Jassub, files] = await Promise.all([loadJassub(), fonts.catch(() => [] as ArrayBuffer[])]);
      if (!alive) return;
      // Only the file's own fonts and JASSUB's default: asking for the computer's fonts would prompt the viewer.
      r = new Jassub({ canvas, subContent: source, fonts: files.map((b) => new Uint8Array(b)), queryFonts: false });
      await r.ready;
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
      void r?.destroy().catch(() => undefined);
    };
    // A new script gets a new canvas (the caller keys it): this one is handed to the worker for good.
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, []);

  // A changed subtitle delay shows at once, paused too.
  useEffect(() => { repaint.current?.(); }, [clock.offset]);

  return <canvas ref={ref} class="pl-libass" style={{ left: rect.x + 'px', top: rect.y + 'px', width: rect.w + 'px', height: rect.h + 'px' }} />;
}

import type { ComponentChildren } from 'preact';
import { useEffect, useRef, useState } from 'preact/hooks';
import { t, tc, tx } from '../../lib/i18n';
import { Medu } from '../../ui/medu';
import { Sheet } from '../../ui/overlay';
import { CardKeys, Kbd } from '../../ui/kbd';
import './keys.css';

/* Settings › Controls' keyboard drawings and the keyboard tour (MeControls, KeysOnboarding and KeysOnboardingSteps
   boards). Everything here is a drawing: nothing pressed in the tour opens or plays anything. */

/* ── A small copy of Home: the bar, Continue watching and Next up ── */

const PATHS = [
  'M0 100 L90 140 L150 95 L220 135 L320 90 V180 H0Z',
  'M0 150 L80 130 L150 150 L230 120 L320 145 V180 H0Z',
  'M0 120 L60 80 L110 110 L170 60 L230 105 L320 70 V180 H0Z',
  'M0 160 Q100 135 200 158 T320 150 V180 H0Z',
  'M0 135 Q80 90 160 125 T320 115 V180 H0Z'
];

type Art = [bg: string, cx: number, cy: number, r: number, moon: string, back: [number, string], front: [number, string]];
/* Two rows of five, as on the boards; the tour's copy shows the first four of each. */
const ART: Art[] = [
  ['#3d2424', 202, 62, 14, '#f0b9a0', [0, '#5a3030'], [1, '#1c1111']],
  ['#26362b', 73, 45, 21, '#d9e3b5', [2, '#3b5240'], [3, '#121a14']],
  ['#3f3322', 144, 58, 14, '#f2cf86', [4, '#5c4a2c'], [1, '#1d170f']],
  ['#2f2840', 215, 41, 21, '#e3c4ff', [0, '#463b5e'], [3, '#16121f']],
  ['#1f3a3c', 86, 54, 14, '#a8e6df', [2, '#2e5457'], [1, '#0f1c1d']],
  ['#2f2840', 157, 37, 21, '#e3c4ff', [4, '#463b5e'], [3, '#16121f']],
  ['#1f3a3c', 228, 50, 14, '#a8e6df', [0, '#2e5457'], [1, '#0f1c1d']],
  ['#3d2436', 99, 63, 21, '#ffb3e6', [2, '#5a3350'], [3, '#1c111a']],
  ['#2e2e2e', 170, 46, 14, '#e0e0e0', [4, '#444444'], [1, '#161616']],
  ['#24313d', 241, 59, 21, '#c9d6e3', [0, '#3b4d5e'], [3, '#151c23']]
];

function Landscape({ i }: { i: number }) {
  const [bg, cx, cy, r, moon, back, front] = ART[i];
  return (
    <svg viewBox="0 0 320 180" preserveAspectRatio="xMidYMid slice" class="kt-art" aria-hidden="true">
      <rect width="320" height="180" fill={bg} />
      <circle cx={cx} cy={cy} r={r} fill={moon} />
      <path d={PATHS[back[0]]} fill={back[1]} />
      <path d={PATHS[front[0]]} fill={front[1]} />
    </svg>
  );
}

export type Spot = 'bar' | { row: number; col: number };

const SIZES = {
  wide: { cols: 5, cw: 139, ch: 78, rows: [68, 172], labels: [48, 152] },
  small: { cols: 4, cw: 79, ch: 44, rows: [68, 138], labels: [48, 118] }
};

/* `ring`: where the focus ring is. `arrows`: the arrow bubbles around the ringed card. `pill`: the "Tab bar ↕ page"
   note (Controls). The bar dims while the ring is in the page, as in the tour. */
export function MiniPage({ size, ring, arrows, pill, dimBar }: { size: 'wide' | 'small'; ring: Spot | null; arrows?: boolean; pill?: boolean; dimBar?: boolean }) {
  const s = SIZES[size];
  const left = (col: number) => 14 + col * (s.cw + 12);
  const card = ring && ring !== 'bar' ? ring : null;
  const bubbles: [string, number, number][] = [];
  if (arrows && card) {
    const x = left(card.col);
    const y = s.rows[card.row];
    if (card.col > 0) bubbles.push(['←', x - 19, y + s.ch / 2 - 13]);
    if (card.col < s.cols - 1) bubbles.push(['→', x + s.cw - 7, y + s.ch / 2 - 13]);
    if (card.row === 0) bubbles.push(['↓', x + s.cw / 2 - 13, y + s.ch]);
    else bubbles.push(['↑', x + s.cw / 2 - 13, y - 26]);
  }
  return (
    <div class={'kt-mini is-' + size} aria-hidden="true">
      <div class="kt-mini-bar" style={dimBar ? { opacity: 0.45 } : undefined}>
        <span class="kt-mini-logo" />
        <span class={'kt-mini-tab is-current' + (ring === 'bar' ? ' is-ring' : '')}>{t('Home')}</span>
        <span class="kt-mini-tab">{t('Libraries')}</span>
        <span class="kt-mini-tab">{t('Watchlist')}</span>
        <span class="kt-mini-search" />
        <span class="kt-mini-avatar" />
      </div>
      {[t('Continue watching'), t('Next up')].map((label, row) => (
        <span key={row} class="kt-mini-label" style={{ top: s.labels[row] + 'px' }}>{label}</span>
      ))}
      {[0, 1].map((row) => Array.from({ length: s.cols }, (_, col) => (
        <div key={row + '-' + col} class={'kt-mini-card' + (card && card.row === row && card.col === col ? ' is-ring' : '')}
          style={{ left: left(col) + 'px', top: s.rows[row] + 'px', width: s.cw + 'px', height: s.ch + 'px' }}>
          <Landscape i={row * 5 + col} />
        </div>
      )))}
      {bubbles.map(([k, x, y]) => <span key={k} class="kt-mini-arrow" style={{ left: x + 'px', top: y + 'px' }}>{k}</span>)}
      {pill && <div class="kt-mini-pill"><Kbd k="Tab" size="sm" on />{t('bar ↕ page')}</div>}
    </div>
  );
}

/* ── The keyboard tour: a start screen and four steps, each with a spot to try the keys ── */

const STEPS = 4;
const ARROW_KEYS: Record<string, string> = { ArrowLeft: '←', ArrowRight: '→', ArrowUp: '↑', ArrowDown: '↓' };

/* Opens only from Settings › Controls › Show onboarding. Next has the focus, so Enter moves on; Esc closes it at any
   step. The try-it spots take their keys before anything else on the page sees them. */
export function KeysTour({ open, onClose }: { open: boolean; onClose: () => void }) {
  const [step, setStep] = useState(0);
  const [spot, setSpot] = useState<Spot>('bar');
  const [pressed, setPressed] = useState<string | null>(null);
  const primary = useRef<HTMLButtonElement>(null);
  const stepRef = useRef(step);
  stepRef.current = step;

  const go = (n: number) => {
    setStep(n);
    // Each try-it spot starts where its board shows it, with the key to try lit.
    setSpot(n === 1 ? 'bar' : { row: 0, col: 1 });
    setPressed(n === 1 ? 'Tab' : n === 2 ? '→' : null);
  };
  useEffect(() => { if (open) go(0); }, [open]);
  useEffect(() => { if (open) primary.current?.focus({ preventScroll: true }); }, [step]);

  useEffect(() => {
    if (!open) return;
    const take = (e: KeyboardEvent, key: string) => { e.preventDefault(); e.stopPropagation(); setPressed(key); };
    const onKey = (e: KeyboardEvent) => {
      const s = stepRef.current;
      const k = e.key;
      if (s === 4 && (e.ctrlKey || e.metaKey) && k.toLowerCase() === 'k') { take(e, 'Ctrl K'); return; }
      if (e.altKey || e.ctrlKey || e.metaKey) return;
      if (s === 1 && k === 'Tab') {
        take(e, e.shiftKey ? 'Shift' : 'Tab');
        setSpot(e.shiftKey ? 'bar' : { row: 0, col: 0 });
      } else if (s === 2 && ARROW_KEYS[k]) {
        take(e, ARROW_KEYS[k]);
        // The edges stop, as on the real page: no wrapping, and ↑ from the first row stays put.
        setSpot((p) => {
          const c = p === 'bar' ? { row: 0, col: 1 } : p;
          if (k === 'ArrowLeft') return { ...c, col: Math.max(0, c.col - 1) };
          if (k === 'ArrowRight') return { ...c, col: Math.min(SIZES.small.cols - 1, c.col + 1) };
          return { ...c, row: k === 'ArrowDown' ? 1 : 0 };
        });
      } else if (s === 3 && (k === ' ' || k === 'Backspace' || k === 'w' || k === 'W')) {
        take(e, k === ' ' || k === 'Backspace' ? 'Space' : 'W');
      } else if (s === 4 && k === '/') {
        take(e, '/');
      }
    };
    window.addEventListener('keydown', onKey, true);
    return () => window.removeEventListener('keydown', onKey, true);
  }, [open]);

  const next = () => (step === STEPS ? onClose() : go(step + 1));
  const page: { title: string; text: string; stage: ComponentChildren; caption?: ComponentChildren } = [
    {
      title: t('Get around Seedy with your keyboard'),
      text: t('Four keys do most of it. This takes a minute, and there’s a spot to try each one.'),
      stage: (
        <div class="kt-stage-row is-28">
          <Medu mood="wave" size={132} />
          <div class="kt-legend">
            <span><Kbd k="Tab" size="lg" /><span class="kt-legend-what">{t('bar or page')}</span></span>
            <span>{['←', '↑', '↓', '→'].map((a) => <Kbd key={a} k={a} />)}<span class="kt-legend-what">{t('move')}</span></span>
            <span><Kbd k="Enter" /><span class="kt-legend-what">{t('details')}</span><Kbd k="Space" /><span class="kt-legend-what">{t('play')}</span></span>
          </div>
        </div>
      )
    },
    {
      title: t('Tab jumps between the bar and the page'),
      text: t('The bar is Home, Libraries, Watchlist, search and your account. Everything under it is the page. Tab goes from one to the other.'),
      stage: (
        <div class="kt-stage-row is-22">
          <MiniPage size="small" ring={spot} dimBar={spot !== 'bar'} />
          <span class="kt-side">
            <Kbd k="Tab" size="lg" on={pressed === 'Tab'} />
            <span class="kt-side-what">{t('to the page')}</span>
            <span class="kt-side-gap" />
            <Kbd k="Shift" on={pressed === 'Shift'} />
            <span class="kt-side-what">{t('+ Tab: back up')}</span>
          </span>
        </div>
      ),
      caption: tx('Try it: press {tab} — the ring jumps to the first card', { tab: <Kbd k="Tab" size="sm" /> })
    },
    {
      title: t('Arrows move between buttons and cards'),
      text: t('The ring goes to the nearest thing in that direction. Up and down keep your column, and the page scrolls along.'),
      stage: (
        <div class="kt-stage-row is-22">
          <MiniPage size="small" ring={spot} arrows dimBar />
          <span class="kt-pad">
            <span />
            <Kbd k="↑" size="lg" on={pressed === '↑'} />
            <span />
            {['←', '↓', '→'].map((a) => <Kbd key={a} k={a} size="lg" on={pressed === a} />)}
          </span>
        </div>
      ),
      caption: tx('Try it: {right} then {down}', { right: <Kbd k="→" size="sm" />, down: <Kbd k="↓" size="sm" /> })
    },
    {
      title: t('On a card: Enter opens, Space plays'),
      text: t('The card you’re on shows its keys, so there’s nothing to remember.'),
      stage: (
        <div class="kt-stage-row is-26">
          <div class="kt-card">
            <Landscape i={3} />
            <span class="kt-card-title">Northbound</span>
            <CardKeys play shown />
          </div>
          <div class="kt-does">
            {([
              ['Enter', t('Opens its page'), t('Seasons, cast, everything')],
              ['Space', t('Plays it'), t('Resumes S3 · E2 here. Backspace too')],
              ['W', t('Adds it to your watchlist'), t('Press again to take it off')]
            ] as const).map(([k, what, sub]) => (
              <span key={k} class="kt-does-row">
                <Kbd k={k} size="lg" on={pressed === k} />
                <span class="kt-does-text"><span class="kt-does-what">{what}</span><span class="kt-does-sub">{sub}</span></span>
              </span>
            ))}
          </div>
        </div>
      )
    },
    {
      title: t('Search and back, from anywhere'),
      text: t('That’s it. Every key is listed in Settings › Controls, and ? shows them on any page.'),
      stage: (
        <div class="kt-anywhere">
          <div class="kt-tiles">
            <div class="kt-tile">
              <span class="kt-tile-keys"><Kbd k="Ctrl K" size="lg" on={pressed === 'Ctrl K'} /><Kbd k="/" size="lg" on={pressed === '/'} /></span>
              <span class="kt-does-what">{t('Search, from any page')}</span>
              <span class="kt-does-sub">{t('⌘ K on a Mac')}</span>
            </div>
            <div class="kt-tile">
              <span class="kt-tile-keys"><Kbd k="Esc" size="lg" /></span>
              <span class="kt-does-what">{t('Close, then go back')}</span>
              <span class="kt-does-sub">{t('A menu first, then the page')}</span>
            </div>
          </div>
          <div class="kt-notice">
            <svg viewBox="0 0 24 24" width="16" height="16" aria-hidden="true"><path d="M7 4.5v15l12-7.5z" /></svg>
            <span>
              <b>{t('Not in the player.')}</b>{' '}
              {tx('There, {left} {right} seek, {up} {down} change the volume and {space} pauses.', {
                left: <Kbd k="←" size="sm" />, right: <Kbd k="→" size="sm" />, up: <Kbd k="↑" size="sm" />, down: <Kbd k="↓" size="sm" />, space: <Kbd k="Space" size="sm" />
              })}
            </span>
          </div>
        </div>
      )
    }
  ][step];

  return (
    <Sheet open={open} onClose={onClose} label={t('Keyboard tour')} class="kt-dialog" scrimClass="kt-scrim">
      <div class="kt-top">
        {step === 0 ? <span class="kt-kicker">{t('Keyboard tour')}</span> : (
          <span class="kt-kicker">
            {t('Step {n} of {total}', { n: step, total: STEPS })}
            <span aria-hidden="true" class="kt-dots">{Array.from({ length: STEPS }, (_, i) => <span key={i} class={i + 1 === step ? 'is-on' : ''} />)}</span>
          </span>
        )}
        {step > 0 && <button type="button" class="kt-skip" onClick={onClose}>{t('Skip tour')}</button>}
      </div>
      <div class="kt-stage">
        {page.stage}
        {page.caption && <span class="kt-caption">{page.caption}</span>}
      </div>
      <div class="kt-text">
        <h2>{page.title}</h2>
        <p>{page.text}</p>
      </div>
      <div class="kt-actions">
        <button type="button" class="kt-btn" onClick={() => (step === 0 ? onClose() : go(step - 1))}>{step === 0 ? t('Not now') : t('Back')}</button>
        <button ref={primary} type="button" class="kt-btn is-primary" data-autofocus onClick={next}>
          {step === 0 ? tc('Start', 'tour') : step === STEPS ? t('Done') : t('Next')}
          <Kbd k="Enter" size="sm" />
        </button>
      </div>
    </Sheet>
  );
}

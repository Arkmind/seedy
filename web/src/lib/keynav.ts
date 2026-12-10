import { back, getLocation, navigate } from './router';

/* Moving around Seedy with the keyboard, a TV remote or a gamepad, everywhere but the players (KeysNavigation board).
   - Two parts: the bar on top and the page under it. Tab and Shift Tab jump from one to the other, back to where
     that part was left; inside a menu or dialog, Tab stays in it.
   - The arrows go to the nearest button or card in that direction, keeping their column up and down. A card is one
     stop (its link): its play disc, bookmark and ⋯ answer to keys instead (Space plays, W bookmarks).
   - Edges stop: the end of a row, the top of the page (Tab reaches the bar). In the bar, ↓ opens Libraries or the
     account menu; ↑ and Esc close them.
   - On a card, Enter opens the title and Space (or Backspace, away from TVs) plays it. Esc closes a menu, then goes
     back a page.
   effects.tsx feeds it the keys; the search box asks it to move on from its edges. */

export type Dir = 'up' | 'down' | 'left' | 'right';

export const ARROWS: Record<string, Dir> = { ArrowUp: 'up', ArrowDown: 'down', ArrowLeft: 'left', ArrowRight: 'right' };

const FOCUSABLE = 'a[href], button:not([disabled]), input:not([disabled]):not([type="hidden"]), select:not([disabled]), textarea:not([disabled]), [tabindex]:not([tabindex="-1"])';

/* ── Parts of the screen ── */

type Zone = 'bar' | 'page';
const BAR = '.site-header, .admin-header, .nb-tabbar';

const zoneOf = (el: Element): Zone => (el.closest(BAR) ? 'bar' : 'page');

/* Where each part was left, for Tab and for coming back to it. */
const left = new Map<Zone, HTMLElement>();

/* ── Cards: one stop each ── */

const CARD_ROOT = '.card, .top10, .mu-card, .lt-card';
const CARD_LINK = '.card-link, .lib-card-link, .poster-link, .top10-link, .mu-card-link, .lt-card-link';
const CARD_PLAY = '.card-play, .mu-card-play';
/* Cards that are a single link. */
const LINK_CARD = '.cast-card, .lib-tile, .bk-card';

/* The outermost card around an element (a Top 10 entry wraps a card of its own). */
function cardOf(el: Element): HTMLElement | null {
  let root: HTMLElement | null = null;
  for (let n = el.closest<HTMLElement>(CARD_ROOT); n; n = n.parentElement?.closest<HTMLElement>(CARD_ROOT) ?? null) root = n;
  return root;
}

const focusable = (el: Element) => el.matches(FOCUSABLE);

/* The card's stop: its link, else the card itself when it is the link, else its first control (a card being picked). */
function stopOf(card: HTMLElement): HTMLElement | null {
  const link = Array.from(card.querySelectorAll<HTMLElement>(CARD_LINK)).find(focusable);
  if (link) return link;
  if (focusable(card)) return card;
  return card.querySelector<HTMLElement>(FOCUSABLE);
}

function isStop(el: HTMLElement): boolean {
  const card = cardOf(el);
  return !card || stopOf(card) === el;
}

const isCard = (el: Element) => !!cardOf(el) || el.matches(LINK_CARD);

/* ── What can be reached ── */

/* The open dialog or menu keeps the keys to itself; else the whole page. */
function scopeRoot(): ParentNode {
  const layers = document.querySelectorAll<HTMLElement>('.popover, [aria-modal="true"]');
  return layers.length ? layers[layers.length - 1] : document;
}

function visible(el: HTMLElement) {
  if (el.closest('[inert], [aria-hidden="true"]')) return false;
  const r = el.getBoundingClientRect();
  if (r.width < 2 || r.height < 2) return false;
  // Its own opacity only: a banner fading in (opacity 0 on its first frame) still counts.
  if (typeof el.checkVisibility === 'function' && !el.checkVisibility({ visibilityProperty: true })) return false;
  const cs = getComputedStyle(el);
  return cs.visibility !== 'hidden' && cs.display !== 'none' && Number(cs.opacity) > 0.05;
}

function stops(scope: ParentNode): HTMLElement[] {
  return Array.from(scope.querySelectorAll<HTMLElement>(FOCUSABLE)).filter((el) => visible(el) && isStop(el));
}

/* How far down the sticky bar reaches: what's under it is out of sight. */
function barBottom(): number {
  const bar = document.querySelector<HTMLElement>('.site-header, .admin-header');
  if (!bar) return 0;
  const pos = getComputedStyle(bar).position;
  return pos === 'sticky' || pos === 'fixed' ? Math.max(0, bar.getBoundingClientRect().bottom) : 0;
}

const onScreen = (r: DOMRect, top = 0) => r.bottom > top + 4 && r.top < innerHeight - 4 && r.right > 4 && r.left < innerWidth - 4;

function topLeft(list: HTMLElement[]): HTMLElement | undefined {
  return list
    .map((el) => ({ el, r: el.getBoundingClientRect() }))
    .sort((a, b) => (Math.abs(a.r.top - b.r.top) > 16 ? a.r.top - b.r.top : a.r.left - b.r.left))[0]?.el;
}

/* Coming into a part of the screen: where it was left if that's still in sight, else the bar's current page, else
   the first thing on screen. */
function entry(zone: Zone, all: HTMLElement[]): HTMLElement | undefined {
  const list = all.filter((el) => zoneOf(el) === zone);
  if (!list.length) return undefined;
  const top = zone === 'page' ? barBottom() : 0;
  const was = left.get(zone);
  if (was && list.includes(was) && onScreen(was.getBoundingClientRect(), top)) return was;
  if (zone === 'bar') {
    const current = list.find((el) => el.getAttribute('aria-current') === 'page');
    if (current) return current;
  }
  const shown = list.filter((el) => onScreen(el.getBoundingClientRect(), top));
  // The page's own content before the settings or admin menu beside it.
  const main = shown.filter((el) => !el.closest('.me-nav, .admin-nav'));
  return topLeft(main.length ? main : shown.length ? shown : list);
}

/* ── Moving ── */

/* Going up and down keeps to a column (the Play button's, down through a wide banner to the first card under it),
   until a sideways move or a click starts a new one. */
let column: number | null = null;
let columnAt: Element | null = null;

/* TV remotes and gamepads have no Tab: there the arrows cross from the page up into the bar and back. */
let crossParts = false;

const spanGap = (x: number, a: number, b: number) => (x < a ? a - x : x > b ? x - b : 0);

interface Found { el: HTMLElement; r: DOMRect; primary: number; far: number; gap: number; beam: boolean; score: number }

function inDirection(dir: Dir, from: HTMLElement, list: HTMLElement[], loose = false): Found[] {
  const c = from.getBoundingClientRect();
  const cx = (c.left + c.right) / 2;
  const cy = (c.top + c.bottom) / 2;
  const vertical = dir === 'up' || dir === 'down';
  const x = column ?? cx;
  const out: Found[] = [];
  for (const el of list) {
    if (el === from || el.contains(from) || from.contains(el)) continue;
    const r = el.getBoundingClientRect();
    const rx = (r.left + r.right) / 2;
    const ry = (r.top + r.bottom) / 2;
    // primary: how far away its near edge is in that direction; far: its far edge.
    let primary: number;
    let far: number;
    if (dir === 'down') { if (r.top < c.bottom - 4 && ry <= cy + 4) continue; primary = Math.max(0, r.top - c.bottom); far = r.bottom - c.bottom; }
    else if (dir === 'up') { if (r.bottom > c.top + 4 && ry >= cy - 4) continue; primary = Math.max(0, c.top - r.bottom); far = c.top - r.top; }
    else if (dir === 'right') { if (r.left < c.right - 4 && rx <= cx + 4) continue; primary = Math.max(0, r.left - c.right); far = r.right - c.right; }
    else { if (r.right > c.left + 4 && rx >= cx - 4) continue; primary = Math.max(0, c.left - r.right); far = c.left - r.left; }
    const beam = vertical ? r.right > c.left + 1 && r.left < c.right - 1 : r.bottom > c.top + 1 && r.top < c.bottom - 1;
    // Sideways moves stay in their row (at its end nothing happens, as on a TV); with nothing in the row, anything
    // wholly on that side (the settings menu beside a field further down).
    if (!vertical && !beam && (!loose || (dir === 'right' ? r.left < c.right - 4 : r.right > c.left + 4))) continue;
    // Up and down: lined up with the column first; sideways: the nearest, then the one level with it.
    const gap = vertical ? spanGap(x, r.left, r.right) : Math.abs(ry - cy);
    const score = vertical ? gap + primary * 0.3 : primary + gap * (beam ? 0.3 : 1);
    out.push({ el, r, primary, far, gap, beam, score });
  }
  return out;
}

const scrollerOf = (el: Element) => el.closest<HTMLElement>('.hscroll');

/* The next row in that direction (whatever starts within 56 px of the nearest), then the best lined up in it. */
function bestInRow(list: Found[]): Found | undefined {
  if (!list.length) return undefined;
  const nearest = Math.min(...list.map((f) => f.primary));
  let best: Found | undefined;
  for (const f of list) if (f.primary <= nearest + 56 && (!best || f.score < best.score)) best = f;
  return best;
}

function pick(dir: Dir, from: HTMLElement, list: HTMLElement[], loose = false): HTMLElement | null {
  let pool = inDirection(dir, from, list, loose);
  if (!pool.length) return null;
  const vertical = dir === 'up' || dir === 'down';
  let best: Found | undefined;
  if (!vertical) {
    for (const f of pool) if (!best || f.score < best.score) best = f;
  } else {
    // From a card, up and down go to the next row of cards (its nearest card when that row is shorter), over the
    // rows' titles and See all (reached from the end of their row).
    if (isCard(from)) {
      // Except going up from the card under its own row's See all: that's how See all is reached.
      const head = dir === 'up' ? from.closest('.row')?.querySelector('.row-head') : null;
      const c = from.getBoundingClientRect();
      const seeAll = head ? pool.filter((f) => head.contains(f.el) && f.r.right > c.left - 48 && f.r.left < c.right + 48) : [];
      if (seeAll.length) return seeAll.sort((a, b) => a.score - b.score)[0].el;
      pool = pool.filter((f) => !f.el.closest('.row-head'));
    }
    const cards = isCard(from) ? pool.filter((f) => isCard(f.el)) : [];
    if (cards.length) {
      const near = Math.min(...cards.map((f) => f.primary));
      if (near - Math.min(...pool.map((f) => f.primary)) < 160) pool = cards.filter((f) => f.primary <= near + 40);
    }
    /* What's straight below (or above) wins when it starts before the other ends; otherwise the nearer by Android's
       focus finder weighting, so a far field right under a swatch doesn't beat the switch on the next line. */
    const any = bestInRow(pool);
    const straight = bestInRow(pool.filter((f) => f.beam));
    const weight = (f: Found) => 13 * f.primary * f.primary + f.gap * f.gap;
    best = !straight || !any || straight === any || straight.primary < any.far ? straight ?? any : weight(any) < weight(straight) ? any : straight;
  }
  if (!best) return null;
  // Into a row of cards: one that's whole on screen rather than the half card at the row's edge.
  const sc = vertical ? scrollerOf(best.el) : null;
  if (sc) {
    const s = sc.getBoundingClientRect();
    const whole = (r: DOMRect) => r.left >= s.left - 1 && r.right <= s.right + 1;
    const top = best.r.top;
    if (!whole(best.r)) {
      const alt = pool.filter((f) => scrollerOf(f.el) === sc && whole(f.r) && Math.abs(f.r.top - top) < 8).sort((a, b) => a.score - b.score)[0];
      if (alt) best = alt;
    }
  }
  return best.el;
}

function reveal(el: HTMLElement, dir: Dir | null) {
  const behavior: ScrollBehavior = 'smooth';
  const vertical = dir === 'up' || dir === 'down';
  // The html's scroll padding keeps it clear of the bar, the rows' keeps cards off their edges.
  el.scrollIntoView({ block: vertical ? 'center' : 'nearest', inline: 'nearest', behavior });
  // Near the top of the page, the page goes back to its top (the whole Home banner, not half of it).
  if (vertical && scopeRoot() === document) {
    const r = el.getBoundingClientRect();
    if (r.bottom + scrollY < innerHeight - 80) window.scrollTo({ top: 0, behavior });
  }
}

function go(el: HTMLElement, dir: Dir | null) {
  columnAt = el;
  // The column carries on through what spans it (a wide banner), else starts again from here.
  const r = el.getBoundingClientRect();
  if (column !== null && (column < r.left || column > r.right)) column = (r.left + r.right) / 2;
  el.focus({ preventScroll: true });
  reveal(el, dir);
}

export function moveFocus(dir: Dir): boolean {
  const scope = scopeRoot();
  const page = scope === document;
  const all = stops(scope);
  if (!all.length) return false;
  const cur = document.activeElement as HTMLElement | null;
  // Nothing chosen yet, or it scrolled out of sight: start from what's on screen, in the page.
  if (!cur || cur === document.body || !scope.contains(cur) || !onScreen(cur.getBoundingClientRect())) {
    const start = page ? entry('page', all) ?? topLeft(all) : topLeft(all.filter((el) => onScreen(el.getBoundingClientRect()))) ?? all[0];
    if (!start) return false;
    column = null;
    go(start, null);
    return true;
  }
  const vertical = dir === 'up' || dir === 'down';
  if (!vertical || columnAt !== cur || column === null) {
    const c = cur.getBoundingClientRect();
    column = vertical ? (c.left + c.right) / 2 : null;
  }
  // A card's play disc or ⋯ moves like its card.
  const card = cardOf(cur);
  const from = card ? stopOf(card) ?? cur : cur;
  const zone = page ? zoneOf(from) : null;
  // In the bar, ↓ opens Libraries or the account menu (Libraries' button does it itself).
  if (zone === 'bar' && vertical && !crossParts) {
    if (dir === 'down' && from.getAttribute('aria-expanded') === 'false') from.click();
    // Taken either way: the page under the bar doesn't scroll from here.
    return true;
  }
  // From a row's See all, down goes back into that row.
  const shell = dir === 'down' ? from.closest('.row-head')?.closest('.row')?.querySelector('.row-shell') : null;
  let target = shell ? pick(dir, from, all.filter((el) => shell.contains(el))) : null;
  // Each part keeps its arrows: at the top of the page ↑ stays put, Tab is how the bar is reached.
  // Up and down also keep to their side of a settings or admin page: its menu, or the content beside it.
  const side = (el: Element) => !!el.closest('.me-nav, .admin-nav');
  const mine = (zone ? all.filter((el) => zoneOf(el) === zone) : all).filter((el) => !vertical || side(el) === side(from));
  target ??= pick(dir, from, mine) ?? (vertical ? null : pick(dir, from, mine, true));
  if (!target && crossParts && zone) {
    // On a TV, past the top of the page into the bar (where it was left, else its current page), and back down.
    const top = barBottom();
    const others = all.filter((el) => zoneOf(el) !== zone && !(zone === 'bar' && el.getBoundingClientRect().bottom < top + 8));
    const near = pick(dir, from, others);
    if (near) target = (zoneOf(near) === 'bar' ? entry('bar', all) : null) ?? near;
  }
  if (!target) return false;
  if (!vertical) column = null;
  go(target, dir);
  return true;
}

/* ── Tab: from one part of the screen to the next ── */

export function editable(el: Element | null) {
  if (!el) return false;
  if (el instanceof HTMLTextAreaElement || el instanceof HTMLSelectElement) return true;
  if (el instanceof HTMLInputElement) return !['checkbox', 'radio', 'button', 'submit', 'reset', 'range', 'color', 'file'].includes(el.type);
  return (el as HTMLElement).isContentEditable || el.getAttribute('role') === 'slider';
}

function switchPart(reverse: boolean): boolean {
  if (scopeRoot() !== document) return false;
  const cur = document.activeElement as HTMLElement | null;
  const at = cur && cur !== document.body ? zoneOf(cur) : null;
  const all = stops(document);
  const parts = (['bar', 'page'] as Zone[]).filter((z) => all.some((el) => zoneOf(el) === z));
  if (parts.length < 2 && at && parts[0] === at) return false;
  const i = at ? parts.indexOf(at) : -1;
  const next = i < 0 ? parts[reverse ? parts.length - 1 : 0] : parts[(i + (reverse ? -1 : 1) + parts.length) % parts.length];
  const el = next ? entry(next, all) : undefined;
  if (!el) return false;
  column = null;
  go(el, null);
  return true;
}

/* ── Keys on a card ── */

function cardKey(e: KeyboardEvent, tv: boolean): boolean {
  if (e.shiftKey) return false;
  const el = e.target as HTMLElement | null;
  const card = el ? cardOf(el) : null;
  if (!el || !card || stopOf(card) !== el) return false;
  // Backspace is a TV remote's Back.
  if (e.key !== ' ' && !(e.key === 'Backspace' && !tv)) return false;
  const play = card.querySelector<HTMLElement>(CARD_PLAY);
  if (play) { play.click(); return true; }
  // A Discover poster of something already on the server plays it.
  const href = el.getAttribute('href') ?? '';
  const id = card.matches('.poster-card') ? /\/details\/([0-9a-f]{32})/i.exec(href)?.[1] : undefined;
  if (id) navigate(`/play/${id}`);
  // Nothing to play (a request poster, a person): the key does nothing rather than scroll the page.
  return true;
}

/* ── The keys ── */

/* Places that keep the keys for themselves: the players, the readers, Wrapped's stories, the photo viewer and the
   Konami party. */
export function navBlocked(): boolean {
  const p = getLocation().path.toLowerCase();
  if (p.startsWith('/play/') || p.startsWith('/read/') || p === '/wrapped' || p.startsWith('/wrapped/')) return true;
  return document.documentElement.classList.contains('ap-open') || !!document.querySelector('.party, .ph-viewer');
}

/* Fields that use the arrows themselves; a one-line text box keeps left and right for its caret only. */
function ownsArrows(el: Element | null, dir: Dir): boolean {
  if (!el) return false;
  // A text area lets go at its first line going up and its last going down (caret at its very start or end).
  if (el instanceof HTMLTextAreaElement) {
    const { selectionStart: a, selectionEnd: b, value } = el;
    return !((dir === 'up' && a === 0 && b === 0) || (dir === 'down' && a === value.length && b === value.length));
  }
  if (el instanceof HTMLSelectElement || (el as HTMLElement).isContentEditable) return true;
  const role = el.getAttribute('role');
  if (role === 'slider' || role === 'spinbutton') return true;
  if (!(el instanceof HTMLInputElement)) return false;
  if (['checkbox', 'button', 'submit', 'reset', 'file'].includes(el.type)) return false;
  // Number boxes are typed into: up and down move on, as from a text box.
  if (['range', 'color', 'date', 'time', 'datetime-local', 'month', 'week'].includes(el.type)) return true;
  return dir === 'left' || dir === 'right' || el.getAttribute('aria-expanded') === 'true' || !!el.list;
}

/* Called for every key the page and its controls didn't take. True when it was used. */
export function navKey(e: KeyboardEvent, tv: boolean): boolean {
  if (e.defaultPrevented || e.ctrlKey || e.metaKey || e.altKey || navBlocked()) return false;
  crossParts = tv;
  const target = document.activeElement;
  const dir = ARROWS[e.key];
  if (dir) {
    if (e.shiftKey || ownsArrows(target, dir)) return false;
    // Radio buttons move like buttons (Space picks one): the arrows never change the choice by themselves.
    return moveFocus(dir) || (target instanceof HTMLInputElement && target.type === 'radio');
  }
  if (e.key === 'Tab') return switchPart(e.shiftKey);
  // Esc, once no menu took it: back a page (TV remotes' Back does the same, in effects.tsx).
  if (e.key === 'Escape' && !tv && !e.shiftKey && scopeRoot() === document && !editable(target)) { back(); return true; }
  return cardKey(e, tv);
}

/* Remember where each part of the screen was left; a click starts a new column. */
export function startKeyNav() {
  document.addEventListener('focusin', (e) => {
    const el = e.target as HTMLElement;
    if (el !== columnAt) column = null;
    if (scopeRoot() === document && el.matches?.(FOCUSABLE)) left.set(zoneOf(el), el);
  });
}

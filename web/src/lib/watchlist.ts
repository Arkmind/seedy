import { useEffect, useRef } from 'preact/hooks';
import { addTitleToWatchlist, addToWatchlist, getWatchlistKeys, removeFromWatchlist, removeTitleFromWatchlist, type SeerrItem } from '../api/seedy';
import type { BaseItem } from '../api/types';
import { toast } from '../ui/overlay';
import { t } from './i18n';
import { createStore, useStore } from './store';
import { meStore } from './app-state';

/* What's on the person's watchlist, so every bookmark (details, home hero, cards, Requests) shows the same state.
   Library titles by item id; every TMDB title as "movie:123" / "tv:123", library ones included, for Requests' cards. */
interface Keys { items: ReadonlySet<string>; titles: ReadonlySet<string> }

const EMPTY: Keys = { items: new Set(), titles: new Set() };
export const watchlistStore = createStore<Keys>(EMPTY);

export async function loadWatchlist() {
  try {
    const k = await getWatchlistKeys();
    watchlistStore.set({ items: new Set(k.itemIds), titles: new Set(k.titles) });
  } catch { /* no bookmarks lit until the next load */ }
}

export const clearWatchlist = () => watchlistStore.set(EMPTY);

/* Only movies and shows go on a watchlist. */
export const canWatchlist = (item?: BaseItem | null): item is BaseItem => item?.Type === 'Movie' || item?.Type === 'Series';

/* What a card's bookmark stands for: the movie or show itself, an episode's or season's show. */
export function watchlistTarget(item: BaseItem): BaseItem | null {
  if (item.Type === 'Movie' || item.Type === 'Series') return item;
  if ((item.Type === 'Episode' || item.Type === 'Season') && item.SeriesId)
    return { Id: item.SeriesId, Name: item.SeriesName ?? item.Name, Type: 'Series' } as BaseItem;
  return null;
}

const titleKey = (mediaType: 'movie' | 'tv', tmdbId: number) => `${mediaType}:${tmdbId}`;
const tmdbKey = (item: BaseItem) => {
  const id = Number(item.ProviderIds?.Tmdb ?? item.ProviderIds?.tmdb ?? 0) || 0;
  return id ? titleKey(item.Type === 'Series' ? 'tv' : 'movie', id) : null;
};

function patch(keys: Keys, itemId: string | null, title: string | null, on: boolean): Keys {
  const items = new Set(keys.items);
  const titles = new Set(keys.titles);
  if (itemId) { if (on) items.add(itemId); else items.delete(itemId); }
  if (title) { if (on) titles.add(title); else titles.delete(title); }
  return { items, titles };
}

export const onWatchlist = (keys: Keys, item: BaseItem) => keys.items.has(item.Id);
export const titleOnWatchlist = (keys: Keys, s: Pick<SeerrItem, 'mediaType' | 'tmdbId' | 'jellyfinItemId'>) =>
  keys.titles.has(titleKey(s.mediaType, s.tmdbId)) || (!!s.jellyfinItemId && keys.items.has(s.jellyfinItemId));

export function useOnWatchlist(item?: BaseItem | null): boolean {
  const keys = useStore(watchlistStore);
  return !!item && onWatchlist(keys, item);
}

/* "Halcyon is on your watchlist · Undo" (Adding to the watchlist board); an Undo's own note has no Undo. */
function said(name: string | undefined, on: boolean, undo?: () => void) {
  const text = on ? t('{name} is on your watchlist', { name: name ?? '' }) : t('Removed {name} from your watchlist', { name: name ?? '' });
  toast(text, 'ok', undo ? 6000 : 3600, { icon: 'bookmark', filled: on, action: undo && { label: t('Undo'), run: undo } });
}

/* Adds or takes off a library movie or show, at once on screen; a failure puts it back. */
export async function toggleWatchlist(item: BaseItem, on = !watchlistStore.get().items.has(item.Id), undoable = true) {
  const title = tmdbKey(item);
  watchlistStore.set((k) => patch(k, item.Id, title, on));
  try {
    if (on) await addToWatchlist(item.Id);
    else await removeFromWatchlist(item.Id);
    said(item.Name, on, undoable ? () => void toggleWatchlist(item, !on, false) : undefined);
  } catch {
    watchlistStore.set((k) => patch(k, item.Id, title, !on));
    toast(t("Couldn't update {name}", { name: item.Name }), 'error');
  }
}

/* The same for a title from Requests; one already on the server goes on as its library item. */
export async function toggleWatchlistTitle(s: SeerrItem, on = !titleOnWatchlist(watchlistStore.get(), s), undoable = true) {
  const key = titleKey(s.mediaType, s.tmdbId);
  const itemId = s.jellyfinItemId ?? null;
  watchlistStore.set((k) => patch(k, itemId, key, on));
  try {
    if (on) await addTitleToWatchlist(s);
    else await removeTitleFromWatchlist(s.mediaType, s.tmdbId);
    said(s.title, on, undoable ? () => void toggleWatchlistTitle(s, !on, false) : undefined);
  } catch {
    watchlistStore.set((k) => patch(k, itemId, key, !on));
    toast(t("Couldn't update {name}", { name: s.title }), 'error');
  }
}

/* ── W: the watchlist key ──
   W adds or takes off the title under the pointer or the keyboard focus (a poster, a card); with neither, the page's
   own title (a details page). Cards and pages hand over what W does through the hooks below. */

type Run = { current: () => void };
let hovered: Run | null = null;
let focused: Run | null = null;
let page: Run | null = null;
let listening = false;

function onKey(e: KeyboardEvent) {
  if (e.key !== 'w' && e.key !== 'W') return;
  if (e.metaKey || e.ctrlKey || e.altKey || e.defaultPrevented || e.repeat) return;
  const el = document.activeElement as HTMLElement | null;
  if (el && (el.isContentEditable || /^(INPUT|TEXTAREA|SELECT)$/.test(el.tagName))) return;
  if (document.querySelector('[role="dialog"]')) return;
  const run = hovered ?? focused ?? page;
  if (!run) return;
  e.preventDefault();
  run.current();
}

function listen() {
  if (listening) return;
  listening = true;
  document.addEventListener('keydown', onKey);
}

/* Spread on a card's outer element; `run` is null while the card's title can't go on a watchlist. */
export function useWatchlistKey(run: (() => void) | null) {
  const ref = useRef(() => {});
  ref.current = run ?? (() => {});
  const live = !!run;
  useEffect(() => {
    if (!live) return;
    listen();
    return () => {
      if (hovered === ref) hovered = null;
      if (focused === ref) focused = null;
    };
  }, [live]);
  if (!live) return {};
  return {
    onPointerEnter: (e: PointerEvent) => { if (e.pointerType === 'mouse') hovered = ref; },
    onPointerLeave: () => { if (hovered === ref) hovered = null; },
    onFocusCapture: () => { focused = ref; },
    onBlurCapture: () => { if (focused === ref) focused = null; }
  };
}

/* A details page: W toggles its title while no card has the pointer or focus. */
export function usePageWatchlistKey(item: BaseItem | null | undefined) {
  const supported = !!useStore(meStore).watchlist;
  const target = supported && canWatchlist(item) ? item : null;
  const ref = useRef(() => {});
  ref.current = () => { if (target) void toggleWatchlist(target, !watchlistStore.get().items.has(target.Id)); };
  useEffect(() => {
    if (!target) return;
    listen();
    page = ref;
    return () => { if (page === ref) page = null; };
  }, [target?.Id]);
}

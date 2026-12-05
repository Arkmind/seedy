import { addTitleToWatchlist, addToWatchlist, getWatchlistKeys, removeFromWatchlist, removeTitleFromWatchlist, type SeerrItem } from '../api/seedy';
import type { BaseItem } from '../api/types';
import { toast } from '../ui/overlay';
import { t } from './i18n';
import { createStore, useStore } from './store';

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

/* Adds or takes off a library movie or show, at once on screen; a failure puts it back. */
export async function toggleWatchlist(item: BaseItem, on = !watchlistStore.get().items.has(item.Id)) {
  const title = tmdbKey(item);
  watchlistStore.set((k) => patch(k, item.Id, title, on));
  try {
    if (on) await addToWatchlist(item.Id);
    else await removeFromWatchlist(item.Id);
    toast(on ? t('Added {name} to your watchlist', { name: item.Name }) : t('Removed {name} from your watchlist', { name: item.Name }));
  } catch {
    watchlistStore.set((k) => patch(k, item.Id, title, !on));
    toast(t("Couldn't update {name}", { name: item.Name }), 'error');
  }
}

/* The same for a title from Requests; one already on the server goes on as its library item. */
export async function toggleWatchlistTitle(s: SeerrItem, on = !titleOnWatchlist(watchlistStore.get(), s)) {
  const key = titleKey(s.mediaType, s.tmdbId);
  const itemId = s.jellyfinItemId ?? null;
  watchlistStore.set((k) => patch(k, itemId, key, on));
  try {
    if (on) await addTitleToWatchlist(s);
    else await removeTitleFromWatchlist(s.mediaType, s.tmdbId);
    toast(on ? t('Added {name} to your watchlist', { name: s.title }) : t('Removed {name} from your watchlist', { name: s.title }));
  } catch {
    watchlistStore.set((k) => patch(k, itemId, key, !on));
    toast(t("Couldn't update {name}", { name: s.title }), 'error');
  }
}

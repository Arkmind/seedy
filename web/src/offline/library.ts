import type { BaseItem } from '../api/types';
import { episodeTag, timeLeft, remainingSeconds, progressFraction } from '../lib/format';
import { t, tn } from '../lib/i18n';
import { sizeText } from './engine';
import type { Entry, Quality } from './model';

/* Downloads as people see them: a show's saved episodes together, movies one by one, and the words for each. */

export interface SavedShow { kind: 'show'; seriesId: string; series?: BaseItem; entries: Entry[]; items: BaseItem[] }
export interface SavedMovie { kind: 'movie'; entry: Entry; item?: BaseItem }
export type SavedTitle = SavedShow | SavedMovie;

/* [items]: snapshots by item id (episodes, their shows, movies). */
export function savedTitles(entries: Entry[], items: Map<string, BaseItem>): SavedTitle[] {
  const out: SavedTitle[] = [];
  const shows = new Map<string, SavedShow>();
  for (const e of entries.filter((x) => x.state === 'done').sort((a, b) => (b.doneAt ?? b.added) - (a.doneAt ?? a.added))) {
    if (e.type === 'Episode' && e.seriesId) {
      let s = shows.get(e.seriesId);
      if (!s) {
        s = { kind: 'show', seriesId: e.seriesId, series: items.get(e.seriesId), entries: [], items: [] };
        shows.set(e.seriesId, s);
        out.push(s);
      }
      s.entries.push(e);
      const it = items.get(e.itemId);
      if (it) s.items.push(it);
    } else out.push({ kind: 'movie', entry: e, item: items.get(e.itemId) });
  }
  for (const s of shows.values()) s.items.sort((a, b) => (a.ParentIndexNumber ?? 0) - (b.ParentIndexNumber ?? 0) || (a.IndexNumber ?? 0) - (b.IndexNumber ?? 0));
  return out;
}

export function qualityLabel(q: Quality, picture?: string): string {
  if (q === 'saver') return t('Data saver');
  if (q === 'high') return t('High');
  return picture ? t('Original {picture}', { picture: picture.replace(/ (HDR|Dolby Vision)$/, '') }) : t('Original');
}

/* "Northbound · S3 E3", or the movie's name. */
export function entryTitle(e: Entry, item?: BaseItem): string {
  if (e.type !== 'Episode' || !item) return item?.Name ?? e.name;
  const tag = episodeTag(item);
  return [item.SeriesName, tag].filter(Boolean).join(' · ') || e.name;
}

/* The line under a saved title on Downloads. [goes]: when a watched title leaves (Remove what I've watched). */
export function savedMeta(title: SavedTitle, goes: (e: Entry) => number | null): string {
  if (title.kind === 'show') {
    const n = title.entries.length;
    const fresh = title.entries.every((e) => e.reason === 'new');
    const q = title.entries[0]?.quality ?? 'high';
    return [t('Show'), fresh ? tn(n, '{n} new episode', '{n} new episodes') : tn(n, '{n} episode', '{n} episodes'), qualityLabel(q, title.entries[0]?.picture)].join(' · ');
  }
  const { entry: e, item } = title;
  const at = goes(e);
  if (item?.UserData?.Played) {
    return [t('Movie'), t('watched'), at === null ? '' : goesText(at)].filter(Boolean).join(' · ');
  }
  const parts = [t('Movie')];
  if (item && progressFraction(item) > 0) parts.push(timeLeft(remainingSeconds(item)));
  else if (e.reason === 'watchlist') parts.push(t('from your watchlist'));
  else if (e.reason === 'picks') parts.push(t('picked for you'));
  parts.push(qualityLabel(e.quality, e.picture));
  return parts.join(' · ');
}

/* "goes in 3 days", "goes today". */
export function goesText(at: number): string {
  const days = Math.ceil((at - Date.now()) / (24 * 3600_000));
  return days <= 0 ? t('goes today') : tn(days, 'goes in {n} day', 'goes in {n} days');
}

/* "1.2 of 1.9 GB". */
export function ofSize(got: number, total: number): string {
  const a = sizeText(got);
  const b = sizeText(total);
  const unitA = a.split(' ')[1];
  const unitB = b.split(' ')[1];
  return unitA === unitB ? t('{done} of {total}', { done: a.split(' ')[0], total: b }) : t('{done} of {total}', { done: a, total: b });
}

/* "about 3 min" left at [rate] bytes a second. */
export function etaText(left: number, rate: number): string {
  if (rate <= 0) return '';
  const min = Math.max(1, Math.round(left / rate / 60));
  if (min >= 90) return t('about {n} h', { n: Math.round(min / 60) });
  return t('about {n} min', { n: min });
}

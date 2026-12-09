import type { BaseItem } from '../api/types';
import { api } from './plan';
import type { Context, Entry, ProfileSettings, SmartReason } from './model';

/* Settings · Downloads › Smart Download: which titles to keep in this browser, most likely to be played first: every
   show's next episode (Jellyfin's Next up, the show watched last first), new episodes of shows being followed, the
   shows' following episodes (up to "n ahead"), the watchlist's top titles, then picks like what was finished. Taken
   in that order until Smart Download's space is used. Titles saved by hand stay and don't count; smart picks that fall
   out of the plan (watched, show dropped, less space) go. The same rules as the Android app (core SmartRules.kt).

   A show counts as being watched when one of its episodes was played in the last RECENT_DAYS days and at least one was
   watched to the end, and only the MAX_SHOWS most recent ones do: a show started months ago and left, one only sampled,
   or a long Next up list, doesn't fill the disk. */

/* Days since a show's last played episode for it to count as being watched. */
export const RECENT_DAYS = 14;
/* Shows whose next episodes it keeps, the most recently watched first. */
export const MAX_SHOWS = 4;

export interface Show { seriesId: string; episodes: BaseItem[] }
export interface Candidate { item: BaseItem; reason: SmartReason }
export interface SmartPlan { add: Candidate[]; remove: string[]; keep: Set<string> }

const unplayed = (it: BaseItem) => !it.UserData?.Played;

/* A new episode counts only when its show is up to it (among its next `ahead`), not in a later season someone hasn't
   reached. `next` false (Smart Download's next episodes off): the shows only say which new episodes count. */
export function candidates(shows: Show[], ahead: number, fresh: BaseItem[] = [], watchlist: BaseItem[] = [], picks: BaseItem[] = [], next = true): Candidate[] {
  const queues = shows.slice(0, MAX_SHOWS).map((s) => s.episodes.filter(unplayed).slice(0, Math.max(0, ahead)));
  const upcoming = new Set(queues.flat().map((it) => it.Id));
  const out: Candidate[] = [];
  if (next) queues.forEach((q) => { if (q[0]) out.push({ item: q[0], reason: 'next' }); });
  fresh.filter((it) => unplayed(it) && upcoming.has(it.Id)).forEach((it) => out.push({ item: it, reason: 'new' }));
  if (next) for (let round = 1; round < ahead; round++) queues.forEach((q) => { if (q[round]) out.push({ item: q[round], reason: 'next' }); });
  watchlist.filter(unplayed).forEach((it) => out.push({ item: it, reason: 'watchlist' }));
  picks.filter(unplayed).forEach((it) => out.push({ item: it, reason: 'picks' }));
  const seen = new Set<string>();
  return out.filter((c) => (seen.has(c.item.Id) ? false : (seen.add(c.item.Id), true)));
}

/* [budget]: bytes Smart Download may hold; [size]: a title's bytes as it would be saved. */
export function plan(list: Candidate[], entries: Entry[], budget: number, size: (it: BaseItem) => number): SmartPlan {
  const have = new Map(entries.map((e) => [e.itemId, e]));
  let used = 0;
  const keep = new Set<string>();
  const add: Candidate[] = [];
  for (const c of list) {
    const e = have.get(c.item.Id);
    // Saved by hand: it stays whatever happens, outside Smart Download's space.
    if (e && !e.smart) continue;
    const bytes = e?.size || size(c.item);
    // Too big for what's left: a later, smaller one may still fit.
    if (used + bytes > budget) continue;
    used += bytes;
    keep.add(c.item.Id);
    if (!e) add.push(c);
  }
  const remove = entries.filter((e) => e.smart && !keep.has(e.itemId)).map((e) => e.itemId);
  return { add, remove, keep };
}

/* What Smart Download may pick from for the profile, most likely first. */
export async function findCandidates(ctx: Context, s: ProfileSettings): Promise<Candidate[]> {
  const fields = 'MediaSources,DateCreated,Overview,ParentId';
  const items = <T = BaseItem>(r: { Items?: T[] } | undefined) => r?.Items ?? [];
  // The shows being watched, most recent first; only shows played lately count, so one started months ago and left
  // doesn't come back, and only once an episode was watched to the end, so one only sampled doesn't either.
  const watching: BaseItem[] = [];
  if (s.next || s.newEpisodes) {
    const cutoff = new Date(Date.now() - RECENT_DAYS * 24 * 3600_000).toISOString();
    const nextUp = items(await api<{ Items?: BaseItem[] }>(ctx, 'GET', '/Shows/NextUp', {
      query: { userId: ctx.userId, limit: MAX_SHOWS * 3, enableUserData: true, enableResumable: true, enableRewatching: false, nextUpDateCutoff: cutoff, fields, enableTotalRecordCount: false }
    }).catch(() => undefined));
    for (const next of nextUp) {
      if (watching.length === MAX_SHOWS) break;
      if (!next.SeriesId) continue;
      const finished = items(await api<{ Items?: BaseItem[] }>(ctx, 'GET', '/Items', {
        query: { userId: ctx.userId, parentId: next.SeriesId, includeItemTypes: 'Episode', recursive: true, filters: 'IsPlayed', limit: 1, enableTotalRecordCount: false }
      }).catch(() => undefined));
      if (finished.length) watching.push(next);
    }
  }
  const shows: Show[] = [];
  for (const next of watching) {
    if (!next.SeriesId) continue;
    const following = items(await api<{ Items?: BaseItem[] }>(ctx, 'GET', `/Shows/${next.SeriesId}/Episodes`, {
      query: { userId: ctx.userId, startItemId: next.Id, limit: s.ahead + 1, isMissing: false, enableUserData: true, fields }
    }).catch(() => undefined));
    const list = [next, ...following.filter((e) => e.Id !== next.Id)];
    shows.push({ seriesId: next.SeriesId, episodes: list });
  }
  const followed = new Set(watching.map((e) => e.SeriesId).filter(Boolean));
  let fresh: BaseItem[] = [];
  if (s.newEpisodes) {
    const since = Date.now() - 4 * 24 * 3600_000;
    const latest = await api<BaseItem[]>(ctx, 'GET', '/Items/Latest', {
      query: { userId: ctx.userId, includeItemTypes: 'Episode', groupItems: false, limit: 30, isPlayed: false, fields, enableUserData: true }
    }).catch(() => [] as BaseItem[]);
    fresh = (latest ?? []).filter((e) => followed.has(e.SeriesId) && Date.parse(e.DateCreated ?? '') >= since);
  }
  let watchlist: BaseItem[] = [];
  if (s.watchlist && ctx.watchlist) {
    const list = await api<{ items: { item?: BaseItem }[] }>(ctx, 'GET', '/Seedy/Me/Watchlist').catch(() => ({ items: [] }));
    for (const it of list.items.map((x) => x.item).filter((x): x is BaseItem => !!x).slice(0, s.watchlistCount)) {
      if (it.Type === 'Movie') watchlist.push(it);
      else if (it.Type === 'Series') {
        const up = items(await api<{ Items?: BaseItem[] }>(ctx, 'GET', '/Shows/NextUp', { query: { userId: ctx.userId, seriesId: it.Id, limit: 1, enableResumable: true, fields } }).catch(() => undefined));
        const first = up[0] ?? items(await api<{ Items?: BaseItem[] }>(ctx, 'GET', `/Shows/${it.Id}/Episodes`, { query: { userId: ctx.userId, limit: 1, isMissing: false, fields } }).catch(() => undefined))[0];
        if (first) watchlist.push(first);
      }
    }
  }
  let picks: BaseItem[] = [];
  if (s.picks) {
    const finished = items(await api<{ Items?: BaseItem[] }>(ctx, 'GET', '/Items', {
      query: { userId: ctx.userId, includeItemTypes: 'Movie', recursive: true, filters: 'IsPlayed', sortBy: 'DatePlayed', sortOrder: 'Descending', limit: 3, enableTotalRecordCount: false }
    }).catch(() => undefined));
    const seen = new Set<string>();
    for (const f of finished) {
      const similar = items(await api<{ Items?: BaseItem[] }>(ctx, 'GET', `/Items/${f.Id}/Similar`, { query: { userId: ctx.userId, limit: 6, fields } }).catch(() => undefined));
      for (const it of similar) if (it.Type === 'Movie' && !it.UserData?.Played && !seen.has(it.Id)) { seen.add(it.Id); picks.push(it); }
    }
    picks = picks.slice(0, s.picksCount);
  }
  return candidates(shows, s.ahead, fresh, watchlist, picks, s.next);
}

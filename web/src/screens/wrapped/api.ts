import { get, post } from '../../api/client';
import type { BaseItem } from '../../api/types';

/* /Seedy/Me/Wrapped: each profile's year on Seedy, built once in December (1 January to 30 November, in the time zone
   the apps report) and kept. Clients write every sentence themselves from these numbers (copy.ts). */

export type StoryKey = 'cover' | 'hours' | 'lover' | 'genres' | 'shows' | 'movie' | 'binge' | 'clock' | 'requests' | 'oddest' | 'personality' | 'summary';
export const STORY_KEYS: StoryKey[] = ['cover', 'hours', 'lover', 'genres', 'shows', 'movie', 'binge', 'clock', 'requests', 'oddest', 'personality', 'summary'];

export interface WrappedTitle { id: string; name: string; episodes: number; watchMs: number; item?: BaseItem | null }
export interface WrappedGenre { name: string; key?: string | null; pct: number }
export interface WrappedStat { key: string; value: number; extra?: number | null }

export interface Wrapped {
  /** The snapshot's format: each year's Wrapped is kept for good, so this app may meet older ones. */
  v?: number;
  year: number;
  builtAt: string;
  zone: string;
  stories: string[];
  /** Video watched (shows, movies, Live TV, other videos), ms. */
  watchMs: number;
  plays: number;
  prevWatchMs?: number | null;
  rank?: number | null;
  viewers: number;
  genres: WrappedGenre[];
  otherPct: number;
  shows: WrappedTitle[];
  seasonsFinished: number;
  showsStarted: number;
  movie?: {
    id: string; name: string; views: number; watchMs: number; dates: string[]; item?: BaseItem | null;
    /** Its genres' keys (drama, romance…). */
    genres?: string[] | null;
  } | null;
  movies: number;
  /** Time on movies and on shows, the shows watched and their episodes (absent from Wrapped built before they were). */
  movieMs?: number;
  moviesPlayed?: number;
  moviesRewatched?: number;
  showsWatched?: number;
  showsFinished?: number;
  episodes?: number;
  showMs?: number;
  binge?: {
    id: string; name: string; episodes: number; season?: number | null; seasonTo?: number | null;
    lastSeason?: number | null; lastEpisode?: number | null; start: string; end: string; item?: BaseItem | null;
    /** Minutes watched of each episode, in order. */
    minutes?: number[];
  } | null;
  still: { asked: number; yes: number };
  clock?: { hours: number[]; peak: string; kind: 'night' | 'morning' | 'afternoon' | 'evening'; pct: number; day: number } | null;
  personality: { key: string; stats: WrappedStat[] };
  musicMs: number;
  books: number;
  /** The year's requests through Seerr (absent without Seerr, or from Wrapped built before they were counted). */
  requests?: WrappedRequests | null;
  /** The oddest of them. */
  oddest?: WrappedOddest | null;
}

export interface WrappedRequests {
  count: number;
  /** On the server now. */
  here: number;
  /** Waiting for approval, approved or downloading. */
  coming: number;
  declined: number;
  /** The one that landed soonest after it was asked for. */
  fastest?: { name: string; season?: number | null; seasonTo?: number | null; ms: number } | null;
  /** The genre asked for most. */
  genre?: WrappedGenre | null;
}

export interface WrappedOddest {
  tmdbId: number;
  mediaType: 'movie' | 'tv';
  name: string;
  year?: number | null;
  /** TMDB's average, out of 10. */
  rating: number;
  votes: number;
  /** People who asked for it, this profile included. */
  requesters: number;
  /** How odd, 0–100. */
  score: number;
  posterPath?: string | null;
  item?: BaseItem | null;
}

export interface WrappedStatus { years: number[]; current?: { year: number; watchMs: number; stories: number } | null }

const timeZone = () => {
  try { return Intl.DateTimeFormat().resolvedOptions().timeZone; } catch { return undefined; }
};

export const getWrappedStatus = () => get<WrappedStatus>('/Seedy/Me/Wrapped', { tz: timeZone() });
export const getWrapped = (year: number) => get<Wrapped>(`/Seedy/Me/Wrapped/${year}`, { tz: timeZone() });

/* How far the person got, for Admin › Wrapped: the server keeps the furthest story. Fire and forget. */
export function recordSeen(year: number, story: StoryKey) {
  post<void>(`/Seedy/Me/Wrapped/${year}/Seen`, { story }).catch(() => { /* not worth bothering anyone */ });
}

/* Admin › Wrapped: everyone's Wrapped for a year, and who opened theirs. */
export interface WrappedPerson {
  userId: string;
  name: string;
  imageTag?: string;
  hasWrapped: boolean;
  builtAt?: string | null;
  /** Built before December: it's built again once December starts. */
  preview: boolean;
  watchMs: number;
  stories: number;
  /** First opened; null when they never did. */
  openedAt?: string | null;
  lastOpenedAt?: string | null;
  opens: number;
  /** The furthest story reached, from 1; 0 when the app didn't say (apps before this one). */
  seen: number;
  of: number;
  client?: string | null;
  device?: string | null;
}

export interface WrappedPeople { year: number; years: number[]; people: WrappedPerson[] }

export const getWrappedPeople = (year: number, signal?: AbortSignal) => get<WrappedPeople>(`/Seedy/Admin/Wrapped/${year}/People`, undefined, signal);
/* Someone's Wrapped as they see it; opening it here doesn't count as theirs opened. */
export const getWrappedOf = (year: number, userId: string) => get<Wrapped>(`/Seedy/Admin/Wrapped/${year}/People/${userId}`);

/* The stories this app knows, in the server's order. */
export const storiesOf = (w: Wrapped): StoryKey[] => w.stories.filter((s): s is StoryKey => (STORY_KEYS as string[]).includes(s));

/* A player moment Wrapped counts: an intro skipped, "Still watching?" asked or answered. Fire and forget. */
export function recordMoment(kind: 'introSkipped' | 'stillAsked' | 'stillYes' | 'stillStop', itemId?: string, ms?: number) {
  post<void>('/Seedy/Me/Moments', { kind, itemId, ms: ms ? Math.round(ms) : undefined }).catch(() => { /* not worth bothering anyone */ });
}

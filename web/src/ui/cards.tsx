import type { ComponentChildren } from 'preact';
import { createPortal } from 'preact/compat';
import { useEffect, useLayoutEffect, useRef, useState } from 'preact/hooks';
import { cardArt, personImageUrl, tmdbImage, type CardArt } from '../api/images';
import type { BaseItem } from '../api/types';
import type { SeerrItem } from '../api/seedy';
import { Link, href, navigate } from '../lib/router';
import { initials, pct, progressFraction, score } from '../lib/format';
import { useStore } from '../lib/store';
import { tvActive } from '../screens/me/effects';
import { isAudioItem } from '../audio/api';
import { playItem } from '../audio/engine';
import { Icon } from './icons';
import { meStore } from '../lib/app-state';
import { canWatchlist, onWatchlist, titleOnWatchlist, toggleWatchlist, toggleWatchlistTitle, useWatchlistKey, watchlistStore, watchlistTarget } from '../lib/watchlist';
import { t } from '../lib/i18n';

/* ── Artwork ── */

function Img({ src, class: cls, alt = '' }: { src: string; class?: string; alt?: string }) {
  const [loaded, setLoaded] = useState(false);
  return (
    <img
      src={src}
      alt={alt}
      class={cls}
      loading="lazy"
      decoding="async"
      style={{ opacity: loaded ? 1 : 0, transition: 'opacity 240ms ease' }}
      onLoad={() => setLoaded(true)}
    />
  );
}

export function Art({ art, title, titleClass }: { art: CardArt; title: string; titleClass?: string }) {
  return (
    <>
      {art.src && art.contain && <Img src={art.src} class="art-blur" />}
      {art.src && <Img src={art.src} class={art.contain ? 'art-contain' : 'art'} />}
      {art.logo && <><div class="art-shade" /><Img src={art.logo} class="art-logo" /></>}
      {art.titleOnArt && <span aria-hidden="true" class={'art-title' + (titleClass ? ' ' + titleClass : '')}>{title}</span>}
    </>
  );
}

export function Progress({ fraction, size = 8, class: cls }: { fraction: number; size?: 8 | 6 | 5 | 4; class?: string }) {
  return (
    <div class={'bar' + (size !== 8 ? ' is-' + size : '') + (cls ? ' ' + cls : '')} role="progressbar" aria-valuemin={0} aria-valuemax={100} aria-valuenow={Math.round(fraction * 100)}>
      <i style={{ width: pct(fraction) }} />
    </div>
  );
}

export function WatchedCheck({ size = 28 }: { size?: number }) {
  return (
    <span aria-label={t('Watched')} class="watched-dot" style={size !== 28 ? { width: size + 'px', height: size + 'px' } : undefined}>
      <Icon name="check" size={size === 28 ? 15 : 13} stroke={3} />
    </span>
  );
}

export const detailsPath = (item: Pick<BaseItem, 'Id' | 'Type'>) => `/details/${item.Id}`;
export const playPath = (item: Pick<BaseItem, 'Id'>, opts: { from?: string; restart?: boolean; startTicks?: number } = {}) => {
  const q = new URLSearchParams();
  if (opts.from) q.set('from', opts.from);
  if (opts.restart) q.set('restart', '1');
  if (opts.startTicks && opts.startTicks > 0) q.set('t', String(Math.round(opts.startTicks)));
  const s = q.toString();
  return `/play/${item.Id}${s ? '?' + s : ''}`;
};

/* ── Play disc ──
   Every card of something playable gets the Continue watching card's play disc (Main board: 56 px, light, centred),
   shown on hover and keyboard focus. The disc plays; the rest of the card opens the details page. It is a sibling of
   the card's link, never inside it. Shows and seasons play their resume point or next episode (the player resolves them). */

const PLAYABLE = new Set(['Movie', 'Series', 'Season', 'Episode', 'Video', 'MusicVideo', 'Audio', 'AudioBook', 'MusicAlbum', 'Playlist']);
export const canPlayCard = (item: Pick<BaseItem, 'Type' | 'LocationType'>) => PLAYABLE.has(item.Type) && item.LocationType !== 'Virtual';

export function CardPlay({ item, label, origin, onPlay }: { item: BaseItem; label: string; origin?: string; onPlay?: () => void }) {
  // TV remotes move from card to card and OK opens the card, so the disc stays out of the arrow keys' path there.
  const tv = useStore(tvActive);
  return (
    <button
      type="button"
      class="card-play"
      aria-label={label}
      tabIndex={tv ? -1 : undefined}
      onClick={() => {
        onPlay?.();
        // Songs, albums, artists, music playlists and audiobooks play in the audio player.
        if (isAudioItem(item)) void playItem(item);
        else navigate(playPath(item, { from: origin }));
      }}
    >
      <Icon name="playRound" size={22} />
    </button>
  );
}

const playLabel = (item: BaseItem, name: string) =>
  ((item.UserData?.PlaybackPositionTicks ?? 0) > 0 && !item.UserData?.Played ? t('Resume {name}', { name }) : t('Play {name}', { name }));

/* ── Watchlist bookmark over a poster ──
   Adding to the watchlist board: outline while the title isn't on the list, filled white once it is; hovering it (or
   reaching it with the keyboard) shows "Add to watchlist W" under it, since W does the same on any poster. */

export function WatchlistMark({ on, class: cls, label, size = 16, onToggle }: {
  on: boolean; class: string; label: string; size?: number; onToggle: () => void;
}) {
  const ref = useRef<HTMLButtonElement>(null);
  const [tip, setTip] = useState(false);
  const timer = useRef(0);
  const show = (delay: number) => {
    window.clearTimeout(timer.current);
    timer.current = window.setTimeout(() => setTip(true), delay);
  };
  const hide = () => { window.clearTimeout(timer.current); setTip(false); };
  useEffect(() => () => window.clearTimeout(timer.current), []);
  return (
    <>
      <button
        ref={ref} type="button" class={cls} aria-label={label} aria-pressed={on ? 'true' : 'false'} aria-keyshortcuts="W"
        onPointerEnter={(e) => { if (e.pointerType === 'mouse') show(350); }}
        onPointerLeave={hide}
        onFocus={() => { if (ref.current?.matches(':focus-visible')) show(0); }}
        onBlur={hide}
        onClick={() => { hide(); onToggle(); }}
      >
        <Icon name="bookmark" size={size} stroke={2.2} filled={on} />
      </button>
      {tip && <MarkTip anchor={ref.current} on={on} onGone={hide} />}
    </>
  );
}

/* Under the button, from its left edge, kept inside the window; gone as soon as anything scrolls. */
function MarkTip({ anchor, on, onGone }: { anchor: HTMLElement | null; on: boolean; onGone: () => void }) {
  const ref = useRef<HTMLDivElement>(null);
  const [pos, setPos] = useState<{ left: number; top: number } | null>(null);
  useLayoutEffect(() => {
    if (!anchor || !ref.current) return;
    const r = anchor.getBoundingClientRect();
    const w = ref.current.offsetWidth;
    const vw = document.documentElement.clientWidth;
    setPos({ left: Math.max(8, Math.min(r.left, vw - 8 - w)), top: r.bottom + 10 });
  }, [anchor, on]);
  useEffect(() => {
    window.addEventListener('scroll', onGone, true);
    return () => window.removeEventListener('scroll', onGone, true);
  }, [onGone]);
  return createPortal(
    <div ref={ref} role="tooltip" class="mark-tip" style={pos ? { left: pos.left + 'px', top: pos.top + 'px' } : { visibility: 'hidden' }}>
      {on ? t('Remove from watchlist') : t('Add to watchlist')}
      <kbd>W</kbd>
    </div>,
    document.body
  );
}

/* What W does over a library card: its movie or show, or an episode's show. */
function useCardWatchlistKey(item: BaseItem) {
  const supported = !!useStore(meStore).watchlist;
  const target = supported ? watchlistTarget(item) : null;
  return useWatchlistKey(target ? () => void toggleWatchlist(target, !watchlistStore.get().items.has(target.Id)) : null);
}

/* ── 16:9 item card ── */

export interface ItemCardProps {
  item: BaseItem;
  width?: number;
  title?: string;
  meta?: ComponentChildren;
  tag?: string;
  isNew?: boolean;
  progress?: number;
  barSize?: 8 | 6;
  watched?: boolean;
  unwatched?: number;
  /* Show the play disc; by default it shows for anything playable. */
  play?: boolean;
  origin?: string;
  titleSize?: 15 | 14;
  titleWeight?: 700 | 600;
  /* Buttons over the art: Home cards' ⋯. A function gets the card's title as last changed by them (marked watched…)
     and how to change it. */
  hoverTools?: ComponentChildren | ((item: BaseItem, replace: (next: BaseItem) => void) => ComponentChildren);
  grid?: boolean;
  artWidth?: number;
  onOpen?: () => void;
}

export function ItemCard(p: ItemCardProps) {
  // What the card's menu changed (watched, favourite) until the row brings the title again.
  const [live, setLive] = useState<BaseItem | null>(null);
  const u = p.item.UserData;
  useEffect(() => setLive(null), [p.item.Id, u?.Played, u?.IsFavorite, u?.PlaybackPositionTicks]);
  const item = live?.Id === p.item.Id ? live : p.item;
  const watched = live && p.watched !== undefined ? !!item.UserData?.Played : p.watched;
  const progress = live && item.UserData?.Played ? undefined : p.progress;
  const keys = useCardWatchlistKey(item);
  const title = p.title ?? (item.Type === 'Episode' ? item.SeriesName ?? item.Name : item.Name);
  const art = cardArt(item, p.artWidth ?? 640);
  const target = detailsPath(item);
  const canPlay = p.play ?? canPlayCard(item);
  const name = title + (item.Type === 'Episode' && item.Name && item.Name !== title ? ', ' + item.Name : '');
  const style = p.width ? { flex: `0 0 ${p.width}px`, width: p.width + 'px' } : undefined;
  const titleCls = 'card-title' + (p.titleSize === 14 ? ' is-14' : '') + (p.titleWeight === 600 ? ' is-600' : '');
  const open = (e: MouseEvent) => {
    if (e.defaultPrevented || e.button !== 0 || e.metaKey || e.ctrlKey || e.shiftKey) return;
    e.preventDefault();
    p.onOpen?.();
    navigate(target);
  };

  return (
    <div class={'card' + (canPlay ? ' has-play' : '') + (p.hoverTools ? ' has-tool' : '')} style={style} {...keys}>
      <div class="card-media">
        <a href={href(target)} class="card-link" onClick={open} aria-label={name}>
          <Art art={art} title={title} />
          {p.tag && <span class="tag">{p.tag}</span>}
          {p.isNew && <span class="tag is-new">{t('New')}</span>}
          {p.unwatched ? <span class="count-pill">{t('Unwatched')} <b>{p.unwatched}</b></span> : null}
          {watched && <WatchedCheck />}
        </a>
        {canPlay && <span class="card-hover" aria-hidden="true" />}
        {canPlay && <CardPlay item={item} label={playLabel(item, name)} origin={p.origin} onPlay={p.onOpen} />}
        {progress !== undefined && progress > 0 && <Progress fraction={progress} size={p.barSize ?? 8} class="card-bar" />}
        {typeof p.hoverTools === 'function' ? p.hoverTools(item, setLive) : p.hoverTools}
      </div>
      <Link to={target} class="card-text" tabIndex={-1} onClick={() => p.onOpen?.()}>
        <span class={titleCls}>{title}</span>
        {p.meta && <span class="card-meta">{p.meta}</span>}
      </Link>
    </div>
  );
}

/* Picking titles in a library (Library · select several board): a tick box on each card; while picking, a click
   anywhere on a card ticks it. */
export interface CardSelect {
  active: boolean;
  selected: boolean;
  /* shift: extend from the last ticked card. */
  toggle: (shift: boolean) => void;
}

/* A long press on a touch screen starts picking (there's no hover to show the tick box). */
function useLongPress(onLong?: () => void) {
  const timer = useRef(0);
  const fired = useRef(false);
  if (!onLong) return {};
  const cancel = () => { window.clearTimeout(timer.current); };
  return {
    onPointerDown: (e: PointerEvent) => {
      fired.current = false;
      if (e.pointerType !== 'touch') return;
      timer.current = window.setTimeout(() => { fired.current = true; onLong(); }, 500);
    },
    onPointerUp: cancel, onPointerCancel: cancel, onPointerMove: (e: PointerEvent) => { if (Math.abs(e.movementX) + Math.abs(e.movementY) > 6) cancel(); },
    onContextMenu: (e: Event) => { if (fired.current) e.preventDefault(); },
    onClickCapture: (e: MouseEvent) => { if (fired.current) { fired.current = false; e.preventDefault(); e.stopPropagation(); } }
  };
}

/* Library grid card: hover shows mark watched, favourite, play and runtime (Library board), and the watchlist bookmark
   on movies and shows. */
export function LibraryCard({ item, meta, onToggleWatched, onToggleFavorite, runtimeLabel, origin, select }: {
  item: BaseItem;
  meta?: ComponentChildren;
  onToggleWatched: () => void;
  onToggleFavorite: () => void;
  runtimeLabel?: string;
  origin?: string;
  select?: CardSelect;
}) {
  const press = useLongPress(select && !select.active ? () => select.toggle(false) : undefined);
  const art = cardArt(item, 520);
  const played = !!item.UserData?.Played;
  const fav = !!item.UserData?.IsFavorite;
  const progress = progressFraction(item);
  const canPlay = canPlayCard(item);
  const count = item.Type === 'Series' ? item.UserData?.UnplayedItemCount ?? 0 : 0;
  const picking = !!select?.active;
  const keys = useStore(watchlistStore);
  const listable = !!useStore(meStore).watchlist && canWatchlist(item);
  const listed = listable && onWatchlist(keys, item);
  const wkey = useWatchlistKey(listable && !picking ? () => void toggleWatchlist(item, !watchlistStore.get().items.has(item.Id)) : null);
  return (
    <div
      class={'card lib-card' + (canPlay ? ' has-play' : '') + (picking ? ' is-picking' : '') + (select?.selected ? ' is-picked' : '')}
      {...press}
      {...wkey}
      onClickCapture={picking ? (e: MouseEvent) => {
        if ((e.target as HTMLElement).closest('.lib-pick')) return;
        e.preventDefault();
        e.stopPropagation();
        select!.toggle(e.shiftKey);
      } : press.onClickCapture}
    >
      <div class="card-media">
        <Link to={detailsPath(item)} class="lib-card-link" aria-label={item.Name} tabIndex={picking ? -1 : undefined}>
          <Art art={art} title={item.Name} titleClass="is-17" />
        </Link>
        {played && <WatchedCheck />}
        {count > 0 && !played && <span class="count-pill">{t('Unwatched')} <b>{count}</b></span>}
        {!played && progress > 0 && <Progress fraction={progress} size={6} class="card-bar" />}
        <div class="lib-hover">
          <div class="lib-hover-top">
            {listable && (
              <WatchlistMark class="lib-tool is-mark" on={listed} label={listed ? t('Remove from watchlist') : t('Add to watchlist')} onToggle={() => void toggleWatchlist(item, !listed)} />
            )}
            <button type="button" class="lib-tool" aria-label={played ? t('Mark as unwatched') : t('Mark as watched')} aria-pressed={played ? 'true' : 'false'} onClick={onToggleWatched}>
              <Icon name="check" size={16} stroke={2.6} />
            </button>
            <button type="button" class="lib-tool" aria-label={fav ? t('Remove from favorites') : t('Add to favorites')} aria-pressed={fav ? 'true' : 'false'} onClick={onToggleFavorite}>
              <Icon name="heart" size={16} stroke={2.2} filled={fav} />
            </button>
          </div>
          {runtimeLabel ? <span class="tag lib-runtime">{runtimeLabel}</span> : <span />}
        </div>
        {canPlay && !picking && <CardPlay item={item} label={playLabel(item, item.Name)} origin={origin} />}
        {picking && !select!.selected && <span aria-hidden="true" class="lib-pick-dim" />}
        {select && (
          <button type="button" role="checkbox" class="lib-pick" aria-checked={select.selected ? 'true' : 'false'} aria-label={t('Select {name}', { name: item.Name ?? '' })}
            onClick={(e) => { e.preventDefault(); e.stopPropagation(); select.toggle(e.shiftKey); }}>
            <Icon name="check" size={17} stroke={3.2} />
          </button>
        )}
      </div>
      <Link to={detailsPath(item)} class="card-text" tabIndex={-1}>
        <span class="card-title is-14 is-600">{item.Name}</span>
        {meta && <span class="card-meta">{meta}</span>}
      </Link>
    </div>
  );
}

/* ── Seerr poster (2:3). Coloured type pills only appear on these. ── */

export function SeerrStatusPill({ status }: { status: SeerrItem['status'] }) {
  if (status === 'available' || status === 'partial')
    return (
      <span class="pill is-scrim status-corner">
        <Icon name="check" size={12} stroke={3.2} color="var(--seedy-ok)" />
        {status === 'partial' ? t('Partly available') : t('Available')}
      </span>
    );
  if (status === 'pending' || status === 'processing')
    return (
      <span class="pill is-scrim status-corner">
        <span class="pip" style={{ background: 'var(--seedy-pending)' }} />
        {t('Requested')}
      </span>
    );
  return null;
}

/* "movie" / "series" inside a poster's spoken name. */
const kindWord = (item: Pick<SeerrItem, 'mediaType'>) => (item.mediaType === 'movie' ? t('movie') : t('series'));

export function TypePill({ type }: { type: 'movie' | 'tv' | 'upcoming' }) {
  const cls = type === 'movie' ? 'is-movie' : type === 'tv' ? 'is-series' : 'is-upcoming';
  return <span class={'type-pill ' + cls}>{type === 'movie' ? t('Movie') : type === 'tv' ? t('Series') : t('Upcoming')}</span>;
}

export const seerrPath = (s: Pick<SeerrItem, 'mediaType' | 'tmdbId'>) => `/request/${s.mediaType}/${s.tmdbId}`;
/* On the server already (all of it or some seasons), with the library item to open. */
export const inLibrary = (s: Pick<SeerrItem, 'jellyfinItemId' | 'status'>) => !!s.jellyfinItemId && (s.status === 'available' || s.status === 'partial');
/* Where a Seerr title opens: its library page once it's on the server, else its Seerr page. */
export const seerrTarget = (s: Pick<SeerrItem, 'mediaType' | 'tmdbId' | 'jellyfinItemId' | 'status'>) => (inLibrary(s) ? `/details/${s.jellyfinItemId}` : seerrPath(s));

export function PosterCard({ item, width, canRequest, onRequest, requesting, showRequestButton, requestedLabel, title: shownTitle, upcoming, meta, metaAccent }: {
  item: SeerrItem;
  width?: number;
  canRequest: boolean;
  onRequest: (item: SeerrItem) => void;
  requesting?: boolean;
  /* Search shows the Request button under the poster rather than on hover. */
  showRequestButton?: boolean;
  requestedLabel?: string;
  /* Requests rows: a title other than the item's ("Series · Season 4"). */
  title?: string;
  /* Upcoming rows: the green Upcoming pill instead of the type, no status corner, and `meta` (the date) under the title. */
  upcoming?: boolean;
  meta?: ComponentChildren;
  metaAccent?: boolean;
}) {
  const title = shownTitle ?? item.title;
  const poster = tmdbImage(item.posterPath, 'w342');
  const target = seerrTarget(item);
  const requestable = canRequest && (item.status === 'none' || item.status === 'declined');
  const style = width ? { flex: `0 0 ${width}px`, width: width + 'px' } : undefined;
  // TV remotes move from card to card and OK opens the title, so Request waits on its page rather than over the poster.
  const tv = useStore(tvActive);
  const listable = !!useStore(meStore).watchlist;
  const listed = titleOnWatchlist(useStore(watchlistStore), item);
  const wkey = useWatchlistKey(listable && !tv ? () => void toggleWatchlistTitle(item) : null);
  return (
    <div class="card poster-card" style={style} {...wkey}>
      <div class="card-media is-poster" tabIndex={-1}>
        <Link to={target} class="poster-link" aria-label={item.year && !upcoming ? t('{title}, {kind}, {year}', { title, kind: kindWord(item), year: item.year }) : t('{title}, {kind}', { title, kind: kindWord(item) })}>
          {poster ? <Img src={poster} class="art" /> : <span aria-hidden="true" class="art-title">{title}</span>}
        </Link>
        <TypePill type={upcoming ? 'upcoming' : item.mediaType} />
        {!upcoming && <SeerrStatusPill status={item.status} />}
        {!showRequestButton && !tv && (
          <div class="poster-hover">
            {listable && (
              <WatchlistMark class="poster-mark" on={listed} label={listed ? t('Remove {title} from watchlist', { title }) : t('Add {title} to watchlist', { title })}
                onToggle={() => void toggleWatchlistTitle(item, !listed)} />
            )}
            {requestable && (
              <button type="button" class="btn btn-primary is-sm is-block" aria-haspopup={item.mediaType === 'tv' ? 'dialog' : undefined} disabled={requesting} onClick={() => onRequest(item)}>
                <Icon name="plus" size={18} stroke={2.6} />
                {requesting ? t('Requesting…') : t('Request')}
              </button>
            )}
            <Link to={target} class="btn poster-more">{inLibrary(item) ? t('Open') : t('More info')}</Link>
          </div>
        )}
      </div>
      <Link to={target} class="card-text" tabIndex={-1}>
        <span class="card-title is-14">{title}</span>
        {meta !== undefined ? (
          <span class="card-meta" style={{ fontWeight: 600, color: metaAccent ? 'var(--seedy-accent)' : undefined }}>{meta}</span>
        ) : (
          <span class="card-meta is-score">
            {item.rating ? <><Icon name="star" size={13} color="var(--seedy-accent)" />{score(item.rating)}</> : null}
            {item.rating && item.year ? ' · ' : ''}
            {item.year}
          </span>
        )}
      </Link>
      {showRequestButton && requestable && (
        <button type="button" class="btn btn-primary is-sm is-block" aria-label={item.year ? t('Request {title} ({kind}, {year})', { title: item.title, kind: kindWord(item), year: item.year }) : t('Request {title} ({kind})', { title: item.title, kind: kindWord(item) })} aria-haspopup={item.mediaType === 'tv' ? 'dialog' : undefined} disabled={requesting} onClick={() => onRequest(item)}>
          <Icon name="plus" size={18} stroke={2.6} />
          {requesting ? t('Requesting…') : t('Request')}
        </button>
      )}
      {showRequestButton && !requestable && (item.status === 'pending' || item.status === 'processing') && (
        <span class="requested-by">{requestedLabel ?? (item.requestedBy ? t('Requested by {name}', { name: item.requestedBy }) : t('Requested'))}</span>
      )}
    </div>
  );
}

/* Upcoming movies and shows: series or movie poster, green Upcoming pill, date in accent when today. */
export function UpcomingCard({ title, posterSrc, line, when, isToday, to, width = 180 }: {
  title: string; posterSrc?: string; line?: string; when: string; isToday: boolean; to: string; width?: number;
}) {
  return (
    <Link to={to} class="card poster-card" style={{ flex: `0 0 ${width}px`, width: width + 'px', gap: '10px' }}>
      <div class="card-media is-poster">
        {posterSrc ? <Img src={posterSrc} class="art" /> : <span aria-hidden="true" class="art-title">{title}</span>}
        <TypePill type="upcoming" />
      </div>
      <span class="card-text" style={{ gap: '2px' }}>
        <span class="card-title is-14">{title}</span>
        {line && <span class="card-meta" style={{ color: 'var(--seedy-text-2)' }}>{line}</span>}
        <span class="card-meta" style={{ fontWeight: 600, color: isToday ? 'var(--seedy-accent)' : 'var(--seedy-text-3)' }}>{when}</span>
      </span>
    </Link>
  );
}

/* Top 10: outlined rank tucked under the card. The link covers rank and card; the play disc sits above it. */
export function Top10Card({ rank, item: given, meta, onOpen, tools }: {
  rank: number; item: BaseItem; meta: string; onOpen?: () => void;
  /* The ⋯ menu, as on the other Home cards. */
  tools?: (item: BaseItem, replace: (next: BaseItem) => void) => ComponentChildren;
}) {
  const [live, setLive] = useState<BaseItem | null>(null);
  const u = given.UserData;
  useEffect(() => setLive(null), [given.Id, u?.Played, u?.IsFavorite, u?.PlaybackPositionTicks]);
  const item = live?.Id === given.Id ? live : given;
  const art = cardArt(item, 600);
  const canPlay = canPlayCard(item);
  const keys = useCardWatchlistKey(item);
  return (
    <div class={'top10' + (canPlay ? ' has-play' : '') + (tools ? ' has-tool' : '')} {...keys}>
      <Link to={detailsPath(item)} class="top10-link" aria-label={t('Number {rank}: {name}', { rank, name: item.Name })} onClick={onOpen} />
      <span aria-hidden="true" class="top10-rank" style={{ width: rank === 10 ? '172px' : '100px' }}>{rank}</span>
      <div class="card top10-card">
        <div class="card-media">
          <Art art={art} title={item.Name} />
          {canPlay && <span class="card-hover" aria-hidden="true" />}
          {canPlay && <CardPlay item={item} label={playLabel(item, item.Name)} onPlay={onOpen} />}
          {tools?.(item, setLive)}
        </div>
        <span class="card-text">
          <span class="card-title">{item.Name}</span>
          <span class="card-meta">{meta}</span>
        </span>
      </div>
    </div>
  );
}

/* My media: one tile per library. */
export function LibraryTile({ view, width = 300 }: { view: BaseItem & { Covers?: string[] }; width?: number }) {
  const art = cardArt(view, 640);
  const covers = !art.src && view.Covers?.length ? view.Covers : null;
  return (
    <Link to={`/library/${view.Id}`} class={'lib-tile' + (covers ? ' has-covers' + (view.CollectionType === 'books' ? ' is-books' : '') : '')} style={{ flex: `0 0 ${width}px`, width: width + 'px' }}>
      {art.src && <Img src={art.src} class="art" />}
      {covers && (
        <span aria-hidden="true" class="lib-tile-covers">
          {covers.map((src, i) => <Img key={src} src={src} class={'lib-tile-cover is-' + i} />)}
        </span>
      )}
      <div aria-hidden="true" class="lib-tile-shade" />
      <span class="lib-tile-name">{view.Name}</span>
    </Link>
  );
}

const CAST_BG = ['#3d2424', '#26362b', '#3f3322', '#2f2840', '#1f3a3c', '#3d2436', '#2e2e2e', '#24313d'];
const CAST_INK = ['#f0b9a0', '#d9e3b5', '#f2cf86', '#e3c4ff', '#a8e6df', '#ffb3e6', '#e0e0e0', '#c9d6e3'];
/* A cast face's colours while there's no photo, taking turns down the list. */
export const castFace = (index: number) => ({ background: CAST_BG[index % CAST_BG.length], color: CAST_INK[index % CAST_INK.length] });

export function CastCard({ person, index, role }: { person: { Id: string; Name: string; PrimaryImageTag?: string }; index: number; role?: string }) {
  const img = personImageUrl(person, 280);
  return (
    <Link to={`/details/${person.Id}`} class="cast-card">
      <span aria-hidden="true" class="cast-face" style={castFace(index)}>
        {img ? <Img src={img} class="art" /> : initials(person.Name)}
      </span>
      <span class="cast-text">
        <span class="cast-name">{person.Name}</span>
        {role && <span class="cast-role">{role}</span>}
      </span>
    </Link>
  );
}

/* Skeleton placeholders sized like the real cards: [width] for a row's fixed cards, none in a grid. */
export function SkeletonCards({ count, width, poster, second = '45%' }: { count: number; width?: number; poster?: boolean; second?: string }) {
  return (
    <>
      {Array.from({ length: count }, (_, i) => (
        <div key={i} class="card" style={width ? { flex: `0 0 ${width}px`, width: width + 'px' } : undefined} aria-hidden="true">
          <div class={'card-media skel' + (poster ? ' is-poster' : '')} />
          <div class="card-text" style={{ gap: '8px' }}>
            <span class="skel skel-line" style={{ width: '70%' }} />
            <span class="skel skel-line" style={{ width: second }} />
          </div>
        </div>
      ))}
    </>
  );
}

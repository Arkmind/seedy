import { useEffect, useState } from 'preact/hooks';
import { getWatchlist, type WatchlistEntry } from '../../api/seedy';
import type { BaseItem } from '../../api/types';
import { plural } from '../../lib/format';
import { Link, setQuery, useLocation } from '../../lib/router';
import { useAsync, useStore } from '../../lib/store';
import { viewsStore } from '../../lib/app-state';
import { PosterCard } from '../../ui/cards';
import { Header } from '../../ui/navbar/Header';
import { Icon } from '../../ui/icons';
import { MeduState } from '../../ui/medu';
import { CardGrid, ErrorState, GridSkeleton, PageHead, useRequests } from './parts';
import './lists.css';
import { t } from '../../lib/i18n';
import { useTitle } from '../../lib/title';

type GroupId = 'movies' | 'shows' | 'coming';
interface Group { id: GroupId; title: string; sub: (n: number) => string }

const GROUPS: Group[] = [
  { id: 'movies', title: 'Movies', sub: (n) => plural(n, 'title') },
  { id: 'shows', title: 'Shows', sub: (n) => plural(n, 'title') },
  // Saved from Requests: they turn into the library title once it's on the server.
  { id: 'coming', title: 'Not on the server yet', sub: (n) => plural(n, 'title') }
];

const groupOf = (e: WatchlistEntry): GroupId => (e.title ? 'coming' : e.item?.Type === 'Series' ? 'shows' : 'movies');

/* The watchlist: what the person saved to watch later, newest first, in the Favorites page's layout (no board).
   Library titles as library cards, with the bookmark among their hover tools; titles from Requests as posters, with
   their request state and Request. Movies leave once watched, shows once every episode is (the server does it). */
export function Watchlist() {
  useTitle(t('Watchlist'));
  const loc = useLocation();
  const { data, error, loading, reload } = useAsync(() => getWatchlist(), []);
  const [entries, setEntries] = useState<WatchlistEntry[]>([]);
  useEffect(() => { if (data) setEntries(data.items); }, [data]);
  const req = useRequests();

  const present = GROUPS.map((g) => ({ ...g, entries: entries.filter((e) => groupOf(e) === g.id) })).filter((g) => g.entries.length > 0);
  const movies = useStore(viewsStore).find((v) => v.CollectionType === 'movies');
  const only = loc.query.get('type') as GroupId | null;
  const shown = only && present.some((g) => g.id === only) ? present.filter((g) => g.id === only) : present;
  const replace = (next: BaseItem) => setEntries((all) => all.map((e) => (e.item?.Id === next.Id ? { ...e, item: next } : e)));

  return (
    <div class="page">
      <Header active="watchlist" />
      <main class="page-main">
        <PageHead title={t('Watchlist')} count={data && entries.length ? plural(entries.length, 'title') : undefined} />
        {present.length > 1 && (
          <nav aria-label={t('Watchlist types')} class="tab-row hscroll">
            <Link to="/watchlist" replace class="tab" aria-current={!only ? 'page' : undefined}>{t('All')}</Link>
            {present.map((g) => (
              <Link key={g.id} to={`/watchlist?type=${g.id}`} replace class="tab" aria-current={only === g.id ? 'page' : undefined}>
                {t(g.title)}<span class="tab-count">{g.entries.length}</span>
              </Link>
            ))}
          </nav>
        )}
        {loading && !data ? (
          <div class="browse-section"><span class="skel skel-line" style={{ width: '120px', height: '18px' }} /><GridSkeleton count={5} /></div>
        ) : error && !data ? (
          <ErrorState error={error} retry={reload} />
        ) : !present.length ? (
          <MeduState
            title={t('Your watchlist is empty')}
            text={t('Tap the bookmark on any movie or show to save it for later. It leaves once you’ve watched it.')}
            actions={movies
              ? <Link to={`/library/${movies.Id}`} class="btn btn-primary medu-actions-btn"><Icon name="bookmark" size={18} />{t('Browse {name}', { name: movies.Name ?? '' })}</Link>
              : <Link to="/" class="btn btn-primary medu-actions-btn"><Icon name="home" size={18} />{t('Go to Home')}</Link>}
          />
        ) : (
          shown.map((g) => (
            <section key={g.id} class="browse-section fav-section" aria-label={t(g.title)}>
              <div class="browse-section-head">
                <div class="row-head-main">
                  <h2 class="row-title">{t(g.title)}</h2>
                  <span class="row-sub">{g.sub(g.entries.length)}</span>
                </div>
                {only && <button type="button" class="row-link link-btn" onClick={() => setQuery({ type: undefined })}>{t('Show the whole watchlist')}</button>}
              </div>
              {g.id === 'coming' ? (
                <div class="poster-grid">
                  {g.entries.map((e) => (
                    <PosterCard key={e.key} item={req.apply(e.title!)} canRequest={req.canRequest} onRequest={req.request} requesting={req.busy(e.title!)} />
                  ))}
                </div>
              ) : (
                <CardGrid items={g.entries.map((e) => e.item!)} onReplace={replace} />
              )}
            </section>
          ))
        )}
      </main>
      {req.dialog}
    </div>
  );
}

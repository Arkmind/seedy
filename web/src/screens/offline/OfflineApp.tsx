import { useEffect, useState } from 'preact/hooks';
import { getSession } from '../../api/client';
import { cardArt } from '../../api/images';
import type { BaseItem } from '../../api/types';
import { episodeTag, progressFraction, remainingSeconds, runtime, timeLeft } from '../../lib/format';
import { t, tn } from '../../lib/i18n';
import { back, match, navigate, useLocation } from '../../lib/router';
import { useStore } from '../../lib/store';
import { useTitle, itemTitle } from '../../lib/title';
import { ItemCard, playPath } from '../../ui/cards';
import { Icon } from '../../ui/icons';
import { Medu } from '../../ui/medu';
import { Header } from '../../ui/navbar/Header';
import { confirm } from '../../ui/overlay';
import { Row } from '../../ui/Row';
import { DetailsHero, MetaLine, heroArt } from '../browse/details-parts';
import { MeDownloads } from '../me/Downloads';
import { removeDownload, sizeText, useDownloads } from '../../offline/engine';
import { qualityLabel, savedTitles } from '../../offline/library';
import { offlineItem, tryNow, tryingStore } from '../../offline/mode';
import { Downloads, useSnapshots } from './Downloads';
import '../browse/details.css';
import './offline.css';

/* Offline mode's pages (Android · Offline, home and Offline, series details boards, on the web): what's saved in this
   browser, and the player. Anything else waits for the server. */

export function OfflineApp({ player }: { player: (id: string) => preact.JSX.Element }) {
  const loc = useLocation();
  const routes: [string, (p: Record<string, string>) => preact.JSX.Element][] = [
    ['/', () => <OfflineHome />],
    ['/details/:id', (p) => <OfflineDetails id={p.id} />],
    ['/downloads', () => <Downloads />],
    ['/settings/downloads', () => <MeDownloads />],
    ['/play/:id', (p) => player(p.id)]
  ];
  for (const [pattern, render] of routes) {
    const p = match(pattern, loc.path);
    if (p) return <div key={loc.path}>{render(p)}</div>;
  }
  return <div key={loc.path}><OfflineHome /></div>;
}

/* ───────────── Home ───────────── */

function OfflineHome() {
  useTitle(t('Offline'));
  const { entries } = useDownloads();
  const items = useSnapshots(entries);
  const trying = useStore(tryingStore);
  const titles = savedTitles(entries, items);
  const shows = titles.filter((s) => s.kind === 'show');
  const movies = titles.filter((s) => s.kind === 'movie');
  const watching = entries.filter((e) => e.state === 'done').map((e) => items.get(e.itemId)).filter((it): it is BaseItem => !!it)
    .filter((it) => progressFraction(it) > 0 && !it.UserData?.Played)
    .sort((a, b) => (Date.parse(b.UserData?.LastPlayedDate ?? '') || 0) - (Date.parse(a.UserData?.LastPlayedDate ?? '') || 0));
  const n = titles.length;
  return (
    <div class="page">
      <Header active="home" />
      <main class="page-main oh-main">
        <section class="oh-banner">
          <Medu mood="sleepy" size={84} />
          <span class="oh-banner-text">
            <span class="oh-banner-title">{t('You’re offline')}</span>
            <span class="oh-banner-sub">{tn(n, 'The {n} title on this computer still plays. What you watch syncs when you’re back.', 'The {n} titles on this computer still play. What you watch syncs when you’re back.')}</span>
          </span>
          <span class="oh-banner-actions">
            <button type="button" class="btn btn-primary is-sm" disabled={trying} onClick={tryNow}><Icon name="refresh" size={17} stroke={2.2} />{trying ? t('Trying…') : t('Try again')}</button>
            <button type="button" class="btn btn-secondary is-sm" onClick={() => navigate('/downloads')}><Icon name="download" size={17} stroke={2.2} />{t('Downloads')}</button>
          </span>
        </section>
        {watching.length > 0 && (
          <Row title={t('Continue watching')}>
            {watching.map((it) => (
              <ItemCard key={it.Id} item={it} width={320} tag={it.Type === 'Episode' ? episodeTag(it) : t('Movie')} progress={progressFraction(it)}
                meta={[it.Type === 'Episode' ? it.Name : t('Movie'), timeLeft(remainingSeconds(it))].filter(Boolean).join(' · ')} />
            ))}
          </Row>
        )}
        {shows.length > 0 && (
          <Row title={t('Shows on this computer')}>
            {shows.map((s) => {
              if (s.kind !== 'show') return null;
              const series = s.series ?? ({ Id: s.seriesId, Name: s.items[0]?.SeriesName, Type: 'Series' } as BaseItem);
              const seasons = [...new Set(s.items.map((i) => i.ParentIndexNumber).filter((x): x is number => x !== undefined && x !== null))].sort((a, b) => a - b);
              const where = seasons.length === 1 ? t('Season {n}', { n: seasons[0] }) : tn(seasons.length, '{n} season', '{n} seasons');
              return <ItemCard key={s.seriesId} item={series} width={320} play={false} meta={[tn(s.entries.length, '{n} episode', '{n} episodes'), where].join(' · ')} />;
            })}
          </Row>
        )}
        {movies.length > 0 && (
          <Row title={t('Movies on this computer')}>
            {movies.map((s) => {
              if (s.kind !== 'movie' || !s.item) return null;
              const it = s.item;
              return (
                <ItemCard key={it.Id} item={it} width={320} progress={progressFraction(it) || undefined}
                  meta={[it.ProductionYear ? String(it.ProductionYear) : '', it.UserData?.Played ? t('watched') : runtime(it)].filter(Boolean).join(' · ')} />
              );
            })}
          </Row>
        )}
        {n === 0 && (
          <section class="od-section od-empty">
            <Medu mood="sad" size={110} />
            <h2>{t('Nothing on this computer yet')}</h2>
            <p>{t('Choose Download on a movie or a show to watch it without a connection.')}</p>
          </section>
        )}
      </main>
    </div>
  );
}

/* ───────────── Details ───────────── */

function OfflineDetails({ id }: { id: string }) {
  const { entries } = useDownloads();
  const [item, setItem] = useState<BaseItem | null | undefined>(undefined);
  const key = entries.map((e) => e.id + e.state).join(',');
  useEffect(() => {
    const s = getSession();
    if (!s) return;
    void offlineItem(s.userId, id).then((it) => setItem(it ?? null), () => setItem(null));
  }, [id, key]);
  useTitle(t('Details'), itemTitle(item ?? undefined));
  if (item === undefined) return <div class="details"><Header variant="overlay" active={null} /></div>;
  if (item === null) return <NotSaved />;
  return item.Type === 'Series' ? <SavedSeries item={item} /> : <SavedTitle item={item} />;
}

function NotSaved() {
  return (
    <div class="page">
      <Header active={null} />
      <main class="page-main od-notsaved">
        <Medu mood="think" size={150} />
        <h1>{t('Not on this computer')}</h1>
        <p>{t('This title isn’t downloaded. It plays once you’re back online.')}</p>
        <button type="button" class="btn btn-primary is-sm" onClick={() => navigate('/')}>{t('Go home')}</button>
      </main>
    </div>
  );
}

function SavedTitle({ item }: { item: BaseItem }) {
  const { entries } = useDownloads();
  const entry = entries.find((e) => e.itemId === item.Id);
  const [series, setSeries] = useState<BaseItem | null>(null);
  useEffect(() => {
    const s = getSession();
    if (s && item.SeriesId) void offlineItem(s.userId, item.SeriesId).then((x) => setSeries(x ?? null));
  }, [item.SeriesId]);
  const played = !!item.UserData?.Played;
  const fraction = played ? 0 : progressFraction(item);
  const resume = fraction > 0;
  const remove = async () => {
    const ok = await confirm({
      title: t('Remove {title} from this computer?', { title: item.Name ?? '' }),
      text: t('You can download it again later. Where you stopped stays.'),
      action: t('Remove'),
      danger: true
    });
    if (!ok) return;
    await removeDownload(item.Id);
    back(item.SeriesId ? `/details/${item.SeriesId}` : '/');
  };
  const note = [t('On this computer'), entry ? qualityLabel(entry.quality, entry.picture) : '', entry ? sizeText(entry.size) : '', t('Trailers and requests need the connection')].filter(Boolean).join(' · ');
  return (
    <div class="details">
      <Header variant="overlay" active={null} />
      <DetailsHero
        art={heroArt(item, series)}
        overline={item.Type === 'Episode' ? item.SeriesName : undefined}
        overlineTo={item.Type === 'Episode' && item.SeriesId ? `/details/${item.SeriesId}` : undefined}
        title={item.Type === 'Episode' ? [episodeTag(item), item.Name].filter(Boolean).join(' · ') : item.Name ?? ''}
        meta={<MetaLine parts={[item.ProductionYear ? String(item.ProductionYear) : undefined, runtime(item)]} rating={item.OfficialRating} score={item.CommunityRating} genres={item.Genres?.slice(0, 3)} />}
        overview={item.Overview}
        progress={resume ? { fraction, text: timeLeft(remainingSeconds(item)), wide: true } : undefined}
        actions={
          <>
            <button type="button" class="btn btn-primary is-movie" onClick={() => navigate(playPath(item, { restart: played }))}>
              {played ? <Icon name="restart" size={20} stroke={2.4} /> : <Icon name="play" size={20} />}
              {played ? t('Play again') : resume ? t('Resume') : t('Play')}
            </button>
            <button type="button" class="btn btn-square" aria-label={t('Remove {title} from this computer', { title: item.Name ?? '' })} title={t('Remove')} onClick={() => void remove()}>
              <Icon name="trash" size={22} stroke={2.2} />
            </button>
          </>
        }
        notice={<p class="od-hero-note"><Icon name="download" size={15} stroke={2.4} />{note}</p>}
      />
    </div>
  );
}

function SavedSeries({ item }: { item: BaseItem }) {
  const { entries } = useDownloads();
  const mine = entries.filter((e) => e.seriesId === item.Id && e.state === 'done');
  const snaps = useSnapshots(mine);
  const eps = mine.map((e) => snaps.get(e.itemId)).filter((x): x is BaseItem => !!x)
    .sort((a, b) => (a.ParentIndexNumber ?? 0) - (b.ParentIndexNumber ?? 0) || (a.IndexNumber ?? 0) - (b.IndexNumber ?? 0));
  const next = eps.find((e) => !e.UserData?.Played) ?? eps[0];
  const seasons = [...new Set(eps.map((e) => e.ParentIndexNumber ?? 0))];
  const remove = async (ep: BaseItem) => {
    const ok = await confirm({
      title: t('Remove {title} from this computer?', { title: [episodeTag(ep), ep.Name].filter(Boolean).join(' · ') }),
      text: t('You can download it again later. Where you stopped stays.'),
      action: t('Remove'),
      danger: true
    });
    if (ok) await removeDownload(ep.Id);
  };
  const resume = next && progressFraction(next) > 0 && !next.UserData?.Played;
  return (
    <div class="details">
      <Header variant="overlay" active={null} />
      <DetailsHero
        art={heroArt(item)}
        title={item.Name ?? ''}
        meta={<MetaLine parts={[item.ProductionYear ? String(item.ProductionYear) : undefined]} rating={item.OfficialRating} score={item.CommunityRating} genres={item.Genres?.slice(0, 3)} />}
        overview={item.Overview}
        actions={next && (
          <button type="button" class="btn btn-primary" onClick={() => navigate(playPath(next))}>
            <Icon name="play" size={20} />
            {`${resume ? t('Resume') : t('Play')} ${episodeTag(next)}`.trim()}
          </button>
        )}
        notice={<p class="od-hero-note"><Icon name="download" size={15} stroke={2.4} />{[tn(eps.length, '{n} episode on this computer', '{n} episodes on this computer'), t('Requests and trailers need the connection')].join(' · ')}</p>}
      />
      <main class="details-main">
        {seasons.map((n) => (
          <section key={n} class="od-season details-pad">
            <h2 class="row-title">{n ? t('Season {n}', { n }) : t('Specials')}</h2>
            {eps.filter((e) => (e.ParentIndexNumber ?? 0) === n).map((ep) => {
              const art = cardArt(ep, 400);
              const f = progressFraction(ep);
              const meta = [runtime(ep), ep.UserData?.Played ? t('watched') : f > 0 ? timeLeft(remainingSeconds(ep)) : t('on this computer')].filter(Boolean).join(' · ');
              return (
                <div key={ep.Id} class="od-ep">
                  <button type="button" class="od-ep-main" onClick={() => navigate(playPath(ep))} aria-label={t('Play {name}', { name: ep.Name ?? '' })}>
                    <span class="od-ep-thumb">{art.src && <img src={art.src} alt="" loading="lazy" />}{f > 0 && !ep.UserData?.Played && <i style={{ width: Math.round(f * 100) + '%' }} />}</span>
                    <span class="od-ep-text">
                      <span class="od-ep-title">{[ep.IndexNumber, ep.Name].filter((x) => x !== undefined && x !== null && x !== '').join(' · ')}</span>
                      <span class="od-ep-meta">{meta}</span>
                      {ep.Overview && <span class="od-ep-overview">{ep.Overview}</span>}
                    </span>
                  </button>
                  <button type="button" class="od-ibtn" aria-label={t('Remove {title} from this computer', { title: ep.Name ?? '' })} title={t('Remove')} onClick={() => void remove(ep)}>
                    <Icon name="trash" size={20} stroke={2.2} />
                  </button>
                </div>
              );
            })}
          </section>
        ))}
      </main>
    </div>
  );
}

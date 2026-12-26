import { useEffect, useMemo, useState } from 'preact/hooks';
import { APP_BASE, SERVER_URL, getSession } from '../../api/client';
import { cardArt } from '../../api/images';
import type { BaseItem } from '../../api/types';
import { fmtDate } from '../../lib/format';
import { t, tn, tx } from '../../lib/i18n';
import { Link, navigate } from '../../lib/router';
import { useStore } from '../../lib/store';
import { useTitle } from '../../lib/title';
import { Switch } from '../../ui/controls';
import { Icon, type IconName } from '../../ui/icons';
import { Medu } from '../../ui/medu';
import { Header } from '../../ui/navbar/Header';
import { confirm, toast } from '../../ui/overlay';
import { playPath } from '../../ui/cards';
import {
  pauseAll, pauseEntry, removeDownload, resumeAll, resumeEntry, runSmart, sizeText, totals, useDownloads
} from '../../offline/engine';
import { entryTitle, etaText, ofSize, savedMeta, savedTitles, type SavedTitle } from '../../offline/library';
import { FULL, getItemSnap, watchedSince, type Entry } from '../../offline/model';
import { offlineItem } from '../../offline/mode';
import { abilities, downloadSupport, type Abilities } from '../../offline/register';
import { downloadDevice, profileSettings, setDownloadDevice } from '../../offline/settings';
import { browserStorage, type BrowserStorage } from '../../offline/storage';
import './offline.css';

/* Downloads (Downloads · installed app, Downloads · in a Safari tab, Downloads · over plain http boards): what's
   downloading and what's on this computer, the room it takes, Smart Download, and what this browser can do. */

export function Downloads() {
  useTitle(t('Downloads'));
  const support = downloadSupport();
  return (
    <div class="page">
      <Header active={null} />
      <main class="page-main od-main">{support === 'ok' ? <DownloadsBody /> : <Unavailable insecure={support === 'insecure'} />}</main>
    </div>
  );
}

/* Title snapshots (with the places kept offline) for [entries], and their shows. */
export function useSnapshots(entries: Entry[]): Map<string, BaseItem> {
  const [map, setMap] = useState<Map<string, BaseItem>>(new Map());
  const key = entries.map((e) => e.id + e.state).join(',');
  useEffect(() => {
    const s = getSession();
    if (!s) return;
    let alive = true;
    void (async () => {
      const out = new Map<string, BaseItem>();
      for (const e of entries) {
        const it = await offlineItem(s.userId, e.itemId).catch(() => undefined);
        if (it) out.set(e.itemId, it);
        for (const id of [e.seriesId, e.seasonId]) {
          if (id && !out.has(id)) {
            const p = await getItemSnap(s.userId, id).catch(() => undefined);
            if (p) out.set(id, p);
          }
        }
      }
      if (alive) setMap(out);
    })();
    return () => { alive = false; };
  }, [key]);
  return map;
}

/* When a watched title goes (Remove what I've watched), or null while it stays. */
export function goesAtFor(items: Map<string, BaseItem>) {
  const days = profileSettings().removeWatchedDays;
  return (e: Entry): number | null => {
    const it = items.get(e.itemId);
    const at = watchedSince(e, it);
    if (days < 0 || at === null || it?.UserData?.IsFavorite) return null;
    return at + days * 24 * 3600_000;
  };
}

function useStorage() {
  const [s, setS] = useState<BrowserStorage | null>(null);
  const { entries } = useDownloads();
  useEffect(() => {
    void browserStorage().then(setS);
  }, [entries.length, entries.filter((e) => e.state === 'done').length]);
  return s;
}

function DownloadsBody() {
  const { entries, live } = useDownloads();
  const items = useSnapshots(entries);
  const ab = useMemo(abilities, []);
  const device = useStore(downloadDevice);
  const storage = useStorage();
  const [online, setOnline] = useState(navigator.onLine);
  useEffect(() => {
    const on = () => setOnline(navigator.onLine);
    window.addEventListener('online', on);
    window.addEventListener('offline', on);
    return () => { window.removeEventListener('online', on); window.removeEventListener('offline', on); };
  }, []);
  const sum = totals(entries);
  const titles = savedTitles(entries, items);
  const pending = entries.filter((e) => e.state !== 'done');
  const goes = goesAtFor(items);
  const tab = !ab.installed;
  const keepTab = !ab.background || device.speedLimit > 0;

  return (
    <>
      <div class="page-title-row">
        <div class="page-title">
          <h1>{t('Downloads')}</h1>
          {sum.titles > 0 && <span class="page-count">{tn(titles.length, '{n} title', '{n} titles')} · {sizeText(sum.bytes)}</span>}
        </div>
        <span class="od-chip">
          <Icon name={tab ? 'globe' : 'appWindow'} size={16} stroke={2.2} />
          {tab ? t('{browser} tab', { browser: ab.browser }) : t('Installed app · {browser}', { browser: ab.browser })}
        </span>
      </div>
      {keepTab && <KeepTabBanner ab={ab} />}
      <div class="od-grid">
        <div class="od-col">
          {pending.length > 0 && <Pending entries={pending} items={items} live={live} online={online} background={!keepTab} keepTab={keepTab} />}
          {titles.length > 0 ? <Saved titles={titles} goes={goes} /> : pending.length === 0 && <Empty />}
        </div>
        <div class="od-col">
          <StorageCard used={sum.bytes} storage={storage} ab={ab} />
          <SmartCard ab={ab} smartTitles={entries.filter((e) => e.smart).length} />
          <AbilitiesCard ab={ab} />
        </div>
      </div>
    </>
  );
}

function KeepTabBanner({ ab }: { ab: Abilities }) {
  const howTo = () => toast(
    ab.browser === 'Safari'
      ? t('In Safari, choose File › Add to Dock. On an iPhone or iPad: Share › Add to Home Screen.')
      : t('In {browser}, open its menu and choose Install Seedy (or Add to Home screen).', { browser: ab.browser }),
    'ok', 9000
  );
  return (
    <div class="od-banner" role="status">
      <span class="od-banner-icon" aria-hidden="true"><Icon name="globe" size={20} stroke={2.2} /></span>
      <span class="od-banner-text">
        <span class="od-banner-title">{t('Keep this tab open while Seedy downloads')}</span>
        <span class="od-banner-sub">
          {ab.sevenDays
            ? t('Safari can’t download with the tab closed, and clears what Seedy saved after 7 days without a visit. Added to the Dock, Seedy keeps its downloads.')
            : t('{browser} can’t download with the tab closed. Downloads pause and pick up where they stopped next time.', { browser: ab.browser })}
        </span>
      </span>
      <button type="button" class="od-banner-btn" onClick={howTo}>{ab.browser === 'Safari' ? t('How to add Seedy to the Dock') : t('How to install Seedy')}</button>
    </div>
  );
}

function Thumb({ item }: { item?: BaseItem }) {
  const art = item ? cardArt(item, 256) : undefined;
  const [broken, setBroken] = useState(false);
  return (
    <span class="od-thumb" aria-hidden="true">
      {art?.src && !broken && <img src={art.src} alt="" loading="lazy" onError={() => setBroken(true)} />}
    </span>
  );
}

function IconBtn({ icon, label, onClick, solid, fill }: { icon: IconName; label: string; onClick: () => void; solid?: boolean; fill?: boolean }) {
  return (
    <button type="button" class={'od-ibtn' + (solid ? ' is-solid' : '')} aria-label={label} title={label} onClick={onClick}>
      <Icon name={icon} size={fill ? 18 : 20} stroke={2.2} />
    </button>
  );
}

function Pending({ entries, items, live, online, background, keepTab }: {
  entries: Entry[]; items: Map<string, BaseItem>; live: Record<string, { got: number; rate: number; waiting?: boolean }>; online: boolean; background: boolean; keepTab: boolean;
}) {
  const active = entries.filter((e) => e.state === 'downloading' || e.state === 'queued');
  const anyPaused = entries.some((e) => e.state === 'paused');
  // The browser's download carries the whole queue: the titles it hasn't reached yet read as waiting.
  const moving = (e: Entry) => e.state === 'downloading' && !live[e.id]?.waiting;
  let firstQueued = !entries.some(moving);
  return (
    <section class="od-section">
      <div class="od-section-head">
        <h2>{t('Downloading')}<span class="od-count">{entries.length}</span></h2>
        {active.length > 0
          ? <button type="button" class="od-link-btn" onClick={() => void pauseAll()}>{t('Pause all')}</button>
          : anyPaused && <button type="button" class="od-link-btn" onClick={() => void resumeAll()}>{t('Resume all')}</button>}
      </div>
      {entries.map((e) => {
        const item = items.get(e.itemId);
        const title = entryTitle(e, item);
        const l = live[e.id];
        const got = l?.got ?? e.got;
        const pct = e.size ? Math.min(100, Math.round((got / e.size) * 100)) : 0;
        let line: string;
        let bar = false;
        let button: preact.JSX.Element;
        if (moving(e)) {
          bar = true;
          const eta = etaText(Math.max(0, e.size - got), l?.rate ?? 0);
          line = [ofSize(got, e.size), eta, background && e.bg ? t('keeps going if you close Seedy') : ''].filter(Boolean).join(' · ');
          button = <IconBtn icon="pause" fill label={t('Pause {title}', { title })} onClick={() => void pauseEntry(e.id)} />;
        } else if (e.state === 'paused') {
          bar = got > 0;
          line = t('Paused · {size}', { size: got > 0 ? ofSize(got, e.size) : sizeText(e.size) });
          button = <IconBtn icon="play" fill label={t('Resume {title}', { title })} onClick={() => void resumeEntry(e.id)} />;
        } else if (e.state === 'failed') {
          line = e.error === FULL ? t('Not enough room on this computer · {size}', { size: sizeText(e.size) }) : t('Couldn’t download');
          button = <IconBtn icon="refresh" label={t('Try {title} again', { title })} onClick={() => void resumeEntry(e.id)} />;
        } else {
          line = !online
            ? t('Waiting for a connection · {size}', { size: sizeText(e.size) })
            : firstQueued ? t('Next in line · {size}', { size: sizeText(e.size) }) : [t('Waiting to download'), sizeText(e.size)].join(' · ');
          firstQueued = false;
          button = <IconBtn icon="close" label={t('Remove {title} from the queue', { title })} onClick={() => void removeDownload(e.itemId)} />;
        }
        return (
          <div key={e.id} class="od-row">
            <Thumb item={item} />
            <span class="od-row-text is-pending">
              <span class="od-row-title">{title}</span>
              {bar && <div class="od-bar"><div style={{ width: pct + '%' }} /></div>}
              <span class="od-row-meta">{line}</span>
              {keepTab && e.state === 'downloading' && <span class="od-tab-note"><span aria-hidden="true" />{t('Stops if you close this tab')}</span>}
            </span>
            {e.state === 'failed' && <IconBtn icon="close" label={t('Remove {title} from the queue', { title })} onClick={() => void removeDownload(e.itemId)} />}
            {button}
          </div>
        );
      })}
    </section>
  );
}

function Saved({ titles, goes }: { titles: SavedTitle[]; goes: (e: Entry) => number | null }) {
  const play = (s: SavedTitle) => {
    if (s.kind === 'movie') { navigate(playPath({ Id: s.entry.itemId })); return; }
    const next = s.items.find((i) => !i.UserData?.Played) ?? s.items[0];
    if (next) navigate(playPath(next));
  };
  const remove = async (s: SavedTitle) => {
    const name = s.kind === 'show' ? s.series?.Name ?? s.entries[0]?.name ?? '' : s.item?.Name ?? s.entry.name;
    const ok = await confirm({
      title: t('Remove {title} from this computer?', { title: name }),
      text: t('You can download it again later. Where you stopped stays.'),
      action: t('Remove'),
      danger: true
    });
    if (!ok) return;
    for (const e of s.kind === 'show' ? s.entries : [s.entry]) await removeDownload(e.itemId);
  };
  const count = titles.length;
  return (
    <section class="od-section">
      <div class="od-section-head"><h2>{t('On this computer')}<span class="od-count">{tn(count, '{n} title', '{n} titles')}</span></h2></div>
      {titles.map((s) => {
        const name = s.kind === 'show' ? s.series?.Name ?? s.items[0]?.SeriesName ?? s.entries[0]?.name ?? '' : s.item?.Name ?? s.entry.name;
        const smart = s.kind === 'show' ? s.entries.every((e) => e.smart) : s.entry.smart;
        const size = s.kind === 'show' ? s.entries.reduce((n, e) => n + e.size, 0) : s.entry.size;
        const to = `/details/${s.kind === 'show' ? s.seriesId : s.entry.itemId}`;
        return (
          <div key={s.kind === 'show' ? s.seriesId : s.entry.id} class="od-row">
            <Link to={to} class="od-thumb-link" tabIndex={-1} aria-hidden="true"><Thumb item={s.kind === 'show' ? s.series ?? s.items[0] : s.item} /></Link>
            <span class="od-row-text">
              <span class="od-row-name">
                <Link to={to} class="od-row-title">{name}</Link>
                {smart && <span class="od-smart" title={t('Picked by Smart Download')}><Icon name="sparkle" size={12} stroke={2.4} />{t('Smart')}</span>}
              </span>
              <span class="od-row-meta">{savedMeta(s, goes)}</span>
            </span>
            <span class="od-row-size">{sizeText(size)}</span>
            <IconBtn icon="play" fill solid label={t('Play {title}', { title: name })} onClick={() => play(s)} />
            <IconBtn icon="trash" label={t('Remove {title} from this computer', { title: name })} onClick={() => void remove(s)} />
          </div>
        );
      })}
    </section>
  );
}

function Empty() {
  return (
    <section class="od-section od-empty">
      <Medu mood="sleepy" size={110} />
      <h2>{t('Nothing downloaded yet')}</h2>
      <p>{t('Choose Download on a movie or a show to watch it without a connection.')}</p>
    </section>
  );
}

function StorageCard({ used, storage, ab }: { used: number; storage: BrowserStorage | null; ab: Abilities }) {
  const free = storage?.free ?? null;
  const quota = storage && free !== null ? storage.usage + free : 0;
  const other = storage ? Math.max(0, storage.usage - used) : 0;
  const pct = (n: number) => (quota ? Math.max(n > 0 ? 1 : 0, Math.round((n / quota) * 100)) : 0);
  const until = new Date(Date.now() + 7 * 24 * 3600_000);
  return (
    <section class="od-card">
      <h2>{t('On this computer')}</h2>
      <div class="od-used">
        <span><b>{sizeText(used)}</b> {t('used by Seedy')}</span>
        {free !== null && <span class="od-free">{t('{size} free', { size: sizeText(free) })}</span>}
      </div>
      {free !== null && (
        <div class="od-disk" role="img" aria-label={t('Disk: {seedy} Seedy, {other} other files, {free} free', { seedy: sizeText(used), other: sizeText(other), free: sizeText(free) })}>
          <span style={{ width: pct(used) + '%' }} class="is-seedy" />
          <span style={{ width: pct(other) + '%' }} class="is-other" />
          <span class="is-free" />
        </div>
      )}
      {storage && free === null && (
        <span class="od-lock">
          <Icon name="info" size={16} stroke={2.2} />
          {t('Seedy can use up to 60% of this disk. {browser} doesn’t say how much of that is left.', { browser: ab.browser })}
        </span>
      )}
      <span class="od-lock">
        <Icon name="lock" size={16} stroke={2.2} />
        {ab.sevenDays
          ? t('Kept until {date}, 7 days after your last visit. Visit or add Seedy to the Dock to keep them longer.', { date: fmtDate(until) })
          : storage?.persisted
            ? t('Kept safe: {browser} won’t clear these when the disk fills up.', { browser: ab.browser })
            : t('{browser} may clear these when the disk is nearly full. Keep downloads safe in Settings asks it not to.', { browser: ab.browser })}
      </span>
    </section>
  );
}

function SmartCard({ ab, smartTitles }: { ab: Abilities; smartTitles: number }) {
  const device = useStore(downloadDevice);
  const on = device.smart;
  const title = !on ? t('Smart Download is off') : ab.periodic ? tn(smartTitles, 'On · picked {n} title', 'On · picked {n} titles') : t('On · while Seedy is open');
  const text = !on
    ? t('Seedy can keep your next episodes here for you')
    : ab.periodic
      ? t('Runs in the background when {browser} lets it, usually once or twice a day.', { browser: ab.browser })
      : t('{browser} can’t run it in the background. It picks up whenever a Seedy tab is open.', { browser: ab.browser });
  const toggle = (v: boolean) => {
    setDownloadDevice('smart', v);
    if (v) void runSmart();
  };
  return (
    <section class="od-card">
      <h2>{t('Smart Download')}</h2>
      <div class="od-smart-row">
        <span class="od-smart-icon" aria-hidden="true"><Icon name="sparkle" size={20} stroke={2.2} /></span>
        <span class="od-smart-text"><span class="od-smart-title">{title}</span><span class="od-smart-sub">{text}</span></span>
        <Switch label={t('Smart Download')} checked={on} onChange={toggle} />
      </div>
      <Link to="/settings/downloads" class="od-underline">{t('Choose what it downloads')}</Link>
    </section>
  );
}

type Mark = 'yes' | 'no' | 'limit';

function AbilitiesCard({ ab }: { ab: Abilities }) {
  const rows: { mark: Mark; title: string; sub: string }[] = [
    { mark: 'yes', title: t('Opens with no connection'), sub: ab.installed ? t('Your downloads play anywhere, even on a plane') : t('Once Seedy has loaded here before') },
    ab.background
      ? { mark: 'yes', title: t('Downloads keep going when Seedy is closed'), sub: t('{browser} shows the progress in its downloads bar', { browser: ab.browser }) }
      : { mark: 'no', title: t('Downloads with the tab closed'), sub: t('They pause and pick up where they stopped next time') },
    ab.periodic
      ? { mark: 'yes', title: t('Smart Download in the background'), sub: t('{browser} decides how often, so it can’t promise “every night”', { browser: ab.browser }) }
      : { mark: 'no', title: t('Smart Download in the background'), sub: ab.background ? t('Installed as an app, {browser} runs it with Seedy closed', { browser: ab.browser }) : t('Only while a Seedy tab is open') }
  ];
  if (ab.sevenDays) rows.push({ mark: 'limit', title: t('Kept for 7 days after your last visit'), sub: t('Added to the Dock, there’s no time limit') });
  return (
    <section class="od-card">
      <h2>{ab.installed ? t('In this app') : t('In {browser}', { browser: ab.browser })}</h2>
      {rows.map((r) => (
        <div key={r.title} class="od-ability">
          <span class={'od-mark is-' + r.mark} role="img" aria-label={r.mark === 'yes' ? t('Works') : r.mark === 'no' ? t('Not in this browser') : t('With a limit')}>
            {r.mark === 'yes' ? <Icon name="check" size={14} stroke={2.6} /> : r.mark === 'no' ? <Icon name="close" size={13} stroke={2.6} /> : <b>!</b>}
          </span>
          <span class="od-ability-text"><span class={'od-ability-title' + (r.mark === 'no' ? ' is-off' : '')}>{r.title}</span><span class="od-ability-sub">{r.sub}</span></span>
        </div>
      ))}
    </section>
  );
}

/* ───────────── Over plain http ───────────── */

const APP_URL = 'https://github.com/Arkmind/seedy/releases/latest';
const HTTPS_DOCS = 'https://jellyfin.org/docs/general/post-install/networking/';

function Unavailable({ insecure }: { insecure: boolean }) {
  const secure = document.querySelector<HTMLMetaElement>('meta[name="seedy-secure"]')?.content;
  const here = window.location.origin;
  // Seedy's pages there, as here (the server address, or /seedy beside Jellyfin's app).
  const target = secure ? secure + APP_BASE.slice(new URL(SERVER_URL).pathname.replace(/\/$/, '').length) + '/downloads' : '';
  return (
    <div class="od-na">
      <div class="od-na-head">
        <Medu mood="think" size={170} />
        <div class="od-na-text">
          <h1>{insecure ? t('Downloads need a secure address') : t('This browser can’t keep downloads')}</h1>
          {insecure ? (
            <p>
              {tx('You opened Seedy at {here}. Browsers only let a site keep videos for offline on an {https} address, so this one can’t.', { here: <span class="od-mono">{here}</span>, https: <b>https://</b> })}
            </p>
          ) : (
            <p>{t('Downloads need a browser that works offline: Chrome, Edge, Safari or Firefox, outside a private window.')}</p>
          )}
        </div>
      </div>
      <div class="od-na-cards">
        {insecure && secure && (
          <div class="od-na-card">
            <span class="od-na-icon" aria-hidden="true"><Icon name="external" size={20} stroke={2.2} /></span>
            <span class="od-na-card-text">
              <span class="od-na-card-title">{t('Open the secure address')}</span>
              <span class="od-na-card-sub">{t('This server also answers at {host}. Your downloads work there.', { host: new URL(secure).host })}</span>
            </span>
            <a class="od-na-primary" href={target}>{t('Open {host}', { host: new URL(secure).host })}<Icon name="external" size={16} stroke={2.2} /></a>
          </div>
        )}
        <div class="od-na-card">
          <span class="od-na-icon" aria-hidden="true"><Icon name="devicePhone" size={20} stroke={2.2} /></span>
          <span class="od-na-card-text">
            <span class="od-na-card-title">{t('Use the Seedy app')}</span>
            <span class="od-na-card-sub">{t('On Android, downloads and Smart Download work on any address, at home or away.')}</span>
          </span>
          <a class="od-underline" href={APP_URL} target="_blank" rel="noreferrer">{t('Get the app')}</a>
        </div>
        {insecure && (
          <div class="od-na-card">
            <span class="od-na-icon" aria-hidden="true"><Icon name="shield" size={20} stroke={2.2} /></span>
            <span class="od-na-card-text">
              <span class="od-na-card-title">{t('For admins')}</span>
              <span class="od-na-card-sub">{t('Put the server behind HTTPS, with a reverse proxy or Jellyfin’s own certificate, then set it as the published address.')}</span>
            </span>
            <a class="od-underline is-icon" href={HTTPS_DOCS} target="_blank" rel="noreferrer">{t('How to set up HTTPS')}<Icon name="external" size={15} stroke={2.2} /></a>
          </div>
        )}
      </div>
      <p class="od-na-foot">{t('Everything else in Seedy works the same here. Only saving videos for offline needs https.')}</p>
    </div>
  );
}


import { useMemo } from 'preact/hooks';
import { meStore } from '../../lib/app-state';
import { formatNumber, t, tn, tx } from '../../lib/i18n';
import { Link } from '../../lib/router';
import { useStore } from '../../lib/store';
import { Segmented, Switch } from '../../ui/controls';
import { Icon } from '../../ui/icons';
import { confirm, toast } from '../../ui/overlay';
import { deleteAllDownloads, runSmart, sizeText, totals, useDownloads } from '../../offline/engine';
import { GB, type ProfileSettings, type Quality } from '../../offline/model';
import { abilities, downloadSupport } from '../../offline/register';
import { downloadDevice, profileSettings, setDownloadDevice, setProfileSetting } from '../../offline/settings';
import { MeLayout } from './MeLayout';
import { MeRow, MeSection, Pick, SaveLine } from './parts';
import './parts.css';
import '../offline/offline.css';

/* Settings · Downloads (MeDownloads board). Rows tagged "This device" stay in this browser; the others follow the
   profile. */

const QUALITIES: { value: Quality; label: string }[] = [
  { value: 'saver', label: 'Data saver' }, { value: 'high', label: 'High' }, { value: 'original', label: 'Original' }
];
const SPACES = [5, 10, 15, 25, 50, 100];
const LIMITS = [10, 20, 40, 80, 150, 0];
const SPEEDS = [0, 1, 2, 5, 10, 20];
const REMOVE = [0, 1, 7, 30, -1];

const gbLabel = (n: number) => t('{n} GB', { n: formatNumber(n) });
const removeLabel = (d: number) =>
  d < 0 ? t('Never') : d === 0 ? t('Right away') : d === 1 ? t('After a day') : d === 7 ? t('After a week') : d === 30 ? t('After a month') : tn(d, 'After {n} day', 'After {n} days');

export function MeDownloads() {
  const device = useStore(downloadDevice);
  const me = useStore(meStore);
  const prof = profileSettings(me.prefs);
  const { entries } = useDownloads();
  const sum = totals(entries);
  const ab = useMemo(abilities, []);
  const support = downloadSupport();
  const set = <K extends keyof ProfileSettings>(k: K, v: ProfileSettings[K]) => setProfileSetting(k, v);
  const removeAll = async () => {
    const ok = await confirm({
      title: t('Delete all downloads?'),
      text: t('Every title saved in this browser goes, for every profile. What you watched offline is already kept for the next sync.'),
      action: t('Delete all'),
      danger: true
    });
    if (!ok) return;
    await deleteAllDownloads();
    toast(t('Downloads deleted'));
  };
  const keepSafe = (v: boolean) => {
    setDownloadDevice('keepSafe', v);
    if (v) void navigator.storage?.persist?.().catch(() => false);
  };
  const smart = (v: boolean) => {
    setDownloadDevice('smart', v);
    if (v) void runSmart();
  };
  const smartHelp = device.smart
    ? tn(sum.smartTitles, 'Now: {n} title, {used} of {space}', 'Now: {n} titles, {used} of {space}', {
      used: formatNumber(sum.smartBytes / GB, { maximumFractionDigits: 1 }), space: gbLabel(device.smartSpaceGb)
    })
    : t('Seedy can keep your next episodes here for you');
  const rule = (on: boolean, label: string, help: string, toggle: (v: boolean) => void, opts?: { values: number[]; value: number; label: (n: number) => string; pick: (n: number) => void }) => (
    <div class={'md-rule' + (on ? ' is-on' : '')}>
      <label class="md-rule-label">
        <span role="checkbox" tabIndex={0} aria-checked={on ? 'true' : 'false'} aria-label={label} class="md-box"
          onClick={(e) => { e.preventDefault(); toggle(!on); }}
          onKeyDown={(e) => { if (e.key === ' ' || e.key === 'Enter') { e.preventDefault(); toggle(!on); } }}>
          {on && <Icon name="check" size={14} stroke={3} />}
        </span>
        <span class="md-rule-text"><span class="md-rule-name">{label}</span><span class="md-rule-help">{help}</span></span>
      </label>
      {opts && (
        <div role="radiogroup" aria-label={label} class="md-rule-seg">
          {opts.values.map((n) => (
            <button key={n} type="button" role="radio" aria-checked={opts.value === n ? 'true' : 'false'} onClick={() => opts.pick(n)}>{opts.label(n)}</button>
          ))}
        </div>
      )}
    </div>
  );

  return (
    <MeLayout page="downloads" title={t('Downloads')} lede={t('What Seedy keeps on this computer for when there’s no connection. Downloads belong to this browser: another browser or computer has its own.')}>
      <section aria-label={t('This browser')} class="md-browser">
        <span class="md-browser-icon" aria-hidden="true"><Icon name={support !== 'ok' ? 'warn' : ab.installed ? 'appWindow' : 'globe'} size={22} stroke={2.2} /></span>
        <span class="md-browser-text">
          <span class="md-browser-title">
            {support === 'insecure' ? t('Downloads need a secure address') : support === 'unsupported' ? t('This browser can’t keep downloads')
              : ab.installed ? t('Installed app in {browser}', { browser: ab.browser }) : t('{browser} tab', { browser: ab.browser })}
          </span>
          <span class="md-browser-sub">
            {support !== 'ok' ? t('These settings wait for a browser that can keep downloads.')
              : ab.periodic ? t('Everything below works here, Smart Download in the background included.')
                : ab.background ? t('Everything below works here. Installed as an app, Smart Download runs in the background too.')
                  : t('Downloads need this tab open, and Smart Download runs while it is.')}
          </span>
        </span>
        {support === 'ok' && (
          <span class="md-chips">
            <span class="md-chip"><Icon name="check" size={14} stroke={2.6} class="is-yes" />{t('Offline')}</span>
            <span class={'md-chip' + (ab.background ? '' : ' is-off')}><Icon name={ab.background ? 'check' : 'close'} size={14} stroke={2.6} class={ab.background ? 'is-yes' : ''} />{t('Background downloads')}</span>
            <span class={'md-chip' + (ab.periodic ? '' : ' is-off')}><Icon name={ab.periodic ? 'check' : 'close'} size={14} stroke={2.6} class={ab.periodic ? 'is-yes' : ''} />{t('Smart Download')}</span>
          </span>
        )}
        <Link to="/downloads" class="md-browser-why">
          {t('In a Safari or Firefox tab, downloads need the tab open. Over plain http, they aren’t available.')} <span>{t('Why')}</span>
        </Link>
      </section>

      <MeSection id="dq" title={t('Quality')}>
        <MeRow name={t('Download quality')} help={t('High is about 1.4 GB an hour. Original keeps 4K and HDR.')} device>
          <Segmented label={t('Download quality')} value={device.quality} options={QUALITIES.map((q) => ({ value: q.value, label: t(q.label) }))} onChange={(v) => setDownloadDevice('quality', v)} />
        </MeRow>
        <MeRow name={t('Ask each time')} help={t('Pick the quality and the episodes before every download')}>
          <Switch label={t('Ask each time')} checked={prof.askEachTime} onChange={(v) => set('askEachTime', v)} />
        </MeRow>
      </MeSection>

      <MeSection id="ds" title={t('Smart Download')} help={ab.periodic
        ? t('Seedy keeps what you’re likely to watch next on this computer. In the installed app, {browser} runs it in the background, usually once or twice a day.', { browser: ab.browser })
        : t('Seedy keeps what you’re likely to watch next on this computer, whenever a Seedy tab is open.')}>
        <MeRow name={t('Smart Download')} help={smartHelp} device>
          <Switch label={t('Smart Download')} checked={device.smart} onChange={smart} />
        </MeRow>
        <div class="me-row md-multi-row">
          <span class="me-row-label">
            <span class="me-row-name">{t('What it can download')}</span>
            <span class="me-row-help">{t('Tick what Seedy may pick from. It starts with what you’re most likely to play.')}</span>
          </span>
          <div role="group" aria-label={t('What it can download')} class="md-multi">
            {rule(prof.next, t('Next episodes'), t('Of the shows you’re watching'), (v) => set('next', v),
              { values: [1, 2, 3], value: prof.ahead, label: (n) => t('{n} ahead', { n }), pick: (n) => set('ahead', n) })}
            {me.watchlist && rule(prof.watchlist, t('Your watchlist'), t('From the top of the list'), (v) => set('watchlist', v),
              { values: [2, 4, 8], value: prof.watchlistCount, label: (n) => t('{n} titles', { n }), pick: (n) => set('watchlistCount', n) })}
            {rule(prof.newEpisodes, t('New episodes'), t('Of shows you follow, once they arrive'), (v) => set('newEpisodes', v))}
            {rule(prof.picks, t('Picks for you'), t('A few titles like the ones you finish'), (v) => set('picks', v),
              { values: [2, 4, 6], value: prof.picksCount, label: (n) => t('{n} titles', { n }), pick: (n) => set('picksCount', n) })}
          </div>
        </div>
        <MeRow name={t('Space it can use')} help={t('Your own downloads don’t count')} device>
          <Pick label={t('Space it can use')} value={String(device.smartSpaceGb)} options={SPACES.map((n) => ({ value: String(n), label: gbLabel(n) }))}
            onChange={(v) => setDownloadDevice('smartSpaceGb', Number(v))} />
        </MeRow>
        <MeRow name={t('Remove what I’ve watched')} help={t('Favorites are never removed')}>
          <Pick label={t('Remove what I’ve watched')} value={String(prof.removeWatchedDays)} options={REMOVE.map((n) => ({ value: String(n), label: removeLabel(n) }))}
            onChange={(v) => set('removeWatchedDays', Number(v))} />
        </MeRow>
      </MeSection>

      <MeSection id="dw" title={t('While downloading')}>
        <MeRow name={t('Pause while something plays')} help={t('So a download never makes what you’re watching stutter')} device>
          <Switch label={t('Pause while something plays')} checked={device.pauseWhilePlaying} onChange={(v) => setDownloadDevice('pauseWhilePlaying', v)} />
        </MeRow>
        <MeRow name={t('Speed limit')} help={t('Leave room for everyone else on the network')} device>
          <Pick label={t('Speed limit')} value={String(device.speedLimit / 1_000_000)}
            options={SPEEDS.map((n) => ({ value: String(n), label: n ? t('{n} MB/s', { n }) : t('No limit') }))}
            onChange={(v) => setDownloadDevice('speedLimit', Number(v) * 1_000_000)} />
        </MeRow>
      </MeSection>

      <MeSection id="dst" title={t('Storage')} help={sum.titles
        ? <>{tn(sum.titles, '{n} title, {size} on this computer.', '{n} titles, {size} on this computer.', { size: sizeText(sum.bytes) })} {tx('See and remove them in {downloads}, from your account menu.', { downloads: <Link to="/downloads" class="md-inline-link">{t('Downloads')}</Link> })}</>
        : t('Nothing on this computer yet. What you download shows in Downloads, from your account menu.')}>
        <MeRow name={t('Use up to')} help={t('When full, the oldest watched downloads go first')} device>
          <Pick label={t('Use up to')} value={String(device.limitGb)} options={LIMITS.map((n) => ({ value: String(n), label: n ? gbLabel(n) : t('No limit') }))}
            onChange={(v) => setDownloadDevice('limitGb', Number(v))} />
        </MeRow>
        <MeRow name={t('Keep downloads safe')} help={t('Asks the browser not to clear them when the disk fills up')} device>
          <Switch label={t('Keep downloads safe')} checked={device.keepSafe} onChange={keepSafe} />
        </MeRow>
      </MeSection>

      <MeSection id="doff" title={t('Offline')}>
        <MeRow name={t('Go offline on its own')} help={t('With no connection, Seedy opens what’s on this computer instead of an error')} device>
          <Switch label={t('Go offline on its own')} checked={device.goOfflineAuto} onChange={(v) => setDownloadDevice('goOfflineAuto', v)} />
        </MeRow>
        <MeRow name={t('Sync when back online')} help={t('Watched marks, progress, watchlist and favorites changes')}>
          <Switch label={t('Sync when back online')} checked={prof.syncBack} onChange={(v) => set('syncBack', v)} />
        </MeRow>
      </MeSection>

      <button type="button" class="md-delete" onClick={() => void removeAll()}>
        <Icon name="trash" size={18} stroke={2.2} />{t('Delete all downloads on this computer')}
      </button>

      <SaveLine />
    </MeLayout>
  );
}

import { useEffect, useMemo, useState } from 'preact/hooks';
import { getEpisodes, getItem, getNextUp } from '../../api/jellyfin';
import type { BaseItem } from '../../api/types';
import { t, tn } from '../../lib/i18n';
import { createStore, useStore } from '../../lib/store';
import { Icon } from '../../ui/icons';
import { Sheet, toast } from '../../ui/overlay';
import { downloadTitles, entriesStore, refreshEntries, sizeText } from '../../offline/engine';
import { estimateBytes } from '../../offline/plan';
import { browserStorage } from '../../offline/storage';
import { downloadSupport } from '../../offline/register';
import { downloadDevice, profileSettings } from '../../offline/settings';
import { pictureLabel, type Quality } from '../../offline/model';
import { navigate } from '../../lib/router';
import './offline.css';

/* The Download dialog (Android's Download sheet, on the web): which episodes (Next 3, Rest of season, Choose) and the
   quality, each with its size, and the room it takes. A movie or an episode only asks the quality. With "Ask each
   time" off it isn't shown: the title (or the next 3 episodes) downloads in the usual quality. */

interface Choice { name: string; sub?: string; single?: BaseItem[]; next: BaseItem[]; rest: BaseItem[]; all: BaseItem[] }

const open = createStore<{ item: BaseItem; seasonId?: string } | null>(null);

const FIELDS = 'MediaSources,MediaStreams,DateCreated,Overview';

/* What the dialog offers for [item]: a show's season (the one open on the page, else the one being watched). */
async function choiceFor(item: BaseItem, seasonId?: string): Promise<Choice> {
  if (item.Type !== 'Series' && item.Type !== 'Season') {
    const full = item.MediaSources?.length ? item : await getItem(item.Id).catch(() => item);
    return { name: item.Type === 'Episode' ? item.SeriesName ?? item.Name ?? '' : item.Name ?? '', sub: item.Type === 'Episode' ? item.Name : undefined, single: [full], next: [], rest: [], all: [] };
  }
  const seriesId = item.Type === 'Season' ? item.SeriesId ?? item.Id : item.Id;
  let season = item.Type === 'Season' ? item.Id : seasonId;
  if (!season) season = (await getNextUp(1, seriesId).catch(() => null))?.Items?.[0]?.SeasonId;
  const eps = ((await getEpisodes(seriesId, season, { fields: FIELDS, isMissing: false }).catch(() => null))?.Items ?? [])
    .filter((e) => e.LocationType !== 'Virtual');
  const saved = new Set(entriesStore.get().map((e) => e.itemId));
  const all = eps.filter((e) => !saved.has(e.Id));
  const first = eps.findIndex((e) => !e.UserData?.Played);
  const rest = (first < 0 ? [] : eps.slice(first)).filter((e) => !saved.has(e.Id));
  return { name: item.SeriesName ?? item.Name ?? '', sub: eps[0]?.SeasonName, next: rest.slice(0, 3), rest, all };
}

/* The Download button: the dialog, or straight to the queue when the profile said not to ask. */
export async function startDownload(item: BaseItem, seasonId?: string) {
  if (downloadSupport() !== 'ok') { navigate('/downloads'); return; }
  if (profileSettings().askEachTime) { open.set({ item, seasonId }); return; }
  const c = await choiceFor(item, seasonId);
  const items = c.single ?? c.next;
  if (!items.length) { toast(t('Every episode of this season is on this computer.')); return; }
  await queue(items, downloadDevice.get().quality, c.name);
}

async function queue(items: BaseItem[], quality: Quality, name: string) {
  const n = await downloadTitles(items, quality);
  if (!n) toast(t('Couldn’t download {name}', { name }), 'error');
  else toast(items.length === 1 && items[0].Type !== 'Episode' ? t('Downloading {title}', { title: name }) : tn(n, 'Downloading {n} episode', 'Downloading {n} episodes'));
}

type Pick = 'next' | 'rest' | 'choose';

export function DownloadHost() {
  const req = useStore(open);
  const [choice, setChoice] = useState<Choice | null>(null);
  useEffect(() => {
    setChoice(null);
    if (!req) return;
    void refreshEntries().then(() => choiceFor(req.item, req.seasonId)).then(setChoice, () => setChoice({ name: req.item.Name ?? '', next: [], rest: [], all: [] }));
  }, [req]);
  if (!req) return null;
  return (
    <Sheet open onClose={() => open.set(null)} labelledBy="dl-title" class="dl" scrimClass="dl-scrim">
      {choice ? <Dialog choice={choice} onClose={() => open.set(null)} /> : <div class="dl-loading"><div class="spinner" /></div>}
    </Sheet>
  );
}

function Dialog({ choice, onClose }: { choice: Choice; onClose: () => void }) {
  const series = !choice.single;
  const [pick, setPick] = useState<Pick>(choice.next.length ? 'next' : 'choose');
  const [chosen, setChosen] = useState<Set<string>>(() => new Set(choice.next.map((e) => e.Id)));
  const [quality, setQuality] = useState<Quality>(downloadDevice.get().quality);
  // null: the browser won't say (Chrome, Edge), so nothing is too big until it refuses to write.
  const [free, setFree] = useState<number | null>(null);
  useEffect(() => { void browserStorage().then((s) => setFree(s?.free ?? null)); }, []);
  const items = !series ? choice.single! : pick === 'next' ? choice.next : pick === 'rest' ? choice.rest : choice.all.filter((e) => chosen.has(e.Id));
  const bytes = (q: Quality) => items.reduce((n, it) => n + estimateBytes(it, q), 0);
  const first = items[0] ?? choice.single?.[0] ?? choice.all[0];
  const picture = useMemo(() => pictureLabel(first, 'original', false), [first?.Id]);
  const res = (q: Quality) => pictureLabel(first, q, true)?.replace(/ (HDR|Dolby Vision)$/, '') ?? '';
  const options: { q: Quality; label: string; sub: string }[] = [
    { q: 'saver', label: t('Data saver'), sub: res('saver') ? t('{res} · fine on a laptop', { res: res('saver') }) : t('Smaller files, fine on a laptop') },
    { q: 'high', label: t('High'), sub: res('high') ? t('{res} · sharp on most screens', { res: res('high') }) : t('Sharp on most screens') },
    { q: 'original', label: t('Original'), sub: picture ? t('{picture} · as on the server', { picture }) : t('The file as it is on the server') }
  ];
  const adding = bytes(quality);
  const fits = free === null || adding <= free;
  const go = () => {
    if (!items.length) return;
    onClose();
    void queue(items, quality, choice.name);
  };
  const toggle = (id: string) => setChosen((s) => {
    const n = new Set(s);
    if (n.has(id)) n.delete(id);
    else n.add(id);
    return n;
  });
  return (
    <>
      <div class="dl-head">
        <span class="dl-head-icon" aria-hidden="true"><Icon name="download" size={22} stroke={2.2} /></span>
        <span class="dl-head-text">
          <h2 id="dl-title" class="dl-title">{t('Download {title}', { title: choice.name })}</h2>
          <span class="dl-sub">{choice.sub ?? t('Watch it without a connection')}</span>
        </span>
        <button type="button" class="dl-close" aria-label={t('Close')} onClick={onClose}><Icon name="close" size={20} /></button>
      </div>
      <div class="dl-body">
        {series && (
          <>
            <span class="dl-label">{t('Episodes')}</span>
            <div class="dl-seg" role="radiogroup" aria-label={t('Episodes')}>
              {choice.next.length > 0 && (
                <button type="button" role="radio" aria-checked={pick === 'next' ? 'true' : 'false'} class={pick === 'next' ? 'is-on' : ''} onClick={() => setPick('next')}>
                  {tn(choice.next.length, 'Next episode', 'Next {n}')}
                </button>
              )}
              {choice.rest.length > choice.next.length && (
                <button type="button" role="radio" aria-checked={pick === 'rest' ? 'true' : 'false'} class={pick === 'rest' ? 'is-on' : ''} onClick={() => setPick('rest')}>
                  {t('Rest of season · {n}', { n: choice.rest.length })}
                </button>
              )}
              <button type="button" role="radio" aria-checked={pick === 'choose' ? 'true' : 'false'} class={pick === 'choose' ? 'is-on' : ''} onClick={() => setPick('choose')}>{t('Choose')}</button>
            </div>
            {pick === 'choose' && (
              <div class="dl-eps">
                {choice.all.length === 0 && <span class="dl-note">{t('Every episode of this season is on this computer.')}</span>}
                {choice.all.map((ep) => (
                  <label key={ep.Id} class="dl-ep">
                    <input type="checkbox" checked={chosen.has(ep.Id)} onChange={() => toggle(ep.Id)} />
                    <span class="dl-ep-name">{[ep.IndexNumber, ep.Name].filter((x) => x !== undefined && x !== null && x !== '').join(' · ')}</span>
                    <span class="dl-ep-size">{sizeText(estimateBytes(ep, quality))}</span>
                  </label>
                ))}
              </div>
            )}
          </>
        )}
        <span class="dl-label">{t('Quality')}</span>
        <div class="dl-qualities" role="radiogroup" aria-label={t('Quality')}>
          {options.map((o) => (
            <button key={o.q} type="button" role="radio" aria-checked={quality === o.q ? 'true' : 'false'} class={'dl-quality' + (quality === o.q ? ' is-on' : '')} onClick={() => setQuality(o.q)}>
              <span class="dl-radio" aria-hidden="true" />
              <span class="dl-quality-text"><span class="dl-quality-name">{o.label}</span><span class="dl-quality-sub">{o.sub}</span></span>
              <span class="dl-quality-size">{items.length ? sizeText(bytes(o.q)) : ''}</span>
            </button>
          ))}
        </div>
        {items.length > 0 && (
          <span class={'dl-room' + (fits ? '' : ' is-short')}>
            {free === null ? t('Uses {size} on this computer', { size: sizeText(adding) }) : fits
              ? t('Uses {size} · {free} left on this computer', { size: sizeText(adding), free: sizeText(free) })
              : t('Needs {size}, only {free} left on this computer', { size: sizeText(adding), free: sizeText(free) })}
          </span>
        )}
      </div>
      <div class="dl-actions">
        <button type="button" class="btn btn-ghost is-light" onClick={onClose}>{t('Cancel')}</button>
        <button type="button" class="btn btn-primary is-sm" disabled={!items.length || !fits} onClick={go}>
          <Icon name="download" size={18} stroke={2.2} />
          {series ? tn(items.length, 'Download {n} episode', 'Download {n} episodes') : t('Download')}
        </button>
      </div>
    </>
  );
}

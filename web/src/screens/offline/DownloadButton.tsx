import type { BaseItem } from '../../api/types';
import { t } from '../../lib/i18n';
import { navigate } from '../../lib/router';
import { Icon } from '../../ui/icons';
import { confirm } from '../../ui/overlay';
import { removeDownload, useDownloads } from '../../offline/engine';
import { downloadSupport } from '../../offline/register';
import { startDownload } from './DownloadDialog';

/* Details' Download button: opens the Download dialog; on a title saved here it says so (and removes it), while it
   downloads it shows how far it got and leads to Downloads. A show's button saves episodes of the open season. */
export function DownloadButton({ item, seasonId }: { item: BaseItem; seasonId?: string }) {
  const { entries, live } = useDownloads();
  if (downloadSupport() === 'unsupported') return null;
  const series = item.Type === 'Series' || item.Type === 'Season';
  const mine = series ? entries.filter((e) => e.seriesId === (item.Type === 'Season' ? item.SeriesId : item.Id)) : entries.filter((e) => e.itemId === item.Id);
  const busy = mine.find((e) => e.state === 'downloading' || e.state === 'queued');
  const done = !series && mine[0]?.state === 'done';
  if (busy) {
    const got = live[busy.id]?.got ?? busy.got;
    const pct = busy.size ? Math.min(99, Math.round((got / busy.size) * 100)) : 0;
    return (
      <button type="button" class="btn btn-square is-toggle od-dlbtn is-busy" aria-pressed="false" aria-label={t('Downloading · {pct}%', { pct })} title={t('Downloading · {pct}%', { pct })} onClick={() => navigate('/downloads')}>
        <svg viewBox="0 0 36 36" width="30" height="30" aria-hidden="true" class="od-ring">
          <circle cx="18" cy="18" r="15" />
          <circle cx="18" cy="18" r="15" class="is-on" style={{ strokeDasharray: `${(pct / 100) * 94.2} 94.2` }} />
        </svg>
        <Icon name="download" size={16} stroke={2.4} />
      </button>
    );
  }
  if (done) {
    const remove = async () => {
      const ok = await confirm({
        title: t('Remove {title} from this computer?', { title: item.Name ?? '' }),
        text: t('You can download it again later. Where you stopped stays.'),
        action: t('Remove'),
        danger: true
      });
      if (ok) await removeDownload(item.Id);
    };
    return (
      <button type="button" class="btn btn-square is-toggle od-dlbtn is-done" aria-pressed="true" aria-label={t('Downloaded. Remove from this computer')} title={t('On this computer')} onClick={() => void remove()}>
        <Icon name="download" size={22} stroke={2.4} />
        <span class="od-dlbtn-check" aria-hidden="true"><Icon name="check" size={11} stroke={3.2} /></span>
      </button>
    );
  }
  return (
    <button type="button" class="btn btn-square is-toggle od-dlbtn" aria-pressed="false" aria-label={t('Download')} title={t('Download')} aria-haspopup="dialog" onClick={() => void startDownload(item, seasonId)}>
      <Icon name="download" size={22} stroke={2.2} />
    </button>
  );
}

import { useEffect, useState } from 'preact/hooks';
import { Link, navigate, useLocation } from '../../lib/router';
import { formatNumber, t, tn } from '../../lib/i18n';
import { Panel, SelectField } from '../../ui/controls';
import { Icon } from '../../ui/icons';
import { ago, dateTime } from '../server/format';
import { getWrappedPeople, type WrappedPeople, type WrappedPerson } from '../wrapped/api';
import { AdminLayout, LoadError } from './AdminLayout';
import { ProfileAvatar, TableSkeleton } from './parts';

/* Admin › Wrapped: who opened their Seedy Wrapped and how far they got, and anyone's to look at. No board: built from
   Play log's profile table. The year is in the URL (?year=2025), this year's by default. */

export function AdminWrapped() {
  const loc = useLocation();
  const year = Number(loc.query.get('year')) || new Date().getFullYear();
  const [data, setData] = useState<WrappedPeople | null>(null);
  const [error, setError] = useState<Error | null>(null);
  const [attempt, setAttempt] = useState(0);

  useEffect(() => {
    const ctl = new AbortController();
    setError(null);
    getWrappedPeople(year, ctl.signal).then(
      (d) => setData(d),
      (e: Error) => { if (!ctl.signal.aborted) setError(e); }
    );
    return () => ctl.abort();
  }, [year, attempt]);

  const shown = data?.year === year ? data : null;
  const years = data?.years ?? [];
  return (
    <AdminLayout
      page="wrapped"
      title={t('Wrapped')}
      lede={t('Who opened their Seedy Wrapped and how far they got. Open anyone’s to see the stories Seedy told them.')}
      actions={years.length > 1 && (
        <SelectField
          label={t('Year')}
          minWidth={120}
          value={year}
          options={years.map((y) => ({ value: y, label: String(y) }))}
          onChange={(y) => navigate(`/admin/wrapped?year=${y}`, { replace: true })}
        />
      )}
    >
      {!shown && error ? (
        <LoadError error={error} onRetry={() => setAttempt((n) => n + 1)} what="the Wrapped" />
      ) : (
        <PeoplePanel data={shown} year={year} />
      )}
    </AdminLayout>
  );
}

function summary(people: WrappedPerson[]): string {
  const withOne = people.filter((p) => p.hasWrapped).length;
  const opened = people.filter((p) => p.openedAt).length;
  const ended = people.filter((p) => p.seen > 0 && p.seen >= p.of).length;
  if (!withOne) return t('Nobody has a Wrapped for this year yet. Seedy builds them on 1 December.');
  if (!opened) return t('None of the {n} Wrapped opened yet.', { n: formatNumber(withOne) });
  return t('{opened} of {n} Wrapped opened, {ended} to the end.', { opened: formatNumber(opened), n: formatNumber(withOne), ended: formatNumber(ended) });
}

function PeoplePanel({ data, year }: { data: WrappedPeople | null; year: number }) {
  // Profiles with a Wrapped first; the server keeps the admin order within each group.
  const people = data ? [...data.people].sort((a, b) => Number(b.hasWrapped) - Number(a.hasWrapped)) : null;
  return (
    <Panel id="people" title={t('Profiles')} text={people ? summary(people) : undefined} gap={14}>
      {!people ? (
        <TableSkeleton busy />
      ) : (
        <div class="table-scroll">
          <div role="table" aria-label={t('Wrapped by profile')} class="table wr-admin-table">
            <div role="row" class="table-row">
              <span role="columnheader" class="table-head">{t('Profile')}</span>
              <span role="columnheader" class="table-head">{t('Wrapped')}</span>
              <span role="columnheader" class="table-head">{t('Opened')}</span>
              <span role="columnheader" class="table-head">{t('Seen')}</span>
              <span role="columnheader" class="table-head is-right"><span class="sr-only">{t('Open')}</span></span>
            </div>
            {people.map((p, i) => <PersonRow key={p.userId} p={p} index={i} year={year} />)}
          </div>
        </div>
      )}
    </Panel>
  );
}

function PersonRow({ p, index, year }: { p: WrappedPerson; index: number; year: number }) {
  const hours = Math.round(p.watchMs / 3_600_000);
  const where = [p.client, p.device].filter(Boolean).join(' · ');
  const opened = p.lastOpenedAt ? new Date(p.lastOpenedAt) : null;
  return (
    <div role="row" class={'table-row' + (p.hasWrapped ? '' : ' is-none')}>
      <div role="cell" class="table-cell who">
        <ProfileAvatar userId={p.userId} name={p.name} imageTag={p.imageTag} index={index} />
        <span class="who-name">{p.name}</span>
      </div>
      <div role="cell" class="table-cell">
        {p.hasWrapped ? (
          <span class="who-text">
            <span class="wr-admin-main">
              {tn(hours, '{n} hour', '{n} hours', { n: formatNumber(hours) })}
              {p.preview && <span class="tag wr-admin-preview" title={t('Built before December: it’s built again once December starts.')}>{t('Preview')}</span>}
            </span>
            <span class="who-sub">{tn(p.stories, '{n} story', '{n} stories')}</span>
          </span>
        ) : (
          <span class="wr-admin-muted">{t('None')}</span>
        )}
      </div>
      <div role="cell" class="table-cell">
        {opened ? (
          <span class="who-text" title={p.openedAt ? t('First opened {when}', { when: dateTime(new Date(p.openedAt)) }) : undefined}>
            <span class="wr-admin-main">
              <span class="dot" aria-hidden="true" />
              {p.opens > 1 ? t('{when} · {n} times', { when: ago(opened), n: formatNumber(p.opens) }) : ago(opened)}
            </span>
            {where && <span class="who-sub wr-admin-where">{where}</span>}
          </span>
        ) : p.hasWrapped ? (
          <span class="wr-admin-main wr-admin-muted"><span class="dot is-muted" aria-hidden="true" />{t('Not yet')}</span>
        ) : null}
      </div>
      <div role="cell" class="table-cell">
        {p.seen > 0 && p.of > 0 ? (
          <span class="wr-admin-seen" aria-label={t('Story {seen} of {of}', { seen: p.seen, of: p.of })}>
            <span class="wr-admin-main">{p.seen >= p.of ? <><Icon name="check" size={14} />{t('To the end')}</> : t('{seen} of {of}', { seen: p.seen, of: p.of })}</span>
            <span class="wr-admin-bar" aria-hidden="true"><span style={{ width: `${Math.min(100, (p.seen / p.of) * 100)}%` }} /></span>
          </span>
        ) : opened ? (
          <span class="wr-admin-muted" title={t('Opened in an app that doesn’t say how far it got')}>—</span>
        ) : null}
      </div>
      <div role="cell" class="table-cell is-flex is-right">
        {p.hasWrapped && (
          <Link to={`/wrapped/${year}/${p.userId}`} class="btn btn-secondary is-xs" aria-label={t('See {name}’s Wrapped', { name: p.name })}>
            <Icon name="eye" size={14} />
            {t('See')}
          </Link>
        )}
      </div>
    </div>
  );
}

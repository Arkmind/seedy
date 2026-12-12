import { useEffect, useState } from 'preact/hooks';
import { ApiError } from '../../api/client';
import { createApiKey, myApiKeys, revokeApiKey, type ApiKeyLifetime, type MyApiKey } from '../../api/seedy';
import { copyText } from '../../lib/clipboard';
import { clock, daysFromToday, fmtDate } from '../../lib/format';
import { t, tx } from '../../lib/i18n';
import { useAsync } from '../../lib/store';
import { SelectField } from '../../ui/controls';
import { Icon } from '../../ui/icons';
import { Sheet, confirm, toast } from '../../ui/overlay';
import { ago, createdDay } from '../server/format';
import { MeLayout } from './MeLayout';
import './apikeys.css';

/* Settings · API keys: tokens that act as this profile, for scripts and apps that can't sign in. Built from the
   ServerApiKeys board (the admin's keys), with an expiry date. The key is shown in full once, when it's made. */

/* The developer docs (docs/*.md in the repository), published with each release. */
const DOCS_URL = 'https://arkmind.github.io/seedy/docs/';

const LIFETIMES: { value: ApiKeyLifetime; label: string }[] = [
  { value: '30d', label: '30 days' },
  { value: '1m', label: '1 month' },
  { value: '6m', label: '6 months' },
  { value: '1y', label: '1 year' },
  { value: 'never', label: 'Never' }
];

/* The same dates the server sets, to say when a new key would stop working. */
function expiryOf(lifetime: ApiKeyLifetime, from = new Date()): Date | null {
  const d = new Date(from);
  if (lifetime === '30d') d.setDate(d.getDate() + 30);
  else if (lifetime === '1m') d.setMonth(d.getMonth() + 1);
  else if (lifetime === '6m') d.setMonth(d.getMonth() + 6);
  else if (lifetime === '1y') d.setFullYear(d.getFullYear() + 1);
  else return null;
  return d;
}

const moment = (s?: string | null) => {
  const d = s ? new Date(s) : undefined;
  return d && !Number.isNaN(d.getTime()) ? d : undefined;
};

/* A week or less left: "Today at 14:02", "Tomorrow", "In 5 days"; further out, the date. */
function expiresText(k: MyApiKey): { text: string; soon: boolean } {
  const at = moment(k.expiresAt);
  if (!at) return { text: t('Never'), soon: false };
  const days = daysFromToday(at);
  if (days <= 0) return { text: t('Today at {time}', { time: clock(at) }), soon: true };
  if (days === 1) return { text: t('Tomorrow at {time}', { time: clock(at) }), soon: true };
  if (days <= 7) return { text: t('In {n} days', { n: days }), soon: true };
  return { text: fmtDate(at), soon: false };
}

export function MeApiKeys() {
  const list = useAsync(myApiKeys, []);
  const [created, setCreated] = useState<{ name: string; token: string; id: string } | null>(null);
  const [adding, setAdding] = useState(false);
  const [busy, setBusy] = useState<string | null>(null);
  const keys = list.data?.keys;
  const max = list.data?.max ?? 50;

  const add = async (name: string, lifetime: ApiKeyLifetime) => {
    const r = await createApiKey(name, lifetime);
    setCreated({ name: r.key.name, token: r.token, id: r.key.id });
    list.reload();
  };

  const revoke = async (k: MyApiKey) => {
    const ok = await confirm({
      title: t('Revoke {name}?', { name: k.name }),
      text: t('Whatever uses it is cut off right away. To connect it again, make a new key.'),
      action: t('Revoke key'),
      danger: true
    });
    if (!ok) return;
    setBusy(k.id);
    try {
      await revokeApiKey(k.id);
      if (created?.id === k.id) setCreated(null);
      toast(t('{name} revoked', { name: k.name }));
      list.reload();
    } catch {
      toast(t('Couldn’t revoke the key.'), 'error');
    } finally {
      setBusy(null);
    }
  };

  const copy = () => created && void copyText(created.token).then((ok) => toast(ok ? t('Key copied') : t('Couldn’t copy. Select the key instead.'), ok ? 'ok' : 'error'));

  return (
    <MeLayout
      page="apikeys"
      title={t('API keys')}
      lede={t('For scripts and apps that act as you, like Home Assistant or a sync script. A key reaches what your apps do, never the server’s administration, so keep it to yourself.')}
      actions={
        <>
          <a class="btn btn-secondary is-sm" href={DOCS_URL} target="_blank" rel="noreferrer">
            {t('API docs')}
            <Icon name="external" size={16} />
          </a>
          <button type="button" class="btn btn-primary is-sm" disabled={!!keys && keys.length >= max} onClick={() => setAdding(true)}>
            <Icon name="plus" size={15} stroke={2.6} />
            {t('New key')}
          </button>
        </>
      }
    >
      {created && (
        <section aria-labelledby="me-ak-created-h" class="me-ak-created">
          <div class="me-ak-created-head">
            <svg viewBox="0 0 24 24" width="20" height="20" fill="none" stroke="var(--seedy-ok)" stroke-width="2.6" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true"><path d="M5 12.5l4.5 4.5L19 7.5" /></svg>
            <h2 id="me-ak-created-h" class="me-ak-created-title">{t('Key created for {app}', { app: created.name })}</h2>
          </div>
          <p class="me-ak-created-text">{t("Copy it now. It won't be shown in full again.")}</p>
          <div class="me-ak-created-row">
            <code class="me-ak-code">{created.token}</code>
            <button type="button" class="btn btn-primary me-ak-copy" onClick={copy}>{t('Copy key')}</button>
          </div>
          <p class="me-ak-how">
            {tx('Use it as you would a sign-in: send the header {header}, or add {query} to the address.', {
              header: <code>Authorization: MediaBrowser Token="…"</code>,
              query: <code>?ApiKey=…</code>
            })}{' '}
            <a href={`${DOCS_URL}api-keys.html#what-a-key-can-reach`} target="_blank" rel="noreferrer">{t('What a key can reach')}</a>
          </p>
        </section>
      )}

      <div class="me-ak">
        <div role="table" aria-label={t('API keys')} class="me-ak-table">
          <div role="row" class="me-ak-row is-head">
            <span role="columnheader" class="me-ak-head">{t('Name')}</span>
            <span role="columnheader" class="me-ak-head">{t('Key')}</span>
            <span role="columnheader" class="me-ak-head">{t('Created')}</span>
            <span role="columnheader" class="me-ak-head">{t('Last used')}</span>
            <span role="columnheader" class="me-ak-head">{t('Expires')}</span>
            <span role="columnheader" class="me-ak-head is-right">{t('Revoke')}</span>
          </div>
          {!keys && list.error ? (
            <div role="row" class="me-ak-row">
              <div role="cell" class="me-ak-cell me-ak-error">
                <span class="dot is-danger" />
                <span>{t('Couldn’t load your keys.')}</span>
                <button type="button" class="btn btn-secondary is-sm" onClick={() => list.reload()}>{t('Try again')}</button>
              </div>
            </div>
          ) : !keys ? (
            [0, 1].map((i) => (
              <div key={i} role="row" class="me-ak-row" aria-hidden="true">
                <span class="me-ak-cell"><span class="skel skel-line" style={{ display: 'block', width: '120px', height: '14px' }} /></span>
                <span class="me-ak-cell"><span class="skel skel-line" style={{ display: 'block', width: '60px' }} /></span>
                <span class="me-ak-cell"><span class="skel skel-line" style={{ display: 'block', width: '80px' }} /></span>
                <span class="me-ak-cell"><span class="skel skel-line" style={{ display: 'block', width: '70px' }} /></span>
                <span class="me-ak-cell"><span class="skel skel-line" style={{ display: 'block', width: '80px' }} /></span>
                <span class="me-ak-cell me-ak-revoke-cell"><span class="skel" style={{ display: 'block', width: '72px', height: '36px', borderRadius: '10px' }} /></span>
              </div>
            ))
          ) : !keys.length ? (
            <div role="row" class="me-ak-row">
              <div role="cell" class="me-ak-cell me-ak-none">{t('No keys yet. Make one for each script or app that should act as you.')}</div>
            </div>
          ) : (
            keys.map((k) => <KeyRow key={k.id} k={k} busy={busy === k.id} onRevoke={() => void revoke(k)} />)
          )}
        </div>
      </div>

      <p class="me-ak-foot">
        {t('Revoking a key cuts off whatever uses it right away. Keys only reach what your profile can, and changing your password revokes them all.')}
      </p>

      <NewKeySheet open={adding} onClose={() => setAdding(false)} onCreate={add} max={max} />
    </MeLayout>
  );
}

function KeyRow({ k, busy, onRevoke }: { k: MyApiKey; busy: boolean; onRevoke: () => void }) {
  const createdAt = moment(k.createdAt);
  const used = moment(k.lastUsedAt);
  const expires = expiresText(k);
  return (
    <div role="row" class="me-ak-row">
      <div role="cell" class="me-ak-cell me-ak-name">{k.name}</div>
      <div role="cell" class="me-ak-cell me-ak-key">•••• {k.last4}</div>
      <div role="cell" class="me-ak-cell" data-label={t('Created')}>{createdAt ? createdDay(createdAt) : '—'}</div>
      <div role="cell" class="me-ak-cell me-ak-used" data-label={t('Last used')} title={used ? used.toLocaleString() : undefined}>
        <span class={'dot' + (used ? '' : ' is-muted')} />{used ? ago(used) : t('Never')}
      </div>
      <div role="cell" class={'me-ak-cell' + (expires.soon ? ' is-soon' : '')} data-label={t('Expires')} title={k.expiresAt ? moment(k.expiresAt)?.toLocaleString() : undefined}>{expires.text}</div>
      <div role="cell" class="me-ak-cell me-ak-revoke-cell">
        <button type="button" class="me-ak-revoke" aria-label={t('Revoke {name}', { name: k.name })} disabled={busy} onClick={onRevoke}>{busy ? t('Revoking…') : t('Revoke')}</button>
      </div>
    </div>
  );
}

function NewKeySheet({ open, onClose, onCreate, max }: {
  open: boolean;
  onClose: () => void;
  onCreate: (name: string, lifetime: ApiKeyLifetime) => Promise<void>;
  max: number;
}) {
  const [name, setName] = useState('');
  const [lifetime, setLifetime] = useState<ApiKeyLifetime>('30d');
  const [err, setErr] = useState('');
  const [busy, setBusy] = useState(false);
  useEffect(() => { if (open) { setName(''); setLifetime('30d'); setErr(''); } }, [open]);

  const until = expiryOf(lifetime);
  const submit = async (e: Event) => {
    e.preventDefault();
    const clean = name.trim();
    if (!clean) { setErr(t('Name the key after what will use it.')); return; }
    setBusy(true);
    try {
      await onCreate(clean, lifetime);
      onClose();
    } catch (x) {
      setErr(x instanceof ApiError && x.status === 409
        ? t('You can hold up to {n} keys. Revoke one first.', { n: max })
        : t('Couldn’t create the key.'));
    } finally {
      setBusy(false);
    }
  };

  return (
    <Sheet open={open} onClose={onClose} labelledBy="me-ak-new-h">
      <form class="me-ak-fields" onSubmit={(e) => void submit(e)}>
        <div class="sheet-head"><h2 id="me-ak-new-h" class="sheet-title">{t('New key')}</h2></div>
        <p class="sheet-text">{t('The key acts as you. Name it after the script or app that will use it, so you know which one to revoke later.')}</p>
        <label class="me-ak-field">
          <span>{t('Name')}</span>
          <input class="field" type="text" value={name} maxLength={64} placeholder="Home Assistant" autoComplete="off" onInput={(e) => { setName((e.currentTarget as HTMLInputElement).value); setErr(''); }} />
        </label>
        <div class="me-ak-field">
          <label for="me-ak-expires">{t('Expires after')}</label>
          <SelectField<ApiKeyLifetime> id="me-ak-expires" value={lifetime} options={LIFETIMES.map((o) => ({ ...o, label: t(o.label) }))} onChange={setLifetime} />
          <span class="me-ak-until">{until ? t('Stops working on {date}.', { date: fmtDate(until) }) : t('Works until you revoke it.')}</span>
        </div>
        {err && <p class="form-error" role="alert"><Icon name="alert" size={16} />{err}</p>}
        <div class="sheet-actions">
          <button type="button" class="btn btn-ghost is-light" onClick={onClose}>{t('Cancel')}</button>
          <button type="submit" class="btn btn-primary is-sm" disabled={busy}>{busy ? t('Creating…') : t('Create key')}</button>
        </div>
      </form>
    </Sheet>
  );
}

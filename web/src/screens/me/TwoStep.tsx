import type { ComponentChildren } from 'preact';
import { useEffect, useLayoutEffect, useMemo, useState } from 'preact/hooks';
import { ApiError } from '../../api/client';
import {
  beginSetup, codesText, confirmSetup, forgetTrusted, getTwoStep, newRecoveryCodes, recoveryCodes, removeApp, renameApp, saveTrust,
  setMode, setPhone, testPhone, trustThisBrowser, turnOff, turnOn,
  type RecoveryCode, type TwoStepApp, type TwoStepPhone, type TwoStepSetup, type TwoStepSignIn, type TwoStepState
} from '../../api/twostep';
import { userStore } from '../../lib/app-state';
import { copyText, downloadText } from '../../lib/clipboard';
import { clock, daysFromToday, fmtDate, fmtDayMonth, joinNames } from '../../lib/format';
import { t, tn, tx } from '../../lib/i18n';
import { qrPath } from '../../lib/qr';
import { Link } from '../../lib/router';
import { useAsync, useStore } from '../../lib/store';
import { Icon, type IconName } from '../../ui/icons';
import { Sheet, confirm, toast } from '../../ui/overlay';
import { CodeInput, TickBox } from '../../ui/two-step';
import { MeLayout } from './MeLayout';
import './parts.css';
import './twostep.css';

/* Two-step verification in Settings: the Profile section (MeProfile board), the page (MeTwoStep), and turning it on
   in a dialog (MeTwoStepSetup). The server side is Services/TwoStep.cs. */

/* ── Dates ── */

const day = (iso?: string | null) => (iso ? new Date(iso) : null);

function sinceLabel(d: Date): string {
  return new Date().getFullYear() === d.getFullYear() ? fmtDayMonth(d) : fmtDate(d);
}

/* "today, 15:37", "yesterday", "3 Dec". */
function lastUsed(d: Date | null): string {
  if (!d) return '';
  const days = daysFromToday(d);
  if (days === 0) return t('last used today, {time}', { time: clock(d) });
  if (days === -1) return t('last used yesterday');
  return t('last used {date}', { date: sinceLabel(d) });
}

/* "Today, 15:37", "Yesterday", "12 Dec". */
function whenShort(d: Date): string {
  const days = daysFromToday(d);
  if (days === 0) return t('Today, {time}', { time: clock(d) });
  if (days === -1) return t('Yesterday');
  return sinceLabel(d);
}

/* The profile's authenticator apps, and what to call one. */
const appsOf = (s: TwoStepState) => s.apps ?? [];
const appName = (a: TwoStepApp) => a.name || t('Authenticator app');
const MAX_APPS = 10;

/* "at home", or the address it came from. */
function where(s: { network?: string | null; ip?: string | null }): string {
  if (s.network === 'home') return t('at home');
  return s.ip ? t('from {ip}', { ip: s.ip }) : t('away from home');
}

/* ── Profile and sign-in: the section ── */

export function TwoStepSection() {
  const state = useAsync(() => getTwoStep(), []);
  const [setup, setSetup] = useState(false);
  const s = state.data;
  if (state.loading && !s) return <section class="me-section tws-section" aria-busy="true"><span class="skel skel-line" style={{ width: '220px', height: '20px' }} /></section>;
  if (!s) return null;

  if (!s.on) {
    return (
      <section aria-labelledby="ts-h" class="me-section tws-section is-off">
        <div class="tws-section-top">
          <div class="tws-section-text">
            <h2 id="ts-h" class="tws-section-title">{t('Two-step verification')}<span class="tws-pill">{t('Off')}</span></h2>
            <p class="tws-section-help">
              {t('Anyone with your password can sign in as you. Add a second step: a code from an app, or a tap on your phone.')}
              {s.required ? ' ' + t('Your admin asks every admin account to turn it on.') : ''}
            </p>
          </div>
          <button type="button" class="tws-light-btn is-big" onClick={() => setSetup(true)}>{t('Turn on')}</button>
        </div>
        <SetupDialog open={setup} state={s} onClose={() => setSetup(false)} onDone={() => { setSetup(false); state.reload(); }} />
      </section>
    );
  }

  const phones = s.phones.map((p) => p.name);
  return (
    <section aria-labelledby="ts-h" class="me-section tws-section">
      <div class="tws-section-top">
        <div class="tws-section-text">
          <h2 id="ts-h" class="tws-section-title">
            {t('Two-step verification')}
            <span class="tws-pill is-on"><Icon name="check" size={12} stroke={3} />{t('On')}</span>
          </h2>
          <p class="tws-section-help">
            {s.mode === 'always' ? t('Every sign-in asks for a code or a tap on your phone after your password.') : t('New browsers ask for a code or a tap on your phone after your password.')}
          </p>
        </div>
        <Link to="/settings/two-step" class="tws-light-btn">{t('Manage')}</Link>
      </div>
      <div class="tws-tiles">
        <AppsTile apps={appsOf(s)} />
        <Tile icon="phone" title={t('Phone approval')} sub={phones.length ? joinNames(phones) : t('Not set up')} />
        <Tile icon="recoveryKey" title={t('Recovery codes')} sub={t('{n} of {total} left', { n: s.recoveryLeft, total: s.recoveryTotal })} />
      </div>
    </section>
  );
}

/* "Authenticator app · Added 2 Dec"; with names or several, "Bitwarden and Google Authenticator". */
function AppsTile({ apps }: { apps: TwoStepApp[] }) {
  const sub = apps.length === 0 ? t('Not set up')
    : apps.length === 1 && !apps[0].name ? t('Added {date}', { date: sinceLabel(new Date(apps[0].addedAt)) })
    : joinNames(apps.map(appName));
  return <Tile icon="authApp" title={apps.length > 1 ? t('Authenticator apps') : t('Authenticator app')} sub={sub} />;
}

function Tile({ icon, title, sub }: { icon: IconName; title: string; sub: string }) {
  return (
    <div class="tws-tile">
      <span aria-hidden="true" class="tws-tile-icon"><Icon name={icon} size={19} stroke={2} /></span>
      <span class="tws-tile-text">
        <span class="tws-tile-title">{title}</span>
        <span class="tws-tile-sub">{sub}</span>
      </span>
    </div>
  );
}

/* ── The page ── */

export function MeTwoStep() {
  const state = useAsync(() => getTwoStep(), []);
  const s = state.data;
  return (
    <MeLayout
      page="profile"
      tab={t('Two-step verification')}
      back={{ to: '/settings', label: t('Profile and sign-in') }}
      title={t('Two-step verification')}
      lede={t('After your password, a second proof that it’s really you: a code from an app, or a tap on your phone.')}
    >
      {!s && state.loading && <section class="me-section" aria-busy="true"><span class="skel skel-line" style={{ width: '260px', height: '20px' }} /></section>}
      {!s && state.error && <section class="me-section"><p class="tws-section-help">{t('Couldn’t load your two-step settings.')}</p></section>}
      {s && !s.on && <TwoStepSection key="off" />}
      {s && s.on && <OnPage s={s} reload={state.reload} />}
    </MeLayout>
  );
}

function OnPage({ s, reload }: { s: TwoStepState; reload: () => void }) {
  const user = useStore(userStore);
  const [addApp, setAddApp] = useState(false);
  const [renaming, setRenaming] = useState<TwoStepApp | null>(null);
  const apps = appsOf(s);
  const [codes, setCodes] = useState<{ list: RecoveryCode[]; fresh: boolean } | null>(null);
  const [addPhone, setAddPhone] = useState(false);
  const [busy, setBusy] = useState('');

  const run = async (key: string, fn: () => Promise<unknown>, done?: string) => {
    setBusy(key);
    try {
      await fn();
      if (done) toast(done);
      reload();
    } catch (e) {
      if (e instanceof ApiError && e.status === 409) {
        await confirm({ title: t('Keep a way in'), text: t('Two-step needs the authenticator app or a phone. Add another one first, or turn two-step off.'), action: t('OK'), cancel: false });
      } else toast(t('Couldn’t save that. Try again.'), 'error');
    } finally {
      setBusy('');
    }
  };

  const off = async () => {
    if (!(await confirm({
      title: t('Turn off two-step?'),
      text: t('Your password alone will sign you in again. Seedy forgets your authenticator app, phones, recovery codes and trusted browsers.'),
      action: t('Turn off'),
      danger: true
    }))) return;
    await run('off', async () => { await turnOff(); if (user) saveTrust(user.Name, null); }, t('Two-step is off'));
  };
  const dropApp = async (a: TwoStepApp) => {
    const name = appName(a);
    if (apps.length === 1 && !s.phones.length) {
      await confirm({ title: t('Keep a way in'), text: t('Add another app or a phone first: then sign-ins still have a way to ask you.'), action: t('OK'), cancel: false });
      return;
    }
    if (!(await confirm({
      title: t('Remove {name}?', { name }),
      text: apps.length > 1 ? t('Its codes stop working. Your other apps keep working.') : t('Sign-ins will ask for a tap on your phone, or a recovery code.'),
      action: t('Remove'),
      danger: true
    }))) return;
    await run('app:' + a.id, () => removeApp(a.id), t('{name} removed', { name }));
  };
  const dropPhone = async (p: TwoStepPhone) => {
    if (!(await confirm({ title: t('Remove {name}?', { name: p.name }), text: t('It stops getting sign-in requests. Seedy stays signed in on it.'), action: t('Remove'), danger: true }))) return;
    await run('phone:' + p.id, () => setPhone(p.id, false), t('{name} removed', { name: p.name }));
  };
  const test = async (p: TwoStepPhone) => {
    setBusy('test:' + p.id);
    try {
      const r = await testPhone(p.id);
      toast(t('Sent. Tap {n} on {phone}.', { n: r.number, phone: p.name }), 'ok', 12000);
    } catch {
      toast(t('Couldn’t reach {phone}.', { phone: p.name }), 'error');
    } finally {
      setBusy('');
    }
  };
  const showCodes = async () => {
    try { setCodes({ list: (await recoveryCodes()).codes, fresh: false }); } catch { toast(t('Couldn’t load your recovery codes.'), 'error'); }
  };
  const makeCodes = async () => {
    if (!(await confirm({ title: t('Make new recovery codes?'), text: t('You get 10 new ones. The ones you have now stop working.'), action: t('Make new ones') }))) return;
    try {
      setCodes({ list: (await newRecoveryCodes()).codes, fresh: true });
      reload();
    } catch { toast(t('Couldn’t make new codes. Try again.'), 'error'); }
  };
  const forgetAll = async () => {
    if (!(await confirm({ title: t('Forget trusted browsers?'), text: t('Every browser asks for the second step at its next sign-in, this one too.'), action: t('Forget all') }))) return;
    await run('trust', async () => { await forgetTrusted(); if (user) saveTrust(user.Name, null); }, t('Trusted browsers forgotten'));
  };

  const since = day(s.since);
  // "Chrome on Linux (this one), Firefox on Windows and Chrome on Linux ×2": the same name once, with a count.
  const trusted = useMemo(() => {
    const names = new Map<string, number>();
    for (const b of s.trusted) {
      const name = b.current ? t('{name} (this one)', { name: b.label }) : b.label;
      names.set(name, (names.get(name) ?? 0) + 1);
    }
    return [...names].map(([name, n]) => (n > 1 ? t('{name} ×{n}', { name, n }) : name));
  }, [s.trusted]);
  return (
    <>
      <section class="me-section tws-status" aria-label={t('Status')}>
        <span aria-hidden="true" class="tws-status-icon"><Icon name="shieldCheck" size={24} stroke={2} /></span>
        <span class="tws-status-text">
          <span class="tws-status-title">{t('Two-step is on')}</span>
          <span class="tws-section-help">
            {since ? t('Since {date}.', { date: sinceLabel(since) }) : ''}
            {s.required ? ' ' + t('Your admin asks every admin account to keep it on.') : ''}
          </span>
        </span>
        <button
          type="button"
          class="tws-small-btn is-danger"
          disabled={s.required || busy === 'off'}
          title={s.required ? t('Your admin asks every admin account to keep it on.') : undefined}
          onClick={off}
        >
          {t('Turn off')}
        </button>
      </section>

      <section aria-labelledby="tsw-h" class="me-section tws-block">
        <h2 id="tsw-h" class="tws-block-title">{t('Ways to prove it’s you')}</h2>
        <p class="tws-section-help">{t('Seedy asks for one of these after your password. Keep at least two, so losing a phone doesn’t lock you out.')}</p>
        <div class="tws-rows">
          <Row icon="authApp" title={apps.length > 1 ? t('Authenticator apps') : t('Authenticator app')}
            sub={apps.length
              ? t('Codes from any app: Aegis, 2FAS, Google Authenticator, a password manager… Add one for each app you use.')
              : t('Not set up. Codes from any app: Aegis, 2FAS, Google Authenticator, a password manager…')}
          >
            <button
              type="button"
              class="tws-small-btn"
              disabled={apps.length >= MAX_APPS}
              title={apps.length >= MAX_APPS ? t('That’s {n} apps already. Remove one to add another.', { n: MAX_APPS }) : undefined}
              onClick={() => setAddApp(true)}
            >
              {t('Add an app')}
            </button>
          </Row>
          {apps.length > 0 && (
            <div class="tws-phones">
              {apps.map((a) => (
                <div key={a.id} class="tws-phone">
                  <span aria-hidden="true" class="tws-phone-icon"><Icon name="authApp" size={19} stroke={2} /></span>
                  <span class="tws-phone-text">
                    <span class="tws-phone-name">{appName(a)}</span>
                    <span class="tws-phone-sub">{[t('Added {date}', { date: sinceLabel(new Date(a.addedAt)) }), lastUsed(day(a.lastUsedAt))].filter(Boolean).join(' · ')}</span>
                  </span>
                  <button type="button" class="tws-small-btn" onClick={() => setRenaming(a)}>{t('Rename')}</button>
                  <button type="button" class="tws-small-btn is-quiet" disabled={busy === 'app:' + a.id} onClick={() => dropApp(a)}>{t('Remove')}</button>
                </div>
              ))}
            </div>
          )}
          <Row icon="phone" title={t('Approve on a phone')} sub={t('A notification in the Seedy app. You tap the number the browser shows.')}>
            <button type="button" class="tws-small-btn" onClick={() => setAddPhone(true)}>{t('Add a phone')}</button>
          </Row>
          {s.phones.length > 0 && (
            <div class="tws-phones">
              {s.phones.map((p) => (
                <div key={p.id} class="tws-phone">
                  <span aria-hidden="true" class="tws-phone-icon"><Icon name="phone" size={19} stroke={2} /></span>
                  <span class="tws-phone-text">
                    <span class="tws-phone-name">{p.name}</span>
                    <span class="tws-phone-sub">{[p.app, lastUsed(day(p.lastUsedAt))].filter(Boolean).join(' · ')}</span>
                  </span>
                  <button type="button" class="tws-small-btn" disabled={busy === 'test:' + p.id} onClick={() => test(p)}>{t('Send a test')}</button>
                  <button type="button" class="tws-small-btn is-quiet" disabled={busy === 'phone:' + p.id} onClick={() => dropPhone(p)}>{t('Remove')}</button>
                </div>
              ))}
            </div>
          )}
          <Row icon="recoveryKey" title={t('Recovery codes')} sub={t('{n} of {total} left, for when you have neither your phone nor the app.', { n: s.recoveryLeft, total: s.recoveryTotal })}>
            <button type="button" class="tws-small-btn" onClick={showCodes}>{t('Show codes')}</button>
            <button type="button" class="tws-small-btn is-quiet" onClick={makeCodes}>{t('Make new ones')}</button>
          </Row>
        </div>
      </section>

      <section aria-labelledby="tsa-h" class="me-section tws-block">
        <h2 id="tsa-h" class="tws-block-title">{t('When to ask')}</h2>
        <div class="tws-rows">
          <div class="tws-ask">
            <span class="tws-row-text">
              <span class="tws-row-title">{t('Ask for the second step on')}</span>
              <span class="tws-row-sub">{t('Trusted browsers skip it for 30 days')}</span>
            </span>
            <div role="radiogroup" aria-label={t('When to ask')} class="tws-seg">
              {(['new', 'always'] as const).map((m) => (
                <button
                  key={m}
                  type="button"
                  role="radio"
                  aria-checked={s.mode === m}
                  class="tws-seg-btn"
                  onClick={() => { if (s.mode !== m) void run('mode', () => setMode(m)); }}
                >
                  {m === 'new' ? t('New browsers') : t('Every sign-in')}
                </button>
              ))}
            </div>
          </div>
          <Row icon="browser" title={t('Trusted browsers')} sub={
            s.mode === 'always' ? t('Every sign-in asks, so no browser skips the second step.')
              : trusted.length ? tn(s.trusted.length, '{n} browser skips the second step: {list}.', '{n} browsers skip the second step: {list}.', { list: joinNames(trusted) })
              : t('No browser skips the second step right now.')
          }>
            <button type="button" class="tws-small-btn" disabled={!s.trusted.length || busy === 'trust'} onClick={forgetAll}>{t('Forget all')}</button>
          </Row>
        </div>
      </section>

      <Recent s={s} />

      <AddAppDialog open={addApp} onClose={() => setAddApp(false)} onDone={(name) => { setAddApp(false); toast(t('{name} added', { name: name || t('Authenticator app') })); reload(); }} />
      <RenameAppDialog app={renaming} onClose={() => setRenaming(null)} onDone={() => { setRenaming(null); reload(); }} />
      <CodesDialog codes={codes} issuer={s.issuer} onClose={() => setCodes(null)} />
      <AddPhoneDialog open={addPhone} s={s} onClose={() => setAddPhone(false)} onAdded={() => { setAddPhone(false); reload(); }} />
    </>
  );
}

function Row({ icon, title, sub, children }: { icon: IconName; title: string; sub: string; children?: ComponentChildren }) {
  return (
    <div class="tws-row">
      <span aria-hidden="true" class="tws-row-icon"><Icon name={icon} size={19} stroke={2} /></span>
      <span class="tws-row-text">
        <span class="tws-row-title">{title}</span>
        <span class="tws-row-sub">{sub}</span>
      </span>
      {children && <span class="tws-row-actions">{children}</span>}
    </div>
  );
}

/* ── Recent sign-ins ── */

function outcome(s: TwoStepSignIn): { text: string; bad: boolean } {
  switch (s.outcome) {
    case 'phone': return { text: t('Approved on {phone}', { phone: s.via ?? t('your phone') }), bad: false };
    case 'app': return { text: s.via ? t('Code from {app}', { app: s.via }) : t('Code from the authenticator app'), bad: false };
    case 'recovery': return { text: t('Recovery code'), bad: false };
    case 'denied': return { text: t('Turned down on {phone}, password was right', { phone: s.via ?? t('your phone') }), bad: true };
    default: return { text: t('Wrong codes, password was right'), bad: true };
  }
}

function Recent({ s }: { s: TwoStepState }) {
  /* The latest refused sign-in of the last month: someone else had the password. */
  const alarm = useMemo(() => {
    const bad = s.recent.find((r) => (r.outcome === 'denied' || r.outcome === 'wrong') && Date.now() - Date.parse(r.at) < 30 * 86_400_000);
    if (!bad) return null;
    const at = new Date(bad.at);
    const changed = day(s.passwordChangedAt);
    const who = bad.network === 'home' ? t('Someone on your home network') : bad.ip ? t('Someone at {ip}', { ip: bad.ip }) : t('Someone');
    const date = sinceLabel(at);
    if (changed && changed > at) {
      return changed.toDateString() === at.toDateString()
        ? { text: t('{who} had your password on {date}. You changed it the same day, good.', { who, date }), fix: false }
        : { text: t('{who} had your password on {date}. You changed it since, good.', { who, date }), fix: false };
    }
    return { text: t('{who} had your password on {date}. Change it so they can’t try again.', { who, date }), fix: true };
  }, [s]);

  return (
    <section aria-labelledby="tsr-h" class="me-section tws-block">
      <h2 id="tsr-h" class="tws-block-title">{t('Recent sign-ins')}</h2>
      <p class="tws-section-help">{t('Where you, or someone with your password, tried to get in.')}</p>
      <div class="tws-recent">
        {s.recent.length === 0 && <p class="tws-recent-empty">{t('No sign-in has needed the second step yet.')}</p>}
        {s.recent.map((r, i) => {
          const o = outcome(r);
          return (
            <div key={i} class="tws-recent-row">
              <span aria-hidden="true" class="tws-recent-icon"><Icon name="browser" size={19} stroke={2} /></span>
              <span class="tws-recent-text">
                <span class="tws-recent-name">{r.device} · {where(r)}</span>
                <span class={'tws-recent-outcome' + (o.bad ? ' is-bad' : '')}><span class="tws-recent-dot" />{o.text}</span>
              </span>
              <span class="tws-recent-when">{whenShort(new Date(r.at))}</span>
            </div>
          );
        })}
        {alarm && (
          <div class="tws-alarm" role="note">
            <Icon name="lockShut" size={18} stroke={2} />
            <span>
              {alarm.text}
              {alarm.fix && <> <Link to="/settings?focus=password" class="tws-alarm-link">{t('Change password')}</Link></>}
            </span>
          </div>
        )}
      </div>
    </section>
  );
}

/* ── Dialogs ── */

function DialogHead({ step, of, onClose }: { step?: number; of?: number; onClose: () => void }) {
  return (
    <div class="tws-dlg-head">
      {step && of ? (
        <span class="tws-dlg-step">
          {t('Step {n} of {total}', { n: step, total: of })}
          <span aria-hidden="true" class="tws-dlg-dots">{Array.from({ length: of }, (_, i) => <span key={i} class={i + 1 === step ? 'is-on' : ''} />)}</span>
        </span>
      ) : <span />}
      <button type="button" class="tws-dlg-close" aria-label={t('Close')} onClick={onClose}><Icon name="close" size={18} stroke={2.4} /></button>
    </div>
  );
}

/* Step 1, also the whole of Replace: the QR code, the key, and the first code from the app. */
function ScanStep({ setup, code, setCode, error, busy, onConfirm, children }: {
  setup: TwoStepSetup | null; code: string; setCode: (v: string) => void; error: string; busy: boolean; onConfirm: (code: string) => void;
  /* Between the QR code and the code: Add an app's name field. */
  children?: ComponentChildren;
}) {
  const path = useMemo(() => (setup ? qrPath(setup.uri, 150) : ''), [setup?.uri]);
  const groups = setup ? setup.secret.match(/.{1,4}/g) ?? [] : [];
  return (
    <>
      <div class="tws-dlg-copy">
        <h2 id="tws-dlg-h" class="tws-dlg-title">{t('Scan this with your authenticator app')}</h2>
        <p class="tws-dlg-text">{t('Any app works: Aegis, 2FAS, Google Authenticator, or your password manager.')}</p>
      </div>
      <div class="tws-scan">
        {setup ? (
          <svg viewBox="-14 -14 178 178" width="178" height="178" role="img" aria-label={t('QR code to scan with your authenticator app')} class="tws-qr">
            <path d={path} fill="#000000" />
          </svg>
        ) : <span class="tws-qr is-skel skel" />}
        <div class="tws-key">
          <span class="tws-key-label">{t('Can’t scan? Type this key')}</span>
          <span class="tws-key-value">{groups.map((g, i) => <span key={i}>{g}</span>)}</span>
          <button type="button" class="tws-key-copy" disabled={!setup} onClick={async () => { if (setup && (await copyText(setup.secret))) toast(t('Key copied')); }}>
            <Icon name="copy" size={14} stroke={2.2} />{t('Copy key')}
          </button>
        </div>
      </div>
      {children}
      <div class="tws-dlg-field">
        <span class="tws-dlg-label">{t('Then type the code it shows')}</span>
        <CodeInput value={code} onChange={setCode} onComplete={onConfirm} invalid={!!error} disabled={!setup || busy} size="md" autoFocus={!!setup} />
        {error && <p class="tws-error" role="alert"><Icon name="alert" size={16} stroke={2.4} /><span>{error}</span></p>}
      </div>
    </>
  );
}

function wrongSetupCode(e: unknown): string {
  return e instanceof ApiError && e.status === 400
    ? t('That code didn’t work. Check that the app shows Seedy, then type the code showing now.')
    : t('Couldn’t check the code. Try again.');
}

/* Turning two-step on: scan and confirm, save the recovery codes, pick the phones. Closing leaves it off. */
function SetupDialog({ open, state, onClose, onDone }: { open: boolean; state: TwoStepState; onClose: () => void; onDone: () => void }) {
  const user = useStore(userStore);
  const [step, setStep] = useState(1);
  const [setup, setSetup] = useState<TwoStepSetup | null>(null);
  const [code, setCode] = useState('');
  const [codes, setCodes] = useState<RecoveryCode[]>([]);
  const [saved, setSaved] = useState(false);
  const [phones, setPhones] = useState<Set<string>>(new Set());
  const [error, setError] = useState('');
  const [busy, setBusy] = useState(false);

  useEffect(() => {
    if (!open) return;
    setStep(1); setSetup(null); setCode(''); setCodes([]); setSaved(false); setError(''); setBusy(false);
    // Phones that already approve (switched on from the phone) stay ticked; else the most recent one.
    const devices = state.devices;
    const on = devices.filter((d) => d.approves).map((d) => d.id);
    setPhones(new Set(on.length ? on : devices.slice().sort((a, b) => Date.parse(b.lastUsedAt ?? '0') - Date.parse(a.lastUsedAt ?? '0')).slice(0, 1).map((d) => d.id)));
    beginSetup(false).then(setSetup, () => setError(t('Couldn’t start. Close this and try again.')));
  }, [open]);

  const confirmCode = async (value: string) => {
    if (!setup || busy || value.length !== 6) return;
    setBusy(true);
    setError('');
    try {
      const r = await confirmSetup(setup.id, value);
      setCodes(r.codes);
      setStep(2);
    } catch (e) {
      setError(wrongSetupCode(e));
    } finally {
      setBusy(false);
    }
  };
  const finish = async (chosen: string[]) => {
    if (!setup) return;
    setBusy(true);
    try {
      await turnOn(setup.id, chosen);
      // This browser stays signed in, and skips the step next time; the others will ask.
      try {
        const r = await trustThisBrowser();
        if (user && r.trustToken) saveTrust(user.Name, r.trustToken);
      } catch { /* it just asks next time */ }
      toast(t('Two-step is on'), 'ok', 6000, { icon: 'shieldCheck', sub: t('This browser stays signed in. Others will ask.') });
      onDone();
    } catch {
      setError(t('Couldn’t turn on two-step. Try again.'));
      setBusy(false);
    }
  };

  return (
    <Sheet open={open} onClose={onClose} class="tws-dialog" labelledBy="tws-dlg-h">
      <DialogHead step={step} of={3} onClose={onClose} />
      {step === 1 && (
        <>
          <ScanStep setup={setup} code={code} setCode={(v) => { setCode(v); setError(''); }} error={error} busy={busy} onConfirm={confirmCode} />
          <div class="tws-dlg-actions">
            <button type="button" class="tws-dlg-btn" onClick={onClose}>{t('Cancel')}</button>
            <button type="button" class="tws-dlg-btn is-primary" disabled={code.length !== 6 || busy} onClick={() => void confirmCode(code)}>{busy ? t('Checking…') : t('Next')}</button>
          </div>
        </>
      )}
      {step === 2 && (
        <>
          <div class="tws-dlg-copy">
            <h2 id="tws-dlg-h" class="tws-dlg-title">{t('Save your recovery codes')}</h2>
            <p class="tws-dlg-text">{t('If you lose your phone and the app, each of these lets you in once. Keep them somewhere safe, away from this computer.')}</p>
          </div>
          <CodeGrid codes={codes} />
          <CodeActions codes={codes} issuer={setup?.issuer ?? state.issuer} name={user?.Name ?? ''} />
          <TickBox checked={saved} onChange={setSaved}>{t('I’ve put them somewhere safe')}</TickBox>
          <div class="tws-dlg-actions">
            <button type="button" class="tws-dlg-btn" onClick={() => setStep(1)}>{t('Back')}</button>
            <button type="button" class="tws-dlg-btn is-primary" disabled={!saved} onClick={() => setStep(3)}>{t('Next')}</button>
          </div>
        </>
      )}
      {step === 3 && (
        <>
          <div class="tws-dlg-copy">
            <h2 id="tws-dlg-h" class="tws-dlg-title">{t('Approve on your phone too?')}</h2>
            <p class="tws-dlg-text">{t('Faster than typing a code: a notification in the Seedy app, and you tap the number the browser shows.')}</p>
          </div>
          {state.devices.length > 0 ? (
            <div class="tws-pick">
              {state.devices.map((d) => (
                <TickBox
                  key={d.id}
                  class="tws-pick-row"
                  checked={phones.has(d.id)}
                  onChange={(v) => setPhones((set) => { const next = new Set(set); if (v) next.add(d.id); else next.delete(d.id); return next; })}
                >
                  <span class="tws-pick-text">
                    <span class="tws-pick-name">{d.name}</span>
                    <span class="tws-pick-sub">{t('{app} · signed in as {name}', { app: d.app, name: user?.Name ?? '' })}</span>
                  </span>
                  <Icon name="phone" size={18} stroke={2} class="tws-pick-icon" />
                </TickBox>
              ))}
            </div>
          ) : (
            <p class="tws-pick-none">{t('No phone yet. Sign in to Seedy for Android with your profile, and it shows up in Settings › Two-step verification.')}</p>
          )}
          <span class="tws-pick-note">{t('Only phones where you’re signed in to Seedy show up here.')}</span>
          {error && <p class="tws-error" role="alert"><Icon name="alert" size={16} stroke={2.4} /><span>{error}</span></p>}
          <div class="tws-dlg-actions">
            <button type="button" class="tws-dlg-btn" disabled={busy} onClick={() => void finish([])}>{t('Skip')}</button>
            <button type="button" class="tws-dlg-btn is-primary" disabled={busy} onClick={() => void finish([...phones])}>{busy ? t('Turning on…') : t('Turn on two-step')}</button>
          </div>
        </>
      )}
    </Sheet>
  );
}

/* Another authenticator app (Bitwarden next to Google Authenticator): its own key, so each can go on its own. */
function AddAppDialog({ open, onClose, onDone }: { open: boolean; onClose: () => void; onDone: (name: string) => void }) {
  const [setup, setSetup] = useState<TwoStepSetup | null>(null);
  const [name, setName] = useState('');
  const [code, setCode] = useState('');
  const [error, setError] = useState('');
  const [busy, setBusy] = useState(false);
  useLayoutEffect(() => {
    if (!open) return;
    setSetup(null); setName(''); setCode(''); setError(''); setBusy(false);
    beginSetup(true).then(setSetup, (e) => setError(e instanceof ApiError && e.status === 409
      ? t('That’s {n} apps already. Remove one to add another.', { n: MAX_APPS })
      : t('Couldn’t start. Close this and try again.')));
  }, [open]);
  const save = async (value: string) => {
    if (!setup || busy || value.length !== 6) return;
    setBusy(true);
    setError('');
    try {
      await confirmSetup(setup.id, value, name.trim());
      onDone(name.trim());
    } catch (e) {
      setError(wrongSetupCode(e));
      setBusy(false);
    }
  };
  return (
    <Sheet open={open} onClose={onClose} class="tws-dialog" labelledBy="tws-dlg-h">
      <DialogHead onClose={onClose} />
      <ScanStep setup={setup} code={code} setCode={(v) => { setCode(v); setError(''); }} error={error} busy={busy} onConfirm={save}>
        <label class="tws-dlg-field">
          <span class="tws-dlg-label">{t('Name it')}</span>
          <input
            class="field tws-name-input"
            type="text"
            maxLength={40}
            autocomplete="off"
            placeholder={t('Bitwarden, Google Authenticator…')}
            value={name}
            onInput={(e) => setName((e.currentTarget as HTMLInputElement).value)}
          />
        </label>
      </ScanStep>
      <div class="tws-dlg-actions">
        <button type="button" class="tws-dlg-btn" onClick={onClose}>{t('Cancel')}</button>
        <button type="button" class="tws-dlg-btn is-primary" disabled={code.length !== 6 || busy} onClick={() => void save(code)}>{busy ? t('Checking…') : t('Add')}</button>
      </div>
    </Sheet>
  );
}

function RenameAppDialog({ app, onClose, onDone }: { app: TwoStepApp | null; onClose: () => void; onDone: () => void }) {
  const [name, setName] = useState('');
  const [busy, setBusy] = useState(false);
  // Before the first paint, so nothing typed in the open dialog is overwritten.
  useLayoutEffect(() => { if (app) { setName(app.name); setBusy(false); } }, [app]);
  const save = async () => {
    if (!app || busy) return;
    setBusy(true);
    try {
      await renameApp(app.id, name.trim());
      onDone();
    } catch {
      toast(t('Couldn’t save that. Try again.'), 'error');
      setBusy(false);
    }
  };
  return (
    <Sheet open={!!app} onClose={onClose} class="tws-dialog" labelledBy="tws-dlg-h">
      <DialogHead onClose={onClose} />
      <form class="tws-dlg-copy" onSubmit={(e) => { e.preventDefault(); void save(); }}>
        <h2 id="tws-dlg-h" class="tws-dlg-title">{t('Rename this app')}</h2>
        <p class="tws-dlg-text">{t('So you can tell your apps apart: the one you scanned the code with.')}</p>
        <input
          class="field tws-name-input"
          type="text"
          maxLength={40}
          autocomplete="off"
          aria-label={t('Name it')}
          placeholder={t('Authenticator app')}
          value={name}
          onInput={(e) => setName((e.currentTarget as HTMLInputElement).value)}
          autoFocus
        />
      </form>
      <div class="tws-dlg-actions">
        <button type="button" class="tws-dlg-btn" onClick={onClose}>{t('Cancel')}</button>
        <button type="button" class="tws-dlg-btn is-primary" disabled={busy} onClick={() => void save()}>{t('Save')}</button>
      </div>
    </Sheet>
  );
}

function CodeGrid({ codes }: { codes: RecoveryCode[] }) {
  return (
    <div class="tws-codes">
      {codes.map((c, i) => (
        <span key={i} class={'tws-code-item' + (c.used ? ' is-used' : '')}>
          <span class="tws-code-n">{String(i + 1).padStart(2, '0')}</span>
          {c.used ? <s>{c.code}</s> : c.code}
          {c.used && <span class="sr-only"> {t('used')}</span>}
        </span>
      ))}
    </div>
  );
}

function CodeActions({ codes, issuer, name }: { codes: RecoveryCode[]; issuer: string; name: string }) {
  const text = codesText(codes, issuer, name);
  return (
    <div class="tws-code-actions">
      <button type="button" class="tws-dlg-btn is-small" onClick={async () => { if (await copyText(text)) toast(t('Codes copied')); }}><Icon name="copy" size={18} stroke={2.2} />{t('Copy')}</button>
      <button type="button" class="tws-dlg-btn is-small" onClick={() => downloadText('seedy-recovery-codes.txt', text)}><Icon name="download" size={18} stroke={2.2} />{t('Download .txt')}</button>
    </div>
  );
}

function CodesDialog({ codes, issuer, onClose }: { codes: { list: RecoveryCode[]; fresh: boolean } | null; issuer: string; onClose: () => void }) {
  const user = useStore(userStore);
  const left = codes?.list.filter((c) => !c.used).length ?? 0;
  return (
    <Sheet open={!!codes} onClose={onClose} class="tws-dialog" labelledBy="tws-dlg-h">
      <DialogHead onClose={onClose} />
      {codes && (
        <>
          <div class="tws-dlg-copy">
            <h2 id="tws-dlg-h" class="tws-dlg-title">{codes.fresh ? t('Your new recovery codes') : t('Your recovery codes')}</h2>
            <p class="tws-dlg-text">
              {codes.fresh ? t('The old ones stopped working. Each of these lets you in once.') : tn(left, '{n} still works. Each one lets you in once.', '{n} still work. Each one lets you in once.')}
            </p>
          </div>
          <CodeGrid codes={codes.list} />
          <CodeActions codes={codes.list} issuer={issuer} name={user?.Name ?? ''} />
          <div class="tws-dlg-actions is-one">
            <button type="button" class="tws-dlg-btn is-primary" onClick={onClose}>{t('Done')}</button>
          </div>
        </>
      )}
    </Sheet>
  );
}

/* Add a phone: the Seedy phones signed in as this profile that don't approve yet. */
function AddPhoneDialog({ open, s, onClose, onAdded }: { open: boolean; s: TwoStepState; onClose: () => void; onAdded: () => void }) {
  const [busy, setBusy] = useState('');
  const free = s.devices.filter((d) => !d.approves);
  const add = async (d: TwoStepPhone) => {
    setBusy(d.id);
    try {
      await setPhone(d.id, true);
      toast(t('{name} approves sign-ins now', { name: d.name }));
      onAdded();
    } catch {
      toast(t('Couldn’t add {name}.', { name: d.name }), 'error');
    } finally {
      setBusy('');
    }
  };
  return (
    <Sheet open={open} onClose={onClose} class="tws-dialog" labelledBy="tws-dlg-h">
      <DialogHead onClose={onClose} />
      <div class="tws-dlg-copy">
        <h2 id="tws-dlg-h" class="tws-dlg-title">{t('Add a phone')}</h2>
        <p class="tws-dlg-text">
          {tx('Sign in to Seedy for Android with your profile, then turn on {path} on the phone, or pick it here.', {
            path: <b>{t('Settings › Profile and sign-in › Approve sign-ins on this phone')}</b>
          })}
        </p>
      </div>
      {free.length ? (
        <div class="tws-pick">
          {free.map((d) => (
            <div key={d.id} class="tws-pick-row">
              <Icon name="phone" size={18} stroke={2} class="tws-pick-icon" />
              <span class="tws-pick-text">
                <span class="tws-pick-name">{d.name}</span>
                <span class="tws-pick-sub">{[d.app, lastUsed(day(d.lastUsedAt))].filter(Boolean).join(' · ')}</span>
              </span>
              <button type="button" class="tws-small-btn" disabled={busy === d.id} onClick={() => add(d)}>{t('Add')}</button>
            </div>
          ))}
        </div>
      ) : (
        <p class="tws-pick-none">{t('No other phone is signed in to Seedy as you yet.')}</p>
      )}
      <div class="tws-dlg-actions is-one">
        <button type="button" class="tws-dlg-btn" onClick={onClose}>{t('Close')}</button>
      </div>
    </Sheet>
  );
}

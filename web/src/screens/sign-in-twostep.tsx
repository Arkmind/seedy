import type { ComponentChildren } from 'preact';
import { useEffect, useRef, useState } from 'preact/hooks';
import { userImageUrl } from '../api/images';
import type { AuthResult } from '../api/types';
import { answerCode, answerRecovery, askPhone, phoneState, saveTrust, type TwoStepChallenge, type TwoStepResult } from '../api/twostep';
import { joinNames } from '../lib/format';
import { t, tn, tx } from '../lib/i18n';
import { Icon } from '../ui/icons';
import { CodeInput, TickBox, clock } from '../ui/two-step';

/* The sign-in's second step (Login2FA, Login2FAPhone and Login2FAStates boards): the password was right, now a code
   from the authenticator app, a tap on a phone signed in to Seedy, or a recovery code. One card, its view switching. */

type View = 'code' | 'phone' | 'recovery' | 'stopped';

const METHOD_KEY = 'seedy.twoStep.method';
const lastMethod = () => { try { return window.localStorage.getItem(METHOD_KEY); } catch { return null; } };
const keepMethod = (m: 'code' | 'phone') => { try { window.localStorage.setItem(METHOD_KEY, m); } catch { /* fine */ } };


export function TwoStepStep({ challenge, onDone, onNotYou, onExpired }: {
  challenge: TwoStepChallenge;
  onDone: (auth: AuthResult) => Promise<void>;
  onNotYou: () => void;
  onExpired: () => void;
}) {
  const c = challenge;
  const first: View = c.app && !(lastMethod() === 'phone' && c.phones.length) ? 'code' : c.phones.length ? 'phone' : 'recovery';
  const [view, setView] = useState<View>(first);
  const [trust, setTrust] = useState(true);

  /* Signed in: keep (or drop) this browser's trust, then hand the session over. */
  const finish = async (r: TwoStepResult) => {
    if (!r.auth) return;
    saveTrust(c.userName, c.canTrust && trust ? r.trustToken : null);
    await onDone(r.auth);
  };

  if (view === 'stopped') return <Stopped name={c.userName} onBack={onNotYou} />;

  return (
    <main class="tws-card" aria-labelledby="tws-h">
      <Who challenge={c} onNotYou={onNotYou} />
      {view === 'code' && (
        <CodeView
          challenge={c}
          trust={trust}
          setTrust={setTrust}
          onDone={(r) => { keepMethod('code'); return finish(r); }}
          onExpired={onExpired}
          onPhone={c.phones.length ? () => setView('phone') : undefined}
          onRecovery={c.recoveryLeft > 0 ? () => setView('recovery') : undefined}
        />
      )}
      {view === 'phone' && (
        <PhoneView
          challenge={c}
          trust={trust}
          setTrust={setTrust}
          onDone={(r) => { keepMethod('phone'); return finish(r); }}
          onStopped={() => setView('stopped')}
          onExpired={onExpired}
          onCode={c.app ? () => setView('code') : c.recoveryLeft > 0 ? () => setView('recovery') : undefined}
          codeLabel={c.app ? t('Use a code instead') : t('Use a recovery code')}
        />
      )}
      {view === 'recovery' && (
        <RecoveryView
          challenge={c}
          onDone={finish}
          onExpired={onExpired}
          onBack={c.app ? () => setView('code') : c.phones.length ? () => setView('phone') : undefined}
          backLabel={c.app ? t('Use a code instead') : t('Approve on your phone')}
        />
      )}
    </main>
  );
}

/* Whose sign-in this is: the face, "✓ Password accepted", and Not you? (back to the profiles). */
function Who({ challenge, onNotYou }: { challenge: TwoStepChallenge; onNotYou: () => void }) {
  const img = userImageUrl({ Id: challenge.userId, PrimaryImageTag: challenge.imageTag ?? undefined }, 88);
  const [ok, setOk] = useState(true);
  return (
    <div class="tws-who">
      <span aria-hidden="true" class="tws-face">{img && ok ? <img src={img} alt="" onError={() => setOk(false)} /> : challenge.userName.trim().charAt(0).toUpperCase()}</span>
      <span class="tws-who-text">
        <span class="tws-who-name">{challenge.userName}</span>
        <span class="tws-who-ok"><Icon name="check" size={12} stroke={3} />{t('Password accepted')}</span>
      </span>
      <button type="button" class="tws-link" onClick={onNotYou}>{t('Not you?')}</button>
    </div>
  );
}

function Heading({ title, children }: { title: string; children: ComponentChildren }) {
  return (
    <div class="tws-head">
      <h1 id="tws-h" class="tws-title">{title}</h1>
      <p class="tws-text">{children}</p>
    </div>
  );
}

/* ── The 6-digit code ── */

function CodeView({ challenge, trust, setTrust, onDone, onExpired, onPhone, onRecovery }: {
  challenge: TwoStepChallenge; trust: boolean; setTrust: (v: boolean) => void;
  onDone: (r: TwoStepResult) => Promise<void>; onExpired: () => void;
  onPhone?: () => void; onRecovery?: () => void;
}) {
  const [code, setCode] = useState('');
  const [busy, setBusy] = useState(false);
  const [wrong, setWrong] = useState<number | null>(null);
  const [waitUntil, setWaitUntil] = useState(0);
  const [error, setError] = useState('');
  const [focusKey, setFocusKey] = useState(0);
  const now = useNow(waitUntil > 0);
  const waiting = waitUntil > now;

  const submit = async (value: string) => {
    if (busy || value.length !== 6 || waiting) return;
    setBusy(true);
    setError('');
    try {
      const r = await answerCode(challenge.challenge, value, challenge.canTrust && trust);
      if (r.state === 'ok') { await onDone(r); return; }
      if (r.state === 'expired') { onExpired(); return; }
      if (r.state === 'wait') { setWrong(null); setWaitUntil(Date.now() + (r.retryAfter ?? 300) * 1000); }
      else setWrong(r.triesLeft ?? 0);
    } catch {
      setError(t("Can't reach the server. Check your connection."));
    } finally {
      setBusy(false);
    }
  };
  const again = () => { setCode(''); setWrong(null); setFocusKey((k) => k + 1); };

  return (
    <>
      <Heading title={t('Enter the 6-digit code')}>
        {tx('Open your authenticator app and type the code shown for {issuer}.', { issuer: <b>{challenge.issuer}</b> })}
      </Heading>
      <CodeInput
        key={focusKey}
        value={code}
        onChange={(v) => { setCode(v); if (wrong !== null && v.length < 6) setWrong(null); }}
        onComplete={(v) => void submit(v)}
        invalid={wrong !== null}
        disabled={waiting}
        autoFocus
      />
      {wrong !== null && (
        <p class="tws-error" role="alert">
          <Icon name="alert" size={16} stroke={2.4} />
          <span>{t('That code didn’t work. Codes change every 30 seconds: try the one showing now.')} {tn(wrong, '{n} try left before a short wait.', '{n} tries left before a short wait.')}</span>
        </p>
      )}
      {waiting && (
        <p class="tws-error" role="alert">
          <Icon name="alert" size={16} stroke={2.4} />
          <span>{t('Too many wrong codes. Try again in {time}, or use another way below.', { time: clock((waitUntil - now) / 1000) })}</span>
        </p>
      )}
      {error && <p class="tws-error" role="alert"><Icon name="alert" size={16} stroke={2.4} /><span>{error}</span></p>}
      {challenge.canTrust && <TickBox checked={trust} onChange={setTrust}>{t('Trust this browser for 30 days')}</TickBox>}
      {wrong !== null ? (
        <button type="button" class="tws-btn is-primary" onClick={again}>{t('Try again')}</button>
      ) : (
        <>
          <button type="button" class="tws-btn is-primary" disabled={busy || code.length !== 6 || waiting} onClick={() => void submit(code)}>
            {busy ? t('Checking…') : t('Verify')}
          </button>
          <span class="tws-under">{t('Signs in on its own once the 6th digit is in')}</span>
        </>
      )}
      {(onPhone || onRecovery) && (
        <>
          <div class="tws-or" aria-hidden="true"><span />{t('or')}<span /></div>
          {onPhone && (
            <Option icon="phone" title={t('Approve on your phone')} sub={t('Seedy on {phone} gets a request', { phone: joinNames(challenge.phones) })} onClick={onPhone} />
          )}
          {onRecovery && (
            <Option icon="recoveryKey" title={t('Use a recovery code')} sub={recoverySub(challenge.recoveryLeft)} onClick={onRecovery} />
          )}
        </>
      )}
    </>
  );
}

function recoverySub(left: number): string {
  if (left >= 10) return t('One of the 10 you saved');
  return tn(left, 'The last one you saved', '{n} left of the ones you saved');
}

function Option({ icon, title, sub, onClick }: { icon: 'phone' | 'recoveryKey'; title: string; sub: string; onClick: () => void }) {
  return (
    <button type="button" class="tws-option" onClick={onClick}>
      <span aria-hidden="true" class="tws-option-icon"><Icon name={icon} size={19} stroke={2} /></span>
      <span class="tws-option-text">
        <span class="tws-option-title">{title}</span>
        <span class="tws-option-sub">{sub}</span>
      </span>
      <Icon name="chevronRight" size={19} stroke={2.4} class="tws-option-go" />
    </button>
  );
}

/* ── Approve on the phone ── */

function PhoneView({ challenge, trust, setTrust, onDone, onStopped, onExpired, onCode, codeLabel }: {
  challenge: TwoStepChallenge; trust: boolean; setTrust: (v: boolean) => void;
  onDone: (r: TwoStepResult) => Promise<void>; onStopped: () => void; onExpired: () => void;
  onCode?: () => void; codeLabel: string;
}) {
  const [sent, setSent] = useState<{ number: number; phones: string[]; until: number } | null>(null);
  const [error, setError] = useState('');
  const [round, setRound] = useState(0);
  const trustRef = useRef(trust);
  trustRef.current = trust;
  const now = useNow(!!sent);
  const left = sent ? (sent.until - now) / 1000 : 0;

  useEffect(() => {
    let live = true;
    let timer = 0;
    setSent(null);
    setError('');
    askPhone(challenge.challenge).then(
      (r) => {
        if (!live) return;
        if (!r) { onExpired(); return; }
        // The server's clock decides; this one only counts down.
        setSent({ number: r.number, phones: r.phones, until: Date.now() + Math.max(0, Date.parse(r.expiresAt) - Date.now()) });
        const poll = async () => {
          if (!live) return;
          try {
            const s = await phoneState(challenge.challenge, challenge.canTrust && trustRef.current);
            if (!live) return;
            if (s.state === 'ok') { await onDone(s); return; }
            if (s.state === 'denied') { onStopped(); return; }
            if (s.state === 'expired') { setSent((x) => (x ? { ...x, until: 0 } : x)); return; }
          } catch { /* a blip: ask again */ }
          timer = window.setTimeout(poll, 2000);
        };
        timer = window.setTimeout(poll, 2000);
      },
      () => { if (live) setError(t('Couldn’t send the request. Check your connection and try again.')); }
    );
    return () => { live = false; window.clearTimeout(timer); };
  }, [round]);

  const phones = joinNames(sent?.phones ?? challenge.phones);
  const over = !!sent && left <= 0;
  return (
    <>
      <Heading title={t('Check your phone')}>
        {t('We sent a sign-in request to Seedy on your {phone}. Open it and tap the number below. It makes sure the request came from this screen.', { phone: phones })}
      </Heading>
      <div class="tws-number-box" aria-live="polite">
        <span class="tws-number-label">{t('Tap this number on your phone')}</span>
        {sent ? <span class="tws-number tnum">{sent.number}</span> : <span class="tws-number is-skel skel" />}
        <span class="tws-number-wait">
          {over ? (
            t('No answer from {phone}. Send it again.', { phone: phones })
          ) : (
            <>
              <span aria-hidden="true" class="tws-dots"><span /><span /><span /></span>
              {sent ? t('Waiting for {phone} · {time} left', { phone: phones, time: clock(left) }) : t('Sending…')}
            </>
          )}
        </span>
      </div>
      {error && <p class="tws-error" role="alert"><Icon name="alert" size={16} stroke={2.4} /><span>{error}</span></p>}
      {challenge.canTrust && <TickBox checked={trust} onChange={setTrust}>{t('Trust this browser for 30 days')}</TickBox>}
      <div class="tws-links">
        <button type="button" class="tws-quiet" onClick={() => setRound((n) => n + 1)}>{t('Send it again')}</button>
        {onCode && <button type="button" class="tws-quiet" onClick={onCode}>{codeLabel}</button>}
      </div>
    </>
  );
}

/* ── A recovery code ── */

function RecoveryView({ challenge, onDone, onExpired, onBack, backLabel }: {
  challenge: TwoStepChallenge; onDone: (r: TwoStepResult) => Promise<void>; onExpired: () => void; onBack?: () => void; backLabel: string;
}) {
  const [code, setCode] = useState('');
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState('');
  const ref = useRef<HTMLInputElement>(null);
  useEffect(() => { ref.current?.focus(); }, []);
  const after = Math.max(0, challenge.recoveryLeft - 1);

  const submit = async (e: Event) => {
    e.preventDefault();
    if (busy) return;
    if (code.replace(/[^a-z0-9]/gi, '').length < 8) { setError(t('Type the whole code, like 7KQ2-M9XD.')); ref.current?.focus(); return; }
    setBusy(true);
    setError('');
    try {
      const r = await answerRecovery(challenge.challenge, code, false);
      if (r.state === 'ok') { await onDone(r); return; }
      if (r.state === 'expired') { onExpired(); return; }
      setError(r.state === 'wait'
        ? t('Too many wrong codes. Try again in {time}.', { time: clock(r.retryAfter ?? 300) })
        : t('That code didn’t work, or it was used already. Check it and try again.'));
      ref.current?.select();
    } catch {
      setError(t("Can't reach the server. Check your connection."));
    } finally {
      setBusy(false);
    }
  };

  return (
    <>
      <Heading title={t('Use a recovery code')}>
        {t('One of the codes you saved when you turned on two-step. Each one works once.')}
      </Heading>
      <form class="tws-form" onSubmit={submit}>
        <label class="tws-label">
          {t('Recovery code')}
          <input
            ref={ref}
            class="tws-recovery"
            type="text"
            autoComplete="one-time-code"
            autoCapitalize="characters"
            spellcheck={false}
            maxLength={12}
            value={code}
            aria-invalid={error ? 'true' : undefined}
            onInput={(e) => { setCode((e.currentTarget as HTMLInputElement).value.toUpperCase()); setError(''); }}
          />
        </label>
        {error
          ? <p class="tws-error" role="alert"><Icon name="alert" size={16} stroke={2.4} /><span>{error}</span></p>
          : <span class="tws-hint">{after > 0 ? t('{n} left after this one. Make new ones in Settings once you’re in.', { n: after }) : t('This is your last one. Make new ones in Settings once you’re in.')}</span>}
        <button type="submit" class="tws-btn is-primary" disabled={busy}>{busy ? t('Signing in…') : t('Sign in')}</button>
      </form>
      {onBack && <div class="tws-links is-center"><button type="button" class="tws-quiet" onClick={onBack}>{backLabel}</button></div>}
    </>
  );
}

/* ── Someone said no on the phone ── */

function Stopped({ name, onBack }: { name: string; onBack: () => void }) {
  const ref = useRef<HTMLButtonElement>(null);
  useEffect(() => { ref.current?.focus(); }, []);
  return (
    <main class="tws-card is-stopped" aria-labelledby="tws-h">
      <span aria-hidden="true" class="tws-stop-icon"><Icon name="lockShut" size={22} stroke={2} /></span>
      <Heading title={t('This sign-in was stopped')}>
        {t('Someone said no on {name}’s phone, so this browser stays signed out. If that was you by mistake, start again.', { name })}
      </Heading>
      <button ref={ref} type="button" class="tws-btn is-primary" onClick={onBack}>{t('Back to sign in')}</button>
      <span class="tws-under is-center">{t('{name}’s admin can see this in the activity log', { name })}</span>
    </main>
  );
}

/* Date.now(), ticking every half second while `on`. */
function useNow(on: boolean): number {
  const [now, setNow] = useState(Date.now());
  useEffect(() => {
    if (!on) return;
    const id = window.setInterval(() => setNow(Date.now()), 500);
    return () => window.clearInterval(id);
  }, [on]);
  return now;
}

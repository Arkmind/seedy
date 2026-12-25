import { useState } from 'preact/hooks';
import { sendPlayCommand } from '../api/jellyfin';
import type { SessionInfo } from '../api/types';
import { castTarget, GOOGLE_CAST, listCastTargets } from '../lib/cast';
import { castStore, castSupport, connectGoogleCast, loadGoogleCast, playOnGoogleCast, type CastTracks } from '../lib/google-cast';
import { t } from '../lib/i18n';
import { useStore } from '../lib/store';
import { MenuItem, toast } from './overlay';

/* The other Jellyfin apps a "Play on" menu offers, looked up each time it opens (null while looking). */
export function useCastSessions() {
  const [sessions, setSessions] = useState<SessionInfo[] | null>(null);
  const load = () => {
    setSessions(null);
    loadGoogleCast();
    listCastTargets().then(setSessions, () => setSessions([]));
  };
  return { sessions, load };
}

/* Chromecast, Google TV and the like: the browser has its own list of them, so there's one entry here, which becomes the
   device's once it's connected. */
function GoogleCastItem({ onPick }: { onPick: (s: SessionInfo) => void }) {
  const { api } = useStore(castStore);
  const target = useStore(castTarget);
  const support = castSupport();
  // No browser on an iPhone or iPad can cast this way: nothing to suggest.
  if (support === 'browser' && /iPhone|iPad|iPod/.test(navigator.userAgent)) return null;
  if (support !== 'yes' || api === 'blocked') {
    return (
      <span class="menu-item is-muted cast-note">
        {support === 'browser' ? t('To cast to a TV, open Seedy in Chrome or Edge')
          : support === 'insecure' ? t('Casting to a TV needs an https address')
          : t('This browser blocks Google Cast. An ad blocker can do that.')}
      </span>
    );
  }
  const on = target?.Id === GOOGLE_CAST ? target : null;
  return (
    <MenuItem
      label={on ? on.DeviceName : t('Chromecast or Google TV')}
      sub={on ? 'Google Cast' : api === 'ready' ? t('Pick a device on your network') : t('Looking for devices…')}
      pressed={on ? true : undefined}
      disabled={api !== 'ready'}
      onSelect={() => void connectGoogleCast().then((s) => { if (s) onPick(s); })}
    />
  );
}

/* The body of a "Play on" menu: this device, Google Cast, then each other app. [target] ticks the device playing now; leave it
   out for a menu that only hands playback over. */
export function CastTargets({ sessions, target, hereSub, herePressed, onHere, onPick }: {
  sessions: SessionInfo[] | null;
  target?: SessionInfo | null;
  hereSub: string;
  herePressed: boolean;
  onHere: () => void;
  onPick: (s: SessionInfo) => void;
}) {
  return (
    <>
      <span class="menu-label">{t('Play on')}</span>
      <MenuItem label={t('This device')} sub={hereSub} pressed={herePressed} onSelect={onHere} />
      <GoogleCastItem onPick={onPick} />
      {sessions === null && <span class="menu-item is-muted" aria-busy="true">{t('Looking for devices…')}</span>}
      {sessions?.length === 0 && <span class="menu-item is-muted">{t('No other Jellyfin apps are open')}</span>}
      {sessions?.map((s) => (
        <MenuItem
          key={s.Id}
          label={s.DeviceName || s.Client || t('Device')}
          sub={[s.Client, s.UserName].filter(Boolean).join(' · ')}
          pressed={target === undefined ? undefined : target?.Id === s.Id}
          onSelect={() => onPick(s)}
        />
      ))}
    </>
  );
}

/* Hands [ids] to another app, starting [ticks] in, and says how it went. [tracks]: the ones playing here, which a
   Google Cast device keeps. */
export async function sendToDevice(target: SessionInfo, ids: string[], ticks: number, tracks?: CastTracks): Promise<boolean> {
  try {
    if (target.Id === GOOGLE_CAST) await playOnGoogleCast(ids, ticks, tracks);
    else await sendPlayCommand(target.Id, ids, ticks);
  } catch {
    toast(target.DeviceName ? t("Couldn't reach {device}", { device: target.DeviceName }) : t("Couldn't reach that device"), 'error');
    return false;
  }
  const name = target.DeviceName || target.Client;
  toast(name ? t('Playing on {device}', { device: name }) : t('Playing on the other device'));
  return true;
}

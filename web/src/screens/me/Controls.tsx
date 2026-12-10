import { useState } from 'preact/hooks';
import { meStore, playbackPrefs } from '../../lib/app-state';
import { t } from '../../lib/i18n';
import { useStore } from '../../lib/store';
import { Switch } from '../../ui/controls';
import { Icon } from '../../ui/icons';
import { MeLayout } from './MeLayout';
import { deviceStore as playerDeviceStore, seekSteps, setDevice as setPlayerDevice } from '../../player/settings';
import { CUSTOM, deviceStore, saveCustom, setDevice, useCustom } from './prefs';
import { NavKeyGrid, ShortcutGrid } from './shortcuts';
import { KeysTour, MiniPage } from './keys';
import { MeRow, MeSection, SaveLine } from './parts';
import './parts.css';

/* Settings · Controls (MeControls board): keyboard navigation and its tour, the player's keys, remotes and gamepads. */

export function MeControls() {
  const me = useStore(meStore);
  const device = useStore(deviceStore);
  const keyNav = useCustom(CUSTOM.keyNav);
  const hints = useCustom(CUSTOM.cardHints);
  const [tour, setTour] = useState(false);
  // "This device", as the board marks it: a TV remote's Back shouldn't change what Escape does on a laptop.
  const playerDevice = useStore(playerDeviceStore);
  const backCloses = playerDevice.backClosesPlayer;
  /* The player's seek steps: this device's own, else the profile's. */
  const steps = seekSteps(playerDevice, playbackPrefs(me.prefs));
  return (
    <MeLayout page="controls" title={t('Controls')} lede={t('Get around Seedy with the keyboard, a remote or a gamepad. Seek steps live in Playback.')}>
      <section aria-labelledby="nav-h" class="me-section is-gap-16">
        <div class="me-nav-head">
          <span class="me-nav-head-text">
            <h2 id="nav-h" class="me-section-title">{t('Keyboard navigation')}</h2>
            <span class="me-section-help">{t('Move through Seedy without a mouse. Works on every page except the player, where the arrows seek and change the volume.')}</span>
          </span>
          <Switch label={t('Keyboard navigation')} checked={keyNav} onChange={(v) => saveCustom({ [CUSTOM.keyNav]: v })} />
        </div>
        <MiniPage size="wide" ring={{ row: 0, col: 1 }} arrows pill />
        <NavKeyGrid />
        <MeRow name={t('Key hints on cards')} help={t('The card you’re on shows Enter and Space, only while you use the keys')} class="is-tail">
          <Switch label={t('Key hints on cards')} checked={hints} disabled={!keyNav} onChange={(v) => saveCustom({ [CUSTOM.cardHints]: v })} />
        </MeRow>
        <div class="me-learn">
          <span aria-hidden="true" class="me-learn-icon"><Icon name="keyboard" size={21} /></span>
          <span class="me-learn-text">
            <span class="me-learn-title">{t('Learn the keys')}</span>
            <span class="me-learn-help">{t('A one-minute tour with a spot to try each key. It never opens on its own.')}</span>
          </span>
          <button type="button" class="btn btn-primary is-sm" aria-haspopup="dialog" onClick={() => setTour(true)}>
            <Icon name="play" size={16} />
            {t('Show onboarding')}
          </button>
        </div>
      </section>

      <section aria-labelledby="keys-h" class="me-section is-gap-12">
        <h2 id="keys-h" class="me-section-title">{t('In the player')}</h2>
        <span class="me-section-help is-under">{t('Keyboard navigation pauses here: the arrows seek and change the volume.')}</span>
        <ShortcutGrid back={steps.back} forward={steps.forward} />
        <span class="me-foot">{t('Press ? anywhere in Seedy to see every key.')}</span>
      </section>

      <MeSection
        head={<h2 id="remote-h" class="me-section-title me-remote-title">{t('Remote and gamepad')}</h2>}
        id="remote"
      >
        <MeRow name={t('Gamepad')} help={t('Move and select with a connected controller. Uses the TV layout')} device narrow>
          <Switch label={t('Gamepad')} checked={device.gamepad} onChange={(v) => setDevice('gamepad', v)} />
        </MeRow>
        <MeRow name={t('Smooth scrolling')} help={t('Glide between rows instead of jumping')} device narrow>
          <Switch label={t('Smooth scrolling')} checked={device.smoothScrolling} onChange={(v) => setDevice('smoothScrolling', v)} />
        </MeRow>
        <MeRow name={t('Back button closes the player')} help={t('On remotes, Back stops playback instead of only hiding controls')} device narrow>
          <Switch label={t('Back button closes the player')} checked={backCloses} onChange={(v) => setPlayerDevice('backClosesPlayer', v)} />
        </MeRow>
      </MeSection>

      <SaveLine />
      <KeysTour open={tour} onClose={() => setTour(false)} />
    </MeLayout>
  );
}

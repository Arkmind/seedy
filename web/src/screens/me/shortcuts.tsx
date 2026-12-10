import { t } from '../../lib/i18n';
import { keyLabel, keyName } from '../../ui/kbd';
import './parts.css';

/* The key lists of Settings · Controls (MeControls board), also shown by the "?" sheet. */

type Keys = { what: string; keys: string[] }[];

/* Getting around Seedy (lib/keynav.ts). */
const NAV_KEYS: Keys = [
  { what: 'Switch between the bar and the page', keys: ['Tab'] },
  { what: 'Go the other way', keys: ['Shift Tab'] },
  { what: 'Move between buttons and cards', keys: ['←', '↑', '→', '↓'] },
  { what: 'Open a card’s details', keys: ['Enter'] },
  { what: 'Play it, or resume', keys: ['Space', 'Backspace'] },
  { what: 'Add to watchlist', keys: ['W'] },
  { what: 'Search from anywhere', keys: ['Ctrl K', '/'] },
  { what: 'Close a menu, then go back', keys: ['Esc'] }
];

/* The player's own keys. */
const PLAYER_KEYS: Keys = [
  { what: 'Play or pause', keys: ['Space', 'K'] },
  { what: 'Back 10 s, forward 30 s', keys: ['J', 'L'] },
  { what: 'Seek 5 s', keys: ['←', '→'] },
  { what: 'Volume', keys: ['↑', '↓'] },
  { what: 'Mute', keys: ['M'] },
  { what: 'Full screen', keys: ['F'] },
  { what: 'Subtitles on or off', keys: ['C'] },
  { what: 'Next episode', keys: ['N'] },
  { what: 'Skip intro or credits', keys: ['S'] },
  { what: 'Close the player', keys: ['Esc'] }
];

function KeyGrid({ keys, label }: { keys: Keys; label: (what: string) => string }) {
  return (
    <div class="me-keys">
      {keys.map((s) => (
        <div key={s.what} class="me-key-row">
          <span class="me-key-what">{label(s.what)}</span>
          <span class="me-key-caps">
            {s.keys.map((k) => <kbd key={k} class="me-kbd" aria-label={keyLabel(k)}>{keyName(k)}</kbd>)}
          </span>
        </div>
      ))}
    </div>
  );
}

export function NavKeyGrid() {
  return <KeyGrid keys={NAV_KEYS} label={(what) => t(what)} />;
}

/* "Back 10 s, forward 30 s" follows the person's seek steps (Settings · Playback). */
export function ShortcutGrid({ back = 10, forward = 30 }: { back?: number; forward?: number }) {
  return <KeyGrid keys={PLAYER_KEYS} label={(what) => (what === 'Back 10 s, forward 30 s' ? t('Back {back} s, forward {forward} s', { back, forward }) : t(what))} />;
}

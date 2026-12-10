import { t } from '../lib/i18n';

/* Key caps (styles in ui/cards.css): Settings › Controls, the keyboard tour, the "?" sheet and the hints a card in
   keyboard focus shows. */

const ARROW_NAMES: Record<string, string> = { '←': 'Left arrow', '→': 'Right arrow', '↑': 'Up arrow', '↓': 'Down arrow' };

/* The words on keys, in the person's language (French keyboards say Espace, Entrée, Échap, Maj). */
export function keyName(k: string): string {
  if (k === 'Space' || k === 'Enter' || k === 'Backspace' || k === 'Esc' || k === 'Shift') return t(k);
  if (k === 'Shift Tab') return t('Shift') + ' Tab';
  return k;
}

export const keyLabel = (k: string) => (ARROW_NAMES[k] ? t(ARROW_NAMES[k]) : k === 'Esc' ? t('Escape') : undefined);

/* sm: inside a sentence or a button (22 px), md: in a list (30 px), lg: the tour's big keys (44 px). `on` lights it in
   the accent: the key to press, or the one just pressed. */
export function Kbd({ k, size = 'md', on }: { k: string; size?: 'sm' | 'md' | 'lg'; on?: boolean }) {
  return <kbd class={'kt-kbd is-' + size + (on ? ' is-on' : '')} aria-label={keyLabel(k)}>{keyName(k)}</kbd>;
}

/* What Enter and Space do on the card in keyboard focus (Settings › Controls › Key hints on cards). */
export function CardKeys({ play, shown }: { play: boolean; shown?: boolean }) {
  return (
    <span class={'card-keys' + (shown ? ' is-shown' : '')} aria-hidden="true">
      <span><Kbd k="Enter" size="sm" />{t('Details')}</span>
      {play && <span><Kbd k="Space" size="sm" />{t('Play')}</span>}
    </span>
  );
}

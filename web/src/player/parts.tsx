import type { ComponentChildren } from 'preact';
import { useEffect, useRef, useState } from 'preact/hooks';
import { isClamped } from '../lib/format';
import { t } from '../lib/i18n';
import { Icon } from '../ui/icons';

/* The players' round chrome buttons: Back at the top left, and the icon buttons along the controls. */

export function BackButton({ onClick, label }: { onClick: () => void; label?: string }) {
  return (
    <button type="button" class="btn player-btn is-soft" aria-label={label ?? t('Back')} onClick={onClick}>
      <Icon name="arrowLeft" size={22} />
    </button>
  );
}

export function PBtn({ label, icon, onClick, expanded, pressed, children, hidden, disabled, class: cls }: {
  label: string; icon?: Parameters<typeof Icon>[0]['name']; onClick: () => void; expanded?: boolean; pressed?: boolean; children?: ComponentChildren;
  hidden?: boolean; disabled?: boolean; class?: string;
}) {
  if (hidden) return null;
  return (
    <button
      type="button"
      class={'btn player-btn' + (cls ? ' ' + cls : '')}
      aria-label={label}
      aria-pressed={pressed === undefined ? undefined : pressed ? 'true' : 'false'}
      aria-expanded={expanded === undefined ? undefined : expanded ? 'true' : 'false'}
      onClick={onClick}
      disabled={disabled}
    >
      {icon && <Icon name={icon} size={22} />}
      {children}
    </button>
  );
}

/* The name over the controls: overline, then the title on two lines at most. Some episode names run to a paragraph, so
   whatever doesn't fit ends in "…", and the show's name gives way before "S1 E3" does. Hovering a cut name (tapping it
   on a touch screen) shows all of it in a card above; the controls stay up while it's open. */

export const NAME_TIP = 'pl-name-tip';

export function PlayerTitle({ lead, tail, name, visible }: { lead?: string; tail?: string; name: string; visible: boolean }) {
  const ref = useRef<HTMLDivElement>(null);
  const pointer = useRef('mouse');
  const timer = useRef(0);
  /* What the card repeats: only the lines that were cut. */
  const [tip, setTip] = useState<{ over: boolean; name: boolean } | null>(null);
  const find = (sel: string) => ref.current?.querySelector<HTMLElement>(sel);
  const hide = () => { window.clearTimeout(timer.current); setTip(null); };
  const show = (delay: number) => {
    window.clearTimeout(timer.current);
    const lead = find('.pl-overline-lead');
    const h1 = find('.pl-h1');
    const cut = { over: !!lead && lead.scrollWidth > lead.clientWidth + 1, name: !!h1 && isClamped(h1) };
    if (!cut.over && !cut.name) return;
    if (delay) timer.current = window.setTimeout(() => setTip(cut), delay);
    else setTip(cut);
  };
  useEffect(() => { if (!visible) hide(); }, [visible]);
  useEffect(() => () => window.clearTimeout(timer.current), []);
  useEffect(() => {
    if (!tip) return;
    /* Bubbling, so the player's own tap handler still sees the card and doesn't also pause. */
    const away = (e: PointerEvent) => { if (!ref.current?.contains(e.target as Node)) hide(); };
    document.addEventListener('pointerdown', away);
    return () => document.removeEventListener('pointerdown', away);
  }, [tip]);
  const over = [lead, tail].filter(Boolean).join(' · ');
  return (
    <div
      ref={ref}
      class="pl-name"
      onPointerDown={(e) => { pointer.current = e.pointerType; }}
      onPointerEnter={(e) => { if (e.pointerType === 'mouse') show(300); }}
      onPointerLeave={(e) => { if (e.pointerType === 'mouse') hide(); }}
      onClick={() => { if (pointer.current !== 'mouse') { if (tip) hide(); else show(0); } }}
    >
      {over && (
        <span class="overline pl-overline">
          {lead && <span class="pl-overline-lead">{lead}</span>}
          {tail && <span class="pl-overline-tail">{lead ? ' · ' + tail : tail}</span>}
        </span>
      )}
      <h1 class="pl-h1">{name}</h1>
      {tip && (
        <div class={NAME_TIP} aria-hidden="true">
          {tip.over && <span class="overline">{over}</span>}
          {tip.name && <span class="pl-name-tip-title">{name}</span>}
        </div>
      )}
    </div>
  );
}

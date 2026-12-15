import type { ComponentChildren } from 'preact';
import { useEffect, useRef } from 'preact/hooks';
import { Icon } from './icons';
import { t } from '../lib/i18n';
import './two-step.css';

/* Pieces the two-step boards share: the six code boxes (sign-in, turning it on) and the accent tick box. */

/* Six digit boxes, 3 + 3. Typing moves on, Backspace moves back, a pasted code fills them all; `onComplete` fires once
   the sixth digit is in. `size`: lg on the sign-in card, md in the setup dialog, sm in the compact cards. */
export function CodeInput({ value, onChange, onComplete, invalid, disabled, size = 'lg', autoFocus, label }: {
  value: string;
  onChange: (v: string) => void;
  onComplete?: (v: string) => void;
  invalid?: boolean;
  disabled?: boolean;
  size?: 'lg' | 'md' | 'sm';
  autoFocus?: boolean;
  label?: string;
}) {
  const refs = useRef<(HTMLInputElement | null)[]>([]);
  const digits = value.replace(/\D/g, '').slice(0, 6);
  /* What's typed right now: focus moves before the parent re-renders, and a box's focus handler checks it. */
  const latest = useRef(digits);
  latest.current = digits;
  /* Focus follows the next empty box. */
  const focusAt = (i: number) => refs.current[Math.max(0, Math.min(5, i))]?.focus();
  useEffect(() => { if (autoFocus && !disabled) focusAt(digits.length); }, [autoFocus, disabled]);

  const set = (next: string) => {
    const clean = next.replace(/\D/g, '').slice(0, 6);
    latest.current = clean;
    onChange(clean);
    if (clean.length === 6) onComplete?.(clean);
  };
  const input = (i: number, e: Event) => {
    const el = e.currentTarget as HTMLInputElement;
    const typed = el.value.replace(/\D/g, '');
    const now = latest.current;
    if (!typed) { el.value = now[i] ?? ''; return; }
    // A box that had a digit gets the new one (the old one was selected); a paste or autofill fills on from here.
    const fresh = now[i] && typed.length === 2 && typed.startsWith(now[i]) ? typed.slice(1) : typed;
    const next = (now.slice(0, i) + fresh).slice(0, 6);
    el.value = next[i] ?? '';
    set(next);
    focusAt(next.length);
  };
  const key = (i: number, e: KeyboardEvent) => {
    const now = latest.current;
    if (e.key === 'Backspace') {
      e.preventDefault();
      const at = now.length > i ? i : Math.max(0, now.length - 1);
      set(now.slice(0, at) + now.slice(at + 1));
      focusAt(at);
    } else if (e.key === 'ArrowLeft') { e.preventDefault(); focusAt(i - 1); }
    else if (e.key === 'ArrowRight') { e.preventDefault(); focusAt(Math.min(i + 1, now.length)); }
  };
  const paste = (e: ClipboardEvent) => {
    const text = e.clipboardData?.getData('text') ?? '';
    if (!/\d/.test(text)) return;
    e.preventDefault();
    const next = text.replace(/\D/g, '').slice(0, 6);
    set(next);
    focusAt(next.length);
  };

  const box = (i: number) => (
    <span class="tws-digit-wrap" key={i}>
      <input
        ref={(el) => { refs.current[i] = el; }}
        type="text"
        inputMode="numeric"
        pattern="[0-9]*"
        autoComplete={i === 0 ? 'one-time-code' : 'off'}
        class="tws-digit"
        aria-label={t('Digit {n}', { n: i + 1 })}
        aria-invalid={invalid ? 'true' : undefined}
        value={digits[i] ?? ''}
        disabled={disabled}
        onInput={(e) => input(i, e)}
        onKeyDown={(e) => key(i, e)}
        onPaste={paste}
        onFocus={(e) => { if (i > latest.current.length) focusAt(latest.current.length); else (e.currentTarget as HTMLInputElement).select(); }}
      />
      {!digits[i] && <span class="tws-caret" aria-hidden="true" />}
    </span>
  );
  return (
    <div role="group" aria-label={label ?? t('Code')} class={'tws-code is-' + size + (invalid ? ' is-invalid' : '')}>
      {box(0)}{box(1)}{box(2)}
      <span class="tws-code-dash" aria-hidden="true" />
      {box(3)}{box(4)}{box(5)}
    </div>
  );
}

/* The boards' tick box: 20 px, accent when ticked. */
export function TickBox({ checked, onChange, children, class: cls }: { checked: boolean; onChange: (v: boolean) => void; children: ComponentChildren; class?: string }) {
  return (
    <label class={'tws-tick' + (cls ? ' ' + cls : '')}>
      <input type="checkbox" checked={checked} onChange={(e) => onChange((e.currentTarget as HTMLInputElement).checked)} />
      <span aria-hidden="true" class="tws-tick-box"><Icon name="check" size={14} stroke={3} /></span>
      {children}
    </label>
  );
}

/* "0:54". */
export function clock(seconds: number): string {
  const s = Math.max(0, Math.ceil(seconds));
  return `${Math.floor(s / 60)}:${String(s % 60).padStart(2, '0')}`;
}

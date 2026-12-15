import type { ComponentChildren, RefObject } from 'preact';
import { createPortal } from 'preact/compat';
import { useEffect, useLayoutEffect, useRef, useState } from 'preact/hooks';
import { createStore, useStore } from '../lib/store';
import { Icon, type IconName } from './icons';
import { t } from '../lib/i18n';

/* ── Popover anchored to a button ── */

export function Popover({
  anchor, open, onClose, children, align = 'end', placement = 'below', width, stay
}: {
  anchor: RefObject<HTMLElement>;
  open: boolean;
  onClose: () => void;
  children: ComponentChildren;
  align?: 'start' | 'end';
  placement?: 'below' | 'above';
  width?: number;
  /* Stays under its button and scrolls when taller than the room below (a Filters panel), rather than moving up. */
  stay?: boolean;
}) {
  const ref = useRef<HTMLDivElement>(null);
  const [pos, setPos] = useState<{ top?: number; bottom?: number; left?: number; right?: number; maxHeight?: number; overflowY?: 'auto' }>({});

  useLayoutEffect(() => {
    if (!open || !anchor.current) return;
    const place = () => {
      const a = anchor.current;
      if (!a) return;
      const r = a.getBoundingClientRect();
      // The window without its scrollbars: what fixed positions count from.
      const vw = document.documentElement.clientWidth;
      const vh = document.documentElement.clientHeight;
      // Its whole height, even while capped below.
      const full = ref.current?.scrollHeight ?? 0;
      const h = Math.min(full, vh - 16);
      const next: typeof pos = {};
      // Under its button, moved up as far as it takes for its bottom to stay in the window.
      const below = vh - r.bottom - 16;
      if (stay && placement === 'below' && below >= 320) {
        next.top = r.bottom + 8;
        if (full > below) Object.assign(next, { maxHeight: below, overflowY: 'auto' });
      } else {
        if (placement === 'below') next.top = Math.max(8, Math.min(r.bottom + 8, vh - 8 - h));
        else next.bottom = vh - r.top + 8;
        // Taller than the window: it scrolls.
        if (full > vh - 16) Object.assign(next, { maxHeight: vh - 16, overflowY: 'auto' });
      }
      // Kept inside the window on both sides.
      const w = ref.current?.offsetWidth ?? 0;
      if (align === 'end') next.right = Math.max(8, Math.min(vw - r.right, vw - 8 - w));
      else next.left = Math.max(8, Math.min(r.left, vw - 8 - w));
      setPos(next);
    };
    place();
    // Its height is only known once it's drawn, and changes with what it shows.
    const resized = typeof ResizeObserver === 'function' && ref.current ? new ResizeObserver(place) : null;
    if (ref.current) resized?.observe(ref.current);
    window.addEventListener('resize', place);
    window.addEventListener('scroll', place, true);
    return () => {
      resized?.disconnect();
      window.removeEventListener('resize', place);
      window.removeEventListener('scroll', place, true);
    };
  }, [open, anchor, align, placement, stay]);

  useEffect(() => {
    if (!open) return;
    const onDown = (e: PointerEvent) => {
      const t = e.target as Node;
      if (ref.current?.contains(t) || anchor.current?.contains(t)) return;
      onClose();
    };
    const onKey = (e: KeyboardEvent) => {
      if (e.key === 'Escape') {
        e.stopPropagation();
        onClose();
        anchor.current?.focus();
      }
      if (e.key === 'ArrowDown' || e.key === 'ArrowUp') {
        // Within the menu that has focus (a side menu has its own).
        const scope = (document.activeElement as HTMLElement | null)?.closest('[role="menu"]') ?? ref.current;
        const items = Array.from(scope?.querySelectorAll<HTMLElement>('.menu-item:not([disabled])') ?? []);
        if (!items.length) return;
        e.preventDefault();
        const i = items.indexOf(document.activeElement as HTMLElement);
        // A menu opened from the bar (the account menu): ↑ from its top closes it, as ↓ opened it.
        if (e.key === 'ArrowUp' && i <= 0 && anchor.current?.closest('.site-header, .admin-header')) {
          onClose();
          anchor.current.focus();
          return;
        }
        const n = e.key === 'ArrowDown' ? (i + 1) % items.length : (i - 1 + items.length) % items.length;
        items[n].focus();
      }
    };
    document.addEventListener('pointerdown', onDown, true);
    document.addEventListener('keydown', onKey, true);
    requestAnimationFrame(() => {
      const first = ref.current?.querySelector<HTMLElement>('[aria-pressed="true"].menu-item, .menu-item:not([disabled]), input, button');
      first?.focus({ preventScroll: true });
    });
    return () => {
      document.removeEventListener('pointerdown', onDown, true);
      document.removeEventListener('keydown', onKey, true);
    };
  }, [open, onClose, anchor]);

  if (!open) return null;
  return createPortal(
    <div ref={ref} class="popover" style={{ ...pos, width: width ? width + 'px' : undefined }}>
      {children}
    </div>,
    document.body
  );
}

export function MenuItem({ icon, label, sub, onSelect, pressed, danger, href, disabled, trailing }: {
  icon?: IconName; label: ComponentChildren; sub?: ComponentChildren; onSelect?: () => void; pressed?: boolean; danger?: boolean;
  href?: string; disabled?: boolean; trailing?: ComponentChildren;
}) {
  const body = (
    <>
      <span class="lead">
        {icon && <Icon name={icon} size={18} />}
        {sub ? <span class="two"><span>{label}</span><span class="sub">{sub}</span></span> : <span>{label}</span>}
      </span>
      {trailing}
      {pressed && <Icon name="check" size={20} stroke={2.6} class="tick" />}
    </>
  );
  const cls = 'menu-item' + (danger ? ' is-danger' : '');
  if (href) return <a class={cls} href={href} target="_blank" rel="noreferrer">{body}</a>;
  return (
    <button type="button" class={cls} aria-pressed={pressed === undefined ? undefined : pressed ? 'true' : 'false'} disabled={disabled} onClick={onSelect}>
      {body}
    </button>
  );
}

/* A button that owns a menu. */
export function MenuButton({ button, children, align, width, placement }: {
  button: (props: { ref: RefObject<HTMLButtonElement>; open: boolean; toggle: () => void }) => ComponentChildren;
  children: (close: () => void) => ComponentChildren;
  align?: 'start' | 'end';
  width?: number;
  placement?: 'below' | 'above';
}) {
  const ref = useRef<HTMLButtonElement>(null);
  const [open, setOpen] = useState(false);
  const close = () => setOpen(false);
  return (
    <>
      {button({ ref, open, toggle: () => setOpen((o) => !o) })}
      <Popover anchor={ref as RefObject<HTMLElement>} open={open} onClose={close} align={align} width={width} placement={placement}>
        <div class="menu" role="menu">{children(close)}</div>
      </Popover>
    </>
  );
}

/* ── Modal sheet ── */

export function Sheet({ open, onClose, children, wide, label, labelledBy, class: cls, scrimClass, style }: {
  open: boolean; onClose: () => void; children: ComponentChildren; wide?: boolean; label?: string;
  style?: Record<string, string>;
  /* A heading inside the dialog to name it by, instead of `label`. */
  labelledBy?: string;
  /* Replaces the sheet's own look (the request dialog has its own). */
  class?: string;
  scrimClass?: string;
}) {
  const ref = useRef<HTMLDivElement>(null);
  // Callers pass inline closures; keep the latest without re-running the open/close effect (which moves focus).
  const closeRef = useRef(onClose);
  closeRef.current = onClose;
  useEffect(() => {
    if (!open) return;
    const prev = document.activeElement as HTMLElement | null;
    const onKey = (e: KeyboardEvent) => {
      if (e.key === 'Escape') { e.stopPropagation(); closeRef.current(); return; }
      if (e.key !== 'Tab' || !ref.current) return;
      // Keep Tab inside the dialog.
      const items = Array.from(ref.current.querySelectorAll<HTMLElement>('a[href], button:not([disabled]), input:not([disabled]), select:not([disabled]), textarea:not([disabled]), [tabindex]:not([tabindex="-1"])'))
        .filter((el) => el.offsetParent !== null);
      if (!items.length) return;
      const first = items[0];
      const last = items[items.length - 1];
      if (e.shiftKey && document.activeElement === first) { e.preventDefault(); last.focus(); }
      else if (!e.shiftKey && document.activeElement === last) { e.preventDefault(); first.focus(); }
    };
    document.addEventListener('keydown', onKey, true);
    // First focus: a field, else the primary action, else any control (in that order of preference).
    requestAnimationFrame(() => {
      for (const sel of ['[data-autofocus]', 'input:not([type=hidden]), textarea, select', 'button.btn-primary', 'button']) {
        const el = ref.current?.querySelector<HTMLElement>(sel);
        if (el) { el.focus(); break; }
      }
    });
    return () => {
      document.removeEventListener('keydown', onKey, true);
      prev?.focus?.();
    };
  }, [open]);
  if (!open) return null;
  return createPortal(
    <div class={'scrim' + (scrimClass ? ' ' + scrimClass : '')} onPointerDown={(e) => { if (e.target === e.currentTarget) closeRef.current(); }}>
      <div ref={ref} class={cls ?? 'sheet' + (wide ? ' is-wide' : '')} role="dialog" aria-modal="true" aria-label={labelledBy ? undefined : label} aria-labelledby={labelledBy} style={style}>
        {children}
      </div>
    </div>,
    document.body
  );
}

/* `cancel: false` makes it a notice with a single button. */
interface ConfirmOpts { title: string; text: string; action: string; danger?: boolean; cancel?: false }
interface ConfirmState extends ConfirmOpts { resolve: (ok: boolean) => void }
const confirmStore = createStore<ConfirmState | null>(null);

export function confirm(opts: ConfirmOpts): Promise<boolean> {
  /* Only one question at a time: a newer one answers the older with "no", so whoever awaited it isn't left hanging. */
  confirmStore.get()?.resolve(false);
  return new Promise((resolve) => confirmStore.set({ ...opts, resolve }));
}

export function ConfirmHost() {
  const c = useStore(confirmStore);
  const done = (ok: boolean) => { c?.resolve(ok); confirmStore.set(null); };
  return (
    <Sheet open={!!c} onClose={() => done(false)} label={c?.title ?? ''}>
      {c && (
        <>
          <div class="sheet-head"><h2 class="sheet-title">{c.title}</h2></div>
          <p class="sheet-text">{c.text}</p>
          <div class="sheet-actions">
            {c.cancel !== false && <button type="button" class="btn btn-ghost is-light" onClick={() => done(false)}>{t('Cancel')}</button>}
            <button type="button" class={'btn ' + (c.danger ? 'btn-danger' : 'btn-primary is-sm')} onClick={() => done(true)}>{c.action}</button>
          </div>
        </>
      )}
    </Sheet>
  );
}

/* ── Toasts ── */

/* `action`: a button on the toast (Undo), which dismisses it; `icon` replaces the tone's tick (a filled bookmark). */
/* `sub`: a second line under the text, with the icon in a tinted square ("Two-step is on" / "This browser stays signed in."). */
interface ToastOpts { icon?: IconName; filled?: boolean; action?: { label: string; run: () => void }; sub?: string }
interface ToastItem extends ToastOpts { id: number; text: string; tone?: 'ok' | 'error' | 'pending' }
const toastStore = createStore<ToastItem[]>([]);
let toastId = 0;

const dropToast = (id: number) => toastStore.set((list) => list.filter((t) => t.id !== id));

export function toast(text: string, tone: ToastItem['tone'] = 'ok', ms = 3600, opts: ToastOpts = {}) {
  const id = ++toastId;
  toastStore.set((list) => [...list.slice(-2), { id, text, tone, ...opts }]);
  window.setTimeout(() => dropToast(id), ms);
}

/* "Couldn’t save. <the server's message>", as an error toast. */
export const toastError = (lead: string, e: unknown, fallback = '') => toast(`${lead} ${(e as Error)?.message || fallback}`.trim(), 'error');

export function ToastHost() {
  const list = useStore(toastStore);
  return (
    <div class="toasts" role="status" aria-live="polite">
      {list.map((item) => (
        item.sub ? (
          <div key={item.id} class="toast is-rich">
            <span class={'toast-badge' + (item.tone === 'error' ? ' is-error' : '')}><Icon name={item.icon ?? 'check'} size={18} stroke={2} /></span>
            <span class="toast-lines"><span class="toast-title">{item.text}</span><span class="toast-sub">{item.sub}</span></span>
          </div>
        ) : (
        <div key={item.id} class={'toast' + (item.action ? ' has-action' : '')}>
          {item.icon ? <span class="toast-icon"><Icon name={item.icon} size={16} stroke={2.1} filled={item.filled} /></span>
            : item.tone === 'error' ? <span class="dot is-danger" /> : item.tone === 'pending' ? <span class="dot is-pending" /> : <Icon name="check" size={16} stroke={2.6} color="var(--seedy-ok)" />}
          {item.text}
          {item.action && (
            <button type="button" class="toast-action" onClick={() => { dropToast(item.id); item.action!.run(); }}>{item.action.label}</button>
          )}
        </div>
        )
      ))}
    </div>
  );
}

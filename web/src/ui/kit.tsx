// Shared UI parts: icons, buttons, menus, sheets, dialogs, toasts, steppers, swatches.
import type { ComponentChildren, JSX, RefObject } from 'preact';
import { createPortal } from 'preact/compat';
import { useEffect, useLayoutEffect, useRef, useState } from 'preact/hooks';

export function Icon({ path, size = 24, class: cls, style }: { path: string; size?: number; class?: string; style?: JSX.CSSProperties }) {
  return (
    <svg class={'icon ' + (cls ?? '')} width={size} height={size} viewBox="0 0 24 24" aria-hidden="true" style={style}>
      <path d={path} fill="currentColor" />
    </svg>
  );
}

export function IconButton(p: { path: string; label: string; onClick: (e: MouseEvent) => void; disabled?: boolean; tone?: 'accent' | 'danger'; title?: string; size?: number; id?: string; pressed?: boolean }) {
  return (
    <button type="button" id={p.id} class={'icon-btn' + (p.tone ? ' tone-' + p.tone : '')} aria-label={p.label} title={p.title ?? p.label}
      disabled={p.disabled} onClick={p.onClick} aria-pressed={p.pressed}>
      <Icon path={p.path} size={p.size ?? 24} />
    </button>
  );
}

// ---- toasts (snackbar) ----

export interface ToastAction { label: string; run: () => void }
export interface ToastMsg { id: number; text: string; action?: ToastAction; action2?: ToastAction; ms?: number }
let toastListener: ((t: ToastMsg | null) => void) | null = null;
let toastSeq = 0;
/** Takes the message away when what it is about, or what it covers, has moved on. */
export const clearToast = () => toastListener?.(null);
export function toast(text: string, action?: ToastAction, ms = 4000, action2?: ToastAction) { toastListener?.({ id: ++toastSeq, text, action, action2, ms: action2 ? Math.max(ms, 7000) : ms }); }

export function ToastHost({ bottom = 16 }: { bottom?: number }) {
  const [t, setT] = useState<ToastMsg | null>(null);
  useEffect(() => { toastListener = setT; return () => { if (toastListener === setT) toastListener = null; }; }, []);
  useEffect(() => {
    if (!t) return;
    const h = setTimeout(() => setT(null), t.ms ?? 4000);
    return () => clearTimeout(h);
  }, [t]);
  if (!t) return null;
  return (
    <div class="toast-wrap" style={{ bottom: `calc(${bottom}px + env(safe-area-inset-bottom))` }} role="status" aria-live="polite">
      <div class="toast" key={t.id}>
        <span class="t-body-medium">{t.text}</span>
        {t.action && <button type="button" class="toast-action t-label-large" onClick={() => { t.action!.run(); setT(null); }}>{t.action.label}</button>}
        {t.action2 && <button type="button" class="toast-action t-label-large" onClick={() => { t.action2!.run(); setT(null); }}>{t.action2.label}</button>}
      </div>
    </div>
  );
}

// ---- overlay plumbing ----

const overlayRoot = () => document.getElementById('overlays') ?? document.body;
let openLayers = 0;
/** True while any sheet, dialog or menu is open (editor shortcuts stand down). */
export const overlayOpen = () => openLayers > 0;

export function useLayer(onClose: () => void) {
  const close = useRef(onClose);
  close.current = onClose;
  useEffect(() => {
    openLayers++;
    const prev = document.activeElement as HTMLElement | null;
    const onKey = (e: KeyboardEvent) => { if (e.key === 'Escape') { e.stopPropagation(); close.current(); } };
    window.addEventListener('keydown', onKey, true);
    return () => { openLayers--; window.removeEventListener('keydown', onKey, true); prev?.focus?.(); };
  }, []);
}

export function useFocusFirst(ref: RefObject<HTMLElement>) {
  useEffect(() => {
    const el = ref.current;
    if (!el) return;
    const target = el.querySelector<HTMLElement>('[data-autofocus]') ?? el.querySelector<HTMLElement>('input, textarea, button:not([disabled])');
    target?.focus({ preventScroll: true });
  }, []);
}

/** Bottom sheet on phones, centred card on wider screens. */
export function Sheet(p: { title: string; onClose: () => void; children: ComponentChildren; wide?: boolean; footer?: ComponentChildren; label?: string }) {
  useLayer(p.onClose);
  const ref = useRef<HTMLDivElement>(null);
  useFocusFirst(ref);
  return createPortal(
    <div class="scrim" onPointerDown={(e) => { if (e.target === e.currentTarget) p.onClose(); }}>
      <div ref={ref} class={'sheet' + (p.wide ? ' sheet-wide' : '')} role="dialog" aria-modal="true" aria-label={p.label ?? p.title}>
        <div class="sheet-grip" aria-hidden="true" />
        <div class="sheet-head">
          <h2 class="t-title-large">{p.title}</h2>
          <IconButton path={ICON.close} label="Close" onClick={p.onClose} />
        </div>
        <div class="sheet-body">{p.children}</div>
        {p.footer && <div class="sheet-foot">{p.footer}</div>}
      </div>
    </div>,
    overlayRoot(),
  );
}

export function Dialog(p: { title: string; onClose: () => void; children?: ComponentChildren; actions: ComponentChildren }) {
  useLayer(p.onClose);
  const ref = useRef<HTMLDivElement>(null);
  useFocusFirst(ref);
  return createPortal(
    <div class="scrim scrim-center" onPointerDown={(e) => { if (e.target === e.currentTarget) p.onClose(); }}>
      <div ref={ref} class="dialog" role="dialog" aria-modal="true" aria-label={p.title}>
        <h2 class="t-headline-small dialog-title">{p.title}</h2>
        {p.children && <div class="dialog-body">{p.children}</div>}
        <div class="dialog-actions">{p.actions}</div>
      </div>
    </div>,
    overlayRoot(),
  );
}

export function TextButton(p: { children: ComponentChildren; onClick: () => void; disabled?: boolean; tone?: 'danger'; type?: 'submit' | 'button'; id?: string }) {
  return <button type={p.type ?? 'button'} id={p.id} class={'text-btn t-label-large' + (p.tone ? ' tone-' + p.tone : '')} disabled={p.disabled} onClick={p.onClick}>{p.children}</button>;
}

export function FilledButton(p: { children: ComponentChildren; onClick: () => void; disabled?: boolean; icon?: string; tone?: 'soft' | 'danger'; class?: string; id?: string }) {
  return (
    <button type="button" id={p.id} class={'filled-btn t-label-large' + (p.tone ? ' tone-' + p.tone : '') + (p.class ? ' ' + p.class : '')} disabled={p.disabled} onClick={p.onClick}>
      {p.icon && <Icon path={p.icon} size={20} />}<span>{p.children}</span>
    </button>
  );
}

// ---- menu ----

export interface MenuItem { label: string; icon?: string; onClick: () => void; danger?: boolean; disabled?: boolean; toggle?: boolean; divider?: boolean; hint?: string }

export function MenuButton(p: { label: string; items: (MenuItem | null | false)[]; icon?: string; id?: string }) {
  const [open, setOpen] = useState(false);
  const btn = useRef<HTMLButtonElement>(null);
  return (
    <>
      <button ref={btn} id={p.id} type="button" class="icon-btn" aria-label={p.label} title={p.label} aria-haspopup="menu" aria-expanded={open}
        onClick={() => setOpen(!open)}>
        <Icon path={p.icon ?? ICON.more} />
      </button>
      {open && <Menu anchor={btn.current!} items={p.items.filter(Boolean) as MenuItem[]} onClose={() => setOpen(false)} />}
    </>
  );
}

export function Menu(p: { anchor: HTMLElement; items: MenuItem[]; onClose: () => void }) {
  useLayer(p.onClose);
  const ref = useRef<HTMLDivElement>(null);
  const [pos, setPos] = useState<{ left: number; top: number } | null>(null);
  useLayoutEffect(() => {
    const a = p.anchor.getBoundingClientRect();
    const m = ref.current!.getBoundingClientRect();
    const vw = window.innerWidth, vh = window.innerHeight;
    let left = Math.min(a.right - m.width, vw - m.width - 8);
    left = Math.max(8, left);
    let top = a.bottom + 4;
    if (top + m.height > vh - 8) top = Math.max(8, a.top - m.height - 4);
    setPos({ left, top });
    ref.current!.querySelector<HTMLElement>('[role=menuitem]:not([disabled]), [role=menuitemcheckbox]')?.focus();
  }, []);
  const onKey = (e: KeyboardEvent) => {
    const items = [...ref.current!.querySelectorAll<HTMLElement>('[role^=menuitem]:not([disabled])')];
    const i = items.indexOf(document.activeElement as HTMLElement);
    if (e.key === 'ArrowDown') { e.preventDefault(); items[(i + 1) % items.length]?.focus(); }
    if (e.key === 'ArrowUp') { e.preventDefault(); items[(i - 1 + items.length) % items.length]?.focus(); }
    if (e.key === 'Tab') p.onClose();
  };
  return createPortal(
    <div class="menu-scrim" onPointerDown={(e) => { if (e.target === e.currentTarget) p.onClose(); }}>
      <div ref={ref} class="menu" role="menu" onKeyDown={onKey} style={pos ? { left: pos.left + 'px', top: pos.top + 'px' } : { visibility: 'hidden' }}>
        {p.items.map((it, i) => it.divider
          ? <div key={i} class="menu-divider" role="separator" />
          : (
            <button key={i} type="button" role={it.toggle === undefined ? 'menuitem' : 'menuitemcheckbox'} aria-checked={it.toggle}
              class={'menu-item t-body-large' + (it.danger ? ' tone-danger' : '')} disabled={it.disabled}
              onClick={() => { p.onClose(); it.onClick(); }}>
              {it.icon ? <Icon path={it.icon} size={22} class="menu-icon" /> : <span class="menu-icon" />}
              <span class="menu-label">{it.label}</span>
              {it.hint && <kbd class="menu-hint t-label-medium">{it.hint}</kbd>}
              {it.toggle !== undefined && <span class={'switch' + (it.toggle ? ' on' : '')} aria-hidden="true"><span /></span>}
            </button>
          ))}
      </div>
    </div>,
    overlayRoot(),
  );
}
export const DIVIDER: MenuItem = { label: '', onClick: () => {}, divider: true };

// ---- small controls ----

export function InlineTitle(p: { value: string; placeholder: string; onChange: (v: string) => void; label: string; readOnly?: boolean }) {
  return (
    <input class="inline-title t-title-medium" value={p.value} placeholder={p.placeholder} aria-label={p.label} maxLength={120} readOnly={p.readOnly}
      enterKeyHint="done" autoCapitalize="sentences" spellcheck={false}
      onInput={(e) => p.onChange((e.target as HTMLInputElement).value)}
      onKeyDown={(e) => { if (e.key === 'Enter' || e.key === 'Escape') (e.target as HTMLInputElement).blur(); }} />
  );
}

export function Stepper(p: { label: string; value: number | undefined; step: number; min: number; max: number; onChange: (v: number | undefined) => void }) {
  return (
    <div class="stepper-wrap">
      <span class="t-label-medium muted">{p.label}</span>
      <div class="stepper">
        <IconButton path={ICON.minus} label={`Less ${p.label}`} disabled={p.value === undefined}
          onClick={() => { const v = p.value; if (v === undefined) return; p.onChange(v - p.step < p.min ? undefined : v - p.step); }} />
        <span class="t-title-medium stepper-value" aria-live="polite">{p.value ?? '–'}</span>
        <IconButton path={ICON.plus} label={`More ${p.label}`} onClick={() => p.onChange(Math.min(p.max, Math.max(p.min, (p.value ?? 0) + p.step)))} />
      </div>
    </div>
  );
}

export const colourName = (hex: string) => ({
  '#F97316': 'orange', '#FACC15': 'yellow', '#2563EB': 'blue', '#DC2626': 'red', '#FFFFFF': 'white', '#7C3AED': 'purple', '#22D3EE': 'cyan', '#0F172A': 'black', '#22C55E': 'green',
} as Record<string, string>)[hex.toUpperCase()] ?? hex;

export function ColourDot(p: { hex: string; selected: boolean; onClick: () => void; size?: number }) {
  const c = p.hex.replace('#', '');
  const r = parseInt(c.slice(0, 2), 16), g = parseInt(c.slice(2, 4), 16), b = parseInt(c.slice(4, 6), 16);
  const light = (0.299 * r + 0.587 * g + 0.114 * b) / 255 > 0.62;
  return (
    <button type="button" class={'colour-dot' + (p.selected ? ' on' : '')} style={{ width: (p.size ?? 48) + 'px', height: (p.size ?? 48) + 'px' }}
      role="radio" aria-checked={p.selected} aria-label={`Colour ${colourName(p.hex)}`} title={colourName(p.hex)} onClick={p.onClick}>
      <span style={{ background: p.hex }}>{p.selected && <Icon path={ICON.check} size={16} style={{ color: light ? '#0F172A' : '#FFFFFF' }} />}</span>
    </button>
  );
}

export function SheetChip(p: { icon?: string; label: string; on: boolean; onClick: () => void; rotateIcon?: boolean }) {
  return (
    <button type="button" class={'sheet-chip t-label-large' + (p.on ? ' on' : '')} aria-pressed={p.on} onClick={p.onClick}>
      {p.on ? <Icon path={ICON.check} size={18} /> : p.icon ? <Icon path={p.icon} size={18} style={p.rotateIcon ? { transform: 'rotate(90deg)' } : undefined} /> : null}
      <span>{p.label}</span>
    </button>
  );
}

export function Segmented<T extends string | boolean>(p: { options: { value: T; label: string; art?: ComponentChildren }[]; value: T; onChange: (v: T) => void; label: string }) {
  return (
    <div class="segmented" role="radiogroup" aria-label={p.label}>
      {p.options.map((o) => (
        <button key={String(o.value)} type="button" role="radio" aria-checked={o.value === p.value} class={'seg t-label-large' + (o.value === p.value ? ' on' : '')}
          onClick={() => p.onChange(o.value)}>
          {o.value === p.value && !o.art && <Icon path={ICON.check} size={18} />}{o.art}<span>{o.label}</span>
        </button>
      ))}
    </div>
  );
}

export function SectionTitle({ children, class: cls }: { children: ComponentChildren; class?: string }) {
  return <h2 class={'t-title-medium section-title ' + (cls ?? '')}>{children}</h2>;
}

export function useMedia(query: string) {
  const [m, setM] = useState(() => matchMedia(query).matches);
  useEffect(() => {
    const mq = matchMedia(query);
    const f = () => setM(mq.matches);
    mq.addEventListener('change', f);
    return () => mq.removeEventListener('change', f);
  }, [query]);
  return m;
}

export function useViewport() {
  const [v, setV] = useState({ w: window.innerWidth, h: window.innerHeight });
  useEffect(() => {
    const f = () => setV({ w: window.innerWidth, h: window.innerHeight });
    window.addEventListener('resize', f);
    window.visualViewport?.addEventListener('resize', f);
    return () => { window.removeEventListener('resize', f); window.visualViewport?.removeEventListener('resize', f); };
  }, []);
  return v;
}

export const isApple = typeof navigator !== 'undefined' && /Mac|iPhone|iPad|iPod/.test(navigator.platform || navigator.userAgent);
export const MOD = isApple ? '⌘' : 'Ctrl';

import {
  mdiAccountCircleOutline, mdiAccountGroup, mdiAccountPlusOutline, mdiAccountRemoveOutline, mdiAlertCircleOutline, mdiArrowLeft, mdiArrowRight, mdiAutoFix, mdiBookOpenVariant,
  mdiCalendar, mdiCameraOutline, mdiCellphone, mdiCellphoneLink, mdiCheck, mdiChevronDown, mdiChevronRight, mdiChevronUp, mdiClose, mdiCloudCheckOutline, mdiCloudOffOutline,
  mdiCloudSyncOutline, mdiContentCopy, mdiCrownOutline, mdiDeleteOutline, mdiDeleteSweepOutline, mdiDialpad, mdiDotsVertical, mdiDragVertical, mdiDraw, mdiExportVariant,
  mdiEyeOutline, mdiFileDocumentOutline, mdiHeartOutline, mdiHelpCircleOutline, mdiMagnify, mdiPlay, mdiFitToScreenOutline, mdiFlipHorizontal, mdiFlipToBack, mdiFlipToFront, mdiFlipVertical, mdiFolderOpenOutline, mdiFormatTitle,
  mdiFullscreen, mdiImageOutline, mdiInformationOutline, mdiKeyboardOutline, mdiLayers, mdiLink, mdiLinkOff, mdiLock, mdiLockOpenVariant, mdiLogout, mdiMinus, mdiMonitor,
  mdiNavigationVariant, mdiPalette, mdiPencil, mdiPlaylistPlus, mdiPlus, mdiPound, mdiPrinter, mdiQrcode, mdiQrcodeScan, mdiRedo, mdiRefresh, mdiRotateRight, mdiSchool,
  mdiShareVariant, mdiShieldCheckOutline, mdiSoccer, mdiSwapHorizontal, mdiSwapVertical, mdiTableRow, mdiTextBoxOutline, mdiTimerOutline, mdiTrayArrowDown, mdiTriangleOutline,
  mdiCreationOutline, mdiKeyVariant, mdiSend, mdiStop, mdiUndo, mdiViewColumnOutline, mdiWeatherNight, mdiWeatherSunny,
} from '@mdi/js';

export const ICON = {
  back: mdiArrowLeft, undo: mdiUndo, redo: mdiRedo, more: mdiDotsVertical, move: mdiNavigationVariant, title: mdiFormatTitle, up: mdiChevronUp, down: mdiChevronDown,
  trash: mdiDeleteOutline, clear: mdiDeleteSweepOutline, tidy: mdiAutoFix, image: mdiImageOutline, share: mdiExportVariant, shareAlt: mdiShareVariant, soccer: mdiSoccer,
  sun: mdiWeatherSunny, moon: mdiWeatherNight, fullscreen: mdiFullscreen, swapH: mdiSwapHorizontal, swapV: mdiSwapVertical, notes: mdiTextBoxOutline, playlistAdd: mdiPlaylistPlus,
  close: mdiClose, edit: mdiPencil, rotate: mdiRotateRight, link: mdiLink, unlink: mdiLinkOff, layers: mdiLayers, triangle: mdiTriangleOutline, arrow: mdiArrowRight, tag: mdiPound,
  lock: mdiLock, unlock: mdiLockOpenVariant, front: mdiFlipToFront, backLayer: mdiFlipToBack, palette: mdiPalette, minus: mdiMinus, plus: mdiPlus, copy: mdiContentCopy, check: mdiCheck,
  fit: mdiFitToScreenOutline, calendar: mdiCalendar, school: mdiSchool, group: mdiAccountGroup, drag: mdiDragVertical, draw: mdiDraw, library: mdiBookOpenVariant, print: mdiPrinter,
  qr: mdiQrcode, scan: mdiQrcodeScan, pair: mdiCellphoneLink, synced: mdiCloudCheckOutline, offline: mdiCloudOffOutline, syncing: mdiCloudSyncOutline, keyboard: mdiKeyboardOutline,
  open: mdiFolderOpenOutline, download: mdiTrayArrowDown, removeMember: mdiAccountRemoveOutline, refresh: mdiRefresh, leave: mdiLogout, channels: mdiViewColumnOutline,
  thirds: mdiTableRow, mirrorH: mdiFlipHorizontal, mirrorV: mdiFlipVertical, view: mdiEyeOutline, person: mdiAccountCircleOutline, phone: mdiCellphone, pc: mdiMonitor,
  info: mdiInformationOutline, alert: mdiAlertCircleOutline, shield: mdiShieldCheckOutline, pin: mdiDialpad, camera: mdiCameraOutline, addPerson: mdiAccountPlusOutline,
  admin: mdiCrownOutline, file: mdiFileDocumentOutline, timer: mdiTimerOutline, right: mdiChevronRight, help: mdiHelpCircleOutline, search: mdiMagnify, play: mdiPlay, heart: mdiHeartOutline, sparkle: mdiCreationOutline, send: mdiSend, stop: mdiStop, key: mdiKeyVariant,
};

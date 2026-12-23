// Daylight / Night Studio: CSS variables and type scale generated from docs/design-tokens.json (bundled at build time).
import { TOKENS } from '../model/tokens';

type Chrome = Record<string, string>;
const T = TOKENS as any;

function vars(c: Chrome, night: boolean): Record<string, string> {
  return {
    '--bg': c.background,
    '--surface': c.surface,
    '--surface-low': c.surfaceLow,
    '--surface-high': c.surfaceHigh,
    // Material roles as the Android theme maps them (Theme.kt).
    '--surface-variant': night ? c.surfaceHigh : c.surfaceLow,
    '--hairline': c.hairline,
    '--outline': c.hairlineStrong,
    '--ink': c.ink,
    '--ink-muted': c.inkMuted,
    '--accent': c.accent,
    '--on-accent': night ? '#032536' : '#FFFFFF',
    '--accent-soft': c.accentSoft,
    '--accent-ink': c.accentInk,
    '--secondary': c.ink,
    '--on-secondary': night ? c.background : '#FFFFFF',
    '--danger': c.danger,
    '--danger-soft': c.dangerSoft,
    '--pill': night ? c.surfaceHigh : c.surface,
    '--pill-shadow': night ? 'rgba(0,0,0,0.6)' : 'rgba(15,23,42,0.2)',
    '--float-alpha': String(T.chrome.floatingPill.surfaceAlpha),
    '--thumb-turf': night ? '#14442A' : '#27794C',
  };
}

let styleEl: HTMLStyleElement | null = null;

/** Writes the type scale and radii once; colours switch per theme. */
function ensureStatic() {
  if (styleEl) return;
  styleEl = document.createElement('style');
  const scale = T.typography.scale as Record<string, { size: number; lineHeight: number; weight: number; letterSpacing?: number }>;
  const kebab = (s: string) => s.replace(/[A-Z]/g, (m) => '-' + m.toLowerCase());
  let css = '';
  for (const [name, t] of Object.entries(scale)) {
    css += `.t-${kebab(name)}{font-size:${t.size}px;line-height:${t.lineHeight}px;font-weight:${t.weight};letter-spacing:${t.letterSpacing ?? 0}px}\n`;
  }
  const r = T.chrome.radii;
  css += `:root{--r-cell:${r.cell}px;--r-tray:${r.tray}px;--r-card:${r.card}px;--r-pill:${r.floatingPill}px;--r-chip:${r.chip}px;--r-pick:${r.pickChip}px;` +
    `--touch:${T.chrome.touchTarget}px;--dock-cell-h:${T.chrome.dock.cellHeight}px;--rail-w:${T.chrome.rail.width}px;--rail-cell:${T.chrome.rail.cell}px;` +
    `--overlay-reserve:${T.chrome.dock.overlayReserve}px;--side-lane:${T.chrome.sideLane}px;--screen-pad:${T.chrome.spacing.screenPadding}px}\n`;
  styleEl.textContent = css;
  document.head.appendChild(styleEl);
}

export function applyTheme(night: boolean) {
  ensureStatic();
  const root = document.documentElement;
  const v = vars(night ? T.chrome.night : T.chrome.daylight, night);
  for (const [k, val] of Object.entries(v)) root.style.setProperty(k, val);
  root.dataset.theme = night ? 'night' : 'day';
  root.style.colorScheme = night ? 'dark' : 'light';
  document.querySelectorAll('meta[name="theme-color"]').forEach((m) => { m.setAttribute('content', v['--surface']); m.removeAttribute('media'); });
}

export const DOCK = {
  labelMax: T.chrome.dock.labelMaxSp as number,
  labelMin: T.chrome.dock.labelMinSp as number,
  overlayReserve: T.chrome.dock.overlayReserve as number,
  sideLane: T.chrome.sideLane as number,
};
export const KITS = T.kits as { defaults: Record<string, string>; presets: string[]; markup: string[]; cones: string[]; intensity: Record<string, string> };

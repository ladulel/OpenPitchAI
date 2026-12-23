// App display preferences (this device only; never written into exercises).
import { useEffect, useState } from 'preact/hooks';
import type { ItemSize } from '../model/tokens';
import { ITEM_SIZE_DEFAULT } from '../model/tokens';
import type { PlayerIconStyle } from '../render/art';

export interface Prefs {
  night: boolean;
  iconStyle: PlayerIconStyle;
  itemSize: ItemSize;
  floating: boolean;
  /** The Co-Coach bar under the pitch. */
  coCoachBar: boolean;
  leftHanded: boolean;
  savedTopics: string[];
  savedAgeGroups: string[];
  orientationChosen: string[];
  seenShortcuts: boolean;
  /** Exercises where the coach dismissed the "Turn to fit" chip. */
  turnFitDismissed: string[];
  /** The three welcome cards were shown, skipped or finished (or this browser already had a library). Never shown again. */
  welcomeSeen: boolean;
  /** When this browser first opened the app (ms), 0 until set. The support note waits 3 days after it. */
  firstUseAt: number;
  /** When the "Support Future Stars" note was last shown (ms), 0 = never. At most once every 30 days. */
  supportNoteAt: number;
  /** The coach chose "Don't show again" on the support note. */
  supportNoteOff: boolean;
}

const KEY = 'openpitchai.prefs';
const systemNight = () => typeof matchMedia !== 'undefined' && matchMedia('(prefers-color-scheme: dark)').matches;
const DEFAULTS: Prefs = {
  night: false, iconStyle: 'TACTICAL_PAWN', itemSize: ITEM_SIZE_DEFAULT, floating: false, coCoachBar: true, leftHanded: false,
  savedTopics: [], savedAgeGroups: [], orientationChosen: [], seenShortcuts: false, turnFitDismissed: [], welcomeSeen: false,
  firstUseAt: 0, supportNoteAt: 0, supportNoteOff: false,
};

function load(): Prefs {
  try {
    const raw = localStorage.getItem(KEY);
    if (raw) return { ...DEFAULTS, ...JSON.parse(raw) };
  } catch { /* private mode */ }
  return { ...DEFAULTS, night: systemNight() };
}

let current = load();
const listeners = new Set<(p: Prefs) => void>();

export const prefs = () => current;
export function setPrefs(patch: Partial<Prefs>) {
  current = { ...current, ...patch };
  try { localStorage.setItem(KEY, JSON.stringify(current)); } catch { /* ignore */ }
  listeners.forEach((l) => l(current));
}
export function usePrefs(): Prefs {
  const [p, setP] = useState(current);
  useEffect(() => { listeners.add(setP); return () => { listeners.delete(setP); }; }, []);
  return p;
}

/** Saved custom tags (age groups, topics): app-wide, offered again in every session. */
export const SavedTags = {
  MAX_LENGTH: 24,
  clean: (s: string) => s.trim().replace(/\s+/g, ' ').slice(0, 24),
  add(list: string[], v: string, builtIn: string[]) {
    const c = SavedTags.clean(v);
    if (!c || builtIn.some((b) => b.toLowerCase() === c.toLowerCase()) || list.some((b) => b.toLowerCase() === c.toLowerCase())) return list;
    return [...list, c].slice(-30);
  },
  remove: (list: string[], v: string) => list.filter((x) => x !== v),
};

/** Plain subscription for non-component code (theme switching). */
export function onPrefs(fn: (p: Prefs) => void) { listeners.add(fn); return () => { listeners.delete(fn); }; }

// "Support Future Stars": a link to the charity's own donation page, and one gentle note after a coach exports or shares.
// OpenPitchAI stays free: nothing is gated, there is no payment code and no tracking, and the app sends nothing; the
// link just opens the charity's page in a new tab. The words are shared with Android (docs/help-content.json, `support`).
import { RAW_HELP, type SupportCopy } from '../help/content';
import { prefs, setPrefs } from './prefs';

const FALLBACK: SupportCopy = {
  title: 'Support Future Stars', aboutTitle: 'About OpenPitchAI', aboutLink: 'Support Future Stars',
  about: 'OpenPitchAI is free and open source, made by Future Stars, a youth football charity in Juba, South Sudan.',
  note: 'OpenPitchAI is free, made by Future Stars, a youth football charity in Juba. If it helps your team, consider supporting us.',
  supportButton: 'Support', notNowButton: 'Not now', dontShowAgain: "Don't show again",
  defaultUrl: 'https://futurestarsjuba.org/donate/', firstUseGraceDays: 3, minDaysBetweenNotes: 30,
};
export const SUPPORT: SupportCopy = { ...FALLBACK, ...(RAW_HELP.support ?? {}) };

const DAY = 24 * 3600 * 1000;

/**
 * The donate link: config.js `donateUrl`. Missing means the default; empty (or anything that is not an http(s) address)
 * means "hidden": the Start screen entry, the guide's About item and the note all disappear.
 */
export function donateUrl(cfg: unknown = (globalThis as { OPENPITCHAI_CONFIG?: unknown }).OPENPITCHAI_CONFIG): string {
  const raw = (cfg as { donateUrl?: unknown } | undefined)?.donateUrl;
  const v = raw === undefined || raw === null ? SUPPORT.defaultUrl : String(raw).trim();
  return /^https?:\/\/[^\s]+$/i.test(v) ? v : '';
}

export interface NoteGate {
  now: number;
  firstUseAt: number;
  supportNoteAt: number;
  supportNoteOff: boolean;
  /** The donate link ('' hides everything). */
  url: string;
  /** In a sample (Try it): never. */
  inSample?: boolean;
}

/** True when the note may appear: link set, not switched off, not in a sample, 3 days after first use, 30 days since the last note. */
export function canShowNote(g: NoteGate, copy: Pick<SupportCopy, 'firstUseGraceDays' | 'minDaysBetweenNotes'> = SUPPORT): boolean {
  if (!g.url || g.supportNoteOff || g.inSample) return false;
  if (!g.firstUseAt || g.now - g.firstUseAt < copy.firstUseGraceDays * DAY) return false;
  if (g.supportNoteAt && g.now - g.supportNoteAt < copy.minDaysBetweenNotes * DAY) return false;
  return true;
}

/** Remembers when this browser first opened the app. Called once at start-up. */
export function markFirstUse(now = Date.now()) { if (!prefs().firstUseAt) setPrefs({ firstUseAt: now }); }

type Listener = (open: boolean) => void;
const listeners = new Set<Listener>();
export const onSupportNote = (fn: Listener) => { listeners.add(fn); return () => { listeners.delete(fn); }; };
const inSampleNow = () => typeof location !== 'undefined' && location.hash.startsWith('#/sample/');

/**
 * Call after a coach exported, printed or shared something. Shows the note if the gate allows, and records the time
 * at once, so it comes at most once every 30 days whatever the coach does with it. Returns whether it was shown.
 */
export function offerSupportNote(opts: { now?: number; url?: string; inSample?: boolean } = {}): boolean {
  const now = opts.now ?? Date.now();
  const p = prefs();
  const ok = canShowNote({ now, firstUseAt: p.firstUseAt, supportNoteAt: p.supportNoteAt, supportNoteOff: p.supportNoteOff, url: opts.url ?? donateUrl(), inSample: opts.inSample ?? inSampleNow() });
  if (!ok) return false;
  setPrefs({ supportNoteAt: now });
  // After the toast that confirms the export or share has had its moment.
  setTimeout(() => listeners.forEach((l) => l(true)), 700);
  return true;
}

export const stopSupportNotes = () => setPrefs({ supportNoteOff: true });

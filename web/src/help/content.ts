// The in-app guide's copy. docs/help-content.json is shared with the Android app and read at build time (Vite inlines
// it); Android ignores unknown keys, so the web wording lives next to the shared text as `web` fields and the
// Android-facing text is never touched. Port of Help.kt (models, search, welcome gate).
import raw from '../../../docs/help-content.json';

export interface HelpItem { heading: string; text: string }
export interface HelpTopic {
  id: string; title: string; summary: string;
  /** A key from HelpArt (art.ts). */
  illustration: string;
  /** A key from HelpSamples (samples.ts); null = no Try it button. */
  trySample: string | null;
  keywords: string[];
  items: HelpItem[];
}
export interface WelcomeCard { id: string; title: string; body: string; illustration: string }
export interface HelpContent { version: number; welcome: WelcomeCard[]; topics: HelpTopic[] }

/** The shape of docs/help-content.json, including the optional web overrides. */
interface RawItem { heading: string; text: string; web?: { heading?: string; text: string } }
interface RawTopic {
  id: string; title: string; summary: string; illustration: string; trySample: string | null; keywords?: string[]; items: RawItem[];
  web?: { summary?: string; keywords?: string[]; extraItems?: HelpItem[] };
}
interface RawWelcome { id: string; title: string; body: string; illustration: string; web?: { title?: string; body: string } }
/** The "Support Future Stars" copy, shared with Android (docs/help-content.json, key `support`). */
export interface SupportCopy {
  title: string; aboutTitle: string; about: string; aboutLink: string; note: string;
  supportButton: string; notNowButton: string; dontShowAgain: string;
  defaultUrl: string; firstUseGraceDays: number; minDaysBetweenNotes: number;
}
export interface RawHelp { version: number; welcome: RawWelcome[]; topics: RawTopic[]; support?: SupportCopy }

/** Applies the web wording: per-item `web` text replaces the shared text, topics may add web-only items. */
export function forWeb(src: RawHelp): HelpContent {
  return {
    version: src.version,
    welcome: src.welcome.map((c) => ({ id: c.id, title: c.web?.title ?? c.title, body: c.web?.body ?? c.body, illustration: c.illustration })),
    topics: src.topics.map((t) => ({
      id: t.id,
      title: t.title,
      summary: t.web?.summary ?? t.summary,
      illustration: t.illustration,
      trySample: t.trySample ?? null,
      keywords: [...(t.keywords ?? []), ...(t.web?.keywords ?? [])],
      items: [
        ...t.items.map((i) => ({ heading: i.web?.heading ?? i.heading, text: i.web?.text ?? i.text })),
        ...(t.web?.extraItems ?? []),
      ],
    })),
  };
}

export const HELP: HelpContent = forWeb(raw as unknown as RawHelp);
export const RAW_HELP = raw as unknown as RawHelp;
export const topicById = (id: string | null | undefined, content: HelpContent = HELP) => content.topics.find((t) => t.id === id);

/** Topic ids the UI refers to. help.test.ts checks that every one exists in help-content.json. */
export const HelpIds = {
  GETTING_STARTED: 'getting-started', DRAWING: 'drawing', EDITING: 'editing', PITCH: 'pitch', TIDY: 'tidy',
  SESSIONS: 'sessions', TEAMS: 'teams', COCOACH: 'cocoach', EXPORT: 'export', LOOK: 'look',
  /** In the order the guide lists them. */
  ALL: ['getting-started', 'drawing', 'editing', 'pitch', 'tidy', 'sessions', 'teams', 'cocoach', 'export', 'look'],
  /** Where the editor's "How to use" menu item opens. */
  FROM_EDITOR: 'drawing',
} as const;

/**
 * Topics matching every word of [query] (case-insensitive) in the title, summary, keywords or text. Title matches
 * come first, then the rest in guide order. A blank query lists every topic.
 */
export function searchTopics(topics: HelpTopic[], query: string): HelpTopic[] {
  const words = query.toLowerCase().split(/\s+/).filter((w) => w);
  if (!words.length) return topics;
  const hay = (t: HelpTopic) => [t.title, t.summary, ...t.keywords, ...t.items.flatMap((i) => [i.heading, i.text])].join(' ').toLowerCase();
  const inTitle = (t: HelpTopic) => words.every((w) => t.title.toLowerCase().includes(w));
  return topics.filter((t) => { const h = hay(t); return words.every((w) => h.includes(w)); })
    .map((t, i) => ({ t, i, rank: inTitle(t) ? 0 : 1 }))
    .sort((a, b) => a.rank - b.rank || a.i - b.i)
    .map((x) => x.t);
}

/**
 * Whether the three welcome cards appear. Only a truly fresh browser profile (nothing in the library, never shown)
 * sees them. A profile that already has items, for example one that used the web app before the cards existed, is
 * marked as having seen them without showing anything.
 */
export type WelcomeDecision = 'SHOW' | 'MARK_SEEN_SILENTLY' | 'ALREADY_SEEN';
export const WelcomeGate = {
  decide(seen: boolean, libraryItems: number): WelcomeDecision {
    return seen ? 'ALREADY_SEEN' : libraryItems > 0 ? 'MARK_SEEN_SILENTLY' : 'SHOW';
  },
};

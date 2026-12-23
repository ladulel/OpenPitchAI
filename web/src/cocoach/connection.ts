// The coach's own AI: which provider and model, and where the key is kept.
// The key is never part of the preferences, a drill, an export or sync, and is sent only to the provider it belongs to.
// It lives in this tab's storage and goes when the tab closes, unless the coach asks for it to be remembered here.
import { useEffect, useState } from 'preact/hooks';

export type Provider = 'OPENROUTER' | 'GEMINI' | 'ANTHROPIC' | 'OPENAI';
export const PROVIDERS: Provider[] = ['OPENROUTER', 'GEMINI', 'ANTHROPIC', 'OPENAI'];
export const PROVIDER: Record<Provider, { label: string; short: string; keyHint: string; keyPage: string; defaultModel?: string }> = {
  OPENROUTER: { label: 'OpenRouter', short: 'OpenRouter', keyHint: 'sk-or-…', keyPage: 'https://openrouter.ai/keys' },
  GEMINI: { label: 'Google Gemini', short: 'Gemini', keyHint: 'AIza…', keyPage: 'https://aistudio.google.com/apikey' },
  ANTHROPIC: { label: 'Anthropic Claude', short: 'Claude', keyHint: 'sk-ant-…', keyPage: 'https://platform.claude.com/settings/keys', defaultModel: 'claude-opus-5-6' },
  OPENAI: { label: 'OpenAI', short: 'OpenAI', keyHint: 'sk-…', keyPage: 'https://platform.openai.com/api-keys' },
};
export type Effort = 'low' | 'medium' | 'high';
export const EFFORTS: Effort[] = ['low', 'medium', 'high'];

/** Not secret: kept in local storage so the choice survives the key. */
export interface Connection { provider: Provider; model: string; effort: Effort }

const CONFIG = 'openpitchai.ai';
const keyName = (p: Provider) => `openpitchai.ai.key.${p}`;
type Store = 'sessionStorage' | 'localStorage';
const get = (s: Store, k: string) => { try { return globalThis[s]?.getItem(k) ?? null; } catch { return null; } };
const put = (s: Store, k: string, v: string | null) => { try { if (v === null) globalThis[s]?.removeItem(k); else globalThis[s]?.setItem(k, v); } catch { /* storage is off */ } };

const listeners = new Set<() => void>();
const changed = () => listeners.forEach((l) => l());

export function connection(): Connection | null {
  try {
    const c = JSON.parse(get('localStorage', CONFIG) ?? 'null') as Connection | null;
    return c && PROVIDERS.includes(c.provider) && typeof c.model === 'string' && c.model ? { ...c, effort: EFFORTS.includes(c.effort) ? c.effort : 'medium' } : null;
  } catch { return null; }
}
export const keyFor = (p: Provider): string | null => get('sessionStorage', keyName(p)) ?? get('localStorage', keyName(p));
export const isRemembered = (p: Provider) => get('localStorage', keyName(p)) !== null;

export function connect(c: Connection, key: string, remember: boolean) {
  put('localStorage', CONFIG, JSON.stringify({ provider: c.provider, model: c.model, effort: c.effort }));
  put('sessionStorage', keyName(c.provider), remember ? null : key);
  put('localStorage', keyName(c.provider), remember ? key : null);
  changed();
}
export function removeKey(p: Provider) {
  put('sessionStorage', keyName(p), null); put('localStorage', keyName(p), null);
  changed();
}
/** Back to the offline engine. Saved keys stay until they are removed. */
export function goOffline() { put('localStorage', CONFIG, null); changed(); }

/** "claude-opus-5-6" reads as "Opus 5.6"; other ids lose their vendor prefix. */
export function prettyModel(id: string): string {
  const m = id.slice(id.lastIndexOf('/') + 1), c = m.match(/^claude-(opus|sonnet|haiku|fable|mythos)-(\d+)(?:-(\d{1,2})(?!\d))?/);
  return c ? `${c[1][0].toUpperCase()}${c[1].slice(1)} ${c[2]}${c[3] ? `.${c[3]}` : ''}` : m.slice(0, 28);
}
export const badge = (c: Connection) => `${PROVIDER[c.provider].short} · ${prettyModel(c.model)}`;

/** The connection, and whether its key is still here; re-renders when either changes. */
export function useConnection(): { conn: Connection | null; ready: boolean } {
  const [, tick] = useState(0);
  useEffect(() => { const l = () => tick((n) => n + 1); listeners.add(l); return () => { listeners.delete(l); }; }, []);
  const conn = connection();
  return { conn, ready: !!conn && !!keyFor(conn.provider) };
}

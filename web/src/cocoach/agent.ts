// The coach's own AI (AgentBridge.kt, AgentProviders.kt). Loaded only when one is connected. Requests go straight from
// this browser to the provider with the coach's key; there is no OpenPitchAI server in between.
import type { Exercise, G } from '../model/types';
import { enforceSpacing } from '../model/tidy';
import { badge, PROVIDER, type Connection, type Provider } from './connection';
import { respond, settle, type Outcome } from './engine';
import { liveContext, systemPrompt } from './prompt';
import { applyPatch, decodeReply } from './protocol';

export interface Turn { fromCoach: boolean; text: string }
export interface Request { system: string; live: string; history: Turn[]; prompt: string }
export type Failure = 'AUTH' | 'LIMIT' | 'MODEL' | 'NETWORK' | 'SERVER' | 'TRUNCATED' | 'BAD_REQUEST';
export type Result = { text: string; note?: string } | { refused: string } | { failed: Failure; detail: string };
export interface Model { id: string; label: string }

export const fail = (failed: Failure, detail: string): Result => ({ failed, detail });
const TIMEOUT_MS = 180_000;

// ---- OpenRouter, OpenAI and Gemini over plain HTTPS ----

const BASE = { OPENROUTER: 'https://openrouter.ai/api/v1', OPENAI: 'https://api.openai.com/v1', GEMINI: 'https://generativelanguage.googleapis.com/v1beta' };
type Plain = keyof typeof BASE;
const auth = (p: Plain, key: string): Record<string, string> => (p === 'GEMINI' ? { 'x-goog-api-key': key } : { Authorization: `Bearer ${key}` });

/** One JSON call; the key travels only in a header, never in the address. */
async function call(p: Plain, key: string, path: string, body?: unknown, signal?: AbortSignal): Promise<{ json: any } | { failed: Failure; detail: string }> {
  const stop = new AbortController(), timer = setTimeout(() => stop.abort(), TIMEOUT_MS), onStop = () => stop.abort();
  signal?.addEventListener('abort', onStop);
  try {
    const r = await fetch(BASE[p] + path, {
      method: body ? 'POST' : 'GET', headers: { ...auth(p, key), ...(body ? { 'Content-Type': 'application/json' } : {}) }, body: body ? JSON.stringify(body) : undefined,
      credentials: 'omit', cache: 'no-store', referrerPolicy: 'no-referrer', signal: stop.signal,
    });
    const json = await r.json().catch(() => null);
    if (r.ok) return json ? { json } : { failed: 'SERVER', detail: 'Unreadable response' };
    const err = json?.error, detail = String((typeof err === 'string' ? err : err?.message) ?? `HTTP ${r.status}`).slice(0, 240);
    const failed: Failure = r.status === 401 || r.status === 403 || /api key not valid/i.test(detail) ? 'AUTH' : r.status === 402 || r.status === 429 ? 'LIMIT'
      : r.status === 404 || (r.status === 400 && /model/i.test(detail)) ? 'MODEL' : r.status >= 500 ? 'SERVER' : 'BAD_REQUEST';
    return { failed, detail };
  } catch {
    return { failed: 'NETWORK', detail: signal?.aborted ? 'Stopped' : 'No answer' };
  } finally { clearTimeout(timer); signal?.removeEventListener('abort', onStop); }
}

export function plainBody(p: Plain, model: string, r: Request): unknown {
  const system = `${r.system}\n\n${r.live}`, turns = [...r.history, { fromCoach: true, text: r.prompt }];
  if (p === 'GEMINI') return {
    systemInstruction: { parts: [{ text: system }] },
    contents: turns.map((t) => ({ role: t.fromCoach ? 'user' : 'model', parts: [{ text: t.text }] })),
    generationConfig: { responseMimeType: 'application/json' },
  };
  return { model, messages: [{ role: 'system', content: system }, ...turns.map((t) => ({ role: t.fromCoach ? 'user' : 'assistant', content: t.text }))], response_format: { type: 'json_object' } };
}

export function readPlain(p: Plain, o: any): Result {
  if (p === 'GEMINI') {
    if (o.promptFeedback?.blockReason) return { refused: `Gemini blocked the prompt (${o.promptFeedback.blockReason}).` };
    const c = o.candidates?.[0];
    if (['SAFETY', 'PROHIBITED_CONTENT', 'BLOCKLIST'].includes(c?.finishReason)) return { refused: 'Gemini stopped for safety.' };
    if (c?.finishReason === 'MAX_TOKENS') return fail('TRUNCATED', 'The reply was cut off');
    // Parts marked as thoughts are the model's working, not its answer.
    const text = (Array.isArray(c?.content?.parts) ? c.content.parts : []).filter((x: any) => !x?.thought && typeof x?.text === 'string').map((x: any) => x.text).join('');
    return text.trim() ? { text } : fail('SERVER', 'Empty reply');
  }
  const c = o.choices?.[0], text = c?.message?.content;
  if (c?.message?.refusal) return { refused: String(c.message.refusal).slice(0, 300) };
  if (c?.finish_reason === 'content_filter') return { refused: "The provider's content filter blocked the reply." };
  if (c?.finish_reason === 'length') return fail('TRUNCATED', 'The reply was cut off');
  return typeof text === 'string' && text.trim() ? { text } : fail('SERVER', 'Empty reply');
}

const NOT_CHAT = /embedding|whisper|tts|dall-e|moderation|davinci|babbage|transcribe|image|audio|realtime|search|sora/;
export function readModels(p: Plain, o: any): Model[] {
  const rows: any[] = (p === 'GEMINI' ? o.models : o.data) ?? [];
  return rows.flatMap((m): Model[] => {
    const id = String((p === 'GEMINI' ? m?.name : m?.id) ?? '').replace(/^models\//, '');
    if (!id || (p === 'GEMINI' && !m.supportedGenerationMethods?.includes('generateContent')) || (p === 'OPENAI' && NOT_CHAT.test(id))) return [];
    return [{ id, label: String((p === 'GEMINI' ? m.displayName : m.name) ?? id) }];
  }).sort((a, b) => a.label.localeCompare(b.label));
}

// ---- what the app calls ----

async function complete(c: Connection, key: string, r: Request, signal: AbortSignal): Promise<Result> {
  if (c.provider === 'ANTHROPIC') return (await import('./claude')).complete(c, key, r, signal);
  const model = c.model.replace(/^models\//, '');
  const out = await call(c.provider, key, c.provider === 'GEMINI' ? `/models/${encodeURIComponent(model)}:generateContent` : '/chat/completions', plainBody(c.provider, model, r), signal);
  return 'json' in out ? readPlain(c.provider, out.json) : out;
}

/** Checks the key by listing the models it can use. */
export async function listModels(p: Provider, key: string): Promise<{ models: Model[] } | { error: string }> {
  let out: { models: Model[] } | { failed: Failure; detail: string };
  if (p === 'ANTHROPIC') out = await (await import('./claude')).listModels(key);
  else {
    // OpenRouter's model list is public, so the key is checked on its own.
    const first = p === 'OPENROUTER' ? await call(p, key, '/key') : null;
    const r = first && 'failed' in first ? first : await call(p, key, p === 'GEMINI' ? '/models?pageSize=200' : '/models');
    out = 'json' in r ? { models: readModels(p, r.json) } : r;
  }
  return 'models' in out ? out : { error: friendly(p, out.failed, out.detail) };
}

export function friendly(p: Provider, f: Failure, detail: string): string {
  const { label } = PROVIDER[p], d = detail.replace(/\.$/, '');
  switch (f) {
    case 'AUTH': return `${label} did not accept the key. Check it in “Connect your AI”.`; // providers may echo part of the key: never show their text
    case 'LIMIT': return `${label}: ${d}.`;
    case 'MODEL': return `${d}. Pick another model in “Connect your AI”.`;
    case 'NETWORK': return `Couldn't reach ${label}. Check the connection. The offline engine still works without one.`;
    case 'TRUNCATED': return `${d}. Try asking for something smaller.`;
    case 'SERVER': return `${label} had a problem: ${d}.`;
    case 'BAD_REQUEST': return `${label} could not take the request: ${d}.`;
  }
}

export type Answer = Outcome & { failed?: boolean };

/** Asks the connected AI about the drill on the pitch. Null when the coach stopped it. */
export async function ask(prompt: string, c: Connection, key: string, drill: () => { meta: Exercise; graphic: G }, history: Turn[], signal: AbortSignal): Promise<Answer | null> {
  const sent = drill(), source = badge(c);
  let r: Result;
  try {
    r = await complete(c, key, { system: systemPrompt(), live: liveContext(sent.meta, sent.graphic), history: history.slice(-12), prompt }, signal);
  } catch { r = fail('NETWORK', 'The AI module could not load'); } // offline before its code was fetched
  if (signal.aborted) return null;
  // The coach may have gone on drawing meanwhile: the reply is applied to the drill as it is now.
  const live = drill().graphic;
  if ('refused' in r) return { kind: 'CHAT_ONLY', message: `The AI declined this request. ${r.refused} Nothing on the pitch changed.`.replace('  ', ' '), source, failed: true };
  if ('failed' in r) {
    if (r.failed === 'NETWORK') {
      const drawn = respond(prompt, live);
      if (drawn.kind !== 'CHAT_ONLY') return { ...drawn, note: [`Couldn't reach ${PROVIDER[c.provider].short}, so the offline engine drew this.`, drawn.note].filter(Boolean).join(' ') };
    }
    return { kind: 'CHAT_ONLY', message: friendly(c.provider, r.failed, r.detail), source, failed: true };
  }
  return interpret(r.text, live, source, r.note);
}

/** Turns a provider's text into something to show: the whole checking path, without a network. */
export function interpret(text: string, live: G, source: string, from?: string): Outcome {
  const join = (...notes: (string | undefined | false)[]) => notes.filter(Boolean).join(' ') || undefined;
  const reply = decodeReply(text);
  if (!reply) return { kind: 'CHAT_ONLY', message: text.trim().slice(0, 1500), source, note: join(from, "The reply wasn't in the app's format, so the pitch was left alone.") };
  const dropped = reply.dropped > 0 && `${reply.dropped} item${reply.dropped === 1 ? '' : 's'} the AI sent did not fit the format and were left out.`;
  if (reply.exercise) {
    const { graphic, details } = reply.exercise;
    const [g, rep] = enforceSpacing({ ...graphic, displayUnit: live.displayUnit, homeKit: graphic.homeKit ?? live.homeKit, awayKit: graphic.awayKit ?? live.awayKit, neutralKit: graphic.neutralKit ?? live.neutralKit });
    return { kind: 'EXERCISE', message: reply.message || "Here's a drill.", source, note: join(from, dropped, rep.note), graphic: g, details };
  }
  if (reply.patch) {
    const [g, rep] = settle(live, applyPatch(live, reply.patch));
    return { kind: 'PATCH', message: reply.message || "Here's the change.", source, note: join(from, dropped, rep.note), graphic: g, details: {} };
  }
  return { kind: 'CHAT_ONLY', message: reply.message || 'The AI sent an empty answer. Try asking in another way.', source, note: join(from, dropped) };
}

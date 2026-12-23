// Anthropic Claude through the official SDK, in the browser with the coach's own key (AnthropicProvider.kt).
// JSON by structured outputs, stop_reason checked before the content, server-side fallbacks for refused requests.
import Anthropic from '@anthropic-ai/sdk';
import { prettyModel, type Connection } from './connection';
import { REPLY_SCHEMA } from './prompt';
import { fail, type Failure, type Model, type Request, type Result, type Turn } from './agent';

/** The SDK asks for this flag because a page's key can be read by its visitor. Here the visitor is the key's owner. */
const client = (apiKey: string) => new Anthropic({ apiKey, authToken: null, dangerouslyAllowBrowser: true, maxRetries: 2, timeout: 600_000 });

/** Effort and fallbacks are sent only to models that take them. */
export const takesEffort = (model: string) => /^claude-(opus|sonnet|haiku|fable|mythos)-5/.test(model);
const takesFallbacks = (model: string) => /^claude-(opus-5|fable-5|sonnet-5-[56])/.test(model);

/** Alternating turns that start with the coach and end with the AI. */
export function alternate(history: Turn[]): Turn[] {
  const out: Turn[] = [];
  for (const t of history) {
    const last = out[out.length - 1];
    if (last?.fromCoach === t.fromCoach) last.text += `\n\n${t.text}`; else if (last || t.fromCoach) out.push({ ...t });
  }
  if (out[out.length - 1]?.fromCoach) out.pop();
  return out;
}

export async function complete(c: Connection, key: string, r: Request, signal: AbortSignal): Promise<Result> {
  try {
    const msg = await client(key).beta.messages.stream({
      model: c.model,
      max_tokens: 32_000,
      // The manual is identical on every call: cached. The live drill follows it, uncached.
      system: [{ type: 'text', text: r.system, cache_control: { type: 'ephemeral' } }, { type: 'text', text: r.live }],
      output_config: { ...(takesEffort(c.model) ? { effort: c.effort } : {}), format: { type: 'json_schema', schema: REPLY_SCHEMA } },
      ...(takesFallbacks(c.model) ? { betas: ['server-side-fallback-2026-07-01'], fallbacks: 'default' as const } : {}),
      messages: [...alternate(r.history), { fromCoach: true, text: r.prompt }].map((t) => ({ role: t.fromCoach ? 'user' as const : 'assistant' as const, content: t.text })),
    }, { signal }).finalMessage();
    const stop: string | null = msg.stop_reason;
    if (stop === 'refusal') return { refused: msg.stop_details && 'explanation' in msg.stop_details ? msg.stop_details.explanation ?? '' : '' };
    if (stop === 'max_tokens') return fail('TRUNCATED', 'The reply hit the length limit before it finished');
    if (stop === 'model_context_window_exceeded') return fail('TRUNCATED', 'The drill and conversation are too long for this model');
    if (stop === 'schema_enforcement_failed') return fail('SERVER', 'The reply came back garbled; try again');
    const text = msg.content.map((b) => (b.type === 'text' ? b.text : '')).join('');
    if (!text.trim()) return fail('SERVER', 'Empty reply');
    return { text, note: msg.model.startsWith(c.model) ? undefined : `Answered by ${prettyModel(msg.model)}.` };
  } catch (e) { return problem(e); }
}

export async function listModels(key: string): Promise<{ models: Model[] } | { failed: Failure; detail: string }> {
  try {
    const models: Model[] = [];
    for await (const m of client(key).models.list({ limit: 100 })) models.push({ id: m.id, label: m.display_name });
    return { models };
  } catch (e) { return problem(e); }
}

function problem(e: unknown): { failed: Failure; detail: string } {
  if (e instanceof Anthropic.APIConnectionError || e instanceof Anthropic.APIUserAbortError) return { failed: 'NETWORK', detail: 'No answer' };
  if (e instanceof Anthropic.AuthenticationError || e instanceof Anthropic.PermissionDeniedError) return { failed: 'AUTH', detail: 'Key not accepted' };
  if (e instanceof Anthropic.NotFoundError) return { failed: 'MODEL', detail: 'This key cannot use that model' };
  if (e instanceof Anthropic.RateLimitError) return { failed: 'LIMIT', detail: 'Too many requests, or the limit is reached. Try again in a moment' };
  if (e instanceof Anthropic.APIError) {
    const said = String((e.error as { error?: { message?: string } } | undefined)?.error?.message ?? '').slice(0, 240) || `Error ${e.status}`;
    return { failed: e.status === 402 ? 'LIMIT' : (e.status ?? 500) >= 500 ? 'SERVER' : 'BAD_REQUEST', detail: said };
  }
  return { failed: 'SERVER', detail: 'Unreadable response' };
}

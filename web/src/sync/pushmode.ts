// How a relay delivers news (docs/SYNC_PROTOCOL.md 9.6). A relay on a host that cannot hold connections open
// answers GET /v1/config with {push: 'poll', pollMs}; everything else, including a relay with no /v1/config, is 'live'.

export interface PushConfig { push: 'live' | 'poll'; pollMs: number }

export const DEFAULT_POLL_MS = 4000;
export const LIVE: PushConfig = { push: 'live', pollMs: DEFAULT_POLL_MS };

const KEY = 'openpitchai.pushconfig';
const FRESH_MS = 10 * 60 * 1000;   // after this the cached answer is refreshed in the background
const FETCH_TIMEOUT_MS = 8000;     // a starved host may not answer; do not wait on it for ever

/** Anything unreadable, missing or unknown means today's behaviour: live. */
export function parseConfig(json: unknown): PushConfig {
  const j = json as { push?: unknown; pollMs?: unknown } | null;
  if (!j || typeof j !== 'object' || j.push !== 'poll') return { ...LIVE };
  const n = Number(j.pollMs);
  const pollMs = Number.isFinite(n) && n > 0 ? Math.max(1000, Math.min(60000, Math.round(n))) : DEFAULT_POLL_MS;
  return { push: 'poll', pollMs };
}

interface Cached { cfg: PushConfig; at: number }
const memory = new Map<string, Cached>();

function stored(base: string): Cached | null {
  const m = memory.get(base);
  if (m) return m;
  try {
    const all = JSON.parse(localStorage.getItem(KEY) || '{}');
    const e = all[base];
    if (e && typeof e.at === 'number') { const c = { cfg: parseConfig(e.cfg), at: e.at }; memory.set(base, c); return c; }
  } catch { /* private mode or corrupt: ignore */ }
  return null;
}
function remember(base: string, cfg: PushConfig) {
  const c = { cfg, at: Date.now() };
  memory.set(base, c);
  try {
    const all = JSON.parse(localStorage.getItem(KEY) || '{}');
    all[base] = c;
    localStorage.setItem(KEY, JSON.stringify(all));
  } catch { /* ignore */ }
}

/** Fetches /v1/config. Never throws: a failure gives the cached answer, else null. A 404 or odd body means live. */
export async function fetchPushConfig(base: string, f: typeof fetch = fetch): Promise<PushConfig | null> {
  const ctl = typeof AbortController !== 'undefined' ? new AbortController() : null;
  const timer = setTimeout(() => ctl?.abort(), FETCH_TIMEOUT_MS);
  try {
    const res = await f(`${base}/v1/config`, { cache: 'no-store', credentials: 'omit', referrerPolicy: 'no-referrer', signal: ctl?.signal });
    let cfg: PushConfig;
    if (res.status >= 500 || res.status === 429) return stored(base)?.cfg ?? null; // the host struggles: say nothing new
    if (!res.ok) cfg = { ...LIVE };
    else { try { cfg = parseConfig(await res.json()); } catch { cfg = { ...LIVE }; } }
    remember(base, cfg);
    return cfg;
  } catch {
    return stored(base)?.cfg ?? null;
  } finally { clearTimeout(timer); }
}

/**
 * The mode to start with. A cached answer is used at once (and refreshed in the background if it is old), so a slow
 * host does not delay start-up; with no cache it waits for one fetch, and falls back to live if there is none.
 */
export async function resolvePushConfig(base: string, f: typeof fetch = fetch): Promise<PushConfig> {
  const c = stored(base);
  if (c) {
    if (Date.now() - c.at > FRESH_MS) void fetchPushConfig(base, f);
    return c.cfg;
  }
  return (await fetchPushConfig(base, f)) ?? { ...LIVE };
}

/** Forces a fresh answer (on reconnect). Falls back to whatever is known. */
export async function refreshPushConfig(base: string, f: typeof fetch = fetch): Promise<PushConfig> {
  return (await fetchPushConfig(base, f)) ?? stored(base)?.cfg ?? { ...LIVE };
}

/** Test hook. */
export function forgetPushConfig() { memory.clear(); try { localStorage.removeItem(KEY); } catch { /* ignore */ } }

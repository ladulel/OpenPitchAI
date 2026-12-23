// HTTP client for the relay (docs/SYNC_PROTOCOL.md section 5). Tracks the server clock offset.

export class RelayError extends Error {
  constructor(readonly status: number, readonly code: string, message: string, readonly body: any = null) { super(message); }
  /** True for failures worth retrying later (network, 5xx, 429). */
  get transient() { return this.status === 0 || this.status >= 500 || this.status === 429; }
}

export interface Auth { mid: string; tok: string }

const offsets = new Map<string, number>();
/** serverTime - localTime, per relay (ms). */
export const serverOffset = (base: string) => offsets.get(base) ?? 0;
export const noteServerTime = (base: string, iso: string | null | undefined) => {
  if (!iso) return;
  const t = Date.parse(iso);
  if (Number.isFinite(t)) offsets.set(base, t - Date.now());
};

export async function call<T = any>(base: string, method: string, path: string, body?: unknown, auth?: Auth, signal?: AbortSignal): Promise<T> {
  const headers: Record<string, string> = {};
  if (body !== undefined) headers['content-type'] = 'application/json';
  if (auth) headers.authorization = `Bearer ${auth.mid}.${auth.tok}`;
  let res: Response;
  try {
    res = await fetch(base + path, { method, headers, body: body === undefined ? undefined : JSON.stringify(body), signal, cache: 'no-store', credentials: 'omit', referrerPolicy: 'no-referrer' });
  } catch (e) {
    if ((e as Error)?.name === 'AbortError') throw e;
    throw new RelayError(0, 'network', 'No connection to the sync server');
  }
  noteServerTime(base, res.headers.get('x-server-time'));
  if (res.status === 204) return null as T;
  let json: any = null;
  try { json = await res.json(); } catch { json = null; }
  if (!res.ok) {
    if (json?.serverTime) noteServerTime(base, json.serverTime);
    throw new RelayError(res.status, json?.error ?? 'http_' + res.status, json?.message ?? `Sync server answered ${res.status}`, json);
  }
  if (json?.serverTime) noteServerTime(base, json.serverTime);
  return json as T;
}

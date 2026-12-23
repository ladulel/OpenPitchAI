// Join links (docs/SYNC_PROTOCOL.md section 4). Secrets live only in the URL fragment.
import { unb64u } from './crypto';

export interface LinkParams { v: 1; t: 'team' | 'pair'; s: string; e: number; k: string; i: string; r: string; n?: string }

const ORDER: (keyof LinkParams)[] = ['v', 't', 's', 'e', 'k', 'i', 'r', 'n'];

export function buildLink(webOrigin: string, p: LinkParams): string {
  const parts = ORDER.filter((k) => p[k] !== undefined && p[k] !== '').map((k) => `${k}=${encodeURIComponent(String(p[k]))}`);
  return `${webOrigin.replace(/\/$/, '')}/join#${parts.join('&')}`;
}

/** Accepts a full link, a "#..." fragment or just "v=1&..."; throws on anything invalid. */
export function parseLink(input: string): LinkParams {
  const s = input.trim();
  const hash = s.includes('#') ? s.slice(s.indexOf('#') + 1) : s;
  const q = new Map<string, string>();
  for (const part of hash.split('&')) {
    const i = part.indexOf('=');
    if (i <= 0) continue;
    try { q.set(part.slice(0, i), decodeURIComponent(part.slice(i + 1))); } catch { throw new Error('This link is damaged.'); }
  }
  if (q.get('v') !== '1') throw new Error('This link is from a newer or unknown version of OpenPitchAI.');
  const t = q.get('t');
  if (t !== 'team' && t !== 'pair') throw new Error('This is not an OpenPitchAI join link.');
  const need = (k: string, bytes: number) => {
    const v = q.get(k) ?? '';
    let ok = false;
    try { ok = unb64u(v).length === bytes; } catch { ok = false; }
    if (!ok) throw new Error('This link is incomplete. Ask for a fresh QR code or link.');
    return v;
  };
  const e = Number(q.get('e'));
  if (!Number.isInteger(e) || e < 1) throw new Error('This link is incomplete. Ask for a fresh QR code or link.');
  const r = q.get('r') ?? '';
  if (!r) throw new Error('This link does not say which sync server to use.');
  const out: LinkParams = { v: 1, t, s: need('s', 16), e, k: need('k', 32), i: need('i', 16), r };
  const n = q.get('n');
  if (n) out.n = n.slice(0, 60);
  return out;
}

/** "sync.example.org" -> "https://sync.example.org"; full http(s) origins pass through. */
export function relayBase(r: string): string {
  if (/^https?:\/\//i.test(r)) return r.replace(/\/$/, '');
  return `https://${r.replace(/\/$/, '')}`;
}

/** The link form of a relay base URL (scheme dropped when https). */
export function relayParam(base: string): string {
  return base.startsWith('https://') ? base.slice('https://'.length).replace(/\/$/, '') : base.replace(/\/$/, '');
}

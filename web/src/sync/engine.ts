// The sync client: spaces (teams and pairings), keys, outbox, push handling (docs/SYNC_PROTOCOL.md).
import type { Exercise, Session } from '../model/types';
import { decodeFromJson, fileOf, encodeFile } from '../model/codec';
import { isoNow, newId } from '../model/ids';
import { STORES, del, delWhere, get, getAll, getAllBy, getPref, put } from '../store/db';
import { cloneWithNewIds, getRecord, listLibrary, onLocalDelete, onLocalSave, saveRecord, deleteRecord, setShared, stripSync, type Kind, type LibraryRecord } from '../store/library';
import * as C from './crypto';
import { call, RelayError, serverOffset } from './api';
import { buildLink, parseLink, relayBase, relayParam, type LinkParams } from './links';
import { FAST_MS, FAST_WINDOW_MS, errorDelay, jitter } from './poller';
import { resolvePushConfig } from './pushmode';
import { RelayConnection, type PushMessage, type Sub, type TransportName } from './transport';
import { relayHoldsSame } from './content';

export interface Member { id: string; role: 'admin' | 'member'; joinedAt: string; name?: string; pub?: string; device?: string }

export interface SpaceState {
  sid: string;
  kind: 'team' | 'pair';
  relay: string;
  name: string;
  memberId: string;
  token: string;
  keyPair: C.KeyPairB64;
  keys: Record<string, string>;
  epoch: number;
  invite?: string;
  admin?: string;
  members: Member[];
  since: number;
  rev: number;
  joinedAt: string;
  needsKey: string[];
  removed?: boolean;
  gone?: boolean;
  pins?: Record<string, { d: string; pub: string; pin: string; expiresAt: string }>;
  /** PIN claims waiting for this device's Approve or Deny (6.3). */
  requests?: Record<string, JoinRequest>;
  /** Answered PIN claims, for the safety code shown after the answer. */
  claims?: Record<string, { sas: string; at: string; name?: string; outcome?: 'approved' | 'denied' }>;
}

export interface JoinRequest { inviteId: string; sas: string; name: string | null; device?: string; claimedAt: string; expiresAt: string; eph: string }

/** Why a PIN join stopped (shown to the joiner). */
export class PinJoinError extends Error {
  constructor(public reason: 'denied' | 'expired' | 'cancelled', message: string) { super(message); }
}

export interface TeamItem {
  key: string; sid: string; id: string; type: 'item';
  author: string; updatedAt: string; epoch: number;
  kind: Kind; data: Session | Exercise; src?: string;
}

interface StoredItem {
  key: string; sid: string; id: string; type: string; author: string; updatedAt: string; epoch: number;
  kind?: Kind; data?: any; src?: string; locked?: boolean; env?: any; deleted?: boolean; deletedBy?: string;
}

interface OutboxEntry {
  key: string; sid: string; id: string; type: 'item' | 'profile' | 'meta' | 'vault';
  op: 'put' | 'delete';
  n: number;
  /** When the change was made (relay clock); the write is stamped no earlier than this. */
  editedAt: string;
  kind?: Kind; data?: Session | Exercise; src?: string;
  plain?: any;
}

export interface SyncStatus {
  state: 'off' | 'offline' | 'connecting' | 'live';
  transport: TransportName | null;
  pending: number;
  notice: string | null;
}

const DEVICE = (() => {
  if (typeof navigator === 'undefined') return 'PC';
  const ua = navigator.userAgent;
  if (/iPad|Tablet/i.test(ua)) return 'Tablet';
  if (/iPhone|Android.+Mobile|Mobile/i.test(ua)) return 'Phone';
  return 'PC';
})();

const ID_RE = /^[A-Za-z0-9_-]{4,64}$/;
let counter = 0;
const nextN = () => Date.now() * 1000 + (counter++ % 1000);
const plusMs = (iso: string, ms: number) => new Date(Date.parse(iso) + ms).toISOString();
const maxIso = (a: string, b: string) => (a > b ? a : b);

/** Default relay: config.js, a saved override, or derived from the page's host. */
export function defaultRelay(): string {
  try {
    const saved = localStorage.getItem('openpitchai.relay');
    if (saved) return saved;
  } catch { /* ignore */ }
  const fromUrl = typeof location !== 'undefined' ? new URLSearchParams(location.search).get('relay') : null;
  if (fromUrl) return fromUrl;
  const cfg = (globalThis as any).OPENPITCHAI_CONFIG?.relayUrl;
  if (cfg) return String(cfg).replace(/\/$/, '');
  const h = typeof location !== 'undefined' ? location.hostname : 'localhost';
  if (h === 'localhost' || h === '127.0.0.1' || h === '') return `http://${h || 'localhost'}:8787`;
  if (h.startsWith('pitch.')) return `https://sync.${h.slice('pitch.'.length)}`;
  return `https://sync.${h.replace(/^www\./, '')}`;
}

type Listener = () => void;

export class SyncEngine {
  spaces = new Map<string, SpaceState>();
  status: SyncStatus = { state: 'off', transport: null, pending: 0, notice: null };
  private conns = new Map<string, RelayConnection>();
  private listeners = new Set<Listener>();
  private queues = new Map<string, Promise<void>>();
  private flushing = false;
  private flushAgain = false;
  private retryTimer = 0;
  private retryDelay = 1000;
  private started = false;
  private forced: TransportName | null = null;
  private fastHolds = new Map<number, ReturnType<typeof setTimeout>>();
  private fastSeq = 0;
  displayName = 'Coach';

  subscribe(fn: Listener) { this.listeners.add(fn); return () => { this.listeners.delete(fn); }; }
  private emit() { this.listeners.forEach((l) => l()); }
  notice(msg: string | null) { this.status = { ...this.status, notice: msg }; this.emit(); }

  async start() {
    if (this.started) return;
    this.started = true;
    const q = typeof location !== 'undefined' ? new URLSearchParams(location.search).get('transport') : null;
    this.forced = q === 'ws' || q === 'sse' || q === 'poll' ? q : null;
    this.displayName = await getPref('displayName', '');
    for (const s of await getAll<SpaceState>(STORES.spaces)) this.spaces.set(s.sid, s);
    onLocalSave((r) => { void this.onLocalSave(r); });
    onLocalDelete((r) => { void this.onLocalDelete(r); });
    if (typeof window !== 'undefined') {
      window.addEventListener('online', () => { this.reconnectNow(); void this.flush(); });
      window.addEventListener('offline', () => this.setState());
    }
    this.reconnectAll();
    await this.countPending();
    void this.flush();
  }

  // ---------------------------------------------------------------- state helpers

  private async save(s: SpaceState) { this.spaces.set(s.sid, s); await put(STORES.spaces, s); this.emit(); }
  space(sid: string) { return this.spaces.get(sid); }
  teams() { return [...this.spaces.values()].filter((s) => s.kind === 'team'); }
  pairs() { return [...this.spaces.values()].filter((s) => s.kind === 'pair'); }
  private auth(s: SpaceState) { return { mid: s.memberId, tok: s.token }; }
  private key(s: SpaceState, epoch: number) { const k = s.keys[String(epoch)]; return k ? C.unb64u(k) : null; }
  hasCurrentKey(s: SpaceState) { return !!s.keys[String(s.epoch)]; }
  isAdmin(s: SpaceState) { return s.kind === 'team' && s.admin === s.memberId; }
  nowIso(base: string) { return new Date(Date.now() + serverOffset(base)).toISOString(); }

  private setState(state?: SyncStatus['state'], transport?: TransportName | null) {
    const live = [...this.conns.values()];
    const anySpace = [...this.spaces.values()].some((s) => !s.removed && !s.gone);
    let st: SyncStatus['state'] = state ?? this.status.state;
    if (!anySpace) st = 'off';
    else if (typeof navigator !== 'undefined' && navigator.onLine === false) st = 'offline';
    else if (st === 'offline' && state === undefined) st = 'connecting'; // the network is back; the transport reports next
    this.status = { ...this.status, state: st, transport: transport === undefined ? (live.find((c) => c.transport)?.transport ?? null) : transport };
    this.emit();
  }

  // ---------------------------------------------------------------- connections

  private subsFor(base: string): Sub[] {
    return [...this.spaces.values()].filter((s) => s.relay === base && !s.removed && !s.gone)
      .map((s) => ({ sid: s.sid, mid: s.memberId, tok: s.token, since: s.since, rev: s.rev }));
  }

  /**
   * A join or approve screen is open and waiting: relays in poll mode are asked about every 1.75 s instead of every
   * few seconds, and at once now. Call the returned function when the screen closes or the wait is over. A hold
   * ends by itself after [maxMs] (default: the 5-minute approval window), so a forgotten one cannot poll fast for ever.
   * Relays in live mode ignore it: their news is pushed.
   */
  holdFast(maxMs = FAST_WINDOW_MS): () => void {
    const id = ++this.fastSeq;
    const release = () => { const t = this.fastHolds.get(id); if (t !== undefined) { clearTimeout(t); this.fastHolds.delete(id); } };
    this.fastHolds.set(id, setTimeout(release, Math.max(1000, maxMs)));
    this.nudgeAll();
    return release;
  }
  get fastHeld() { return this.fastHolds.size > 0; }

  /** Ask every poll-mode relay for news now (after a local edit, a join, an approve or a share). */
  nudgeAll() { for (const c of this.conns.values()) c.nudge(); }

  /** True when this relay is served by short polling (its push mode is 'poll'). */
  isPolling(relay: string) { return !!this.conns.get(relay)?.polling; }

  /** Back online: skip any backoff wait and reconnect every relay at once. */
  reconnectNow() {
    this.reconnectAll();
    for (const c of this.conns.values()) c.reconnect();
    if (this.status.state === 'offline') this.setState('connecting');
  }

  reconnectAll() {
    const bases = new Set([...this.spaces.values()].filter((s) => !s.removed && !s.gone).map((s) => s.relay));
    for (const [base, c] of this.conns) if (!bases.has(base)) { c.stop(); this.conns.delete(base); }
    for (const base of bases) {
      let c = this.conns.get(base);
      if (!c) {
        c = new RelayConnection(base, () => this.subsFor(base), {
          onMessage: (m) => this.onPush(m),
          onState: (state, t) => this.setState(state, t),
        }, this.forced, () => this.fastHolds.size > 0);
        this.conns.set(base, c);
        c.start();
      } else c.resubscribe();
    }
    this.setState();
  }

  private onPush(m: PushMessage) {
    const s = this.spaces.get(m.sid);
    if (!s) return;
    if (m.t === 'error') {
      if (m.error === 'removed' || m.error === 'unauthorized') { s.removed = true; void this.save(s); this.reconnectAll(); this.notice(`You no longer have access to ${this.label(s)}.`); }
      if (m.error === 'gone' || m.error === 'not_found') { s.gone = true; void this.save(s); this.reconnectAll(); this.notice(`${this.label(s)} was deleted.`); }
      return;
    }
    // Advance the cursor at once so the next poll does not repeat these items; process in order per space.
    // Nothing new (every poll answers, even when quiet): no write, no re-render.
    if (!m.items.length && !m.more && !m.resync && m.seq === s.since && m.rev === s.rev) return;
    const revChanged = m.rev !== s.rev;
    const prevSince = s.since;
    if (m.resync) s.since = 0;
    this.enqueue(s.sid, async () => {
      if (revChanged || m.resync) await this.refreshInfo(s.sid);
      await this.applyEnvelopes(s.sid, m.items);
      const cur = this.spaces.get(s.sid)!;
      cur.since = Math.max(cur.since, m.seq);
      cur.rev = Math.max(cur.rev, m.rev);
      await this.save(cur);
      if (m.more) await this.pull(s.sid);
    });
    if (m.items.length || prevSince !== m.seq) s.since = Math.max(s.since, m.seq);
  }

  private enqueue(sid: string, job: () => Promise<void>) {
    const prev = this.queues.get(sid) ?? Promise.resolve();
    const next = prev.then(job).catch((e) => { console.warn('sync', e); });
    this.queues.set(sid, next);
    return next;
  }
  /** Resolves when everything queued for a space has been applied (used by tests and the UI). */
  idle(sid?: string) { return sid ? this.queues.get(sid) ?? Promise.resolve() : Promise.all([...this.queues.values()]).then(() => undefined); }

  async pull(sid: string) {
    const s = this.spaces.get(sid);
    if (!s || s.removed || s.gone) return;
    for (let guard = 0; guard < 200; guard++) {
      const r = await call<{ seq: number; rev: number; items: any[]; more: boolean; resync?: boolean }>(s.relay, 'GET', `/v1/spaces/${sid}/changes?since=${s.since}`, undefined, this.auth(s));
      if (r.resync) s.since = 0;
      await this.applyEnvelopes(sid, r.items);
      s.since = r.seq;
      await this.save(s);
      if (!r.more) break;
    }
  }

  /** Full refresh of one space: info (keys, members), then changes. */
  async sync(sid: string) {
    await this.enqueue(sid, async () => { await this.refreshInfo(sid); await this.pull(sid); });
  }

  // ---------------------------------------------------------------- space info and keys

  async refreshInfo(sid: string) {
    const s = this.spaces.get(sid);
    if (!s || s.removed || s.gone) return;
    let info: any;
    try { info = await call(s.relay, 'GET', `/v1/spaces/${sid}`, undefined, this.auth(s)); }
    catch (e) {
      if (e instanceof RelayError && (e.code === 'removed' || e.code === 'unauthorized')) { s.removed = true; await this.save(s); this.reconnectAll(); }
      if (e instanceof RelayError && e.status === 404) { s.gone = true; await this.save(s); this.reconnectAll(); }
      return;
    }
    await this.applyInfo(s, info);
  }

  private async applyInfo(s: SpaceState, info: any) {
    s.epoch = info.epoch;
    s.rev = Math.max(s.rev, info.rev);
    s.admin = info.admin ?? s.admin;
    s.needsKey = info.needsKey ?? [];
    const prev = new Map(s.members.map((m) => [m.id, m]));
    s.members = (info.members as Member[]).map((m) => ({ ...prev.get(m.id), ...m }));
    // Our wrap for the current epoch.
    for (const w of info.wraps ?? []) {
      if (!s.keys[String(w.epoch)]) {
        try { s.keys[String(w.epoch)] = C.b64u(await C.unwrapRewrap(s.keyPair, s.sid, w)); } catch { /* not for us */ }
      }
    }
    // Walk the ladder down from the newest key we hold.
    const ladder = new Map<number, any>((info.ladder ?? []).map((l: any) => [l.epoch, l]));
    for (let e = s.epoch; e > 1; e--) {
      const k = this.key(s, e);
      if (!k || s.keys[String(e - 1)]) continue;
      const entry = ladder.get(e);
      if (!entry) continue;
      try { s.keys[String(e - 1)] = C.b64u(await C.unwrapLadder(k, s.sid, e, entry)); } catch { /* corrupt */ }
    }
    await this.save(s);
    await this.retryLocked(s.sid);
    // Serve key requests (6.6) and pending PIN claims (6.3); the admin finishes a pending rotation.
    if (this.hasCurrentKey(s)) {
      const others = s.needsKey.filter((m) => m !== s.memberId);
      if (others.length) void this.serveWraps(s, others);
      if (info.needsRotation && (this.isAdmin(s) || s.kind === 'pair')) void this.rotate(s.sid, []);
      if (this.isAdmin(s)) void this.claimMeta(s);
    }
    await this.collectRequests(s, info.pendingClaims ?? []);
    this.emit();
  }

  /** A new admin (after "Make admin") rewrites meta, since clients honour meta only from the current admin (8.3.6). */
  private async claimMeta(s: SpaceState) {
    const held = await get<StoredItem>(STORES.spaceItems, `${s.sid}/meta`);
    if (!held || held.author === s.memberId || !s.invite) return; // nothing pulled yet, or already ours
    const queued = await get<OutboxEntry>(STORES.outbox, `${s.sid}/meta`);
    if (queued) return;
    await this.queue({ sid: s.sid, id: 'meta', type: 'meta', op: 'put', editedAt: this.nowIso(s.relay), plain: { name: s.name, invite: s.invite, admin: s.memberId } });
  }

  private async serveWraps(s: SpaceState, ids: string[]) {
    const R = this.key(s, s.epoch);
    if (!R) return;
    const eph = await C.generateKeyPair();
    const wraps = [];
    for (const id of ids) {
      const pub = s.members.find((m) => m.id === id)?.pub;
      if (pub) wraps.push(await C.rewrap(eph, pub, s.sid, s.epoch, id, R));
    }
    if (!wraps.length) return;
    try { await call(s.relay, 'POST', `/v1/spaces/${s.sid}/wraps`, { epoch: s.epoch, wraps }, this.auth(s)); } catch { /* someone else may serve */ }
  }

  // ---------------------------------------------------------------- incoming items

  private async retryLocked(sid: string) {
    const rows = (await getAllBy<StoredItem>(STORES.spaceItems, 'sid', sid)).filter((r) => r.locked && r.env);
    if (rows.length) await this.applyEnvelopes(sid, rows.map((r) => r.env));
  }

  private async applyEnvelopes(sid: string, envs: any[]) {
    for (const env of envs) {
      try { await this.applyEnvelope(sid, env); } catch (e) { console.warn('sync: dropped envelope', env?.id, e); }
    }
    if (envs.length) this.emit();
  }

  private async applyEnvelope(sid: string, env: any) {
    const s = this.spaces.get(sid);
    if (!s) return;
    const key = `${sid}/${env.id}`;
    const held = await get<StoredItem>(STORES.spaceItems, key);
    // 8.3.3 author lock and 8.3.4 no going back.
    if (s.kind === 'team' && held && !held.locked && held.author !== env.author && env.type === 'item' && !env.deleted) return;
    if (held && !held.locked && env.updatedAt < held.updatedAt) return;

    if (env.deleted) {
      const okDelete = s.kind === 'pair' || !held || env.deletedBy === held.author || env.deletedBy === s.admin;
      if (!okDelete) return;
      await del(STORES.spaceItems, key);
      if (held?.type === 'item') await this.onItemGone(s, env.id, held);
      return;
    }
    const R = this.key(s, env.epoch);
    if (!R) { await put(STORES.spaceItems, { key, sid, id: env.id, type: env.type, author: env.author, updatedAt: env.updatedAt, epoch: env.epoch, locked: true, env }); return; }
    const pt = await C.openItem(R, sid, env); // 8.3.1: throws on a bad AAD
    if (!pt || pt.v !== 1 || pt.type !== env.type) return;

    if (env.type === 'profile') {
      if (env.id !== `p_${env.author}`) return;
      const m = s.members.find((x) => x.id === env.author);
      if (m) { m.name = String(pt.name ?? '').slice(0, 40); m.pub = pt.pub; m.device = pt.device; }
      else s.members.push({ id: env.author, role: 'member', joinedAt: env.updatedAt, name: pt.name, pub: pt.pub, device: pt.device });
      await put(STORES.spaceItems, { key, sid, id: env.id, type: env.type, author: env.author, updatedAt: env.updatedAt, epoch: env.epoch, data: { name: pt.name, pub: pt.pub, device: pt.device } });
      await this.save(s);
      return;
    }
    if (env.type === 'meta') {
      if (s.kind === 'team' && env.author !== s.admin) return;
      if (pt.name) s.name = String(pt.name).slice(0, 60);
      if (pt.invite) s.invite = pt.invite;
      await put(STORES.spaceItems, { key, sid, id: env.id, type: env.type, author: env.author, updatedAt: env.updatedAt, epoch: env.epoch });
      await this.save(s);
      return;
    }
    if (env.type === 'vault') {
      if (s.kind !== 'pair') return;
      await put(STORES.spaceItems, { key, sid, id: env.id, type: env.type, author: env.author, updatedAt: env.updatedAt, epoch: env.epoch });
      await this.importVault(pt.teams ?? []);
      return;
    }
    if (env.type !== 'item') return;
    // 8.3.2: a valid OpenPitchAI file whose updatedAt (and, in teams, authorId) match the envelope.
    const file = decodeFromJson(pt.data);
    const payload = (file.session ?? file.exercise) as Session | Exercise | undefined;
    if (!payload || (file.kind !== 'session' && file.kind !== 'exercise')) return;
    if (payload.updatedAt !== env.updatedAt) return;
    if (s.kind === 'team' && payload.authorId !== env.author) return;
    const row: StoredItem = { key, sid, id: env.id, type: 'item', author: env.author, updatedAt: env.updatedAt, epoch: env.epoch, kind: file.kind, data: payload, src: typeof pt.src === 'string' ? pt.src : undefined };
    await put(STORES.spaceItems, row);
    await this.onItemArrived(s, row);
  }

  private async onItemArrived(s: SpaceState, row: StoredItem) {
    if (s.kind === 'pair') {
      const data = row.data as Session | Exercise;
      const pending = await get<OutboxEntry>(STORES.outbox, row.key);
      if (pending && pending.op === 'put' && pending.editedAt > row.updatedAt) return; // our newer edit goes out
      if (pending) {
        await del(STORES.outbox, row.key);
        const local = await getRecord(data.id);
        if (local) await this.keepConflictedCopy(local);
        await this.countPending();
      }
      const local = await getRecord(data.id);
      if (local && local.updatedAt > row.updatedAt && !pending) return;
      await saveRecord(row.kind!, data, { updatedAt: row.updatedAt, origin: 'sync' });
      return;
    }
    // Team: our own item from another device links to our local copy.
    if (row.author === s.memberId && row.src) {
      const local = await getRecord(row.src);
      if (local && local.shared?.[s.sid] !== row.id) await setShared(row.src, s.sid, row.id);
    }
  }

  private async onItemGone(s: SpaceState, id: string, held: StoredItem) {
    if (s.kind === 'pair') {
      const data = held.data as Session | Exercise | undefined;
      if (data) await deleteRecord(data.id, 'sync');
      return;
    }
    for (const r of await listLibrary()) if (r.shared?.[s.sid] === id) await setShared(r.id, s.sid, null);
  }

  private async keepConflictedCopy(local: LibraryRecord) {
    const copy = cloneWithNewIds(local.data, local.kind, ' (conflicted copy)');
    if (!copy.title) (copy as any).title = local.kind === 'session' ? 'Session (conflicted copy)' : 'Exercise (conflicted copy)';
    await saveRecord(local.kind, copy, { origin: 'sync' });
    this.notice('Two devices changed the same item offline. Your version was kept as a "(conflicted copy)".');
  }

  // ---------------------------------------------------------------- outbox

  async countPending() {
    const n = (await getAll<OutboxEntry>(STORES.outbox)).length;
    if (n !== this.status.pending) { this.status = { ...this.status, pending: n }; this.emit(); }
    return n;
  }

  private async queue(e: Omit<OutboxEntry, 'key' | 'n'>) {
    const entry: OutboxEntry = { ...e, key: `${e.sid}/${e.id}`, n: nextN() };
    await put(STORES.outbox, entry);
    await this.countPending();
    void this.flush();
  }

  async flush(): Promise<void> {
    if (this.flushing) { this.flushAgain = true; return; }
    this.flushing = true;
    let sent = 0;
    try {
      do {
        this.flushAgain = false;
        const entries = (await getAll<OutboxEntry>(STORES.outbox)).sort((a, b) => a.n - b.n);
        for (const e of entries) {
          const s = this.spaces.get(e.sid);
          if (!s || s.removed || s.gone) { await del(STORES.outbox, e.key); continue; }
          if (!this.hasCurrentKey(s)) continue; // waiting for a key
          const ok = await this.send(s, e);
          if (!ok) { this.scheduleRetry(); return; }
          sent++;
        }
        this.retryDelay = 1000;
      } while (this.flushAgain);
    } finally {
      this.flushing = false;
      await this.countPending();
      if (sent) this.nudgeAll(); // poll mode: push and pull in the same breath
    }
  }

  private scheduleRetry() {
    clearTimeout(this.retryTimer);
    const d = this.retryDelay * (0.8 + Math.random() * 0.4);
    this.retryDelay = Math.min(30000, this.retryDelay * 2);
    this.retryTimer = window.setTimeout(() => void this.flush(), d);
  }

  /** Sends one queued change. Returns false when it should be retried later (network trouble). */
  private async send(s: SpaceState, e: OutboxEntry): Promise<boolean> {
    const held = await get<StoredItem>(STORES.spaceItems, e.key);
    const updatedAt = maxIso(maxIso(e.editedAt, this.nowIso(s.relay)), held ? plusMs(held.updatedAt, 1) : '');
    const current = await get<OutboxEntry>(STORES.outbox, e.key);
    if (!current || current.n !== e.n) return true; // replaced meanwhile; the newer entry follows
    try {
      if (e.op === 'delete') {
        await call(s.relay, 'DELETE', `/v1/spaces/${s.sid}/items/${e.id}`, { updatedAt }, this.auth(s));
        await del(STORES.spaceItems, e.key);
      } else {
        let plain: any;
        if (e.type === 'item') {
          const data: any = { ...stripSync(e.data!), updatedAt };
          if (s.kind === 'team') data.authorId = s.memberId;
          const file = e.kind === 'session' ? fileOf.session(data) : fileOf.exercise(data);
          plain = { v: 1, type: 'item', data: JSON.parse(encodeFile(file)) };
          if (e.src) plain.src = e.src;
        } else plain = { v: 1, type: e.type, ...e.plain };
        const sealed = await C.sealItem(this.key(s, s.epoch)!, s.sid, e.id, e.type, s.memberId, s.epoch, updatedAt, plain);
        const r = await call<{ seq: number; item: any }>(s.relay, 'PUT', `/v1/spaces/${s.sid}/items/${e.id}`, { type: e.type, epoch: s.epoch, nonce: sealed.nonce, ct: sealed.ct, updatedAt }, this.auth(s));
        const row: StoredItem = { key: e.key, sid: s.sid, id: e.id, type: e.type, author: s.memberId, updatedAt, epoch: s.epoch };
        if (e.type === 'item') { row.kind = e.kind; row.data = plain.data[e.kind!]; row.src = e.src; }
        if (e.type === 'profile') row.data = e.plain;
        await put(STORES.spaceItems, row);
        void r;
      }
      const still = await get<OutboxEntry>(STORES.outbox, e.key);
      if (still && still.n === e.n) await del(STORES.outbox, e.key);
      await this.countPending();
      this.emit();
      return true;
    } catch (err) {
      if (!(err instanceof RelayError)) return false;
      if (err.transient) return false;
      if (err.code === 'clock_skew') return false; // offset was updated from serverTime; retry
      if (err.code === 'epoch') { await this.refreshInfo(s.sid); return true; }
      if (err.code === 'stale') {
        await del(STORES.outbox, e.key);
        const current = err.body?.current;
        // 8.1: the relay may already hold exactly this content (our own earlier write whose answer we never
        // saw). Nothing diverged, so no conflicted copy.
        const same = e.type === 'item' && e.data && e.kind && await relayHoldsSame(current ? this.key(s, current.epoch) : null, s.sid, current, e.kind, e.data);
        if (e.type === 'item' && e.data && !same) {
          const local = s.kind === 'pair' ? await getRecord(e.data.id) : e.src ? await getRecord(e.src) : undefined;
          if (local) await this.keepConflictedCopy(local);
        }
        if (err.body?.current) await this.applyEnvelope(s.sid, err.body.current);
        return true;
      }
      if (err.code === 'removed' || err.code === 'unauthorized') { s.removed = true; await this.save(s); this.reconnectAll(); }
      if (err.code === 'deleted_by_admin' && e.src) { await setShared(e.src, s.sid, null); this.notice(`The admin of ${this.label(s)} removed one of your shared items.`); }
      else if (err.status === 403 || err.status === 410 || err.status === 413 || err.status === 507) this.notice(`${this.label(s)}: ${err.message}`);
      await del(STORES.outbox, e.key);
      return true;
    }
  }

  // ---------------------------------------------------------------- local changes

  private async onLocalSave(r: LibraryRecord) {
    const editedAt = (base: string) => this.nowIso(base);
    for (const s of this.pairs()) {
      if (s.removed || s.gone) continue;
      await this.queue({ sid: s.sid, id: await C.pairItemId(r.id), type: 'item', op: 'put', editedAt: editedAt(s.relay), kind: r.kind, data: r.data });
    }
    for (const [sid, itemId] of Object.entries(r.shared ?? {})) {
      const s = this.spaces.get(sid);
      if (!s || s.kind !== 'team' || s.removed || s.gone) continue;
      await this.queue({ sid, id: itemId, type: 'item', op: 'put', editedAt: editedAt(s.relay), kind: r.kind, data: r.data, src: r.id });
    }
  }

  private async onLocalDelete(r: LibraryRecord) {
    for (const s of this.pairs()) {
      if (s.removed || s.gone) continue;
      await this.queue({ sid: s.sid, id: await C.pairItemId(r.id), type: 'item', op: 'delete', editedAt: this.nowIso(s.relay) });
    }
  }

  // ---------------------------------------------------------------- teams

  label(s: SpaceState) { return s.kind === 'pair' ? 'your linked devices' : s.name || 'the team'; }

  private async profilePlain() { return { name: (this.displayName || 'Coach').slice(0, 40), pub: '', device: DEVICE }; }

  private async newSpace(kind: 'team' | 'pair', name: string, relay: string): Promise<SpaceState> {
    const sid = C.randomId(), memberId = C.randomId(), token = C.b64u(C.randomBytes(32)), invite = C.b64u(C.randomBytes(16));
    const R = C.randomBytes(32);
    const keyPair = await C.generateKeyPair();
    const now = this.nowIso(relay);
    const profile = { ...(await this.profilePlain()), pub: keyPair.pub };
    const sealed = await C.sealItem(R, sid, `p_${memberId}`, 'profile', memberId, 1, now, { v: 1, type: 'profile', ...profile });
    const info = await call(relay, 'POST', '/v1/spaces', {
      kind, spaceId: sid, memberId, tokenHash: await C.secretHash(token), inviteHash: await C.secretHash(invite),
      profile: { type: 'profile', epoch: 1, nonce: sealed.nonce, ct: sealed.ct, updatedAt: now },
    });
    const s: SpaceState = {
      sid, kind, relay, name, memberId, token, keyPair, keys: { '1': C.b64u(R) }, epoch: 1, invite, admin: kind === 'team' ? memberId : undefined,
      members: [], since: 0, rev: 0, joinedAt: now, needsKey: [],
    };
    await put(STORES.spaceItems, { key: `${sid}/p_${memberId}`, sid, id: `p_${memberId}`, type: 'profile', author: memberId, updatedAt: now, epoch: 1, data: profile });
    await this.applyInfo(s, info);
    s.members = s.members.map((m) => (m.id === memberId ? { ...m, ...profile } : m));
    await this.save(s);
    if (kind === 'team') await this.queue({ sid, id: 'meta', type: 'meta', op: 'put', editedAt: now, plain: { name, invite, admin: memberId } });
    return s;
  }

  async createTeam(name: string, relay = defaultRelay()) {
    const s = await this.newSpace('team', name.trim().slice(0, 60) || 'My team', relay);
    this.reconnectAll();
    await this.pushVault();
    return s;
  }

  /** Link for the QR code / copy button (section 4). */
  linkFor(s: SpaceState, webOrigin = location.origin): string {
    return buildLink(webOrigin, this.linkParams(s));
  }
  linkParams(s: SpaceState): LinkParams {
    const p: LinkParams = { v: 1, t: s.kind, s: s.sid, e: s.epoch, k: s.keys[String(s.epoch)], i: s.invite ?? '', r: relayParam(s.relay) };
    if (s.kind === 'team' && s.name) p.n = s.name;
    return p;
  }

  async joinByLink(input: string | LinkParams) {
    const p = typeof input === 'string' ? parseLink(input) : input;
    const existing = this.spaces.get(p.s);
    if (existing && !existing.removed && !existing.gone) { await this.sync(p.s); return existing; }
    const relay = relayBase(p.r);
    const memberId = C.randomId(), token = C.b64u(C.randomBytes(32));
    const keyPair = await C.generateKeyPair();
    const now = this.nowIso(relay);
    const profile = { ...(await this.profilePlain()), pub: keyPair.pub };
    const R = C.unb64u(p.k);
    const sealed = await C.sealItem(R, p.s, `p_${memberId}`, 'profile', memberId, p.e, now, { v: 1, type: 'profile', ...profile });
    const info = await call(relay, 'POST', `/v1/spaces/${p.s}/join`, {
      invite: p.i, memberId, tokenHash: await C.secretHash(token), epoch: p.e,
      profile: { type: 'profile', epoch: p.e, nonce: sealed.nonce, ct: sealed.ct, updatedAt: now },
    });
    const s: SpaceState = {
      sid: p.s, kind: p.t, relay, name: p.n ?? '', memberId, token, keyPair, keys: { [String(p.e)]: p.k }, epoch: p.e, invite: p.i,
      members: [], since: 0, rev: 0, joinedAt: now, needsKey: [],
    };
    await put(STORES.spaceItems, { key: `${p.s}/p_${memberId}`, sid: p.s, id: `p_${memberId}`, type: 'profile', author: memberId, updatedAt: now, epoch: p.e, data: profile });
    await this.applyInfo(s, info);
    await this.save(s);
    await this.enqueue(s.sid, () => this.pull(s.sid));
    this.reconnectAll();
    if (s.kind === 'pair') await this.pushWholeLibrary(s);
    await this.pushVault();
    return s;
  }

  /** Share (or keep sharing) a local item with a team; edits to it then update the team copy. */
  async share(sid: string, rec: LibraryRecord) {
    const s = this.spaces.get(sid);
    if (!s || s.kind !== 'team') return;
    const itemId = rec.shared?.[sid] ?? C.randomId();
    await setShared(rec.id, sid, itemId);
    await this.queue({ sid, id: itemId, type: 'item', op: 'put', editedAt: this.nowIso(s.relay), kind: rec.kind, data: rec.data, src: rec.id });
  }

  async unshare(sid: string, itemId: string) {
    const s = this.spaces.get(sid);
    if (!s) return;
    await this.queue({ sid, id: itemId, type: 'item', op: 'delete', editedAt: this.nowIso(s.relay) });
    for (const r of await listLibrary()) if (r.shared?.[sid] === itemId) await setShared(r.id, sid, null);
  }

  async teamItems(sid: string): Promise<TeamItem[]> {
    const rows = await getAllBy<StoredItem>(STORES.spaceItems, 'sid', sid);
    return rows.filter((r) => r.type === 'item' && !r.locked && r.data).sort((a, b) => (a.updatedAt < b.updatedAt ? 1 : -1)) as TeamItem[];
  }
  async lockedCount(sid: string) { return (await getAllBy<StoredItem>(STORES.spaceItems, 'sid', sid)).filter((r) => r.locked).length; }

  /** 7.2: copy a team item into the personal library. */
  async copyToMyWork(item: TeamItem): Promise<LibraryRecord> {
    const src = stripSync(item.data);
    let copy: Session | Exercise;
    if (item.kind === 'exercise') copy = { ...(src as Exercise), id: newId('ex'), parentExerciseId: (src as Exercise).id };
    else copy = { ...(src as Session), id: newId('s'), exercises: (src as Session).exercises.map((e) => ({ ...e, id: newId('ex'), parentExerciseId: e.id })) };
    return saveRecord(item.kind, copy);
  }

  memberName(s: SpaceState, id: string) {
    const m = s.members.find((x) => x.id === id);
    return m?.name || (id === s.memberId ? this.displayName || 'You' : 'A coach');
  }

  async setDisplayName(name: string) {
    this.displayName = name.trim().slice(0, 40);
    await put(STORES.prefs, { key: 'displayName', value: this.displayName });
    for (const s of this.spaces.values()) {
      if (s.removed || s.gone) continue;
      const plain = { name: this.displayName || 'Coach', pub: s.keyPair.pub, device: DEVICE };
      await this.queue({ sid: s.sid, id: `p_${s.memberId}`, type: 'profile', op: 'put', editedAt: this.nowIso(s.relay), plain });
    }
  }

  // ---- admin and membership ----

  async rotate(sid: string, remove: string[]) {
    const s = this.spaces.get(sid);
    if (!s || !this.hasCurrentKey(s)) return;
    await this.refreshProfiles(s);
    const Rold = this.key(s, s.epoch)!;
    const Rnew = C.randomBytes(32);
    const newEpoch = s.epoch + 1;
    const eph = await C.generateKeyPair();
    const wraps = [];
    for (const m of s.members) {
      if (remove.includes(m.id)) continue;
      const pub = m.id === s.memberId ? s.keyPair.pub : m.pub;
      if (pub) wraps.push(await C.rewrap(eph, pub, sid, newEpoch, m.id, Rnew));
    }
    const ladder = await C.wrapLadder(Rnew, Rold, sid, newEpoch);
    const invite = C.b64u(C.randomBytes(16));
    const info = await call(s.relay, 'POST', `/v1/spaces/${sid}/rotate`, { newEpoch, remove, ladder, wraps, inviteHash: await C.secretHash(invite) }, this.auth(s));
    s.keys[String(newEpoch)] = C.b64u(Rnew);
    s.invite = invite;
    s.pins = {}; s.requests = {}; // the relay cancelled every PIN of the space
    await this.applyInfo(s, info);
    if (s.kind === 'team') await this.queue({ sid, id: 'meta', type: 'meta', op: 'put', editedAt: this.nowIso(s.relay), plain: { name: s.name, invite, admin: s.admin } });
    await this.pushVault();
  }

  private async refreshProfiles(s: SpaceState) {
    const rows = (await getAllBy<StoredItem>(STORES.spaceItems, 'sid', s.sid)).filter((r) => r.type === 'profile' && r.data);
    for (const r of rows) {
      const m = s.members.find((x) => x.id === r.author);
      if (m) { m.pub = r.data.pub; m.name = r.data.name; m.device = r.data.device; }
    }
  }

  removeMember(sid: string, memberId: string) { return this.rotate(sid, [memberId]); }

  /**
   * Reset the invite (6.5, v1 revised): a full key rotation with nobody removed and a new invite secret, so an old
   * QR code or link neither joins nor decrypts anything written from now on.
   */
  async resetInvite(sid: string) {
    const s = this.spaces.get(sid);
    if (!s) return;
    if (!this.hasCurrentKey(s)) throw new Error('This device is still waiting for the current team key. Try again in a moment.');
    await this.rotate(sid, []);
  }

  /** Hand the team admin role to another coach (6.8). There is one admin per team. */
  async makeAdmin(sid: string, memberId: string) {
    const s = this.spaces.get(sid);
    if (!s || !this.isAdmin(s)) return;
    const info = await call(s.relay, 'POST', `/v1/spaces/${sid}/admin`, { memberId }, this.auth(s));
    await this.applyInfo(s, info);
    await this.pushVault();
  }

  /**
   * Leave a space. A team admin must hand over first (makeAdmin) or delete the team (deleteTeam); leaving never
   * deletes a team silently.
   */
  async leave(sid: string) {
    const s = this.spaces.get(sid);
    if (!s) return;
    if (!s.removed && !s.gone) {
      if (this.isAdmin(s)) throw new Error('Hand the admin role to another coach first, or delete the team.');
      try { await call(s.relay, 'DELETE', `/v1/spaces/${sid}/members/me`, undefined, this.auth(s)); }
      catch (e) { if (e instanceof RelayError && e.transient) throw e; }
    }
    await this.forget(sid);
    await this.pushVault();
  }

  /** The admin deletes the team and its library for everyone. */
  async deleteTeam(sid: string) {
    const s = this.spaces.get(sid);
    if (!s) return;
    if (!s.removed && !s.gone) {
      if (!this.isAdmin(s)) throw new Error('Only the team admin can delete the team.');
      try { await call(s.relay, 'DELETE', `/v1/spaces/${sid}`, undefined, this.auth(s)); }
      catch (e) { if (e instanceof RelayError && (e.transient || e.code === 'not_admin')) throw e; }
    }
    await this.forget(sid);
    await this.pushVault();
  }

  async forget(sid: string) {
    this.spaces.delete(sid);
    await del(STORES.spaces, sid);
    await delWhere(STORES.spaceItems, 'sid', sid);
    await delWhere(STORES.outbox, 'sid', sid);
    for (const r of await listLibrary()) if (r.shared?.[sid]) await setShared(r.id, sid, null);
    this.reconnectAll();
    await this.countPending();
    this.emit();
  }

  // ---- PIN invites (6.3) ----

  async createPin(sid: string): Promise<{ pin: string; inviteId: string; expiresAt: string }> {
    const s = this.spaces.get(sid)!;
    const eph = await C.generateKeyPair();
    const r = await call<{ inviteId: string; pin: string; expiresAt: string }>(s.relay, 'POST', `/v1/spaces/${sid}/pins`, { eph: eph.pub }, this.auth(s));
    s.pins = { ...(s.pins ?? {}), [r.inviteId]: { ...eph, pin: r.pin, expiresAt: r.expiresAt } };
    await this.save(s);
    this.nudgeAll();
    return r;
  }

  /** Turns the relay's pendingClaims into join requests: safety code plus the joiner's name (6.3). */
  private async collectRequests(s: SpaceState, pending: { inviteId: string; eph: string; claimedAt: string; expiresAt?: string; intro?: { nonce: string; ct: string } | null }[]) {
    const next: Record<string, JoinRequest> = {};
    for (const c of pending) {
      const mine = s.pins?.[c.inviteId];
      if (!mine) continue;
      const prev = s.requests?.[c.inviteId];
      try {
        const { kHs, sas } = await C.pinKeys(mine, c.eph, mine.pub, c.eph, c.inviteId);
        let name = prev?.name ?? null, device = prev?.device;
        if (!name && c.intro) {
          try {
            const who = JSON.parse(C.fromUtf8(await C.open(kHs, c.intro.nonce, c.intro.ct, C.pinIntroInfo(c.inviteId))));
            name = String(who.name ?? '').trim().slice(0, 40) || 'A coach';
            device = typeof who.device === 'string' ? who.device.slice(0, 20) : undefined;
          } catch { /* a forged intro does not decrypt: keep waiting */ }
        }
        next[c.inviteId] = { inviteId: c.inviteId, sas, name, device, eph: c.eph, claimedAt: c.claimedAt, expiresAt: c.expiresAt ?? mine.expiresAt };
      } catch (e) { console.warn('pin claim', e); }
    }
    const before = JSON.stringify(s.requests ?? {});
    if (JSON.stringify(next) !== before) { s.requests = next; await this.save(s); }
  }

  /** All join requests waiting on this device, newest first. */
  joinRequests(): (JoinRequest & { sid: string })[] {
    const now = Date.now();
    const out: (JoinRequest & { sid: string })[] = [];
    for (const s of this.spaces.values()) for (const r of Object.values(s.requests ?? {})) if (Date.parse(r.expiresAt) > now) out.push({ ...r, sid: s.sid });
    return out.sort((a, b) => (a.claimedAt < b.claimedAt ? 1 : -1));
  }

  /** Approve: only now does the joiner receive the join link (key and invite), sealed with K_hs. */
  async approveRequest(sid: string, inviteId: string) {
    const s = this.spaces.get(sid);
    const req = s?.requests?.[inviteId];
    const mine = s?.pins?.[inviteId];
    if (!s || !req || !mine) throw new Error('This request is no longer open.');
    const { kHs } = await C.pinKeys(mine, req.eph, mine.pub, req.eph, inviteId);
    const sealed = await C.seal(kHs, C.utf8(JSON.stringify(this.linkParams(s))), C.pinInfo(inviteId));
    await this.finishRequest(s, req, sealed, 'approved');
  }

  /** Deny: the joiner is told no; nothing about the space is sent. */
  async denyRequest(sid: string, inviteId: string) {
    const s = this.spaces.get(sid);
    const req = s?.requests?.[inviteId];
    if (!s || !req) return;
    await this.finishRequest(s, req, { denied: true }, 'denied');
  }

  private async finishRequest(s: SpaceState, req: JoinRequest, body: object, outcome: 'approved' | 'denied') {
    try { await call(s.relay, 'POST', `/v1/spaces/${s.sid}/pins/${req.inviteId}/answer`, body, this.auth(s)); }
    catch (e) {
      if (e instanceof RelayError && (e.code === 'expired' || e.status === 404)) {
        if (s.requests) delete s.requests[req.inviteId];
        await this.save(s);
        throw new Error('This request expired. Make a new PIN.');
      }
      throw e;
    }
    s.claims = { ...(s.claims ?? {}), [req.inviteId]: { sas: req.sas, at: isoNow(), name: req.name ?? undefined, outcome } };
    if (s.requests) delete s.requests[req.inviteId];
    if (s.pins) delete s.pins[req.inviteId];
    await this.save(s);
    this.nudgeAll();
  }

  /**
   * Joiner side: claim the PIN, introduce ourselves (name sealed with K_hs), show the safety code via onSas, then
   * wait until the inviting device approves (join) or denies (PinJoinError 'denied'). Expiry gives 'expired'.
   */
  async joinByPin(pin: string, onSas: (sas: string, expiresAt: string) => void, relay = defaultRelay(), signal?: AbortSignal) {
    const eph = await C.generateKeyPair();
    const claim = await call<{ inviteId: string; claim: string; kind: 'team' | 'pair'; eph: string; expiresAt: string }>(relay, 'POST', '/v1/pins/claim', { pin: pin.replace(/\D/g, ''), eph: eph.pub });
    const { kHs, sas } = await C.pinKeys(eph, claim.eph, claim.eph, eph.pub, claim.inviteId);
    const intro = await C.seal(kHs, C.utf8(JSON.stringify({ v: 1, name: (this.displayName || 'Coach').slice(0, 40), device: DEVICE })), C.pinIntroInfo(claim.inviteId));
    await call(relay, 'POST', `/v1/pins/${claim.inviteId}/intro`, { claim: claim.claim, ...intro });
    onSas(sas, claim.expiresAt);
    const deadline = Date.parse(claim.expiresAt) || Date.now() + 5 * 60000;
    // A relay in poll mode never holds the request: ask again every ~1.75 s until the deadline instead of waiting 20 s.
    const shortPoll = (await resolvePushConfig(relay)).push === 'poll';
    const expired = () => new PinJoinError('expired', 'Nobody approved the request in time. Ask for a new PIN and try again.');
    let failures = 0;
    while (Date.now() < deadline + 5000) {
      if (signal?.aborted) throw new Error('Cancelled');
      let ans: { nonce: string; ct: string } | null = null;
      try { ans = await call(relay, 'GET', `/v1/pins/${claim.inviteId}/answer?claim=${encodeURIComponent(claim.claim)}&wait=${shortPoll ? 0 : 20}`, undefined, undefined, signal); }
      catch (e) {
        if (e instanceof RelayError && e.transient) { await new Promise((r) => setTimeout(r, errorDelay(++failures))); continue; } // 2, 4, 8 ... 60 s, jittered
        if (e instanceof RelayError && e.code === 'pin_denied') throw new PinJoinError('denied', 'The other device said no. Check with the coach who gave you the PIN.');
        if (e instanceof RelayError && e.code === 'expired') throw expired();
        if (e instanceof RelayError && e.status === 404) {
          throw Date.now() >= deadline ? expired() : new PinJoinError('cancelled', 'This PIN was cancelled (the invite was reset). Ask for a new one.');
        }
        throw e;
      }
      failures = 0;
      if (!ans) {
        if (shortPoll) await new Promise((r) => setTimeout(r, jitter(FAST_MS)));
        continue;
      }
      const params = JSON.parse(C.fromUtf8(await C.open(kHs, ans.nonce, ans.ct, C.pinInfo(claim.inviteId)))) as LinkParams;
      return this.joinByLink({ ...params, v: 1 });
    }
    throw expired();
  }

  // ---- pairing and the vault (6.7, 7.4) ----

  async createPair(relay = defaultRelay()) {
    const s = await this.newSpace('pair', '', relay);
    this.reconnectAll();
    await this.pushWholeLibrary(s);
    await this.pushVault();
    return s;
  }

  private async pushWholeLibrary(s: SpaceState) {
    for (const r of await listLibrary()) {
      await this.queue({ sid: s.sid, id: await C.pairItemId(r.id), type: 'item', op: 'put', editedAt: plusMs(r.updatedAt, 0) < this.nowIso(s.relay) ? r.updatedAt : this.nowIso(s.relay), kind: r.kind, data: r.data });
    }
  }

  private vaultTeams() {
    return this.teams().filter((t) => !t.removed && !t.gone).map((t) => ({
      link: this.linkParams(t), memberId: t.memberId, token: t.token, keyPair: t.keyPair, keys: t.keys, name: this.displayName, joinedAt: t.joinedAt, admin: t.admin,
    }));
  }

  async pushVault() {
    for (const p of this.pairs()) {
      if (p.removed || p.gone) continue;
      await this.queue({ sid: p.sid, id: 'vault', type: 'vault', op: 'put', editedAt: this.nowIso(p.relay), plain: { teams: this.vaultTeams() } });
    }
  }

  private async importVault(teams: any[]) {
    let added = false;
    for (const t of teams) {
      try {
        const p = t.link as LinkParams;
        if (!p || p.t !== 'team' || !ID_RE.test(p.s)) continue;
        const known = this.spaces.get(p.s);
        if (known && known.memberId === t.memberId) {
          known.keys = { ...t.keys, ...known.keys };
          if (p.n) known.name = p.n;
          await this.save(known);
          continue;
        }
        if (known && !known.removed && !known.gone) continue; // already a member under another identity
        const s: SpaceState = {
          sid: p.s, kind: 'team', relay: relayBase(p.r), name: p.n ?? '', memberId: t.memberId, token: t.token, keyPair: t.keyPair,
          keys: t.keys ?? {}, epoch: p.e, invite: p.i, admin: t.admin, members: [], since: 0, rev: 0, joinedAt: t.joinedAt ?? isoNow(), needsKey: [],
        };
        await this.save(s);
        added = true;
        void this.sync(s.sid);
      } catch (e) { console.warn('vault entry', e); }
    }
    if (added) this.reconnectAll();
  }

  /** The other devices in a pair space (for "Linked devices"). */
  linkedDevices(s: SpaceState) { return s.members.filter((m) => m.id !== s.memberId); }
}

export const sync = new SyncEngine();

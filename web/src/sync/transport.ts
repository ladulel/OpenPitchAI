// Push channel (docs/SYNC_PROTOCOL.md section 9): WebSocket, then Server-Sent Events, then long-poll.
import { call, noteServerTime } from './api';
import { PollLoop } from './poller';
import { refreshPushConfig, resolvePushConfig, type PushConfig } from './pushmode';

export type TransportName = 'ws' | 'sse' | 'poll';
export interface Sub { sid: string; mid: string; tok: string; since: number; rev: number }
export type PushMessage =
  | { t: 'sync'; sid: string; seq: number; rev: number; items: any[]; more: boolean; resync?: boolean }
  | { t: 'error'; sid: string; error: string };

export interface TransportEvents {
  onMessage(m: PushMessage): void;
  onState(state: 'connecting' | 'live' | 'offline', transport: TransportName | null): void;
}

const BACKOFF = [1000, 2000, 4000, 8000, 16000, 30000];
const jitter = (ms: number) => ms * (0.8 + Math.random() * 0.4);
const PREF_KEY = 'openpitchai.transport';

/**
 * One connection per relay, carrying every subscription on it. Picks the best transport that works, remembers it
 * for 24 h, and re-probes better ones after 10 minutes of fallback use.
 */
export class RelayConnection {
  private closed = false;
  private current: TransportName | null = null;
  private attempt = 0;
  private stopFn: (() => void) | null = null;
  private wsSend: ((s: Sub[]) => void) | null = null;
  private retryTimer = 0;
  private probeTimer = 0;
  private connectedAt = 0;
  // Poll mode (the relay advertised push: 'poll'): short polls on a schedule, nothing held open.
  private loop: PollLoop | null = null;
  private pollCfg: PushConfig | null = null;
  private cfgCheckedAt = 0;

  /** [fast] says whether a join or approve screen is waiting (the poll interval drops to about 1.75 s). */
  constructor(private base: string, private subs: () => Sub[], private ev: TransportEvents, private forced: TransportName | null = null, private fast: () => boolean = () => false) {}

  start() { this.closed = false; void this.connect(); }
  stop() {
    this.closed = true;
    clearTimeout(this.retryTimer); clearTimeout(this.probeTimer);
    this.stopFn?.(); this.stopFn = null; this.wsSend = null;
    this.ev.onState('offline', null);
  }
  get transport() { return this.current; }
  /** True while this relay is served by short polling. */
  get polling() { return !!this.loop; }

  /** Poll now (after a local edit, a join, an approve or a share). Does nothing in live mode, where push does it. */
  nudge() { this.loop?.nudge(); }

  /** Subscriptions changed (new space, new cursor after a write): resubscribe without a full reconnect when possible. */
  resubscribe() {
    if (this.closed) return;
    if (this.loop) { this.loop.nudge(); return; }
    if (this.wsSend) { this.wsSend(this.subs()); return; }
    // SSE and polls carry subs at (re)connection time.
    this.restart(0);
  }

  /** The network came back: drop whatever is open (it may be dead) and connect again at once. */
  reconnect() {
    if (this.closed) return;
    if (this.loop) { void this.recheckMode(); return; }
    this.restart(0);
  }

  /** Poll mode: the relay's advertised mode is read again on a reconnect. A change of mode rebuilds the connection. */
  private async recheckMode() {
    const cfg = await refreshPushConfig(this.base);
    this.cfgCheckedAt = Date.now();
    if (this.closed || !this.loop) return;
    if (cfg.push !== 'poll') { this.restart(0); return; }
    this.pollCfg = cfg;
    this.loop.nudge();
  }

  private restart(delay: number) {
    this.stopFn?.(); this.stopFn = null; this.wsSend = null;
    clearTimeout(this.retryTimer);
    if (this.closed) return;
    this.retryTimer = window.setTimeout(() => void this.connect(), delay);
  }

  private remembered(): TransportName | null {
    try {
      const raw = localStorage.getItem(`${PREF_KEY}:${this.base}`);
      if (!raw) return null;
      const { t, at } = JSON.parse(raw);
      return Date.now() - at < 24 * 3600 * 1000 ? t : null;
    } catch { return null; }
  }
  private remember(t: TransportName) { try { localStorage.setItem(`${PREF_KEY}:${this.base}`, JSON.stringify({ t, at: Date.now() })); } catch { /* private mode */ } }

  private async connect() {
    if (this.closed) return;
    if (!this.subs().length) { this.ev.onState('offline', null); return; }
    this.ev.onState('connecting', this.current);
    const pushCfg = await resolvePushConfig(this.base);
    if (this.closed) return;
    if (pushCfg.push === 'poll') { this.startPolling(pushCfg); return; }
    const order: TransportName[] = this.forced ? [this.forced] : ['ws', 'sse', 'poll'];
    const memo = this.forced ? null : this.remembered();
    const list = memo ? order.slice(order.indexOf(memo)) : order;
    for (const t of list) {
      if (this.closed) return;
      const ok = await this.tryTransport(t);
      if (ok) {
        this.current = t;
        this.attempt = 0;
        this.connectedAt = Date.now();
        if (!this.forced) this.remember(t);
        this.ev.onState('live', t);
        if (t !== 'ws' && !this.forced) {
          clearTimeout(this.probeTimer);
          this.probeTimer = window.setTimeout(() => { try { localStorage.removeItem(`${PREF_KEY}:${this.base}`); } catch { /* ignore */ } this.restart(0); }, 10 * 60 * 1000);
        }
        return;
      }
    }
    this.scheduleRetry();
  }

  private startPolling(cfg: PushConfig) {
    this.pollCfg = cfg;
    this.cfgCheckedAt = Date.now();
    const ctl = new AbortController();
    const hidden = () => typeof document !== 'undefined' && document.visibilityState === 'hidden';
    const loop = new PollLoop({
      pollOnce: () => this.pollShort(ctl.signal),
      pollMs: () => this.pollCfg?.pollMs ?? cfg.pollMs,
      hidden,
      fast: () => !hidden() && this.fast(),
      onResult: (ok) => {
        if (ok) {
          if (this.current !== 'poll') { this.current = 'poll'; this.connectedAt = Date.now(); this.ev.onState('live', 'poll'); }
          // A relay moved from poll to live (or back) is noticed here at the latest, ten minutes later.
          if (Date.now() - this.cfgCheckedAt > 10 * 60 * 1000) void this.recheckMode();
        } else if (this.current === 'poll' || this.current === null) {
          this.current = null;
          this.ev.onState(navigator.onLine === false ? 'offline' : 'connecting', null);
        }
      },
    });
    this.loop = loop;
    const wake = () => { if (!hidden()) loop.nudge(); };
    const touch = () => loop.activity();
    const touchEvents = ['pointerdown', 'keydown', 'touchstart', 'wheel'] as const;
    if (typeof window !== 'undefined') {
      window.addEventListener('focus', wake);
      window.addEventListener('online', wake);
      document.addEventListener('visibilitychange', wake);
      for (const e of touchEvents) window.addEventListener(e, touch, { passive: true });
    }
    this.stopFn = () => {
      ctl.abort(); loop.stop();
      if (typeof window !== 'undefined') {
        window.removeEventListener('focus', wake);
        window.removeEventListener('online', wake);
        document.removeEventListener('visibilitychange', wake);
        for (const e of touchEvents) window.removeEventListener(e, touch);
      }
      if (this.loop === loop) this.loop = null;
    };
    this.attempt = 0;
    loop.start();
  }

  /** One short poll: every subscription, 20 at a time (the relay's limit), answered at once. */
  private async pollShort(signal: AbortSignal) {
    const all = this.subs();
    for (let i = 0; i < all.length; i += 20) await this.pollOnce(0, signal, all.slice(i, i + 20));
  }

  private scheduleRetry() {
    if (this.closed) return;
    this.ev.onState(navigator.onLine === false ? 'offline' : 'connecting', null);
    const delay = jitter(BACKOFF[Math.min(this.attempt, BACKOFF.length - 1)]);
    this.attempt++;
    this.restart(delay);
  }

  private lost() {
    if (this.closed) return;
    if (Date.now() - this.connectedAt > 60000) this.attempt = 0;
    this.current = null;
    this.scheduleRetry();
  }

  private tryTransport(t: TransportName): Promise<boolean> {
    if (t === 'ws') return this.tryWs();
    if (t === 'sse') return this.trySse();
    return this.tryPoll();
  }

  private tryWs(): Promise<boolean> {
    return new Promise((resolve) => {
      if (typeof WebSocket === 'undefined') return resolve(false);
      let ws: WebSocket;
      try { ws = new WebSocket(this.base.replace(/^http/, 'ws') + '/v1/ws'); } catch { return resolve(false); }
      let welcomed = false, settled = false;
      const settle = (ok: boolean) => { if (!settled) { settled = true; clearTimeout(timer); resolve(ok); } };
      const timer = window.setTimeout(() => { if (!welcomed) { try { ws.close(); } catch { /* ignore */ } settle(false); } }, 5000);
      let lastSeen = Date.now();
      const idle = window.setInterval(() => { if (Date.now() - lastSeen > 60000) { try { ws.close(); } catch { /* ignore */ } } }, 10000);
      ws.onopen = () => ws.send(JSON.stringify({ t: 'hello', v: 1, subs: this.subs() }));
      ws.onmessage = (e) => {
        lastSeen = Date.now();
        let m: any;
        try { m = JSON.parse(String(e.data)); } catch { return; }
        if (m.t === 'welcome') { welcomed = true; noteServerTime(this.base, m.serverTime); settle(true); return; }
        if (m.t === 'ping') { ws.send(JSON.stringify({ t: 'pong' })); return; }
        if (m.t === 'sync' || m.t === 'error') this.ev.onMessage(m);
      };
      ws.onerror = () => { /* close follows */ };
      ws.onclose = () => {
        clearInterval(idle);
        if (!settled) { settle(false); return; }
        if (this.stopFn === stop) { this.stopFn = null; this.wsSend = null; this.lost(); }
      };
      const stop = () => { clearInterval(idle); ws.onclose = null; try { ws.close(); } catch { /* ignore */ } };
      this.stopFn = stop;
      this.wsSend = (subs) => { if (ws.readyState === 1) ws.send(JSON.stringify({ t: 'hello', v: 1, subs })); };
    });
  }

  private async trySse(): Promise<boolean> {
    if (typeof EventSource === 'undefined') return false;
    let ticket: string;
    try { ticket = (await call<{ ticket: string }>(this.base, 'POST', '/v1/stream-ticket', { subs: this.subs() })).ticket; } catch { return false; }
    return new Promise((resolve) => {
      const es = new EventSource(`${this.base}/v1/sse?ticket=${encodeURIComponent(ticket)}`);
      let settled = false;
      const settle = (ok: boolean) => { if (!settled) { settled = true; clearTimeout(timer); resolve(ok); } };
      const timer = window.setTimeout(() => { es.close(); settle(false); }, 6000);
      es.addEventListener('ready', (e) => { noteServerTime(this.base, JSON.parse((e as MessageEvent).data).serverTime); settle(true); });
      const onMsg = (e: Event) => { try { this.ev.onMessage(JSON.parse((e as MessageEvent).data)); } catch { /* ignore */ } };
      es.addEventListener('sync', onMsg);
      es.addEventListener('error', (e) => {
        if ((e as MessageEvent).data) { onMsg(e); return; }
        // Network error: EventSource would reconnect with a spent ticket, so close and rebuild.
        es.close();
        if (!settled) { settle(false); return; }
        if (this.stopFn === stop) { this.stopFn = null; this.lost(); }
      });
      const stop = () => es.close();
      this.stopFn = stop;
    });
  }

  private async tryPoll(): Promise<boolean> {
    // First poll answers at once (wait 0) to prove the path works; then loop with long waits.
    try { await this.pollOnce(0); } catch { return false; }
    const ctl = new AbortController();
    this.stopFn = () => ctl.abort();
    const loop = async () => {
      while (!ctl.signal.aborted) {
        try { await this.pollOnce(25, ctl.signal); }
        catch (e) {
          if (ctl.signal.aborted) return;
          this.stopFn = null;
          this.lost();
          return;
        }
      }
    };
    void loop();
    return true;
  }

  private async pollOnce(wait: number, signal?: AbortSignal, only?: Sub[]) {
    const subs = only ?? this.subs();
    if (!subs.length) return;
    const r = await call<{ serverTime: string; subs: any[] }>(this.base, 'POST', '/v1/poll', { subs, wait }, undefined, signal);
    for (const s of r.subs) {
      if (s.error) this.ev.onMessage({ t: 'error', sid: s.sid, error: s.error });
      else this.ev.onMessage({ t: 'sync', sid: s.sid, seq: s.seq, rev: s.rev, items: s.items ?? [], more: !!s.more, resync: s.resync });
    }
  }
}

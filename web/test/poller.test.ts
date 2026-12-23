// The poll schedule (docs/SYNC_PROTOCOL.md 9.6): intervals, backoff, and the fast window for join and approve.
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import 'fake-indexeddb/auto';
import {
  ERROR_BACKOFF_MS, FAST_MS, HIDDEN_POLL_MS, IDLE_AFTER_MS, IDLE_POLL_MS, PollLoop, errorDelay, jitter, nextDelay,
} from '../src/sync/poller';
import { SyncEngine } from '../src/sync/engine';
import * as C from '../src/sync/crypto';

const realSleep = ((st) => (ms: number) => new Promise<void>((r) => st(r, ms)))(globalThis.setTimeout);
/** WebCrypto finishes in real time, not fake time: wait for it with the real clock. */
const until = async (cond: () => boolean) => { for (let i = 0; i < 500 && !cond(); i++) await realSleep(10); };
const mid = () => 0.5; // no jitter
const ctx = (o: Partial<Parameters<typeof nextDelay>[0]> = {}) => ({ pollMs: 4000, hidden: false, idleForMs: 0, fast: false, errors: 0, ...o });

describe('nextDelay', () => {
  it('active and visible: the relay\'s interval', () => expect(nextDelay(ctx(), mid)).toBe(4000));
  it('follows whatever interval the relay advertises', () => expect(nextDelay(ctx({ pollMs: 2500 }), mid)).toBe(2500));
  it('idle for a minute: about 15 s', () => {
    expect(nextDelay(ctx({ idleForMs: IDLE_AFTER_MS - 1 }), mid)).toBe(4000);
    expect(nextDelay(ctx({ idleForMs: IDLE_AFTER_MS }), mid)).toBe(IDLE_POLL_MS);
    expect(nextDelay(ctx({ idleForMs: 10 * 60_000, pollMs: 30_000 }), mid)).toBe(30_000); // never faster than the relay asks
  });
  it('hidden tab: about 60 s', () => expect(nextDelay(ctx({ hidden: true }), mid)).toBe(HIDDEN_POLL_MS));
  it('fast window (join or approve screen waiting): about 1.75 s', () => {
    expect(nextDelay(ctx({ fast: true }), mid)).toBe(FAST_MS);
    expect(FAST_MS).toBeGreaterThanOrEqual(1500); expect(FAST_MS).toBeLessThanOrEqual(2000);
    expect(nextDelay(ctx({ fast: true, idleForMs: 5 * 60_000 }), mid)).toBe(FAST_MS); // waiting is not idling
  });
  it('a hidden tab is not polled fast even if a screen is waiting', () => expect(nextDelay(ctx({ fast: true, hidden: true }), mid)).toBe(HIDDEN_POLL_MS));
  it('errors win over everything: backoff', () => expect(nextDelay(ctx({ fast: true, errors: 3 }), mid)).toBe(8000));
  it('jitter stays within +/-10 % so clients do not poll in step', () => {
    for (const r of [0, 0.25, 0.999]) { const d = nextDelay(ctx(), () => r); expect(d).toBeGreaterThanOrEqual(3600); expect(d).toBeLessThanOrEqual(4400); }
    expect(jitter(1000, 0.2, () => 0)).toBe(800);
    expect(jitter(1000, 0.2, () => 1)).toBe(1200);
  });
});

describe('error backoff', () => {
  it('doubles from 2 s to a 60 s ceiling', () => {
    expect(ERROR_BACKOFF_MS).toEqual([2000, 4000, 8000, 16000, 32000, 60000]);
    expect([1, 2, 3, 4, 5, 6, 7, 50].map((n) => errorDelay(n, mid))).toEqual([2000, 4000, 8000, 16000, 32000, 60000, 60000, 60000]);
  });
  it('jitters by +/-20 %', () => {
    expect(errorDelay(1, () => 0)).toBe(1600);
    expect(errorDelay(1, () => 1)).toBe(2400);
  });
});

describe('PollLoop', () => {
  beforeEach(() => vi.useFakeTimers());
  afterEach(() => vi.useRealTimers());

  const make = (over: Partial<ConstructorParameters<typeof PollLoop>[0]> = {}) => {
    const times: number[] = [];
    const state = { fail: false, hidden: false, fast: false };
    const loop = new PollLoop({
      pollOnce: async () => { times.push(Date.now()); if (state.fail) throw new Error('down'); },
      pollMs: () => 4000, hidden: () => state.hidden, fast: () => state.fast, rand: mid, ...over,
    });
    return { loop, times, state };
  };
  const gaps = (t: number[]) => t.slice(1).map((x, i) => x - t[i]);

  it('first poll at once, then every pollMs', async () => {
    const { loop, times } = make();
    loop.start();
    await vi.advanceTimersByTimeAsync(13_000);
    expect(gaps(times)).toEqual([4000, 4000, 4000]);
    expect(times.length).toBe(4);
    loop.stop();
  });

  it('on errors it backs off 2, 4, 8, 16, 32, 60, 60 s and never retries in a tight loop', async () => {
    const { loop, times, state } = make();
    state.fail = true;
    loop.start();
    await vi.advanceTimersByTimeAsync(400_000);
    expect(gaps(times).slice(0, 7)).toEqual([2000, 4000, 8000, 16000, 32000, 60000, 60000]);
    expect(Math.min(...gaps(times))).toBeGreaterThanOrEqual(2000);
    loop.stop();
  });

  it('recovers: one success resets the schedule to the normal interval', async () => {
    const { loop, times, state } = make();
    state.fail = true;
    loop.start();
    await vi.advanceTimersByTimeAsync(7000); // fails at 0, 2 s, 6 s
    state.fail = false;
    await vi.advanceTimersByTimeAsync(20_000);
    const g = gaps(times);
    expect(g.slice(0, 2)).toEqual([2000, 4000]);
    expect(g[2]).toBe(8000);          // the third failure waited 8 s
    expect(g.slice(3)).toEqual([4000, 4000, 4000]); // then healthy again
    loop.stop();
  });

  it('a nudge (focus, local edit) polls now but never closer than 400 ms to the last poll, or 1.5 s after an error', async () => {
    const { loop, times, state } = make();
    loop.start();
    await vi.advanceTimersByTimeAsync(10);
    loop.nudge(); loop.nudge(); loop.nudge();
    await vi.advanceTimersByTimeAsync(1000);
    expect(times.length).toBe(2); // one extra poll, not three
    expect(times[1] - times[0]).toBeGreaterThanOrEqual(400);
    state.fail = true;
    await vi.advanceTimersByTimeAsync(5000);
    const t = times.length;
    for (let i = 0; i < 20; i++) { loop.nudge(); await vi.advanceTimersByTimeAsync(100); }
    expect(times.length - t).toBeLessThanOrEqual(2); // 2 s of nudges after an error: at most ~1 poll per 1.5 s
    loop.stop();
  });

  it('a nudge while a poll is in flight queues exactly one more', async () => {
    let release!: () => void;
    let calls = 0;
    const loop = new PollLoop({ pollOnce: () => { calls++; return new Promise<void>((r) => { release = r; }); }, pollMs: () => 4000, hidden: () => false, fast: () => false, rand: mid });
    loop.start();
    await vi.advanceTimersByTimeAsync(10);
    loop.nudge(); loop.nudge();
    expect(calls).toBe(1);
    release();
    await vi.advanceTimersByTimeAsync(600);
    expect(calls).toBe(2);
    loop.stop();
  });

  it('idle for a minute: slows to 15 s; the next interaction brings the poll forward', async () => {
    const { loop, times } = make();
    loop.start();
    await vi.advanceTimersByTimeAsync(IDLE_AFTER_MS + 1000);
    const n = times.length;
    await vi.advanceTimersByTimeAsync(5 * IDLE_POLL_MS);
    expect(gaps(times).slice(-3)).toEqual([IDLE_POLL_MS, IDLE_POLL_MS, IDLE_POLL_MS]);
    expect(times.length - n).toBeLessThanOrEqual(6);
    const before = times.length;
    loop.activity();
    await vi.advanceTimersByTimeAsync(600);
    expect(times.length).toBe(before + 1);
    loop.stop();
  });

  it('hidden: about once a minute', async () => {
    const { loop, times, state } = make();
    state.hidden = true;
    loop.start();
    await vi.advanceTimersByTimeAsync(3 * HIDDEN_POLL_MS + 100);
    expect(gaps(times)).toEqual([HIDDEN_POLL_MS, HIDDEN_POLL_MS, HIDDEN_POLL_MS]);
    loop.stop();
  });

  it('the fast window: 1.75 s while a join or approve screen waits, normal again once it ends', async () => {
    const { loop, times, state } = make();
    loop.start();
    await vi.advanceTimersByTimeAsync(1000);
    state.fast = true; loop.nudge();
    await vi.advanceTimersByTimeAsync(10_000);
    expect(gaps(times).slice(1, 5)).toEqual([FAST_MS, FAST_MS, FAST_MS, FAST_MS]);
    state.fast = false;
    await vi.advanceTimersByTimeAsync(FAST_MS + 100);
    const g = gaps(times);
    await vi.advanceTimersByTimeAsync(9000);
    const after = gaps(times).slice(g.length);
    expect(after.every((x) => x === 4000)).toBe(true);
    loop.stop();
  });
});

// ---- the fast window in the engine: held by the join and approve screens, bounded by 5 minutes ----

describe('SyncEngine.holdFast', () => {
  beforeEach(() => vi.useFakeTimers());
  afterEach(() => vi.useRealTimers());

  it('is on while held and off when released', () => {
    const e = new SyncEngine();
    expect(e.fastHeld).toBe(false);
    const a = e.holdFast(), b = e.holdFast();
    expect(e.fastHeld).toBe(true);
    a();
    expect(e.fastHeld).toBe(true); // two screens: still waiting on the other
    b();
    expect(e.fastHeld).toBe(false);
    b(); // releasing twice is harmless
  });
  it('ends by itself after the 5-minute approval window', () => {
    const e = new SyncEngine();
    e.holdFast();
    vi.advanceTimersByTime(5 * 60_000 - 1000);
    expect(e.fastHeld).toBe(true);
    vi.advanceTimersByTime(1500);
    expect(e.fastHeld).toBe(false);
  });
  it('a shorter deadline (an expiring PIN) ends it sooner', () => {
    const e = new SyncEngine();
    e.holdFast(30_000);
    vi.advanceTimersByTime(31_000);
    expect(e.fastHeld).toBe(false);
  });
});

// ---- the joiner waiting for approval, against a relay in poll mode ----

describe('joinByPin on a poll-mode relay', () => {
  beforeEach(() => vi.useFakeTimers());
  afterEach(() => { vi.useRealTimers(); vi.unstubAllGlobals(); });

  it('asks for the answer with wait=0 about every 1.75 s (never a 20 s hold), until the answer arrives', async () => {
    const inviter = await C.generateKeyPair();
    const inviteId = C.randomId();
    const answers: { at: number; url: string }[] = [];
    let linkReady = false;
    let kHsPromise: Promise<Uint8Array> | null = null;
    const relay = 'http://pinpoll-relay';
    const fetchMock = vi.fn(async (url: string, init?: RequestInit) => {
      const u = String(url).replace(relay, '');
      const json = (status: number, b?: unknown) => new Response(b === undefined ? null : JSON.stringify(b), { status });
      if (u === '/v1/config') return json(200, { push: 'poll', pollMs: 4000 });
      if (u === '/v1/pins/claim') {
        const joiner = JSON.parse(String(init!.body)).eph as string;
        kHsPromise = C.pinKeys(inviter, joiner, inviter.pub, joiner, inviteId).then((k) => k.kHs);
        return json(200, { inviteId, claim: C.b64u(C.randomBytes(32)), kind: 'team', eph: inviter.pub, expiresAt: new Date(Date.now() + 5 * 60_000).toISOString() });
      }
      if (u.startsWith(`/v1/pins/${inviteId}/intro`)) return json(200, {});
      if (u.startsWith(`/v1/pins/${inviteId}/answer`)) {
        answers.push({ at: Date.now(), url: u });
        if (!linkReady) return json(204);
        const kHs = await kHsPromise!;
        const sealed = await C.seal(kHs, C.utf8(JSON.stringify({ v: 1, t: 'team', s: C.randomId(), e: 1, k: C.b64u(C.randomBytes(32)), i: C.b64u(C.randomBytes(16)), r: '' })), C.pinInfo(inviteId));
        return json(200, sealed);
      }
      return json(500, { error: 'stop here' }); // the join after the answer is out of scope: it ends the test
    });
    vi.stubGlobal('fetch', fetchMock);
    const e = new SyncEngine();
    const done = e.joinByPin('123456', () => {}, relay).catch((x) => x);
    await until(() => answers.length > 0); // key generation, claim and intro, in real time
    const t0 = answers[0].at;
    await vi.advanceTimersByTimeAsync(10_000);
    expect(answers.length).toBeGreaterThanOrEqual(5);
    expect(answers.length).toBeLessThanOrEqual(7); // 10 s / 1.75 s
    void t0;
    for (const a of answers) expect(a.url).toContain('wait=0');
    const gap = answers.slice(1).map((a, i) => a.at - answers[i].at);
    for (const g of gap) { expect(g).toBeGreaterThanOrEqual(1500); expect(g).toBeLessThanOrEqual(2000); }
    const before = answers.length;
    linkReady = true;
    await vi.advanceTimersByTimeAsync(2100);
    await until(() => answers.length > before);
    expect(answers.length).toBe(before + 1); // the answer came on the next ask, and the waiting stopped
    await vi.advanceTimersByTimeAsync(10_000);
    expect(answers.length).toBe(before + 1);
    await done;
  });

  it('a live relay still holds the request for up to 20 s (unchanged)', async () => {
    const inviter = await C.generateKeyPair();
    const inviteId = C.randomId();
    const relay = 'http://pinlive-relay';
    const seen: string[] = [];
    vi.stubGlobal('fetch', vi.fn(async (url: string, init?: RequestInit) => {
      const u = String(url).replace(relay, '');
      const json = (status: number, b?: unknown) => new Response(b === undefined ? null : JSON.stringify(b), { status });
      if (u === '/v1/config') return json(404, { error: 'not_found' }); // an older relay
      if (u === '/v1/pins/claim') return json(200, { inviteId, claim: C.b64u(C.randomBytes(32)), kind: 'team', eph: inviter.pub, expiresAt: new Date(Date.now() + 60_000).toISOString() });
      if (u.includes('/intro')) return json(200, {});
      if (u.includes('/answer')) { seen.push(u); return json(403, { error: 'pin_denied' }); }
      return json(500, {});
    }));
    const e = new SyncEngine();
    await expect(e.joinByPin('123456', () => {}, relay)).rejects.toThrow(/said no/);
    expect(seen[0]).toContain('wait=20');
  });
});

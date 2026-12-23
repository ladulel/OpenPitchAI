// Push mode (docs/SYNC_PROTOCOL.md 9.6): the client follows what the relay advertises; no answer means live.
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { LIVE, fetchPushConfig, forgetPushConfig, parseConfig, refreshPushConfig, resolvePushConfig } from '../src/sync/pushmode';
import { RelayConnection, type PushMessage, type Sub } from '../src/sync/transport';

const reply = (status: number, body: unknown) => async () => new Response(typeof body === 'string' ? body : JSON.stringify(body), { status, headers: { 'content-type': 'application/json' } });

describe('parseConfig', () => {
  it('missing, odd or unknown means live', () => {
    for (const j of [null, undefined, {}, 'poll', 42, { push: 'live' }, { push: 'carrier-pigeon' }, { pollMs: 1000 }]) expect(parseConfig(j).push).toBe('live');
  });
  it('poll is taken, with the advertised interval clamped to 1 to 60 s and defaulted to 4 s', () => {
    expect(parseConfig({ push: 'poll', pollMs: 2500 })).toEqual({ push: 'poll', pollMs: 2500 });
    expect(parseConfig({ push: 'poll' })).toEqual({ push: 'poll', pollMs: 4000 });
    expect(parseConfig({ push: 'poll', pollMs: 5 }).pollMs).toBe(1000);
    expect(parseConfig({ push: 'poll', pollMs: 9e9 }).pollMs).toBe(60000);
    expect(parseConfig({ push: 'poll', pollMs: 'soon' }).pollMs).toBe(4000);
  });
  it('ignores fields it does not know', () => {
    expect(parseConfig({ push: 'poll', pollMs: 3000, version: '9.9', transports: ['poll'], future: true })).toEqual({ push: 'poll', pollMs: 3000 });
  });
});

describe('resolvePushConfig', () => {
  beforeEach(() => forgetPushConfig());

  it('an old relay (404) is live', async () => {
    expect(await resolvePushConfig('http://old', reply(404, { error: 'not_found' }) as any)).toEqual(LIVE);
  });
  it('an unreachable relay with nothing cached is live', async () => {
    expect(await resolvePushConfig('http://down', (async () => { throw new TypeError('fetch failed'); }) as any)).toEqual(LIVE);
  });
  it('a poll relay is poll, and the answer is kept for the next start (no second request)', async () => {
    const f = vi.fn(reply(200, { push: 'poll', pollMs: 3000, version: '1.1.0' }));
    expect(await resolvePushConfig('http://p', f as any)).toEqual({ push: 'poll', pollMs: 3000 });
    expect(await resolvePushConfig('http://p', f as any)).toEqual({ push: 'poll', pollMs: 3000 });
    expect(f).toHaveBeenCalledTimes(1);
    expect((f.mock.calls as any[])[0][0]).toBe('http://p/v1/config');
  });
  it('a struggling host (5xx, timeout) keeps the last known mode instead of flipping to live', async () => {
    await resolvePushConfig('http://s', reply(200, { push: 'poll', pollMs: 4000 }) as any);
    expect((await refreshPushConfig('http://s', reply(503, 'busy') as any)).push).toBe('poll');
    expect((await refreshPushConfig('http://s', (async () => { throw new Error('timeout'); }) as any)).push).toBe('poll');
    // but a clear "no such endpoint" is an answer: the relay was replaced by one that is live
    expect((await refreshPushConfig('http://s', reply(404, '') as any)).push).toBe('live');
  });
  it('a refresh sees a relay that switched mode', async () => {
    await resolvePushConfig('http://m', reply(200, { push: 'live', pollMs: 4000 }) as any);
    expect((await refreshPushConfig('http://m', reply(200, { push: 'poll', pollMs: 4000 }) as any)).push).toBe('poll');
  });
  it('fetchPushConfig never throws', async () => {
    expect(await fetchPushConfig('http://x', (async () => { throw new Error('boom'); }) as any)).toBeNull();
  });
});

// ---- RelayConnection picks its transport from the advertised mode ----

class FakeWS {
  static made: string[] = [];
  onopen: any; onclose: any; onerror: any; onmessage: any; readyState = 0;
  constructor(url: string) { FakeWS.made.push(url); setTimeout(() => { this.onclose?.(); }, 0); }
  send() {} close() {}
}

function installBrowserStubs() {
  const win: any = new EventTarget();
  win.setTimeout = globalThis.setTimeout.bind(globalThis);
  win.clearTimeout = globalThis.clearTimeout.bind(globalThis);
  win.setInterval = globalThis.setInterval.bind(globalThis);
  win.clearInterval = globalThis.clearInterval.bind(globalThis);
  const doc: any = new EventTarget();
  doc.visibilityState = 'visible';
  vi.stubGlobal('window', win);
  vi.stubGlobal('document', doc);
  vi.stubGlobal('WebSocket', FakeWS);
  vi.stubGlobal('EventSource', undefined);
  return { win, doc };
}

describe('RelayConnection mode selection', () => {
  let calls: { url: string; body?: any }[];
  let states: string[];
  let pushed: PushMessage[];
  const sub: Sub = { sid: 's'.repeat(22), mid: 'm'.repeat(22), tok: 't'.repeat(43), since: 0, rev: 0 };

  function relayFetch(config: { status: number; body?: unknown }) {
    return vi.fn(async (url: string, init?: RequestInit) => {
      const u = String(url);
      calls.push({ url: u, body: init?.body ? JSON.parse(String(init.body)) : undefined });
      if (u.endsWith('/v1/config')) return new Response(JSON.stringify(config.body ?? {}), { status: config.status });
      if (u.endsWith('/v1/poll')) {
        const wait = init?.body ? JSON.parse(String(init.body)).wait : 0;
        if (wait > 0) await new Promise((r) => setTimeout(r, wait * 1000)); // a live relay holds a long-poll
      }
      if (u.endsWith('/v1/poll')) return new Response(JSON.stringify({ serverTime: new Date().toISOString(), subs: [{ sid: sub.sid, seq: 5, rev: 2, items: [{ id: 'x' }], more: false }] }), { status: 200 });
      return new Response('{}', { status: 404 });
    });
  }
  const start = (base: string, forced: any = null) => {
    const c = new RelayConnection(base, () => [sub], { onMessage: (m) => pushed.push(m), onState: (s, t) => states.push(`${s}:${t}`) }, forced);
    c.start();
    return c;
  };

  beforeEach(() => { vi.useFakeTimers(); forgetPushConfig(); installBrowserStubs(); calls = []; states = []; pushed = []; FakeWS.made = []; });
  afterEach(() => { vi.useRealTimers(); vi.unstubAllGlobals(); });

  it('config missing (an older relay): today\'s live behaviour, WebSocket first, no polling', async () => {
    vi.stubGlobal('fetch', relayFetch({ status: 404 }));
    const c = start('http://old-relay');
    await vi.advanceTimersByTimeAsync(50);
    expect(FakeWS.made).toEqual(['ws://old-relay/v1/ws']);
    expect(c.polling).toBe(false);
    // (no WebSocket or EventSource in this test, so it falls through to the held long-poll, as today)
    expect(calls.some((x) => x.url.endsWith('/v1/poll') && x.body?.wait === 25)).toBe(true);
    c.stop();
  });

  it('push: "poll": no WebSocket, no stream; short polls with wait 0 deliver the news', async () => {
    vi.stubGlobal('fetch', relayFetch({ status: 200, body: { push: 'poll', pollMs: 4000, version: '1.1.0' } }));
    const c = start('http://poll-relay');
    await vi.advanceTimersByTimeAsync(50);
    expect(c.polling).toBe(true);
    expect(c.transport).toBe('poll');
    expect(FakeWS.made).toEqual([]);
    expect(calls.map((x) => x.url)).not.toContain('http://poll-relay/v1/stream-ticket');
    const polls = calls.filter((x) => x.url.endsWith('/v1/poll'));
    expect(polls.length).toBe(1);
    expect(polls[0].body.wait).toBe(0);
    expect(pushed[0]).toMatchObject({ t: 'sync', sid: sub.sid, seq: 5, items: [{ id: 'x' }] });
    expect(states).toContain('live:poll');
    // the next poll comes about pollMs later, not sooner
    await vi.advanceTimersByTimeAsync(3000);
    expect(calls.filter((x) => x.url.endsWith('/v1/poll')).length).toBe(1);
    await vi.advanceTimersByTimeAsync(1500);
    expect(calls.filter((x) => x.url.endsWith('/v1/poll')).length).toBe(2);
    c.stop();
  });

  it('?transport=ws on a poll relay still polls: the relay cannot hold a socket', async () => {
    vi.stubGlobal('fetch', relayFetch({ status: 200, body: { push: 'poll', pollMs: 4000 } }));
    const c = start('http://poll-relay2', 'ws');
    await vi.advanceTimersByTimeAsync(50);
    expect(FakeWS.made).toEqual([]);
    expect(c.polling).toBe(true);
    c.stop();
  });

  it('a nudge (local edit, join, approve) polls at once; a hold on the fast window polls about every 1.75 s', async () => {
    vi.stubGlobal('fetch', relayFetch({ status: 200, body: { push: 'poll', pollMs: 4000 } }));
    let fast = false;
    const c = new RelayConnection('http://poll-relay3', () => [sub], { onMessage: () => {}, onState: () => {} }, null, () => fast);
    c.start();
    await vi.advanceTimersByTimeAsync(50);
    const n = () => calls.filter((x) => x.url.endsWith('/v1/poll')).length;
    expect(n()).toBe(1);
    c.nudge();
    await vi.advanceTimersByTimeAsync(600);
    expect(n()).toBe(2);
    fast = true; c.nudge();
    await vi.advanceTimersByTimeAsync(600);
    const before = n();
    await vi.advanceTimersByTimeAsync(10_000);
    const inTen = n() - before;
    expect(inTen).toBeGreaterThanOrEqual(5); expect(inTen).toBeLessThanOrEqual(6); // 10 s / ~1.75 s
    c.stop();
  });

  it('a hidden tab polls about once a minute; coming back polls at once', async () => {
    vi.stubGlobal('fetch', relayFetch({ status: 200, body: { push: 'poll', pollMs: 4000 } }));
    const c = start('http://poll-relay4');
    await vi.advanceTimersByTimeAsync(50);
    const n = () => calls.filter((x) => x.url.endsWith('/v1/poll')).length;
    (document as any).visibilityState = 'hidden';
    await vi.advanceTimersByTimeAsync(5000); // the poll already scheduled still happens
    const base = n();
    await vi.advanceTimersByTimeAsync(40_000);
    expect(n()).toBe(base);
    (document as any).visibilityState = 'visible';
    document.dispatchEvent(new Event('visibilitychange'));
    await vi.advanceTimersByTimeAsync(600);
    expect(n()).toBe(base + 1);
    c.stop();
  });

  it('stop() ends the loop: no more requests', async () => {
    vi.stubGlobal('fetch', relayFetch({ status: 200, body: { push: 'poll', pollMs: 1000 } }));
    const c = start('http://poll-relay5');
    await vi.advanceTimersByTimeAsync(50);
    c.stop();
    const n0 = calls.length;
    await vi.advanceTimersByTimeAsync(30_000);
    expect(calls.length).toBe(n0);
    expect(c.polling).toBe(false);
  });
});

'use strict';
const test = require('node:test');
const assert = require('node:assert/strict');
const http = require('http');
const WebSocket = require('ws');
const H = require('./helpers');

const sub = (t, dev, since = 0, rev = 0) => ({ sid: t.sid, mid: dev.mid, tok: dev.tok, since, rev });
const timed = async (fn) => { const t0 = Date.now(); const r = await fn(); return { r, ms: Date.now() - t0 }; };
const QUICK = 500;

// ---- default (live) mode is unchanged ----

test('live mode (the default): /v1/config says live, and long-poll still holds', async () => {
  const R = await H.startRelay();
  try {
    const c = await H.call(R.base, 'GET', '/v1/config', { headers: { origin: 'http://allowed.test' } });
    assert.equal(c.status, 200);
    assert.equal(c.body.push, 'live');
    assert.equal(c.body.pollMs, 4000);
    assert.equal(c.body.version, R.cfg.version);
    assert.deepEqual(c.body.transports, ['ws', 'sse', 'poll']);
    assert.match(c.headers.get('cache-control'), /public, max-age=\d+/);
    assert.equal(c.headers.get('access-control-allow-origin'), 'http://allowed.test');
    const h = await H.call(R.base, 'GET', '/healthz');
    assert.equal(h.body.push, 'live');
    const i = await H.call(R.base, 'GET', '/v1/info');
    assert.deepEqual(i.body.transports, ['ws', 'sse', 'poll']);
    const t = await H.createTeam(R.base);
    const first = await H.call(R.base, 'POST', '/v1/poll', { body: { subs: [sub(t, t.admin)], wait: 0 } });
    const s = first.body.subs[0];
    const { ms } = await timed(() => H.call(R.base, 'POST', '/v1/poll', { body: { subs: [sub(t, t.admin, s.seq, s.rev)], wait: 1 } }));
    assert.ok(ms >= 900, `live long-poll should hold ~1 s, took ${ms} ms`);
  } finally { await R.stop(); }
});

test('an unknown PUSH_MODE falls back to live, and POLL_MS is clamped', async () => {
  const R = await H.startRelay({ PUSH_MODE: 'banana', POLL_MS: '5' });
  try {
    const c = await H.call(R.base, 'GET', '/v1/config');
    assert.equal(c.body.push, 'live');
    assert.equal(c.body.pollMs, 1000);
  } finally { await R.stop(); }
});

// ---- poll mode ----

test('poll mode: /v1/config and /healthz advertise it', async () => {
  const R = await H.startRelay({ PUSH_MODE: 'poll', POLL_MS: '2500' });
  try {
    const c = await H.call(R.base, 'GET', '/v1/config');
    assert.equal(c.status, 200);
    assert.deepEqual({ push: c.body.push, pollMs: c.body.pollMs }, { push: 'poll', pollMs: 2500 });
    assert.deepEqual(c.body.transports, ['poll']);
    assert.ok(c.body.version);
    assert.match(c.headers.get('cache-control'), /public/);
    const h = await H.call(R.base, 'GET', '/healthz');
    assert.equal(h.body.push, 'poll');
    assert.equal(h.body.pollMs, 2500);
    assert.equal((await H.call(R.base, 'GET', '/v1/info')).body.push, 'poll');
    assert.equal((await H.call(R.base, 'GET', '/v1/config', { headers: { origin: 'https://evil.example' } })).status, 403);
  } finally { await R.stop(); }
});

test('poll mode: no push endpoint holds a connection (each answers in under 500 ms)', async () => {
  const R = await H.startRelay({ PUSH_MODE: 'poll' });
  try {
    const t = await H.createTeam(R.base);
    const s0 = (await H.call(R.base, 'POST', '/v1/poll', { body: { subs: [sub(t, t.admin)], wait: 25 } })).body.subs[0];
    assert.equal(s0.items.length, 1, 'current state comes back at once');

    // long-poll with nothing new and a long wait: answered at once with an empty result
    const lp = await timed(() => H.call(R.base, 'POST', '/v1/poll', { body: { subs: [sub(t, t.admin, s0.seq, s0.rev)], wait: 25 } }));
    assert.ok(lp.ms < QUICK, `long-poll took ${lp.ms} ms`);
    assert.equal(lp.r.body.subs[0].items.length, 0);
    assert.equal(lp.r.body.subs[0].seq, s0.seq);

    // news shows up on the next ask
    await H.call(R.base, 'PUT', `/v1/spaces/${t.sid}/items/${H.rnd(16)}`, { dev: t.admin, body: H.sealed() });
    const next = await H.call(R.base, 'POST', '/v1/poll', { body: { subs: [sub(t, t.admin, s0.seq, s0.rev)], wait: 25 } });
    assert.equal(next.body.subs[0].items.length, 1);

    // SSE: one answer, then the response ends
    const tk = await H.call(R.base, 'POST', '/v1/stream-ticket', { body: { subs: [sub(t, t.admin)] } });
    const sse = await timed(() => new Promise((resolve, reject) => {
      http.get(`${R.base}/v1/sse?ticket=${tk.body.ticket}`, (res) => {
        let body = '';
        res.on('data', (d) => { body += d; });
        res.on('end', () => resolve({ status: res.statusCode, type: res.headers['content-type'], body }));
        res.on('error', reject);
      }).on('error', reject);
    }));
    assert.ok(sse.ms < QUICK, `SSE took ${sse.ms} ms and was closed by the server`);
    assert.equal(sse.r.status, 200);
    assert.match(sse.r.type, /text\/event-stream/);
    assert.match(sse.r.body, /event: ready/);
    assert.match(sse.r.body, /event: sync/);
    assert.ok(sse.r.body.includes(t.sid));
    assert.equal((await H.call(R.base, 'GET', `/v1/sse?ticket=${tk.body.ticket}`)).status, 410, 'tickets are still single use');

    // WebSocket upgrade: refused at once
    const ws = await timed(() => new Promise((resolve) => {
      const w = new WebSocket(R.base.replace('http', 'ws') + '/v1/ws', { headers: { origin: 'http://allowed.test' } });
      w.on('unexpected-response', (q, r) => resolve({ refused: r.statusCode }));
      w.on('open', () => { w.close(); resolve({ refused: 0 }); });
      w.on('error', () => resolve({ refused: -1 }));
    }));
    assert.ok(ws.ms < QUICK, `WS refusal took ${ws.ms} ms`);
    assert.equal(ws.r.refused, 501);

    // PIN answer with a long wait: 204 at once, then the answer once approved
    const created = await H.call(R.base, 'POST', `/v1/spaces/${t.sid}/pins`, { dev: t.admin, body: { eph: H.rnd(65) } });
    const claim = await H.call(R.base, 'POST', '/v1/pins/claim', { body: { pin: created.body.pin, eph: H.rnd(65) } });
    assert.equal(claim.status, 200);
    const ask = () => H.call(R.base, 'GET', `/v1/pins/${claim.body.inviteId}/answer?claim=${claim.body.claim}&wait=20`);
    const waiting = await timed(ask);
    assert.equal(waiting.r.status, 204);
    assert.ok(waiting.ms < QUICK, `PIN answer took ${waiting.ms} ms`);
    const info = await H.call(R.base, 'GET', `/v1/spaces/${t.sid}`, { dev: t.admin });
    assert.equal(info.body.pendingClaims.length, 1, 'the inviter sees the claim by polling');
    const ans = await H.call(R.base, 'POST', `/v1/spaces/${t.sid}/pins/${created.body.inviteId}/answer`, { dev: t.admin, body: { nonce: H.rnd(12), ct: H.rnd(80) } });
    assert.equal(ans.status, 200);
    const got = await timed(ask);
    assert.equal(got.r.status, 200);
    assert.ok(got.ms < QUICK);
  } finally { await R.stop(); }
});

test('poll mode: a burst of 50 concurrent polls all answer quickly', async () => {
  const R = await H.startRelay({ PUSH_MODE: 'poll' });
  try {
    const teams = await Promise.all(Array.from({ length: 10 }, () => H.createTeam(R.base)));
    const calls = Array.from({ length: 50 }, (_, i) => {
      const t = teams[i % teams.length];
      return timed(() => H.call(R.base, 'POST', '/v1/poll', { body: { subs: [sub(t, t.admin, 1, 0)], wait: 25 } }));
    });
    const out = await Promise.all(calls);
    const worst = Math.max(...out.map((o) => o.ms));
    for (const o of out) assert.equal(o.r.status, 200);
    assert.ok(worst < QUICK, `slowest of 50 concurrent polls: ${worst} ms`);
    // 50 more on /healthz and /v1/config at the same time
    const mixed = await Promise.all(Array.from({ length: 50 }, (_, i) => timed(() => H.call(R.base, 'GET', i % 2 ? '/healthz' : '/v1/config'))));
    assert.ok(Math.max(...mixed.map((o) => o.ms)) < QUICK);
  } finally { await R.stop(); }
});

test('poll mode: /v1/config is not rate limited, other requests keep the roomier poll-mode default', async () => {
  const R = await H.startRelay({ PUSH_MODE: 'poll' });
  try {
    assert.equal(R.cfg.rates.any.n, 1200);
    const live = await H.startRelay();
    try { assert.equal(live.cfg.rates.any.n, 240); } finally { await live.stop(); }
    const R2 = await H.startRelay({ PUSH_MODE: 'poll', RATE_ANY_PER_MIN: '5' });
    try {
      for (let i = 0; i < 20; i++) assert.equal((await H.call(R2.base, 'GET', '/v1/config')).status, 200);
      let limited = false;
      for (let i = 0; i < 10; i++) if ((await H.call(R2.base, 'GET', '/v1/info')).status === 429) limited = true;
      assert.ok(limited);
    } finally { await R2.stop(); }
  } finally { await R.stop(); }
});

'use strict';
const test = require('node:test');
const assert = require('node:assert/strict');
const http = require('http');
const WebSocket = require('ws');
const H = require('./helpers');
const { createServer } = require('../src/server');
const { loadConfig } = require('../src/config');

let R;
test.before(async () => { R = await H.startRelay(); });
test.after(async () => { await R.stop(); });

const put = (base, sid, iid, dev, body) => H.call(base, 'PUT', `/v1/spaces/${sid}/items/${iid}`, { dev, body });
const sub = (t, dev, since = 0, rev = 0) => ({ sid: t.sid, mid: dev.mid, tok: dev.tok, since, rev });

function wsClient(base, origin) {
  const ws = new WebSocket(base.replace('http', 'ws') + '/v1/ws', origin ? { headers: { origin } } : undefined);
  const inbox = [];
  const waiters = [];
  ws.on('message', (d) => {
    const m = JSON.parse(String(d));
    inbox.push(m);
    for (const w of [...waiters]) if (w.pred(m)) { waiters.splice(waiters.indexOf(w), 1); w.resolve(m); }
  });
  const next = (pred, ms = 3000) => {
    const hit = inbox.find(pred);
    if (hit) { inbox.splice(inbox.indexOf(hit), 1); return Promise.resolve(hit); }
    return new Promise((resolve, reject) => {
      const w = { pred, resolve: (m) => { inbox.splice(inbox.indexOf(m), 1); clearTimeout(timer); resolve(m); } };
      const timer = setTimeout(() => reject(new Error('timeout waiting for ws message')), ms);
      waiters.push(w);
    });
  };
  return { ws, next, open: new Promise((res, rej) => { ws.on('open', res); ws.on('error', rej); ws.on('unexpected-response', (q, r) => rej(new Error(`http ${r.statusCode}`))); }) };
}

test('WebSocket: hello, initial sync, live push, removal error', async () => {
  const t = await H.createTeam(R.base);
  const { dev: bob } = await H.join(R.base, t.sid, t.invite);
  const c = wsClient(R.base, 'http://allowed.test');
  await c.open;
  c.ws.send(JSON.stringify({ t: 'hello', v: 1, subs: [sub(t, bob)] }));
  await c.next((m) => m.t === 'welcome');
  const first = await c.next((m) => m.t === 'sync');
  assert.equal(first.items.length, 2, 'two profiles');
  const iid = H.rnd(16);
  await put(R.base, t.sid, iid, t.admin, H.sealed());
  const pushed = await c.next((m) => m.t === 'sync' && m.items.some((i) => i.id === iid));
  assert.ok(pushed.items[0].ct);
  await H.call(R.base, 'POST', `/v1/spaces/${t.sid}/rotate`, {
    dev: t.admin, body: { newEpoch: 2, remove: [bob.mid], ladder: { nonce: H.rnd(12), ct: H.rnd(48) }, wraps: [] },
  });
  const err = await c.next((m) => m.t === 'error');
  assert.equal(err.error, 'removed');
  c.ws.close();
});

test('WebSocket from a foreign origin is refused', async () => {
  const c = wsClient(R.base, 'https://evil.example');
  await assert.rejects(c.open);
});

test('SSE: ticket, padding, ready, sync and push', async () => {
  const t = await H.createTeam(R.base);
  const tk = await H.call(R.base, 'POST', '/v1/stream-ticket', { body: { subs: [sub(t, t.admin)] } });
  assert.equal(tk.status, 200);
  const events = [];
  let resolveWaiter;
  const req = http.get(`${R.base}/v1/sse?ticket=${tk.body.ticket}`, (res) => {
    assert.equal(res.headers['content-type'], 'text/event-stream; charset=utf-8');
    assert.equal(res.headers['x-accel-buffering'], 'no');
    let buf = '';
    res.on('data', (d) => {
      buf += d;
      let i;
      while ((i = buf.indexOf('\n\n')) >= 0) {
        const block = buf.slice(0, i);
        buf = buf.slice(i + 2);
        const ev = /^event: (.*)$/m.exec(block);
        const data = /^data: (.*)$/m.exec(block);
        if (ev && data) { events.push({ type: ev[1], data: JSON.parse(data[1]) }); resolveWaiter && resolveWaiter(); }
      }
    });
  });
  const until = async (pred) => {
    for (let i = 0; i < 60; i++) {
      const hit = events.find(pred);
      if (hit) return hit;
      await new Promise((r) => { resolveWaiter = r; setTimeout(r, 100); });
    }
    throw new Error('timeout');
  };
  await until((e) => e.type === 'ready');
  await until((e) => e.type === 'sync');
  const iid = H.rnd(16);
  await put(R.base, t.sid, iid, t.admin, H.sealed());
  await until((e) => e.type === 'sync' && e.data.items.some((x) => x.id === iid));
  req.destroy();
  const reuse = await H.call(R.base, 'GET', `/v1/sse?ticket=${tk.body.ticket}`);
  assert.equal(reuse.status, 410, 'tickets are single use');
});

test('long-poll returns at once with news, and waits for a change otherwise', async () => {
  const t = await H.createTeam(R.base);
  const now = await H.call(R.base, 'POST', '/v1/poll', { body: { subs: [sub(t, t.admin)], wait: 10 } });
  assert.equal(now.body.subs[0].items.length, 1);
  const { seq, rev } = now.body.subs[0];
  const started = Date.now();
  const pending = H.call(R.base, 'POST', '/v1/poll', { body: { subs: [sub(t, t.admin, seq, rev)], wait: 10 } });
  await H.wait(200);
  await put(R.base, t.sid, H.rnd(16), t.admin, H.sealed());
  const r = await pending;
  assert.equal(r.body.subs[0].items.length, 1);
  assert.ok(Date.now() - started < 5000);
  const quiet = await H.call(R.base, 'POST', '/v1/poll', { body: { subs: [sub(t, t.admin, r.body.subs[0].seq, r.body.subs[0].rev)], wait: 1 } });
  assert.equal(quiet.body.subs[0].items.length, 0);
  const bad = await H.call(R.base, 'POST', '/v1/poll', { body: { subs: [{ ...sub(t, t.admin), tok: H.rnd(32) }], wait: 1 } });
  assert.equal(bad.body.subs[0].error, 'unauthorized');
});

test('two relay processes on one data directory see each other\'s writes (Passenger may run several)', async () => {
  const cfg = loadConfig({ DATA_DIR: R.dataDir, WEB_ORIGINS: 'http://allowed.test', TRUST_PROXY: '0', WATCH_MS: '100' });
  const { server: s2 } = createServer(cfg);
  await new Promise((r) => s2.listen(0, '127.0.0.1', r));
  const base2 = `http://127.0.0.1:${s2.address().port}`;
  try {
    const t = await H.createTeam(R.base);
    const c = wsClient(base2);
    await c.open;
    c.ws.send(JSON.stringify({ t: 'hello', v: 1, subs: [sub(t, t.admin)] }));
    await c.next((m) => m.t === 'sync');
    const iid = H.rnd(16);
    await put(R.base, t.sid, iid, t.admin, H.sealed());
    const m = await c.next((x) => x.t === 'sync' && x.items.some((i) => i.id === iid));
    assert.ok(m);
    // A write through the second process is visible through the first.
    const iid2 = H.rnd(16);
    assert.equal((await put(base2, t.sid, iid2, t.admin, H.sealed())).status, 200);
    const ch = await H.call(R.base, 'GET', `/v1/spaces/${t.sid}/changes?since=0`, { dev: t.admin });
    assert.ok(ch.body.items.some((i) => i.id === iid2));
    c.ws.close();
  } finally {
    await new Promise((r) => { s2.close(r); s2.closeAllConnections?.(); });
  }
});

test('PIN claims are rate limited per address', async () => {
  const L = await H.startRelay({ RATE_PIN_CLAIM: '3' });
  try {
    const codes = [];
    for (let i = 0; i < 4; i++) codes.push((await H.call(L.base, 'POST', '/v1/pins/claim', { body: { pin: '000000', eph: H.rnd(65) } })).status);
    assert.deepEqual(codes, [404, 404, 404, 429]);
  } finally { await L.stop(); }
});

test('expired tombstones are pruned and an old cursor gets resync', async () => {
  const L = await H.startRelay({ RETAIN_TOMBSTONE_DAYS: '0' });
  try {
    const t = await H.createTeam(L.base);
    const a = H.rnd(16);
    await put(L.base, t.sid, a, t.admin, H.sealed());
    const c1 = await H.call(L.base, 'GET', `/v1/spaces/${t.sid}/changes?since=0`, { dev: t.admin });
    await H.call(L.base, 'DELETE', `/v1/spaces/${t.sid}/items/${a}`, { dev: t.admin, body: { updatedAt: H.iso(Date.now() + 5) } });
    await H.wait(20);
    L.relay.sweep();
    const c2 = await H.call(L.base, 'GET', `/v1/spaces/${t.sid}/changes?since=${c1.body.seq}`, { dev: t.admin });
    assert.equal(c2.body.resync, true);
    assert.ok(!c2.body.items.some((i) => i.id === a));
  } finally { await L.stop(); }
});

test('space creation is rate limited per address', async () => {
  const L = await H.startRelay({ RATE_CREATE_PER_HOUR: '2' });
  try {
    await H.createTeam(L.base);
    await H.createTeam(L.base);
    await assert.rejects(H.createTeam(L.base), /429/);
  } finally { await L.stop(); }
});

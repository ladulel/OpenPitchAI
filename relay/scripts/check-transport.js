#!/usr/bin/env node
'use strict';
// After deploying: checks that the relay is reachable through the host's proxy and which live transports work.
// It first reads GET /v1/config. A relay in poll mode (PUSH_MODE=poll, for hosts that cannot hold connections) is
// not asked for WebSocket, SSE or long-poll; instead 20 sequential polls and a burst of 10 parallel ones are timed
// and the median and p95 latency are reported.
//   node scripts/check-transport.js https://sync.futurestarsjuba.org https://pitch.futurestarsjuba.org
// It creates one throwaway "pair" space (random ids, random bytes, nothing personal) and leaves it at the end,
// which deletes the now-empty space.
const http = require('http');
const https = require('https');
const crypto = require('crypto');
const WebSocket = require('ws');

const base = (process.argv[2] || process.env.RELAY_URL || 'http://127.0.0.1:8787').replace(/\/+$/, '');
const origin = process.argv[3] || process.env.WEB_ORIGIN || 'http://localhost:4173';
const b64u = (b) => Buffer.from(b).toString('base64url');
const rnd = (n) => b64u(crypto.randomBytes(n));
const hash = (s) => crypto.createHash('sha256').update(Buffer.from(s, 'base64url')).digest('hex');
const iso = () => new Date().toISOString();
const results = [];
const ok = (name, detail) => { results.push([true, name, detail]); console.log(`  ok    ${name}${detail ? ` (${detail})` : ''}`); };
const bad = (name, detail) => { results.push([false, name, detail]); console.log(`  FAIL  ${name}${detail ? ` (${detail})` : ''}`); };

async function call(method, p, body, dev) {
  const headers = { origin };
  if (body !== undefined) headers['content-type'] = 'application/json';
  if (dev) headers.authorization = `Bearer ${dev.mid}.${dev.tok}`;
  const r = await fetch(base + p, { method, headers, body: body === undefined ? undefined : JSON.stringify(body) });
  const text = await r.text();
  let json = null; try { json = JSON.parse(text); } catch { json = text; }
  return { status: r.status, body: json, headers: r.headers };
}
const sealed = (type = 'item') => ({ type, epoch: 1, nonce: rnd(12), ct: rnd(80), updatedAt: iso() });

async function main() {
  console.log(`Relay ${base}, web origin ${origin}\n`);
  const t0 = Date.now();
  const h = await call('GET', '/healthz').catch((e) => ({ status: 0, body: String(e) }));
  if (h.status !== 200) { bad('health', `${h.status} ${JSON.stringify(h.body).slice(0, 200)}`); return finish(); }
  ok('health', `${Date.now() - t0} ms, version ${h.body.version ?? '?'}`);
  const cors = h.headers.get('access-control-allow-origin');
  (await call('OPTIONS', '/v1/spaces')).status < 300 ? ok('CORS preflight') : bad('CORS preflight', 'check WEB_ORIGINS');
  if (cors && cors !== origin) bad('CORS origin', `relay allows ${cors}, expected ${origin}: set WEB_ORIGINS`);

  const cfgRes = await call('GET', '/v1/config').catch(() => ({ status: 0 }));
  const mode = cfgRes.status === 200 && cfgRes.body?.push === 'poll' ? 'poll' : 'live';
  if (cfgRes.status === 200) ok('advertised push mode', `${cfgRes.body.push ?? 'live'}${mode === 'poll' ? `, poll every ${cfgRes.body.pollMs} ms` : ''}, relay ${cfgRes.body.version ?? '?'}`);
  else ok('advertised push mode', `no /v1/config (HTTP ${cfgRes.status}): an older relay, clients assume live`);

  const dev = { mid: rnd(16), tok: rnd(32) };
  const sid = rnd(16);
  const c = await call('POST', '/v1/spaces', { kind: 'pair', spaceId: sid, memberId: dev.mid, tokenHash: hash(dev.tok), inviteHash: hash(rnd(16)), profile: sealed('profile') });
  if (c.status !== 201) { bad('create test space', `${c.status} ${JSON.stringify(c.body)}`); return finish(); }
  ok('create test space');
  const sub = { sid, mid: dev.mid, tok: dev.tok, since: 0, rev: 0 };
  try {
    if (mode === 'poll') await checkPollMode(sub, dev);
    else {
      await checkWs(sub, dev);
      await checkSse(sub, dev);
      await checkPoll(sub, dev);
    }
  } finally {
    // Pair spaces have no admin: the only member leaves, which deletes the now-empty space.
    const d = await call('DELETE', `/v1/spaces/${sid}/members/me`, undefined, dev);
    d.status < 300 ? ok('remove test space') : bad('remove test space', String(d.status));
  }
  finish();
}

function checkWs(sub, dev) {
  return new Promise((resolve) => {
    const url = base.replace(/^http/, 'ws') + '/v1/ws';
    const ws = new WebSocket(url, { headers: { origin } });
    const done = (fn, msg) => { clearTimeout(timer); try { ws.close(); } catch { /* closed */ } fn('WebSocket', msg); resolve(); };
    const timer = setTimeout(() => done(bad, 'no push within 8 s; the app will fall back to a stream or polling'), 8000);
    let iid = null;
    ws.on('open', () => ws.send(JSON.stringify({ t: 'hello', v: 1, subs: [sub] })));
    ws.on('unexpected-response', (_q, r) => done(bad, `upgrade refused: HTTP ${r.statusCode}; the app will use a stream or polling`));
    ws.on('error', (e) => done(bad, e.message));
    ws.on('message', async (d) => {
      const m = JSON.parse(String(d));
      if (m.t === 'sync' && !iid) { iid = rnd(16); ws._t = Date.now(); await call('PUT', `/v1/spaces/${sub.sid}/items/${iid}`, sealed(), dev); }
      else if (m.t === 'sync' && m.items?.some((x) => x.id === iid)) done(ok, `live push in ${Date.now() - ws._t} ms`);
    });
  });
}

async function checkSse(sub, dev) {
  const tk = await call('POST', '/v1/stream-ticket', { subs: [sub] });
  if (tk.status !== 200) { bad('Server-Sent Events', `ticket ${tk.status}`); return; }
  await new Promise((resolve) => {
    const lib = base.startsWith('https') ? https : http;
    const started = Date.now();
    let iid = null, putAt = 0, buf = '', readyAt = 0;
    const req = lib.get(`${base}/v1/sse?ticket=${tk.body.ticket}`, { headers: { origin, accept: 'text/event-stream' } }, (res) => {
      if (res.statusCode !== 200) { finishSse(bad, `HTTP ${res.statusCode}`); return; }
      res.on('data', async (d) => {
        buf += d;
        let i;
        while ((i = buf.indexOf('\n\n')) >= 0) {
          const block = buf.slice(0, i); buf = buf.slice(i + 2);
          const ev = /^event: (.*)$/m.exec(block)?.[1];
          const data = /^data: (.*)$/m.exec(block)?.[1];
          if (ev === 'ready') readyAt = Date.now();
          if (ev === 'sync' && !iid) { iid = rnd(16); putAt = Date.now(); await call('PUT', `/v1/spaces/${sub.sid}/items/${iid}`, sealed(), dev); }
          else if (ev === 'sync' && data && JSON.parse(data).items?.some((x) => x.id === iid)) finishSse(ok, `ready after ${readyAt - started} ms, push in ${Date.now() - putAt} ms`);
        }
      });
    });
    req.on('error', (e) => finishSse(bad, e.message));
    const timer = setTimeout(() => finishSse(bad, readyAt ? 'ready arrived but no push within 10 s' : 'nothing arrived within 10 s: the proxy buffers the stream (ask the host to disable buffering); the app will use polling'), 10000);
    function finishSse(fn, msg) { clearTimeout(timer); req.destroy(); fn('Server-Sent Events', msg); resolve(); }
  });
}

async function checkPoll(sub, dev) {
  const first = await call('POST', '/v1/poll', { subs: [sub], wait: 0 });
  if (first.status !== 200) { bad('long-poll', `HTTP ${first.status}`); return; }
  const s = first.body.subs[0];
  const t = Date.now();
  const p = call('POST', '/v1/poll', { subs: [{ ...sub, since: s.seq, rev: s.rev }], wait: 20 });
  setTimeout(() => call('PUT', `/v1/spaces/${sub.sid}/items/${rnd(16)}`, sealed(), dev), 1000);
  const r = await p;
  r.status === 200 && r.body.subs[0].items?.length ? ok('long-poll', `woke after ${Date.now() - t} ms`) : bad('long-poll', `HTTP ${r.status}`);
}

const median = (a) => a.slice().sort((x, y) => x - y)[Math.floor((a.length - 1) / 2)];
const p95 = (a) => a.slice().sort((x, y) => x - y)[Math.min(a.length - 1, Math.floor(a.length * 0.95))];

/** Poll mode: nothing is held open. Time short polls, one after another and then ten at once. */
async function checkPollMode(sub, dev) {
  const first = await call('POST', '/v1/poll', { subs: [sub], wait: 25 }); // wait must be ignored
  if (first.status !== 200) { bad('poll', `HTTP ${first.status}`); return; }
  const s = first.body.subs[0];
  const one = { ...sub, since: s.seq, rev: s.rev };
  const timePoll = async () => { const t = Date.now(); const r = await call('POST', '/v1/poll', { subs: [one], wait: 25 }); return { ms: Date.now() - t, ok: r.status === 200 }; };
  const seq = [];
  for (let i = 0; i < 20; i++) seq.push(await timePoll());
  const par = await Promise.all(Array.from({ length: 10 }, timePoll));
  const report = (name, rs) => {
    const ms = rs.map((r) => r.ms);
    const fine = rs.every((r) => r.ok) && p95(ms) < 3000;
    (fine ? ok : bad)(name, `median ${median(ms)} ms, p95 ${p95(ms)} ms, max ${Math.max(...ms)} ms${rs.every((r) => r.ok) ? '' : ', some requests failed'}`);
  };
  report('20 sequential polls', seq);
  report('burst of 10 parallel polls', par);
  // A write shows up on the next poll.
  const iid = rnd(16);
  await call('PUT', `/v1/spaces/${sub.sid}/items/${iid}`, sealed(), dev);
  const r = await call('POST', '/v1/poll', { subs: [one], wait: 0 });
  r.status === 200 && r.body.subs[0].items?.some((x) => x.id === iid) ? ok('poll sees a new item') : bad('poll sees a new item', `HTTP ${r.status}`);
}

function finish() {
  const failed = results.filter((r) => !r[0]).map((r) => r[1]);
  const pollMode = results.some((r) => r[1] === 'advertised push mode' && /^poll/.test(r[2] || ''));
  if (pollMode) {
    const good = results.some((r) => r[0] && r[1] === 'burst of 10 parallel polls') && !failed.length;
    console.log(`\n${good ? 'Poll mode works: short polls answer quickly and no connection is held open.' : 'Poll mode has problems, see above.'}`);
    process.exit(good ? 0 : 1);
  }
  const live = ['WebSocket', 'Server-Sent Events', 'long-poll'].filter((n) => results.some((r) => r[0] && r[1] === n));
  console.log(`\n${live.length ? `Live sync works via: ${live.join(', ')}` : 'No live transport works.'}`);
  if (failed.length) console.log(`Not working: ${failed.join(', ')}`);
  process.exit(live.length && !failed.includes('health') ? 0 : 1);
}

main().catch((e) => { console.error(e); process.exit(1); });

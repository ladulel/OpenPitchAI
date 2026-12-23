#!/usr/bin/env node
'use strict';
// Load sanity test: many teams, members on WebSocket, concurrent writers. Measures push latency and throughput.
//   node scripts/load-test.js            (in-process relay, temp data dir)
//   TEAMS=40 MEMBERS=6 WRITES=20 node scripts/load-test.js
const fs = require('fs');
const os = require('os');
const path = require('path');
const crypto = require('crypto');
const WebSocket = require('ws');
const { createServer } = require('../src/server');
const { loadConfig } = require('../src/config');

const TEAMS = Number(process.env.TEAMS || 20);
const MEMBERS = Number(process.env.MEMBERS || 5);
const WRITES = Number(process.env.WRITES || 10);
const ITEM_BYTES = Number(process.env.ITEM_BYTES || 8 * 1024);
const b64u = (b) => Buffer.from(b).toString('base64url');
const rnd = (n) => b64u(crypto.randomBytes(n));
const hash = (s) => crypto.createHash('sha256').update(Buffer.from(s, 'base64url')).digest('hex');
const iso = () => new Date().toISOString();
const sealed = (type = 'item', bytes = ITEM_BYTES) => ({ type, epoch: 1, nonce: rnd(12), ct: rnd(bytes + 16), updatedAt: iso() });
const pct = (a, p) => a.length ? a.slice().sort((x, y) => x - y)[Math.min(a.length - 1, Math.floor(a.length * p))] : NaN;

async function main() {
  const dataDir = fs.mkdtempSync(path.join(os.tmpdir(), 'opa-load-'));
  const cfg = loadConfig({
    DATA_DIR: dataDir, TRUST_PROXY: '0', WEB_ORIGINS: 'http://load.test', WATCH_MS: '200',
    RATE_CREATE_PER_HOUR: '1e9', RATE_JOIN_PER_HOUR: '1e9', RATE_ANY_PER_MIN: '1e9', RATE_WRITES_PER_HOUR: '1e9', RATE_STREAMS_PER_IP: '1e9',
  });
  const { server } = createServer(cfg);
  await new Promise((r) => server.listen(0, '127.0.0.1', r));
  const base = `http://127.0.0.1:${server.address().port}`;
  const call = async (method, p, body, dev) => {
    const headers = { 'content-type': 'application/json' };
    if (dev) headers.authorization = `Bearer ${dev.mid}.${dev.tok}`;
    const r = await fetch(base + p, { method, headers, body: body === undefined ? undefined : JSON.stringify(body) });
    if (r.status >= 300) throw new Error(`${method} ${p} -> ${r.status} ${await r.text()}`);
    return r.json().catch(() => null);
  };
  console.log(`relay ${base}; ${TEAMS} teams x ${MEMBERS} members, ${WRITES} writes of ${ITEM_BYTES} B per member`);
  const mem0 = process.memoryUsage().rss;

  // Teams and members.
  const t0 = Date.now();
  const teams = await Promise.all(Array.from({ length: TEAMS }, async () => {
    const admin = { mid: rnd(16), tok: rnd(32) };
    const sid = rnd(16), invite = rnd(16);
    await call('POST', '/v1/spaces', { kind: 'team', spaceId: sid, memberId: admin.mid, tokenHash: hash(admin.tok), inviteHash: hash(invite), profile: sealed('profile', 64) });
    const members = [admin];
    for (let i = 1; i < MEMBERS; i++) {
      const d = { mid: rnd(16), tok: rnd(32) };
      await call('POST', `/v1/spaces/${sid}/join`, { invite, memberId: d.mid, tokenHash: hash(d.tok), epoch: 1, profile: sealed('profile', 64) });
      members.push(d);
    }
    return { sid, members };
  }));
  console.log(`setup: ${TEAMS} teams, ${TEAMS * MEMBERS} members in ${Date.now() - t0} ms`);

  // Everyone connects by WebSocket and records when each item id arrives.
  const sentAt = new Map();
  const latencies = [];
  const expected = TEAMS * MEMBERS * WRITES * (MEMBERS - 1);
  let received = 0, resolveAll;
  const allIn = new Promise((r) => { resolveAll = r; });
  const sockets = [];
  await Promise.all(teams.flatMap((t) => t.members.map((m) => new Promise((resolve, reject) => {
    const ws = new WebSocket(base.replace('http', 'ws') + '/v1/ws', { headers: { origin: 'http://load.test' } });
    sockets.push(ws);
    let ready = false;
    ws.on('open', () => ws.send(JSON.stringify({ t: 'hello', v: 1, subs: [{ sid: t.sid, mid: m.mid, tok: m.tok, since: 0, rev: 0 }] })));
    ws.on('error', reject);
    ws.on('message', (d) => {
      const msg = JSON.parse(String(d));
      if (msg.t === 'sync' && !ready) { ready = true; resolve(); }
      if (msg.t === 'sync') for (const it of msg.items || []) {
        const s = sentAt.get(it.id);
        if (s && s.author !== m.mid) { latencies.push(Date.now() - s.t); if (++received >= expected) resolveAll(); }
      }
    });
  }))));
  console.log(`connected ${sockets.length} WebSockets`);

  // Concurrent writes.
  const w0 = Date.now();
  let errors = 0;
  await Promise.all(teams.flatMap((t) => t.members.map(async (m) => {
    for (let i = 0; i < WRITES; i++) {
      const iid = rnd(16);
      sentAt.set(iid, { t: Date.now(), author: m.mid });
      await call('PUT', `/v1/spaces/${t.sid}/items/${iid}`, sealed(), m).catch((e) => { if (errors++ < 3) console.log('  error:', String(e.message).slice(0, 160)); });
    }
  })));
  const writeMs = Date.now() - w0;
  const total = TEAMS * MEMBERS * WRITES;
  await Promise.race([allIn, new Promise((r) => setTimeout(r, 30000))]);
  const mem1 = process.memoryUsage().rss;
  console.log(`writes: ${total} in ${writeMs} ms (${Math.round(total / (writeMs / 1000))}/s), errors ${errors}`);
  console.log(`pushes: ${received}/${expected} delivered; latency p50 ${pct(latencies, 0.5)} ms, p95 ${pct(latencies, 0.95)} ms, max ${Math.max(...latencies)} ms`);
  console.log(`memory: rss ${Math.round(mem0 / 1e6)} MB -> ${Math.round(mem1 / 1e6)} MB`);
  sockets.forEach((s) => s.close());
  await new Promise((r) => { server.close(r); server.closeAllConnections?.(); });
  fs.rmSync(dataDir, { recursive: true, force: true });
  const pass = errors === 0 && received >= expected && pct(latencies, 0.95) < 3000;
  console.log(pass ? 'PASS' : 'FAIL');
  process.exit(pass ? 0 : 1);
}

main().catch((e) => { console.error(e); process.exit(1); });

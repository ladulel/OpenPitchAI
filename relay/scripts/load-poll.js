#!/usr/bin/env node
'use strict';
// Poll-mode load scenario: CLIENTS simulated clients, each asking "anything new?" every POLL_MS for DURATION_S seconds
// against a local relay in PUSH_MODE=poll. A writer in every team adds an item every WRITE_EVERY_S seconds, so the
// report also shows how long news takes to reach the others (bounded by the poll interval).
//   node scripts/load-poll.js                         (50 clients, 4 s, 60 s)
//   CLIENTS=100 DURATION_S=30 node scripts/load-poll.js
const fs = require('fs');
const os = require('os');
const path = require('path');
const crypto = require('crypto');
const { createServer } = require('../src/server');
const { loadConfig } = require('../src/config');

const CLIENTS = Number(process.env.CLIENTS || 50);
const PER_TEAM = Number(process.env.PER_TEAM || 5);
const POLL_MS = Number(process.env.POLL_MS || 4000);
const DURATION_S = Number(process.env.DURATION_S || 60);
const WRITE_EVERY_S = Number(process.env.WRITE_EVERY_S || 10);
const b64u = (b) => Buffer.from(b).toString('base64url');
const rnd = (n) => b64u(crypto.randomBytes(n));
const hash = (s) => crypto.createHash('sha256').update(Buffer.from(s, 'base64url')).digest('hex');
const sealed = (type = 'item') => ({ type, epoch: 1, nonce: rnd(12), ct: rnd(2048 + 16), updatedAt: new Date().toISOString() });
const pct = (a, p) => (a.length ? a.slice().sort((x, y) => x - y)[Math.min(a.length - 1, Math.floor(a.length * p))] : NaN);

async function main() {
  const dataDir = fs.mkdtempSync(path.join(os.tmpdir(), 'opa-loadpoll-'));
  const cfg = loadConfig({
    DATA_DIR: dataDir, TRUST_PROXY: '0', WEB_ORIGINS: 'http://load.test', PUSH_MODE: 'poll', POLL_MS: String(POLL_MS),
    RATE_CREATE_PER_HOUR: '1e9', RATE_JOIN_PER_HOUR: '1e9', RATE_WRITES_PER_HOUR: '1e9', // RATE_ANY stays at the poll-mode default
  });
  const { server } = createServer(cfg);
  await new Promise((r) => server.listen(0, '127.0.0.1', r));
  const base = `http://127.0.0.1:${server.address().port}`;
  const call = async (method, p, body, dev) => {
    const headers = { 'content-type': 'application/json' };
    if (dev) headers.authorization = `Bearer ${dev.mid}.${dev.tok}`;
    const t0 = performance.now();
    const r = await fetch(base + p, { method, headers, body: body === undefined ? undefined : JSON.stringify(body) });
    const json = await r.json().catch(() => null);
    return { status: r.status, body: json, ms: performance.now() - t0 };
  };
  const teamsN = Math.ceil(CLIENTS / PER_TEAM);
  console.log(`relay ${base} (push=${cfg.pushMode}); ${CLIENTS} clients in ${teamsN} teams poll every ${POLL_MS} ms for ${DURATION_S} s`);

  const clients = [];
  const teams = [];
  for (let ti = 0; ti < teamsN; ti++) {
    const admin = { mid: rnd(16), tok: rnd(32) };
    const sid = rnd(16), invite = rnd(16);
    const c = await call('POST', '/v1/spaces', { kind: 'team', spaceId: sid, memberId: admin.mid, tokenHash: hash(admin.tok), inviteHash: hash(invite), profile: sealed('profile') });
    if (c.status !== 201) throw new Error('create failed ' + c.status);
    const team = { sid, members: [admin] };
    teams.push(team);
    for (let i = 1; i < PER_TEAM && teams.length * PER_TEAM - PER_TEAM + i < CLIENTS; i++) {
      const d = { mid: rnd(16), tok: rnd(32) };
      const j = await call('POST', `/v1/spaces/${sid}/join`, { invite, memberId: d.mid, tokenHash: hash(d.tok), epoch: 1, profile: sealed('profile') });
      if (j.status !== 200) throw new Error('join failed ' + j.status);
      team.members.push(d);
    }
  }
  const sentAt = new Map(); // item id -> { t, author }
  const reqMs = [], deliverMs = [];
  let errors = 0, polls = 0, slow = 0;
  const end = Date.now() + DURATION_S * 1000;
  for (const team of teams) for (const m of team.members) clients.push({ team, m, since: 0, rev: 0 });

  const runClient = async (cl) => {
    await new Promise((r) => setTimeout(r, Math.random() * POLL_MS)); // clients do not start in lockstep
    while (Date.now() < end) {
      const r = await call('POST', '/v1/poll', { subs: [{ sid: cl.team.sid, mid: cl.m.mid, tok: cl.m.tok, since: cl.since, rev: cl.rev }], wait: 25 });
      polls++;
      reqMs.push(r.ms);
      if (r.ms > 500) slow++;
      if (r.status !== 200) errors++;
      else {
        const s = r.body.subs[0];
        cl.since = s.seq; cl.rev = s.rev;
        for (const it of s.items || []) { const w = sentAt.get(it.id); if (w && w.author !== cl.m.mid) deliverMs.push(Date.now() - w.t); }
      }
      await new Promise((r2) => setTimeout(r2, POLL_MS * (0.9 + Math.random() * 0.2)));
    }
  };
  const runWriter = async (team) => {
    const m = team.members[0];
    await new Promise((r) => setTimeout(r, Math.random() * WRITE_EVERY_S * 1000));
    while (Date.now() < end - POLL_MS * 2) {
      const iid = rnd(16);
      sentAt.set(iid, { t: Date.now(), author: m.mid });
      const r = await call('PUT', `/v1/spaces/${team.sid}/items/${iid}`, sealed(), m);
      if (r.status !== 200) errors++;
      await new Promise((r2) => setTimeout(r2, WRITE_EVERY_S * 1000));
    }
  };
  const mem0 = process.memoryUsage().rss;
  const t0 = Date.now();
  await Promise.all([...clients.map(runClient), ...teams.map(runWriter)]);
  const secs = (Date.now() - t0) / 1000;
  const mem1 = process.memoryUsage().rss;
  console.log(`polls: ${polls} in ${secs.toFixed(0)} s (${(polls / secs).toFixed(1)}/s), errors ${errors}, slower than 500 ms: ${slow}`);
  console.log(`poll latency: p50 ${pct(reqMs, 0.5).toFixed(1)} ms, p95 ${pct(reqMs, 0.95).toFixed(1)} ms, max ${Math.max(...reqMs).toFixed(1)} ms`);
  console.log(`news reached the other members after: p50 ${pct(deliverMs, 0.5)} ms, p95 ${pct(deliverMs, 0.95)} ms, max ${Math.max(...deliverMs)} ms (${deliverMs.length} deliveries; expect <= ~${POLL_MS} ms)`);
  console.log(`memory: rss ${Math.round(mem0 / 1e6)} MB -> ${Math.round(mem1 / 1e6)} MB; open connections held by the relay at the end: ${await new Promise((r) => server.getConnections((e, n) => r(n)))}`);
  await new Promise((r) => { server.close(r); server.closeAllConnections?.(); });
  fs.rmSync(dataDir, { recursive: true, force: true });
  const pass = errors === 0 && pct(reqMs, 0.95) < 500 && pct(deliverMs, 0.95) < POLL_MS * 1.5 + 500;
  console.log(pass ? 'PASS' : 'FAIL');
  process.exit(pass ? 0 : 1);
}

main().catch((e) => { console.error(e); process.exit(1); });

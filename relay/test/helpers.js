'use strict';
const fs = require('fs');
const os = require('os');
const path = require('path');
const crypto = require('crypto');
const { createServer } = require('../src/server');
const { loadConfig } = require('../src/config');

const b64u = (b) => Buffer.from(b).toString('base64url');
const rnd = (n) => b64u(crypto.randomBytes(n));
const hash = (b64) => crypto.createHash('sha256').update(Buffer.from(b64, 'base64url')).digest('hex');
const iso = (ms = Date.now()) => new Date(ms).toISOString();

async function startRelay(env = {}) {
  const dataDir = fs.mkdtempSync(path.join(os.tmpdir(), 'opa-relay-'));
  const cfg = loadConfig({ DATA_DIR: dataDir, WEB_ORIGINS: 'http://allowed.test', TRUST_PROXY: '0', WATCH_MS: '100', RATE_CREATE_PER_HOUR: '1000', RATE_JOIN_PER_HOUR: '1000', ...env });
  const { server, relay } = createServer(cfg);
  await new Promise((r) => server.listen(0, '127.0.0.1', r));
  const base = `http://127.0.0.1:${server.address().port}`;
  return {
    base, cfg, relay, server, dataDir,
    async stop() {
      await new Promise((r) => { server.close(r); server.closeAllConnections?.(); });
      fs.rmSync(dataDir, { recursive: true, force: true });
    },
  };
}

/** A fake device: random credentials, and helpers that speak the HTTP API (content is random bytes; the relay never decrypts). */
function device() {
  return { mid: rnd(16), tok: rnd(32) };
}

function sealed(type = 'item', epoch = 1, updatedAt = iso(), bytes = 64) {
  return { type, epoch, nonce: rnd(12), ct: rnd(bytes + 16), updatedAt };
}

async function call(base, method, p, { body, dev, headers = {} } = {}) {
  const h = { ...headers };
  if (body !== undefined) h['content-type'] = 'application/json';
  if (dev) h.authorization = `Bearer ${dev.mid}.${dev.tok}`;
  const res = await fetch(base + p, { method, headers: h, body: body === undefined ? undefined : JSON.stringify(body) });
  const text = await res.text();
  let json = null;
  try { json = text ? JSON.parse(text) : null; } catch { json = text; }
  return { status: res.status, body: json, headers: res.headers };
}

async function createTeam(base, admin = device(), kind = 'team') {
  const sid = rnd(16);
  const invite = rnd(16);
  const r = await call(base, 'POST', '/v1/spaces', {
    body: { kind, spaceId: sid, memberId: admin.mid, tokenHash: hash(admin.tok), inviteHash: hash(invite), profile: sealed('profile') },
  });
  if (r.status !== 201) throw new Error(`create failed ${r.status} ${JSON.stringify(r.body)}`);
  return { sid, invite, admin, info: r.body };
}

async function join(base, sid, invite, dev = device(), epoch = 1) {
  const r = await call(base, 'POST', `/v1/spaces/${sid}/join`, {
    body: { invite, memberId: dev.mid, tokenHash: hash(dev.tok), epoch, profile: sealed('profile', epoch) },
  });
  return { dev, r };
}

const wait = (ms) => new Promise((r) => setTimeout(r, ms));

module.exports = { b64u, rnd, hash, iso, startRelay, device, sealed, call, createTeam, join, wait };

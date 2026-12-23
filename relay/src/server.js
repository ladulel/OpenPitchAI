'use strict';
/**
 * HTTP front of the relay: routing, CORS locked to WEB_ORIGINS, and the three push transports
 * (WebSocket, Server-Sent Events, long-poll) of docs/SYNC_PROTOCOL.md section 9.
 */
const http = require('http');
const { URL } = require('url');
const { WebSocketServer } = require('ws');
const { loadConfig } = require('./config');
const { Relay } = require('./relay');
const U = require('./util');

function createServer(cfg = loadConfig()) {
  const relay = new Relay(cfg);
  // Poll mode (docs/SYNC_PROTOCOL.md 9.6): no request is ever held open. Every endpoint answers from current state.
  const pollMode = cfg.pushMode === 'poll';
  const pushInfo = () => ({ push: cfg.pushMode, pollMs: cfg.pollMs });
  const streamsPerIp = new Map();
  const openStreams = new Set();

  const clientIp = (req) => {
    if (cfg.trustProxy) {
      const xf = req.headers['x-forwarded-for'];
      if (xf) return String(xf).split(',')[0].trim();
      if (req.headers['x-real-ip']) return String(req.headers['x-real-ip']);
    }
    return req.socket.remoteAddress || 'unknown';
  };

  const originAllowed = (origin) => !origin || cfg.webOrigins.includes(origin) || cfg.webOrigins.includes('*');

  function corsHeaders(req) {
    const origin = req.headers.origin;
    if (!origin || !originAllowed(origin)) return {};
    return {
      'Access-Control-Allow-Origin': origin,
      'Vary': 'Origin',
      'Access-Control-Allow-Headers': 'authorization, content-type',
      'Access-Control-Allow-Methods': 'GET, POST, PUT, DELETE, OPTIONS',
      'Access-Control-Max-Age': '600',
      'Access-Control-Expose-Headers': 'x-server-time, retry-after',
    };
  }

  function send(req, res, status, body, extra = {}) {
    if (res.headersSent) return;
    const headers = {
      ...corsHeaders(req),
      'Cache-Control': 'no-store',
      'X-Server-Time': U.nowIso(),
      'X-Content-Type-Options': 'nosniff',
      ...extra,
    };
    if (status === 204 || body === undefined) { res.writeHead(status, headers); res.end(); return; }
    const text = JSON.stringify(body);
    headers['Content-Type'] = 'application/json; charset=utf-8';
    headers['Content-Length'] = Buffer.byteLength(text);
    res.writeHead(status, headers);
    res.end(text);
  }

  function sendError(req, res, e) {
    if (e instanceof U.HttpError) {
      const extra = e.extra && e.extra.retryAfter ? { 'Retry-After': String(e.extra.retryAfter) } : {};
      send(req, res, e.status, { error: e.code, message: e.message, ...(e.extra || {}) }, extra);
    } else {
      console.error('relay error', e);
      send(req, res, 500, { error: 'internal', message: 'Something went wrong' });
    }
  }

  function readJson(req) {
    return new Promise((resolve, reject) => {
      let size = 0;
      const chunks = [];
      req.on('data', (c) => {
        size += c.length;
        if (size > cfg.limits.bodyBytes) { reject(new U.HttpError(413, 'too_large', 'Request body too large')); req.destroy(); return; }
        chunks.push(c);
      });
      req.on('end', () => {
        if (!chunks.length) return resolve({});
        try { resolve(JSON.parse(Buffer.concat(chunks).toString('utf8'))); } catch { reject(new U.HttpError(400, 'bad_request', 'Body is not JSON')); }
      });
      req.on('error', reject);
    });
  }

  // ---- stream bookkeeping ----

  function streamOpen(ip) {
    const n = streamsPerIp.get(ip) || 0;
    if (n >= cfg.rates.streamsPerIp) return false;
    streamsPerIp.set(ip, n + 1);
    return true;
  }
  function streamClose(ip) {
    const n = (streamsPerIp.get(ip) || 1) - 1;
    if (n <= 0) streamsPerIp.delete(ip); else streamsPerIp.set(ip, n);
  }

  /**
   * A live subscriber set shared by WebSocket and SSE. `push(msg)` delivers one message. It listens to the bus for
   * its spaces and sends every sync/error message, looping while `more` is set.
   */
  function makeFeed(push) {
    const subs = new Map(); // sid -> sub
    const listeners = new Map();
    const deliver = (sid) => {
      const sub = subs.get(sid);
      if (!sub) return;
      for (let guard = 0; guard < 100; guard++) {
        const msg = relay.syncFor(sub);
        if (!msg) return;
        push(msg);
        if (msg.t === 'error') { drop(sid); return; }
        sub.since = msg.seq;
        sub.rev = msg.rev;
        if (!msg.more) return;
      }
    };
    const drop = (sid) => {
      const l = listeners.get(sid);
      if (l) { relay.bus.off(`space:${sid}`, l); listeners.delete(sid); relay.unwatch(sid); }
      subs.delete(sid);
    };
    return {
      set(list) {
        for (const sub of list) {
          if (!listeners.has(sub.sid)) {
            const l = () => deliver(sub.sid);
            listeners.set(sub.sid, l);
            relay.bus.on(`space:${sub.sid}`, l);
            relay.watch(sub.sid);
          }
          subs.set(sub.sid, sub);
          deliver(sub.sid);
        }
      },
      close() { for (const sid of [...listeners.keys()]) drop(sid); },
    };
  }

  // ---- WebSocket ----

  const wss = new WebSocketServer({ noServer: true, maxPayload: 256 * 1024 });

  function handleWs(ws, ip) {
    openStreams.add(ws);
    let lastSeen = Date.now();
    let hello = false;
    const sendJson = (m) => { if (ws.readyState === 1) ws.send(JSON.stringify(m)); };
    const feed = makeFeed(sendJson);
    const helloTimer = setTimeout(() => { if (!hello) ws.close(4001, 'hello expected'); }, cfg.timing.wsHelloMs);
    const pinger = setInterval(() => {
      if (Date.now() - lastSeen > cfg.timing.wsIdleMs) { ws.terminate(); return; }
      sendJson({ t: 'ping' });
      try { ws.ping(); } catch { /* closed */ }
    }, cfg.timing.wsPingMs);
    ws.on('pong', () => { lastSeen = Date.now(); });
    ws.on('message', (data) => {
      lastSeen = Date.now();
      let m;
      try { m = JSON.parse(String(data)); } catch { ws.close(4000, 'bad json'); return; }
      if (m.t === 'pong' || m.t === 'ping') { if (m.t === 'ping') sendJson({ t: 'pong' }); return; }
      if (m.t === 'hello') {
        let subs;
        try { subs = relay.parseSubs(m.subs); } catch (e) { sendJson({ t: 'error', error: e.code, message: e.message }); return; }
        if (!hello) { hello = true; clearTimeout(helloTimer); sendJson({ t: 'welcome', serverTime: U.nowIso() }); }
        feed.set(subs);
      }
    });
    ws.on('close', () => {
      clearTimeout(helloTimer);
      clearInterval(pinger);
      feed.close();
      streamClose(ip);
      openStreams.delete(ws);
    });
    ws.on('error', () => { /* close follows */ });
  }

  // ---- routes ----

  const routes = [];
  const route = (method, pattern, handler) => routes.push({ method, re: new RegExp(`^${pattern}$`), handler });
  const SID = '([A-Za-z0-9_-]{22})';
  const IID = '([A-Za-z0-9_-]{4,64})';

  route('GET', '/', (req, res) => {
    res.writeHead(200, { 'Content-Type': 'text/plain; charset=utf-8', ...corsHeaders(req) });
    res.end('OpenPitchAI relay is running. Health: /healthz\n');
  });
  route('GET', '/healthz', (req, res) => send(req, res, 200, {
    ok: true, version: cfg.version, ...pushInfo(), uptime: Math.round((Date.now() - relay.started) / 1000), storage: relay.store.writable() ? 'ok' : 'read-only',
  }));
  // Unauthenticated and cacheable: tells a client how this relay delivers news (9.6). Clients without it assume 'live'.
  route('GET', '/v1/config', (req, res) => send(req, res, 200, {
    ...pushInfo(), version: cfg.version, transports: pollMode ? ['poll'] : ['ws', 'sse', 'poll'],
  }, { 'Cache-Control': 'public, max-age=60' }));
  route('GET', '/v1/info', (req, res) => send(req, res, 200, {
    version: cfg.version, serverTime: U.nowIso(), ...pushInfo(), transports: pollMode ? ['poll'] : ['ws', 'sse', 'poll'],
    limits: {
      itemBytes: cfg.limits.itemBytes, itemsPerSpace: cfg.limits.itemsPerSpace, bytesPerSpace: cfg.limits.bytesPerSpace,
      teamMembers: cfg.limits.teamMembers, pairDevices: cfg.limits.pairDevices, pinMinutes: cfg.retention.pinMs / 60000,
    },
  }));
  route('POST', '/v1/spaces', async (req, res, m, ip) => send(req, res, 201, relay.createSpace(await readJson(req), ip)));
  route('POST', `/v1/spaces/${SID}/join`, async (req, res, m, ip) => send(req, res, 200, relay.join(m[1], await readJson(req), ip)));
  route('GET', `/v1/spaces/${SID}`, (req, res, m) => {
    const { space, mid } = relay.auth(m[1], req.headers.authorization);
    send(req, res, 200, relay.info(space, mid));
  });
  route('GET', `/v1/spaces/${SID}/changes`, (req, res, m, ip, url) => {
    const { space } = relay.auth(m[1], req.headers.authorization);
    const since = Math.max(0, parseInt(url.searchParams.get('since') || '0', 10) || 0);
    const limit = Math.max(1, Math.min(200, parseInt(url.searchParams.get('limit') || '200', 10) || 200));
    send(req, res, 200, relay.changes(space, since, limit));
  });
  route('PUT', `/v1/spaces/${SID}/items/${IID}`, async (req, res, m) => send(req, res, 200, relay.putItem(m[1], m[2], req.headers.authorization, await readJson(req))));
  route('DELETE', `/v1/spaces/${SID}/items/${IID}`, async (req, res, m) => send(req, res, 200, relay.deleteItem(m[1], m[2], req.headers.authorization, await readJson(req))));
  route('POST', `/v1/spaces/${SID}/rotate`, async (req, res, m) => send(req, res, 200, relay.rotate(m[1], req.headers.authorization, await readJson(req))));
  route('POST', `/v1/spaces/${SID}/wraps`, async (req, res, m) => send(req, res, 200, relay.postWraps(m[1], req.headers.authorization, await readJson(req))));
  route('POST', `/v1/spaces/${SID}/admin`, async (req, res, m) => send(req, res, 200, relay.transferAdmin(m[1], req.headers.authorization, await readJson(req))));
  route('DELETE', `/v1/spaces/${SID}/members/me`, (req, res, m) => send(req, res, 200, relay.leave(m[1], req.headers.authorization)));
  route('DELETE', `/v1/spaces/${SID}`, (req, res, m) => send(req, res, 200, relay.deleteSpace(m[1], req.headers.authorization)));
  route('POST', `/v1/spaces/${SID}/pins`, async (req, res, m) => send(req, res, 201, relay.createPin(m[1], req.headers.authorization, await readJson(req))));
  route('POST', '/v1/pins/claim', async (req, res, m, ip) => send(req, res, 200, relay.claimPin(await readJson(req), ip)));
  route('POST', `/v1/pins/${SID}/intro`, async (req, res, m) => send(req, res, 200, relay.introPin(m[1], await readJson(req))));
  route('POST', `/v1/spaces/${SID}/pins/${SID}/answer`, async (req, res, m) => send(req, res, 200, relay.answerPin(m[1], m[2], req.headers.authorization, await readJson(req))));
  route('GET', `/v1/pins/${SID}/answer`, async (req, res, m, ip, url) => {
    const claim = url.searchParams.get('claim') || '';
    // Poll mode never waits: the claimer asks again after a second or two.
    const wait = pollMode ? 0 : Math.max(0, Math.min(cfg.timing.pollMaxS, parseInt(url.searchParams.get('wait') || '0', 10) || 0));
    const first = relay.takeAnswer(m[1], claim);
    if (first || wait === 0) { send(req, res, first ? 200 : 204, first || undefined); return; }
    await new Promise((resolve) => {
      let done = false;
      const finish = (answer, err) => {
        if (done) return;
        done = true;
        clearTimeout(timer); clearInterval(poller); relay.bus.off(`pin:${m[1]}`, check);
        if (err) sendError(req, res, err); else if (answer) send(req, res, 200, answer); else send(req, res, 204);
        resolve();
      };
      // takeAnswer throws pin_denied, expired or not_found: pass those on, they end the wait.
      const check = () => { try { const a = relay.takeAnswer(m[1], claim); if (a) finish(a); } catch (e) { finish(null, e); } };
      relay.bus.on(`pin:${m[1]}`, check);
      const poller = setInterval(check, 1000); // answers written by another Passenger process
      const timer = setTimeout(() => finish(null), wait * 1000);
      req.on('close', () => finish(null));
    });
  });
  route('POST', '/v1/stream-ticket', async (req, res) => send(req, res, 200, relay.createTicket(await readJson(req))));
  route('GET', '/v1/sse', (req, res, m, ip, url) => {
    const subs = relay.takeTicket(url.searchParams.get('ticket'));
    if (pollMode) {
      // Answer once with the current state, then close. An old client treats this as a stream that dropped and
      // reconnects with backoff, which makes it a slow poller.
      const out = [`retry: 30000\n\n`, `event: ready\ndata: ${JSON.stringify({ serverTime: U.nowIso() })}\n\n`];
      for (const sub of subs) {
        const msg = relay.syncFor(sub) || { t: 'sync', sid: sub.sid, seq: sub.since, rev: sub.rev, items: [], more: false };
        out.push(`event: ${msg.t}\ndata: ${JSON.stringify(msg)}\n\n`);
      }
      const text = out.join('');
      res.writeHead(200, {
        ...corsHeaders(req), 'Content-Type': 'text/event-stream; charset=utf-8', 'Cache-Control': 'no-store',
        'Connection': 'close', 'X-Accel-Buffering': 'no', 'Content-Length': Buffer.byteLength(text),
      });
      res.end(text);
      return;
    }
    if (!streamOpen(ip)) throw new U.HttpError(429, 'rate_limited', 'Too many open streams', { retryAfter: 30 });
    res.writeHead(200, {
      ...corsHeaders(req),
      'Content-Type': 'text/event-stream; charset=utf-8',
      'Cache-Control': 'no-cache, no-transform',
      'Connection': 'keep-alive',
      'X-Accel-Buffering': 'no',
    });
    res.socket?.setNoDelay?.(true);
    // 2 KB of padding pushes the first bytes through proxies that buffer small responses.
    res.write(`:${' '.repeat(2048)}\n\n`);
    res.write(`event: ready\ndata: ${JSON.stringify({ serverTime: U.nowIso() })}\n\n`);
    const feed = makeFeed((msg) => res.write(`event: ${msg.t}\ndata: ${JSON.stringify(msg)}\n\n`));
    const hb = setInterval(() => res.write(`: hb ${Date.now()}\n\n`), cfg.timing.sseHeartbeatMs);
    openStreams.add(res);
    const close = () => { clearInterval(hb); feed.close(); streamClose(ip); openStreams.delete(res); };
    req.on('close', close);
    feed.set(subs);
  });
  route('POST', '/v1/poll', async (req, res) => {
    const body = await readJson(req);
    const subs = relay.parseSubs(body.subs);
    // Poll mode never holds the request, whatever `wait` says.
    const wait = pollMode ? 0 : Math.max(0, Math.min(cfg.timing.pollMaxS, Number(body.wait) || 0));
    const collect = () => subs.map((s) => relay.syncFor(s));
    const answer = (msgs) => send(req, res, 200, {
      serverTime: U.nowIso(),
      subs: msgs.map((msg, i) => msg || { t: 'sync', sid: subs[i].sid, seq: subs[i].since, rev: subs[i].rev, items: [], more: false }),
    });
    const first = collect();
    if (first.some(Boolean) || wait === 0) { answer(first); return; }
    await new Promise((resolve) => {
      let done = false;
      const ls = [];
      const finish = (msgs) => {
        if (done) return;
        done = true;
        clearTimeout(timer);
        for (const [sid, l] of ls) { relay.bus.off(`space:${sid}`, l); relay.unwatch(sid); }
        answer(msgs || collect());
        resolve();
      };
      for (const s of subs) {
        const l = () => { const msgs = collect(); if (msgs.some(Boolean)) finish(msgs); };
        ls.push([s.sid, l]);
        relay.bus.on(`space:${s.sid}`, l);
        relay.watch(s.sid);
      }
      const timer = setTimeout(() => finish(null), wait * 1000);
      req.on('close', () => { if (!done) { done = true; clearTimeout(timer); for (const [sid, l] of ls) { relay.bus.off(`space:${sid}`, l); relay.unwatch(sid); } resolve(); } });
    });
  });

  // ---- server ----

  const server = http.createServer(async (req, res) => {
    const ip = clientIp(req);
    let url;
    try { url = new URL(req.url, 'http://relay'); } catch { send(req, res, 400, { error: 'bad_request' }); return; }
    let p = url.pathname;
    if (cfg.basePath && p.startsWith(cfg.basePath)) p = p.slice(cfg.basePath.length) || '/';
    if (req.headers.origin && !originAllowed(req.headers.origin)) {
      send(req, res, 403, { error: 'forbidden', message: 'Origin not allowed' });
      return;
    }
    if (req.method === 'OPTIONS') { send(req, res, 204); return; }
    try {
      if (p !== '/healthz' && p !== '/' && p !== '/v1/config') relay.rate('any', ip);
      const method = req.method === 'HEAD' ? 'GET' : req.method;
      for (const r of routes) {
        if (r.method !== method) continue;
        const m = r.re.exec(p);
        if (m) { await r.handler(req, res, m, ip, url); return; }
      }
      send(req, res, 404, { error: 'not_found', message: 'No such endpoint' });
    } catch (e) {
      sendError(req, res, e);
    }
  });

  server.on('upgrade', (req, socket, head) => {
    let p = '';
    try { p = new URL(req.url, 'http://relay').pathname; } catch { /* ignore */ }
    if (cfg.basePath && p.startsWith(cfg.basePath)) p = p.slice(cfg.basePath.length);
    const ip = clientIp(req);
    const reject = (code, text) => { socket.write(`HTTP/1.1 ${code} ${text}\r\nConnection: close\r\n\r\n`); socket.destroy(); };
    if (p !== '/v1/ws') return reject(404, 'Not Found');
    if (pollMode) return reject(501, 'Not Implemented'); // no WebSockets on this relay: say so at once, hold nothing
    if (!originAllowed(req.headers.origin)) return reject(403, 'Forbidden');
    if (relay.limiter.take('any', cfg.rates.any, ip) > 0) return reject(429, 'Too Many Requests');
    if (!streamOpen(ip)) return reject(429, 'Too Many Requests');
    wss.handleUpgrade(req, socket, head, (ws) => handleWs(ws, ip));
  });

  server.on('close', () => {
    relay.close();
    for (const s of openStreams) { try { s.terminate ? s.terminate() : s.end(); } catch { /* ignore */ } }
  });
  server.headersTimeout = 30000;
  // Live mode: long-poll and SSE stay open. Poll mode: nothing is ever held, so slow or idle connections are cut.
  server.requestTimeout = pollMode ? 30000 : 0;
  server.keepAliveTimeout = pollMode ? 5000 : 30000;

  return { server, relay, cfg };
}

function start() {
  const cfg = loadConfig();
  const { server } = createServer(cfg);
  server.listen(cfg.port, cfg.host, () => {
    console.log(`OpenPitchAI relay ${cfg.version} (${cfg.pushMode === 'poll' ? `poll mode, ${cfg.pollMs} ms` : 'live mode'}) on :${cfg.port}, data in ${cfg.dataDir}, web origins ${cfg.webOrigins.join(' ')}`);
  });
  const stop = () => server.close(() => process.exit(0));
  process.on('SIGTERM', stop);
  process.on('SIGINT', stop);
  return server;
}

module.exports = { createServer, start };

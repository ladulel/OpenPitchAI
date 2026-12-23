'use strict';
const path = require('path');
const os = require('os');

const num = (v, d) => (v === undefined || v === '' || Number.isNaN(Number(v)) ? d : Number(v));

/** All relay settings. Values come from the environment so cPanel's "Environment variables" form is the only config. */
function loadConfig(env = process.env) {
  const pushMode = String(env.PUSH_MODE || 'live').trim().toLowerCase() === 'poll' ? 'poll' : 'live';
  const pollMs = Math.max(1000, Math.min(60000, Math.round(num(env.POLL_MS, 4000))));
  const origins = (env.WEB_ORIGINS || 'http://localhost:5173,http://127.0.0.1:5173,http://localhost:4173,http://127.0.0.1:4173')
    .split(',').map((s) => s.trim()).filter(Boolean);
  return {
    version: '1.1.0',
    // How this relay delivers news (docs/SYNC_PROTOCOL.md 9.6). 'live' holds WebSocket, SSE and long-poll connections open;
    // 'poll' never holds one, for hosts that only allow a few concurrent connections to the app.
    pushMode,
    pollMs,
    port: num(env.PORT, 8787),
    host: env.HOST || undefined,
    dataDir: path.resolve(env.DATA_DIR || path.join(os.homedir(), 'openpitchai-data')),
    webOrigins: origins,
    trustProxy: env.TRUST_PROXY === undefined ? true : env.TRUST_PROXY === '1' || env.TRUST_PROXY === 'true',
    basePath: (env.BASE_PATH || '').replace(/\/+$/, ''),
    limits: {
      itemBytes: num(env.LIMIT_ITEM_BYTES, 512 * 1024),
      bodyBytes: num(env.LIMIT_BODY_BYTES, 1024 * 1024),
      itemsPerSpace: num(env.LIMIT_ITEMS_PER_SPACE, 2000),
      bytesPerSpace: num(env.LIMIT_BYTES_PER_SPACE, 32 * 1024 * 1024),
      teamMembers: num(env.LIMIT_TEAM_MEMBERS, 50),
      pairDevices: num(env.LIMIT_PAIR_DEVICES, 8),
      spaces: num(env.LIMIT_SPACES, 5000),
      wrapsPerCall: 50,
      activePinsPerSpace: 5,
      clockSkewMs: 10 * 60 * 1000,
    },
    rates: {
      // Poll mode: every client asks every few seconds, and a school or club may share one address.
      any: { n: num(env.RATE_ANY_PER_MIN, pushMode === 'poll' ? 1200 : 240), perMs: 60 * 1000 },
      create: { n: num(env.RATE_CREATE_PER_HOUR, 10), perMs: 60 * 60 * 1000 },
      join: { n: num(env.RATE_JOIN_PER_HOUR, 30), perMs: 60 * 60 * 1000 },
      pinClaim: { n: num(env.RATE_PIN_CLAIM, 10), perMs: 10 * 60 * 1000 },
      pinFailGlobal: { n: num(env.RATE_PIN_FAIL_GLOBAL_PER_HOUR, 200), perMs: 60 * 60 * 1000, pauseMs: 10 * 60 * 1000 },
      writes: { n: num(env.RATE_WRITES_PER_HOUR, 600), perMs: 60 * 60 * 1000 },
      streamsPerIp: num(env.RATE_STREAMS_PER_IP, 10),
    },
    retention: {
      pinMs: 10 * 60 * 1000,
      pinApproveMs: 5 * 60 * 1000, // after a claim, the inviter has this long to approve or deny
      pinGraceMs: 10 * 60 * 1000,  // an expired or denied claim is kept this long so the joiner learns why
      ticketMs: 60 * 1000,
      tombstoneMs: num(env.RETAIN_TOMBSTONE_DAYS, 90) * 24 * 3600 * 1000,
      lonelyPairMs: 24 * 3600 * 1000,
      idleSpaceMs: num(env.RETAIN_IDLE_DAYS, 400) * 24 * 3600 * 1000,
    },
    timing: {
      wsHelloMs: 10 * 1000,
      wsPingMs: num(env.WS_PING_MS, 25 * 1000),
      wsIdleMs: 60 * 1000,
      sseHeartbeatMs: num(env.SSE_HEARTBEAT_MS, 15 * 1000),
      pollMaxS: 25,
      watchMs: num(env.WATCH_MS, 1000),
      sweepMs: num(env.SWEEP_MS, 60 * 60 * 1000),
    },
  };
}

module.exports = { loadConfig };
